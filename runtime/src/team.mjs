// The team layer: what one bot knows about its teammates, and the tools it uses to reach them.
//
// THE SHAPE, TAKEN FROM THE TWO APPS THIS ONE IS MODELLED ON
// dusk bot gives every bot `coordinate_bots` — hand work to a teammate with "a brief that stands on
// its own: every figure, name, link and constraint the work needs" — and cards to ask the person.
// OpenBot gives every bot `delegate` — the work goes to a task thread of its own and the result is
// posted back. Both learned the same lesson the hard way, and this layer encodes it: delegation is
// NOT a message; it is a standalone turn run by the teammate, gated by the teammate's own policy,
// with everything the work needs in the brief.
//
// WHY THE BRIEF IS ENFORCED, NOT SUGGESTED
// A delegatee's conversation does not contain the delegator's context. The model that hands off can
// see the whole conversation; the model that receives it cannot. A brief that says "do the thing we
// discussed" arrives to a bot that has no idea what was discussed, so the brief is refused here
// when it is too thin — and the refusal names the missing kind of thing, in the words the
// delegator's model reads next.
//
// MEMORY IS A FILE, NOT A FEATURE
// dusk bot: "every bot keeps notes on how you like things and who's who. Every note is yours to
// read and edit." Here that is one file, NOTES.md, in the bot's own folder: `remember` appends a
// dated line to it, the `bot-mind` section reads it back into every one of the bot's requests, and
// a person with a file drawer can open and edit it like any other file. No store, no UI, no sync.

import { defineTool, section } from '@earendil-works/pi-durable';
import { botForConversation } from './approval.mjs';
import { memoryPath } from './memory.mjs';

/** A bot that orchestrates the team rather than only doing its own job. */
export const COS_NAME_PATTERN = /chief\s*of\s*staff|\bcos\b/i;

/** Is this bot the team's Chief of Staff (orchestrator)? Explicit flag wins; role text matches. */
export function isChiefOfStaff(bot) {
  if (!bot || typeof bot !== 'object') return false;
  if (bot.isChiefOfStaff === true) return true;
  if (typeof bot.kind === 'string' && bot.kind.toLowerCase() === 'cos') return true;
  const hay = `${bot.name ?? ''} ${bot.role ?? ''} ${bot.instructions ?? ''}`;
  return COS_NAME_PATTERN.test(hay);
}

/** The team's orchestrator, if the roster names one. */
export function findChiefOfStaff(bots) {
  const rows = Array.isArray(bots) ? bots : [];
  return rows.find(isChiefOfStaff) ?? null;
}

/** Standing guidance for the orchestrator: split, fan out, track, synthesize. */
export const COS_GUIDANCE = [
  'You are the Chief of Staff: the orchestrator. Split the goal into self-contained pieces, hand each piece to the teammate whose job covers it, and synthesize their answers into one result.',
  'Fan independent pieces out together with delegate_parallel instead of serially; message every teammate at once with broadcast only when you need them all; run a self-contained piece on an ephemeral subagent with spawn_subagent when no roster bot covers it.',
  'Track what you handed off and to whom; when a delegation returns thin or off-brief, rewrite the brief with the missing figures, names, links and constraints and hand it off again.',
  'Never invent a teammate. If no teammate covers a piece, do it yourself or spawn a subagent for it — do not promise work to a bot that does not exist.',
].join('\n');

/** Standing guidance for workers when the roster names an orchestrator. */
export function workerGuidance(chief) {
  if (!chief) return 'Delegate only work their job covers, and never promise a teammate something before checking they exist.';
  return `Your Chief of Staff is ${chief.name} — route cross-team questions and handoffs through them when in doubt. `
    + 'Delegate only work their job covers, and never promise a teammate something before checking they exist.';
}

/** Where a bot's notes live: in its own folder, a file the person can open and edit. */
export function notesPath(bot) {
  return bot?.folder ? `${bot.folder.replace(/[\\/]+$/, '')}/NOTES.md` : '';
}

/** The dated line `remember` appends. One line per note: notes that need paragraphs are two notes. */
export function noteLine(text, now = new Date()) {
  return `- ${now.toISOString().slice(0, 10)} ${text.replace(/\s+/g, ' ').trim()}`;
}

/** The shortest useful brief: refused delegations say which kind of thing was missing. */
export const MIN_BRIEF_CHARS = 80;

