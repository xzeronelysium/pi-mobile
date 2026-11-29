// The agent's own scheduling: schedule_job / list_jobs / cancel_job.
//
// These tests pin the two things a wrong implementation would get wrong: which teammate a job
// belongs to (the current bot unless named), and the one schedule it is allowed to have. They also
// pin the approval classification, because a new tool that slipped in as a read would run at the
// asking levels without a card.

import test from 'node:test';
import assert from 'node:assert/strict';
import {
  MIN_JOB_INTERVAL_MINUTES,
  createJobTools,
  jobsSection,
  parseJobTime,
  resolveJobBot,
  resolveJobSchedule,
  scheduleLabel,
} from '../src/jobs.mjs';
import { isAllowed, toolKind } from '../src/approval.mjs';

const BOTS = [
  { id: 'bot_a', name: 'Nova', role: 'prices', threadId: 11, approvalMode: 'full' },
  { id: 'bot_b', name: 'Echo', role: 'inbox', threadId: 12, approvalMode: 'full' },
];

function harness(overrides = {}) {
  const calls = [];
  const call = async (op, args = {}) => {
    calls.push({ op, args });
    if (op === 'jobs.save') {
      const daily = Number(args.everyMinutes) === 0;
      return {
        id: args.id ?? 'job_1',
        name: args.name,
        botId: args.botId,
        schedule: daily
          ? `Daily · ${String(args.atHour).padStart(2, '0')}:${String(args.atMinute).padStart(2, '0')}`
          : 'Every 1h 30m',
        nextRun: 'tomorrow 07:30',
        alwaysOn: overrides.alwaysOn ?? true,
      };
    }
    if (op === 'jobs.list') {
      return {
        alwaysOn: overrides.alwaysOn ?? true,
        jobs: overrides.jobs ?? [
          {
            id: 'job_1',
            name: 'Morning brief',
            botId: 'bot_a',
            schedule: 'Daily · 07:30',
            nextRun: 'tomorrow 07:30',
            lastRun: '07:00',
            lastStatus: 'Done',
            enabled: true,
          },
        ],
      };
    }
    if (op === 'jobs.remove') return { removed: args.id };
    throw new Error(`Unexpected op ${op}`);
  };
  const tools = createJobTools({ call, readBots: async () => BOTS });
  const byName = name => tools.find(tool => tool.name === name);
  return { calls, tools, byName };
}

async function run(tool, args, conversationId = 11) {
  const result = await tool.execute(args, { conversationId }, {});
  return result.content.map(part => part.text).join('\n');
}

test('a time is a 24-hour clock, and a schedule is exactly one of daily or interval', () => {
  assert.deepEqual(parseJobTime('07:30'), { hour: 7, minute: 30 });
  assert.deepEqual(parseJobTime('7:05'), { hour: 7, minute: 5 });
  assert.equal(parseJobTime('25:00'), null);
  assert.equal(parseJobTime('07:60'), null);
  assert.equal(parseJobTime('0700'), null);

  assert.deepEqual(resolveJobSchedule({ at: '07:30' }), { atHour: 7, atMinute: 30, everyMinutes: 0 });
  assert.deepEqual(resolveJobSchedule({ every_minutes: 90 }), { atHour: -1, atMinute: 0, everyMinutes: 90 });
  assert.ok(resolveJobSchedule({}).error.includes('exactly one schedule'));
  assert.ok(resolveJobSchedule({ at: '07:30', every_minutes: 60 }).error.includes('exactly one schedule'));
  assert.ok(resolveJobSchedule({ every_minutes: MIN_JOB_INTERVAL_MINUTES - 1 }).error.includes(String(MIN_JOB_INTERVAL_MINUTES)));
  assert.ok(resolveJobSchedule({ at: 'half past seven' }).error.includes('24-hour'));
});

test('the job belongs to the current bot unless another teammate is named', () => {
  assert.equal(resolveJobBot(BOTS, { conversationId: 11 }).bot.id, 'bot_a');
  assert.equal(resolveJobBot(BOTS, { conversationId: 12 }).bot.id, 'bot_b');
  assert.equal(resolveJobBot(BOTS, { bot: 'echo', conversationId: 11 }).bot.id, 'bot_b');
  assert.equal(resolveJobBot(BOTS, { bot: 'Ec', conversationId: 11 }).bot.id, 'bot_b');
  assert.equal(resolveJobBot(BOTS, { bot: 'Nova', conversationId: 12 }).bot.id, 'bot_a');
  assert.ok(resolveJobBot(BOTS, { bot: 'Rivet', conversationId: 11 }).error.includes('Echo'));
  assert.ok(resolveJobBot(BOTS, { conversationId: 999 }).error.includes('belongs to a teammate'));
  assert.equal(scheduleLabel({ everyMinutes: 0, atHour: 7, atMinute: 5 }), 'daily at 07:05');
  assert.equal(scheduleLabel({ everyMinutes: 120 }), 'every 2h');
  assert.equal(scheduleLabel({ everyMinutes: 90 }), 'every 90 min');
});

