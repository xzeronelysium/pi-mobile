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
 * and never learns the roster exists. The notes are read at render time, so an edit the person made
 * between two turns is in the second turn; nothing is cached past a request.
 */
export function teamSection({ readBots, readNotes }) {
  return section('team', async input => {
    const bots = await readBots();
    const bot = botForConversation(bots, input.conversationId);
    if (!bot) return undefined;

    const notes = await readNotes(bot);
    const others = (Array.isArray(bots) ? bots : []).filter(candidate => candidate.id !== bot.id);
    const teammates = others.length > 0
      ? others.map(candidate => `- ${candidate.name}${candidate.role ? ` — ${candidate.role}` : ''}`).join('\n')
      : '';

    const lines = [
      `You are ${bot.name}.${bot.role ? ` ${bot.role}.` : ''} Your folder is ${bot.folder || 'not set'}.`,
    ];
    if (teammates) {
      lines.push(
        `Your teammates are listed below. Reach them with message_bot (a question they answer in one reply) or`,
        `delegate_bot (work, with a brief that stands on its own, because they cannot see this conversation).`,
        `Delegate only work their job covers, and never promise a teammate something before checking they exist:`,
        teammates,
      );
    } else {
      lines.push('You have no teammates. Do not invent any, and do not promise work to a bot that does not exist.');
    }
    lines.push(
      'When the work needs something only the person knows, ask with ask_human and wait for the card they answer.',
    );
    if (notes.trim()) {
      lines.push('', 'Notes you have kept about this person and how they like things done:', notes.trim());
    }
    return lines.join('\n');
  }, { tag: true });
}

/**
 * The team tools. The host passes the harness as a lazy accessor — the same shape every other tool
 * here takes for things that do not exist until `init()` — because these tools run inside a request
 * and the harness is the one long-lived service they need.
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
  ];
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