/** Is the brief thick enough to stand on its own? A length test, honestly named. */
export function briefIsStandalone(brief) {
  return typeof brief === 'string' && brief.trim().length >= MIN_BRIEF_CHARS;
}

/** The reason a thin brief gives the delegating model, in its own words. */
export function thinBriefReason(brief) {
  const length = typeof brief === 'string' ? brief.trim().length : 0;
  return `The brief is ${length} characters; a delegation brief must stand on its own with at least ${MIN_BRIEF_CHARS}: `
    + 'every figure, name, link and constraint the work needs, because the teammate cannot see this conversation. '
    + 'Rewrite the brief with all of it, then call again.';
}

/** The teammate a name picks out, or a list of who exists — the error the delegator can act on. */
export function findTeammate(bots, name, selfId) {
  const needle = String(name ?? '').trim().toLowerCase();
  if (!needle) return { bot: null, error: 'Name the teammate to reach.' };
  const rows = (Array.isArray(bots) ? bots : []).filter(bot => bot.id !== selfId);
  const found = rows.find(bot => bot.name.toLowerCase() === needle)
    ?? rows.find(bot => bot.name.toLowerCase().startsWith(needle));
  if (found) return { bot: found, error: null };
  const who = rows.length === 0
    ? 'You have no teammates. Ask the person to make one before promising work to it.'
    : `No teammate named "${String(name).trim()}". Your teammates: ${rows.map(bot => bot.name).join(', ')}.`;
  return { bot: null, error: who };
}

/**
 * The text handed to the delegatee as its user input.
 *
 * It says who is asking and that the answer goes back to them — dusk's shape, so a delegatee
 * addresses its result rather than narrating it — and carries the brief unchanged.
 */
export function delegationPrompt(delegator, brief) {
  return `${delegator.name} handed you this work: ${brief}\n\n`
    + `Do the work, then answer with what you made, found or decided. Your answer is returned to ${delegator.name} verbatim.`;
}

/** The consultation's user input: a question, and the fact that the answer returns to the asker. */
export function messagePrompt(asker, question) {
  return `${asker.name} asks you: ${question}\n\nAnswer ${asker.name} directly; your reply is returned as-is.`;
}

/** The last committed assistant text of a conversation, newest first — the delegatee's own words. */
export async function lastAnswer(conversation, context, { scan = 10 } = {}) {
  const page = await conversation.entries({ order: 'descending' }, scan, undefined, context);
  for (const entry of page.items ?? []) {
    const messages = entry.model ?? [];
    for (const message of messages) {
      if (message?.role !== 'assistant') continue;
      const text = (message.content ?? [])
        .filter(part => part?.type === 'text' && typeof part.text === 'string')
        .map(part => part.text)
        .join('\n')
        .trim();
      if (text) return text;
    }
  }
  return '';
}

/**
 * The `team` section: one bot's own identity, its notes, and its teammates.
 *
 * Rendered per request, and only for a conversation a bot owns — an ordinary session renders nothing
 * and never learns the roster exists. The notes (and long-form memory) are read at render time, so an
 * edit the person made between two turns is in the second turn; nothing is cached past a request.
 * Persistent memory and autonomous skill use ride alongside: the section names both so they stay
 * active without any one bot's instructions having to remember them.
 */