test('schedule_job saves a daily job for the bot whose chat this is', async () => {
  const { calls, byName } = harness();
  const reply = await run(byName('schedule_job'), {
    name: 'Morning brief',
    prompt: 'Write the morning brief and save it.',
    at: '07:30',
  });
  const saved = calls.find(entry => entry.op === 'jobs.save');
  assert.equal(saved.args.botId, 'bot_a');
  assert.equal(saved.args.atHour, 7);
  assert.equal(saved.args.atMinute, 30);
  assert.equal(saved.args.everyMinutes, 0);
  // Omitted means "leave it as it is": the host starts a new job enabled.
  assert.equal(Object.hasOwn(saved.args, 'enabled'), false);
  assert.ok(reply.startsWith('Scheduled "Morning brief" for Nova'));
  assert.ok(reply.includes('next tomorrow 07:30'));
  assert.ok(reply.includes("Nova's approval level"));
  assert.ok(!reply.includes('Always-on is off'));
});

test('schedule_job names another teammate and says when always-on is off', async () => {
  const { calls, byName } = harness({ alwaysOn: false });
  const reply = await run(byName('schedule_job'), {
    name: 'Inbox sweep',
    prompt: 'Triage the inbox and list what needs me.',
    every_minutes: 90,
    bot: 'Echo',
  });
  const saved = calls.find(entry => entry.op === 'jobs.save');
  assert.equal(saved.args.botId, 'bot_b');
  assert.equal(saved.args.everyMinutes, 90);
  assert.ok(reply.includes('Always-on is off'));
});

test('schedule_job refuses a missing name, a missing prompt, and a bad schedule', async () => {
  const { byName } = harness();
  const tool = byName('schedule_job');
  assert.ok((await run(tool, { prompt: 'x', at: '07:00' })).includes('Name the job'));
  assert.ok((await run(tool, { name: 'x', at: '07:00' })).includes('needs a prompt'));
  assert.ok((await run(tool, { name: 'x', prompt: 'y' })).includes('exactly one schedule'));
  assert.ok((await run(tool, { name: 'x', prompt: 'y', at: '07:00', every_minutes: 60 })).includes('exactly one schedule'));
  assert.ok((await run(tool, { name: 'x', prompt: 'y', every_minutes: 1 })).includes('at least'));
  assert.ok((await run(tool, { name: 'x', prompt: 'y', at: '07:00', bot: 'Nobody' })).includes('No teammate named'));
});

test('an update keeps the job\'s owner and paused state unless the model changes them', async () => {
  const { calls, byName } = harness();
  const reply = await run(byName('schedule_job'), {
    job_id: 'job_1',
    name: 'Morning brief',
    prompt: 'Write the morning brief, shorter.',
    at: '08:00',
  });
  const saved = calls.find(entry => entry.op === 'jobs.save');
  assert.equal(saved.args.id, 'job_1');
  // No `bot` was given, so it stays Echo's... no: job_1 belongs to Nova, and the update keeps that.
  assert.equal(saved.args.botId, 'bot_a');
  assert.equal(Object.hasOwn(saved.args, 'enabled'), false);
  assert.ok(reply.startsWith('Updated "Morning brief"'));
});

test('an update naming a job that does not exist creates nothing', async () => {
  const { calls, byName } = harness();
  const reply = await run(byName('schedule_job'), {
    job_id: 'job_missing',
    name: 'Morning brief',
    prompt: 'Write the brief.',
    at: '08:00',
  });
  assert.ok(reply.includes('No job with id job_missing'));
  assert.equal(calls.some(entry => entry.op === 'jobs.save'), false);
});

test('list_jobs names the teammate and the next run', async () => {
  const { byName } = harness();
  const reply = await run(byName('list_jobs'), {});
  assert.ok(reply.includes('Morning brief — Nova'));
  assert.ok(reply.includes('Daily · 07:30'));
  assert.ok(reply.includes('next tomorrow 07:30'));
  assert.ok(reply.includes('last 07:00 Done'));
  assert.ok(reply.includes('(job_1)'));
});

test('list_jobs says when nothing is scheduled', async () => {
  const { byName } = harness({ jobs: [] });
  const reply = await run(byName('list_jobs'), {});
  assert.ok(reply.includes('No jobs are scheduled'));
});

test('cancel_job finds the job by name and removes it by id', async () => {
  const { calls, byName } = harness();
  const reply = await run(byName('cancel_job'), { name: 'morning brief' });
  assert.ok(reply.includes('Cancelled "Morning brief"'));
  assert.equal(calls.find(entry => entry.op === 'jobs.remove').args.id, 'job_1');
});

test('cancel_job explains a miss instead of removing something else', async () => {
  const { calls, byName } = harness();
  const reply = await run(byName('cancel_job'), { name: 'Evening brief' });
  assert.ok(reply.includes('No job named'));
  assert.equal(calls.some(entry => entry.op === 'jobs.remove'), false);
});

test('scheduling is a write, listing is a read, and the asking level still asks', () => {
  assert.equal(toolKind('schedule_job'), 'write');
  assert.equal(toolKind('cancel_job'), 'write');
  assert.equal(toolKind('list_jobs'), 'read');
  assert.equal(isAllowed('full', 'schedule_job'), true);
  assert.equal(isAllowed('auto', 'schedule_job'), true);
  assert.equal(isAllowed('ask', 'schedule_job'), false);
  assert.equal(isAllowed('ask', 'list_jobs'), true);
});

test('the jobs section tells the model it can schedule its own work', async () => {
  const rendered = await jobsSection().render({ conversationId: 11 }, {});
  assert.ok(rendered.includes('schedule_job'));
  assert.ok(rendered.includes('list_jobs'));
  assert.ok(rendered.includes('cancel_job'));
  assert.ok(rendered.includes('even when closed'));
});
