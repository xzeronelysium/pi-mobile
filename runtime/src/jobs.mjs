// Scheduled jobs the agent owns: recurring work that runs with the app closed.
//
// A job is not a daemon and not a second agent. It is a prompt with a clock: the host's service
// opens the bot's own conversation, sends the prompt as that bot, and records what happened
// (`backend`/`jobs` on the Kotlin side; the same file the Jobs screen edits). That means a job the
// model creates runs with the bot's instructions, model, memory and approval level — the same rules
// a turn typed by hand follows — rather than as a separate privileged path.
//
// The tools are deliberately small: schedule (create or change), list, cancel. The prompt says what
// to do and the schedule says when; everything else a job needs it already inherits from its bot.

import { defineExtension, defineTool, section } from '@earendil-works/pi-durable';
import { botForConversation } from './approval.mjs';
import { readRegistry } from './bots.mjs';

export const JOB_EXTENSION_NAME = 'jobs';
export const SCHEDULE_JOB_TOOL_NAME = 'schedule_job';
export const LIST_JOBS_TOOL_NAME = 'list_jobs';
export const CANCEL_JOB_TOOL_NAME = 'cancel_job';

/** Mirrors `JobSchedule.MIN_INTERVAL_MINUTES`, which is the host's real floor. */
export const MIN_JOB_INTERVAL_MINUTES = 5;

const text = value => ({ content: [{ type: 'text', text: value }] });

const errorText = error => text(error instanceof Error ? error.message : String(error));

/** `07:30` / `7:05` as a local hour and minute, or null when it is not a time. */
export function parseJobTime(value) {
  const match = /^(\d{1,2}):(\d{2})$/.exec(String(value ?? '').trim());
  if (!match) return null;
  const hour = Number(match[1]);
  const minute = Number(match[2]);
  if (!Number.isInteger(hour) || !Number.isInteger(minute)) return null;
  if (hour < 0 || hour > 23 || minute < 0 || minute > 59) return null;
  return { hour, minute };
}

/**
 * One schedule out of the tool's two fields.
 *
 * Returning the reason rather than throwing keeps the model's correction cheap: a schedule that is
 * both daily and an interval is a question about what it meant, not a failed turn.
 */
export function resolveJobSchedule({ at, every_minutes: everyMinutes } = {}) {
  const hasTime = at !== undefined && at !== null && String(at).trim() !== '';
  const hasEvery = everyMinutes !== undefined && everyMinutes !== null;
  if (hasTime === hasEvery) {
    return { error: 'Give exactly one schedule: at "07:30" for a daily run, or every_minutes for an interval.' };
  }
  if (hasTime) {
    const time = parseJobTime(at);
    if (!time) return { error: 'at must be a 24-hour time like "07:30".' };
    return { atHour: time.hour, atMinute: time.minute, everyMinutes: 0 };
  }
  const minutes = Number(everyMinutes);
  if (!Number.isInteger(minutes) || minutes < MIN_JOB_INTERVAL_MINUTES) {
    return { error: `every_minutes must be a whole number of at least ${MIN_JOB_INTERVAL_MINUTES}.` };
  }
  return { atHour: -1, atMinute: 0, everyMinutes: minutes };
}

function botsOf(registry) {
  return readRegistry(registry).bots;
}

/** The teammate a job belongs to: named one, else the bot whose chat this turn is running in. */
export function resolveJobBot(bots, { bot, conversationId } = {}) {
  const wanted = String(bot ?? '').trim();
  if (!wanted) {
    const current = botForConversation(bots, conversationId);
    return current ? { bot: current } : { error: 'A job belongs to a teammate. Name one with bot, or schedule from a bot chat.' };
  }
  const lower = wanted.toLowerCase();
  const found = bots.find(candidate => candidate.id === wanted)
    ?? bots.find(candidate => String(candidate.name ?? '').toLowerCase() === lower)
    ?? bots.find(candidate => String(candidate.name ?? '').toLowerCase().startsWith(lower));
  if (found) return { bot: found };
  const names = bots.map(candidate => candidate.name).filter(Boolean);
  return {
    error: names.length > 0
      ? `No teammate named "${wanted}". Available: ${names.join(', ')}.`
      : `No teammate named "${wanted}", and the roster is empty.`,
  };
}