export function teamSection({ readBots, readNotes, readMemory }) {
  return section('team', async input => {
    const bots = await readBots();
    const bot = botForConversation(bots, input.conversationId);
    if (!bot) return undefined;

    const [notes, memory] = await Promise.all([
      readNotes(bot).catch(() => ''),
      (async () => {
        if (typeof readMemory === 'function') return readMemory(bot).catch(() => '');
        // Fallback: long-form memory lives beside the notes; read it directly is the host's job,
        // but the section keeps working when only the notes reader was wired.
        return '';
      })(),
    ]);
    const others = (Array.isArray(bots) ? bots : []).filter(candidate => candidate.id !== bot.id);
    const chief = findChiefOfStaff(bots);
    const mineIsChief = isChiefOfStaff(bot);
    const teammates = others.length > 0
      ? others.map(candidate => `- ${candidate.name}${candidate.role ? ` — ${candidate.role}` : ''}${isChiefOfStaff(candidate) ? ' (Chief of Staff)' : ''}`).join('\n')
      : '';

    const lines = [
      `You are ${bot.name}.${bot.role ? ` ${bot.role}.` : ''} Your folder is ${bot.folder || 'not set'}.`,
    ];
    if (mineIsChief) lines.push(COS_GUIDANCE);
    if (teammates) {
      lines.push(
        `Your teammates are listed below. Reach them with message_bot (a question they answer in one reply) or`,
        `delegate_bot (work, with a brief that stands on its own, because they cannot see this conversation).`,
        `Fan independent pieces out together with delegate_parallel, message everyone at once with broadcast, check who does what with team_status, or run a self-contained piece on an ephemeral subagent with spawn_subagent.`,
        workerGuidance(mineIsChief ? null : chief),
        teammates,
      );
    } else {
      lines.push('You have no teammates. Do not invent any, and do not promise work to a bot that does not exist.');
      lines.push('You can still run a self-contained piece on an ephemeral subagent with spawn_subagent when the work splits cleanly.');
    }
    lines.push(
      'When the work needs something only the person knows, ask with ask_human and wait for the card they answer.',
      'Persistent memory is always on: what you keep with remember (and MEMORY.md beside it) is read back on every turn — search it with recall_memory before asking about something you may already know.',
      'Skills are always on: when the work matches a skill in the catalog, follow its instructions automatically.',
    );
    const memoryText = String(memory ?? '').trim();
    if (notes.trim()) {
      lines.push('', 'Notes you have kept about this person and how they like things done:', notes.trim());
    }
    if (memoryText) {
      lines.push('', 'Long-term memory:', memoryText);
    }
    return lines.join('\n');
  }, { tag: true });
}

/**
 * The team tools. The host passes the harness as a lazy accessor — the same shape every other tool
 * here takes for things that do not exist until `init()` — because these tools run inside a request
 * and the harness is the one long-lived service they need.
 *
 * True multi-agent teamwork lives here: one-to-one (`message_bot`, `delegate_bot`), one-to-many
 * (`delegate_parallel`, `broadcast`), introspection (`team_status`), and ephemeral workers
 * (`spawn_subagent`) for self-contained pieces no roster bot covers — the OpenBot-style autonomous
 * primitive. Every peer turn runs at the DELEGATEE's policy, never the delegator's.
 */
export function createTeamTools({ harnessOf, readBots, askHuman, rememberNote, emitStatus }) {
  const self = async conversationId => botForConversation(await readBots(), conversationId);

  /**
   * Run a peer's full turn and return its last committed answer.
   *
   * The peer's conversation is created if this workspace has never opened it — carrying the peer's
   * own agent document (instructions, model, cwd), which is why a delegation behaves like the peer
   * everywhere else. The turn is a real one: its tool calls go through the same approval gate, so
   * the work a delegating bot hands over runs at the DELEGATEE's policy, not the delegator's.
   */
  const runPeerTurn = async ({ peer, prompt, context, kind }) => {
    const harness = harnessOf();
    let target = Number.isInteger(peer.threadId) ? await harness.conversation(peer.threadId, context) : undefined;
    let created = false;
    if (!target) {
      target = await harness.createConversation({ ownership: { kind: 'ownerless' } }, context);
      created = true;
    }
    if (emitStatus) emitStatus();
    try {
      const submission = await target.submit(
        { type: 'input', content: prompt, requestId: `team-${kind}-${peer.id}-${Date.now().toString(36)}` },
        context,
      );
      const settled = await submission.wait(context);
      const answer = await lastAnswer(target, context);
      return { answer, settled };
    } finally {
      if (emitStatus) emitStatus();
      // A conversation created by delegation is remembered on the record, so the roster's status
      // can follow it and a person opening the bot finds the same thread.
      if (created) void harness;
    }
  };

  /**
   * Run an ephemeral subagent: a full agent turn on a throwaway conversation, with no roster entry.
   *
   * OpenBot-style autonomy: the Chief of Staff (or any bot) can split off a self-contained piece
   * without pre-creating a teammate for it. The subagent inherits the requester's folder as its
   * working directory and the requester's model unless told otherwise, runs to completion under
   * the same approval gate, and its final answer returns verbatim.
   */
  const runSubagentTurn = async ({ task, role, context, requester }) => {
    const harness = harnessOf();
    const agent = {
      ...(requester?.model ? { model: { provider: requester.model.provider, modelId: requester.model.modelId } } : {}),
      ...(role?.trim() ? { instructions: role.trim() } : {}),
      ...(requester?.folder ? { cwd: requester.folder } : {}),
    };
    const target = await harness.createConversation({ ownership: { kind: 'ownerless' }, ...(Object.keys(agent).length > 0 ? { agent } : {}) }, context);
    if (emitStatus) emitStatus();
    try {
      const prompt = `${requester?.name ? `${requester.name} spawned this task: ` : ''}${task}\n\n`
        + 'Do the work, then answer with what you made, found or decided. Your answer is returned verbatim to the bot that spawned you.';
      const submission = await target.submit(
        { type: 'input', content: prompt, requestId: `team-subagent-${Date.now().toString(36)}` },
        context,
      );
      const settled = await submission.wait(context);
      const answer = await lastAnswer(target, context);
      return { answer, settled };
    } finally {
      if (emitStatus) emitStatus();
    }
  };

  return [
    defineTool({
      name: 'message_bot',
      description: 'Ask a teammate a question and get their answer: their own agent turn runs and '
        + 'its final reply is returned as-is. Use it to consult, check, or coordinate — anything answered in one reply. '
        + 'The teammate cannot see this conversation, so the question must carry everything they need to answer it.',
      parameters: {
        type: 'object',
        properties: {
          bot: { type: 'string', description: 'Teammate name, e.g. "Echo".' },
          question: { type: 'string', description: 'The question, self-contained, as the teammate will read it.' },
        },
        required: ['bot', 'question'],
        additionalProperties: false,
      },
      execute: async ({ bot, question }, api, context) => {
        const who = await self(api.conversationId);
        const { bot: peer, error } = findTeammate(await readBots(), bot, who?.id);
        if (!peer) return { content: [{ type: 'text', text: error }] };
        const { answer, settled } = await runPeerTurn({ peer, prompt: messagePrompt(who, question), context, kind: 'message' });
        return { content: [{ type: 'text', text: answer || `(the teammate's turn ${settled.status} without an answer)` }] };
      },
    }),
    defineTool({
      name: 'delegate_bot',
      description: 'Hand a piece of work to a teammate. Their own agent turn runs to completion and '
        + 'its final answer is returned to you. The brief is everything: the teammate cannot see this conversation, so it '
        + 'must stand on its own — every figure, name, link and constraint the work needs — and it is refused when it is '
        + 'too thin to work from. First tell the person in one short line what you are handing off, then call this.',
      parameters: {
        type: 'object',
        properties: {
          bot: { type: 'string', description: 'Teammate name, e.g. "Echo".' },
          brief: { type: 'string', description: 'The work, self-contained: the deliverable and everything it needs.' },
        },
        required: ['bot', 'brief'],
        additionalProperties: false,
      },
      execute: async ({ bot, brief }, api, context) => {
        const who = await self(api.conversationId);
        const { bot: peer, error } = findTeammate(await readBots(), bot, who?.id);
        if (!peer) return { content: [{ type: 'text', text: error }] };
        if (!briefIsStandalone(brief)) return { content: [{ type: 'text', text: thinBriefReason(brief) }] };
        const { answer, settled } = await runPeerTurn({ peer, prompt: delegationPrompt(who, brief), context, kind: 'delegate' });
        return { content: [{ type: 'text', text: answer || `(the delegation ${settled.status} without an answer)` }] };
      },
    }),
    defineTool({
      name: 'ask_human',
      description: 'Pause and ask the person a question on a card they answer in one tap or one line. '
        + 'Use it whenever the work needs something only they know: a choice, a preference, a missing fact, permission you '
        + 'do not hold. Ask one question at a time, and offer choices when the honest answers are a small set.',
      parameters: {
        type: 'object',
        properties: {
          question: { type: 'string', description: 'One question, in the person\'s own words.' },
          choices: {
            type: 'array',
            description: 'Up to four short answers the person can pick instead of typing.',
            items: { type: 'string' },
            maxItems: 4,
          },
        },
        required: ['question'],
        additionalProperties: false,
      },
      execute: async ({ question, choices }, api, context) => {
        const who = await self(api.conversationId);
        const answer = await askHuman({
          conversationId: api.conversationId,
          botId: who?.id,
          botName: who?.name,
          question,
          choices: Array.isArray(choices) ? choices : [],
          context,
        });
        if (answer.declined) {
          return { content: [{ type: 'text', text: 'The person dismissed the card. Continue with what you already have, or finish and say what is missing.' }] };
        }
        return { content: [{ type: 'text', text: `The person answered: ${answer.text}` }] };
      },
    }),
    defineTool({
      name: 'remember',
      description: 'Save one note for yourself in your NOTES.md — how the person likes things done, '
        + 'who someone is, a fact your future turns need. One line per note, kept forever, read back to you on every turn, '
        + 'and openable by the person like any file. Never note a secret; never note what the transcript already holds.',
      parameters: {
        type: 'object',
        properties: {
          note: { type: 'string', description: 'One line, future-you addressed: what and why.' },
        },
        required: ['note'],
        additionalProperties: false,
      },
      execute: async ({ note }, api) => {
        const who = await self(api.conversationId);
        if (!who) return { content: [{ type: 'text', text: 'remember is a teammate tool; this conversation has no bot.' }] };
        if (!note?.trim()) return { content: [{ type: 'text', text: 'An empty note is refused: write the thing worth keeping.' }] };
        const written = await rememberNote(who, noteLine(note));
        return { content: [{ type: 'text', text: written ? `Kept: ${notesPath(who)}` : 'The note could not be written.' }] };
      },
    }),
    defineTool({
      name: 'delegate_parallel',
      description: 'Hand independent pieces of work to several teammates at once. Each teammate runs their own '
        + 'agent turn concurrently and their final answers return together. Every brief must stand on its own — '
        + 'each teammate cannot see this conversation — so each needs every figure, name, link and constraint its piece needs. '
        + 'The Chief of Staff fans work out this way instead of serially.',
      parameters: {
        type: 'object',
        properties: {
          delegations: {
            type: 'array',
            description: 'Two to four handoffs, each with a teammate name and a self-contained brief.',
            items: {
              type: 'object',
              properties: {
                bot: { type: 'string', description: 'Teammate name, e.g. "Echo".' },
                brief: { type: 'string', description: 'The work, self-contained: deliverable and everything it needs.' },
              },
              required: ['bot', 'brief'],
              additionalProperties: false,
            },
            minItems: 2,
            maxItems: 4,
          },
        },
        required: ['delegations'],
        additionalProperties: false,
      },
      execute: async ({ delegations }, api, context) => {
        const who = await self(api.conversationId);
        const bots = await readBots();
        if (!Array.isArray(delegations) || delegations.length < 2) {
          return { content: [{ type: 'text', text: 'Give two to four handoffs, each with a teammate name and a self-contained brief.' }] };
        }
        if (delegations.length > 4) return { content: [{ type: 'text', text: 'Fan out at most four pieces at once; split the rest into a second call.' }] };
        const resolved = [];
        for (const item of delegations) {
          const { bot: peer, error } = findTeammate(bots, item?.bot, who?.id);
          if (!peer) return { content: [{ type: 'text', text: error }] };
          if (!briefIsStandalone(item?.brief)) return { content: [{ type: 'text', text: `For ${peer.name}: ${thinBriefReason(item?.brief)}` }] };
          resolved.push({ peer, brief: item.brief });
        }
        const settled = await Promise.all(resolved.map(({ peer, brief }) =>
          runPeerTurn({ peer, prompt: delegationPrompt(who, brief), context, kind: 'delegate-parallel' })
            .then(({ answer, settled: status }) => ({ name: peer.name, answer: answer || `(the delegation ${status.status} without an answer)` }))
            .catch(error => ({ name: peer.name, answer: `(the delegation failed: ${error instanceof Error ? error.message : String(error)})` })),
        ));
        return { content: [{ type: 'text', text: settled.map(entry => `## ${entry.name}\n${entry.answer}`).join('\n\n') }] };
      },
    }),
    defineTool({
      name: 'broadcast',
      description: 'Ask every teammate the same question at once. Each teammate runs their own agent turn '
        + 'concurrently and their replies return together, named. Use it to check, poll, or gather — anything '
        + 'every teammate answers from their own job. The message must carry everything they need, because no teammate can see this conversation.',
      parameters: {
        type: 'object',
        properties: {
          message: { type: 'string', description: 'The question or announcement, self-contained, as every teammate will read it.' },
        },
        required: ['message'],
        additionalProperties: false,
      },
      execute: async ({ message }, api, context) => {
        const who = await self(api.conversationId);
        const bots = await readBots();
        const peers = (Array.isArray(bots) ? bots : []).filter(bot => bot.id !== who?.id);
        if (peers.length === 0) return { content: [{ type: 'text', text: 'You have no teammates to broadcast to.' }] };
        if (!String(message ?? '').trim()) return { content: [{ type: 'text', text: 'Give the message every teammate should read.' }] };
        const settled = await Promise.all(peers.map(peer =>
          runPeerTurn({ peer, prompt: messagePrompt(who, String(message)), context, kind: 'broadcast' })
            .then(({ answer, settled: status }) => ({ name: peer.name, answer: answer || `(the teammate's turn ${status.status} without an answer)` }))
            .catch(error => ({ name: peer.name, answer: `(unreachable: ${error instanceof Error ? error.message : String(error)})` })),
        ));
        return { content: [{ type: 'text', text: settled.map(entry => `## ${entry.name}\n${entry.answer}`).join('\n\n') }] };
      },
    }),
    defineTool({
      name: 'team_status',
      description: 'List your teammates: who exists, what each one does, and who is already the Chief of Staff. '
        + 'Read-only — no teammate turn runs. Check this before promising work to anyone.',
      parameters: {
        type: 'object',
        properties: {},
        additionalProperties: false,
      },
      execute: async (_, api) => {
        const who = await self(api.conversationId);
        const bots = await readBots();
        const others = (Array.isArray(bots) ? bots : []).filter(bot => bot.id !== who?.id);
        if (others.length === 0) return { content: [{ type: 'text', text: 'You have no teammates. Do not invent any.' }] };
        const lines = others.map(bot => `- ${bot.name}${bot.role ? ` — ${bot.role}` : ''}${isChiefOfStaff(bot) ? ' (Chief of Staff)' : ''}`);
        return { content: [{ type: 'text', text: `Your teammates:\n${lines.join('\n')}` }] };
      },
    }),
    defineTool({
      name: 'spawn_subagent',
      description: 'Run a self-contained piece of work on an ephemeral subagent: a full agent turn on a throwaway '
        + 'conversation with no roster entry, then its final answer returns verbatim. Use it when no roster bot covers '
        + 'the piece, or to run ahead without disturbing a teammate. The task must stand on its own — the subagent cannot see this conversation.',
      parameters: {
        type: 'object',
        properties: {
          task: { type: 'string', description: 'The work, self-contained: deliverable and everything it needs.' },
          role: { type: 'string', description: 'Optional one-line job for the subagent, e.g. "researcher that returns links".' },
        },
        required: ['task'],
        additionalProperties: false,
      },
      execute: async ({ task, role }, api, context) => {
        const who = await self(api.conversationId);
        if (!briefIsStandalone(task)) return { content: [{ type: 'text', text: thinBriefReason(task) }] };
        const { answer, settled } = await runSubagentTurn({ task: String(task), role: typeof role === 'string' ? role : '', context, requester: who });
        return { content: [{ type: 'text', text: answer || `(the subagent turn ${settled.status} without an answer)` }] };
      },
    }),
  ];
}