/** The one-line schedule a tool result repeats back, in the app's own words. */
export function scheduleLabel({ atHour, atMinute, everyMinutes }) {
  if (Number(everyMinutes) > 0) {
    const minutes = Number(everyMinutes);
    if (minutes % 60 === 0) return `every ${minutes / 60}h`;
    return `every ${minutes} min`;
  }
  return `daily at ${String(atHour).padStart(2, '0')}:${String(atMinute).padStart(2, '0')}`;
}

function jobLine(job, botName) {
  const parts = [
    `${job.name} — ${botName || job.botId || 'no bot'}`,
    job.schedule,
    job.nextRun ? `next ${job.nextRun}` : 'no next run',
  ];
  if (job.lastRun) parts.push(`last ${job.lastRun} ${job.lastStatus || ''}`.trim());
  if (job.enabled === false) parts.push('paused');
  parts.push(`(${job.id})`);
  return `- ${parts.join(' · ')}`;
}

/**
 * The tools and the section, as one extension.
 *
 * `call` is the bridge (`jobs.list` / `jobs.save` / `jobs.remove`); `readBots` is the same roster
 * the team section reads, because a job must name a teammate that exists. Scheduling is a write in
 * the approval policy: at `full` it runs, at `auto` it runs with file writes, at `ask` it asks — the
 * level is the bot's own, exactly like every other tool.
 */
export function createJobTools({ call, readBots }) {
  const self = async conversationId => resolveJobBot(botsOf(await readBots()), { conversationId });

  return [
    defineTool({
      name: SCHEDULE_JOB_TOOL_NAME,
      description: 'Put recurring work on a clock. Saves a job that sends a prompt to a teammate '
        + '(you, by default) either daily at a time or every N minutes, and runs with the app closed — as that bot, '
        + 'in that bot\'s conversation, at that bot\'s approval level. Use it for work that should happen again '
        + 'without being asked (a morning brief, a periodic check, a follow-up); do one-off work now instead. '
        + 'Pass job_id to change an existing job instead of creating another.',
      parameters: {
        type: 'object',
        properties: {
          name: { type: 'string', description: 'Short name the person sees in Jobs, e.g. "Morning brief".' },
          prompt: { type: 'string', description: 'What to send the bot on each run; self-contained, as the bot will read it later.' },
          at: { type: 'string', description: 'Daily time in 24-hour HH:mm, e.g. "07:30". Use this OR every_minutes.' },
          every_minutes: { type: 'integer', description: `Run every N minutes instead of daily (minimum ${MIN_JOB_INTERVAL_MINUTES}).` },
          bot: { type: 'string', description: 'Teammate name or id. Defaults to the bot running this turn.' },
          job_id: { type: 'string', description: 'An existing job to change instead of creating a new one.' },
          enabled: { type: 'boolean', description: 'False pauses the job. Default true.' },
        },
        required: ['name', 'prompt'],
        additionalProperties: false,
      },
      execute: async ({ name, prompt, at, every_minutes: everyMinutes, bot, job_id: jobId, enabled }, api) => {
        const jobName = String(name ?? '').trim();
        const words = String(prompt ?? '').trim();
        if (!jobName) return text('Name the job: a short label the person will recognize.');
        if (!words) return text('A job needs a prompt: the words you would send yourself when it runs.');
        const schedule = resolveJobSchedule({ at, every_minutes: everyMinutes });
        if (schedule.error) return text(schedule.error);

        const bots = botsOf(await readBots());
        // An update keeps what the person set: its owner and its paused state. Only the fields the
        // model actually gives change — the same rule the Jobs screen's editor follows.
        let existing = null;
        if (jobId) {
          const listed = await call('jobs.list').catch(() => null);
          existing = (Array.isArray(listed?.jobs) ? listed.jobs : []).find(job => job.id === String(jobId)) ?? null;
          if (!existing) return text(`No job with id ${jobId}. List them with list_jobs to find an existing one.`);
        }
        const named = bot === undefined || bot === null || String(bot).trim() === ''
          ? (existing?.botId ?? '')
          : String(bot).trim();
        const target = named
          ? resolveJobBot(bots, { bot: named, conversationId: api.conversationId })
          : await self(api.conversationId);
        if (target.error) return text(target.error);

        try {
          const saved = await call('jobs.save', {
            ...(jobId ? { id: String(jobId) } : {}),
            name: jobName,
            botId: target.bot.id,
            prompt: words,
            atHour: schedule.atHour,
            atMinute: schedule.atMinute,
            everyMinutes: schedule.everyMinutes,
            ...(enabled === undefined ? {} : { enabled: enabled !== false }),
          });
          const who = target.bot.name ?? target.bot.id;
          const running = saved?.alwaysOn === false
            ? ' Always-on is off, so it will not run until the person turns it on in Jobs.'
            : '';
          return text(
            `${jobId ? 'Updated' : 'Scheduled'} "${saved?.name ?? jobName}" for ${who} — `
            + `${saved?.schedule ?? scheduleLabel(schedule)}, ${saved?.nextRun ? `next ${saved.nextRun}` : 'no next run'} `
            + `(job ${saved?.id ?? 'saved'}). It runs with the app closed, as ${who}, at ${who}'s approval level.${running}`,
          );
        } catch (error) {
          return errorText(error);
        }
      },
    }),
    defineTool({
      name: LIST_JOBS_TOOL_NAME,
      description: 'List scheduled jobs: what each does, which teammate runs it, when it runs next and how the last run ended. Read-only.',
      parameters: { type: 'object', properties: {}, additionalProperties: false },
      execute: async () => {
        try {
          const value = await call('jobs.list');
          const jobs = Array.isArray(value?.jobs) ? value.jobs : [];
          if (jobs.length === 0) return text('No jobs are scheduled. Add one with schedule_job.');
          const bots = botsOf(await readBots());
          const nameOf = id => bots.find(bot => bot.id === id)?.name ?? '';
          const suffix = value?.alwaysOn === false ? '\nAlways-on is off, so nothing will run until the person turns it on in Jobs.' : '';
          return text(`Scheduled jobs:\n${jobs.map(job => jobLine(job, nameOf(job.botId))).join('\n')}${suffix}`);
        } catch (error) {
          return errorText(error);
        }
      },
    }),
    defineTool({
      name: CANCEL_JOB_TOOL_NAME,
      description: 'Stop a scheduled job by id or by name. The job and its history are removed; work already running is not touched.',
      parameters: {
        type: 'object',
        properties: {
          job_id: { type: 'string', description: 'The id a job listing shows in parentheses.' },
          name: { type: 'string', description: 'The job name, when the id is not at hand.' },
        },
        additionalProperties: false,
      },
      execute: async ({ job_id: jobId, name }) => {
        const id = String(jobId ?? '').trim();
        const wanted = String(name ?? '').trim();
        if (!id && !wanted) return text('Name the job to stop: its id or its name.');
        try {
          const value = await call('jobs.list');
          const jobs = Array.isArray(value?.jobs) ? value.jobs : [];
          const match = id
            ? jobs.find(job => job.id === id)
            : jobs.find(job => String(job.name ?? '').toLowerCase() === wanted.toLowerCase());
          if (!match) {
            return text(id ? `No job with id ${id}.` : `No job named "${wanted}". List them with list_jobs.`);
          }
          await call('jobs.remove', { id: match.id });
          return text(`Cancelled "${match.name}" (job ${match.id}).`);
        } catch (error) {
          return errorText(error);
        }
      },
    }),
  ];
}

/** The standing rule that makes self-scheduling part of autonomy rather than a hidden feature. */
export function jobsSection() {
  return section('jobs', async () => [
    'You can put your own recurring work on a clock with schedule_job: it saves a job that sends a prompt to a teammate (you, by default) daily at a time or every N minutes, and the app runs it even when closed. A job runs as that bot, in that bot\'s conversation, at that bot\'s approval level.',
    'Reach for it when the work should happen again without being asked — a morning brief, a periodic check, a follow-up — and do one-off work now instead of scheduling it. list_jobs shows what is scheduled; cancel_job stops one. The person sees every job in the app\'s Jobs screen.',
  ].join('\n'), { tag: true });
}

export function createJobsExtension({ call, readBots }) {
  return defineExtension({
    name: JOB_EXTENSION_NAME,
    tools: createJobTools({ call, readBots }),
    sections: [jobsSection()],
  });
}