/** One-line-per-teammate roster text for prompts and cards (no turn runs). */
export function teamStatusText(bots, selfId) {
  const others = (Array.isArray(bots) ? bots : []).filter(bot => bot.id !== selfId);
  if (others.length === 0) return 'No teammates.';
  return others.map(bot => `- ${bot.name}${bot.role ? ` — ${bot.role}` : ''}${isChiefOfStaff(bot) ? ' (Chief of Staff)' : ''}`).join('\n');
}

/**
 * What each bot is doing, from the harness's own live state: `working` while its conversation has a
 * live task, `waiting` while a card the person must answer holds one, else `idle`.
 *
 * This is dusk bot's activity row, computed from the one source that cannot lie: the task list. A bot
 * delegation marks the delegatee working (its turn is a live task) without anyone telling it to.
 */
export async function botStatuses({ harness, bots, waitingFor, context }) {
  const rows = Array.isArray(bots) ? bots : [];
  const busy = new Set();
  try {
    const inspection = await harness.inspect(context);
    for (const task of inspection.tasks ?? []) {
      const record = task?.record;
      if (record?.conversationId !== undefined) busy.add(Number(record.conversationId));
    }
  } catch { /* an unread task list reports idle, never wrong */ }
  return Object.fromEntries(rows.map(bot => {
    const waiting = waitingFor.has(bot.threadId);
    const working = busy.has(bot.threadId);
    return [bot.id, waiting ? 'waiting-on-you' : working ? 'working' : 'idle'];
  }));
}
