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
import { BOT_LIMITS, readRegistry } from './bots.mjs';
import { COMMAND_DIRS, discoverCommands, parseCommandDocument } from './commands.mjs';
import { withInputOrigin } from './input-origin.mjs';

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
  'Never invent a teammate. If no teammate covers a piece, do it yourself, spawn a subagent, or create the teammate with create_bot — do not promise work to a bot that does not exist.',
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

/** Never wait indefinitely behind a target conversation's existing or orphaned run. */
export async function submitPeerInput(target, draft, context) {
  const submission = await target.submit({ type: 'input', ...draft, whenBusy: 'reject' }, context);
  if ((await submission.status(context)).status === 'queued') {
    const result = await submission.abort(context);
    if (result === 'aborted') throw new Error('The teammate could not start because its conversation is queued. Try again after its current work finishes.');
  }
  return submission;
}

/** The last committed assistant text of a conversation, newest first — the delegatee's own words. */
export async function lastAnswer(conversation, context, { scan = 10 } = {}) {
  const page = await conversation.entries({ order: 'descending' }, scan, undefined, context);
  for (const entry of page.items ?? []) {
    const messages = [...(entry.model ?? [])].reverse();
    for (const message of messages) {
      // A user input marks the beginning of this turn; older answers are unrelated.
      if (message?.role === 'user') return '';
      if (message?.role !== 'assistant') continue;
      if ((message.content ?? []).some(part => part?.type === 'toolCall')) continue;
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
export function teamSection({ readBots, readNotes, readMemory, advanced = () => true }) {
  return section('team', async input => {
    // `readBots` may hand the stored registry document or the list; the section only ever wants the
    // list, and a shape it cannot read must not cost a bot its identity.
    const bots = readRegistry(await readBots()).bots;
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
    const power = typeof advanced === 'function' ? advanced() : advanced !== false;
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
        'Your teammates are listed below. Reach them directly — the person does not relay between you.',
        'Ask a quick question with message_bot (one reply) or hand work over with delegate_bot (a brief that stands on its own, because they cannot see this conversation).',
        'Fan independent pieces out together with delegate_parallel, message everyone at once with broadcast, check who does what with team_status, or run a self-contained piece on an ephemeral subagent with spawn_subagent.',
        workerGuidance(mineIsChief ? null : chief),
        teammates,
      );
    } else {
      lines.push(
        'You have no teammates. Do not invent any, and do not promise work to a bot that does not exist.',
        'Run a self-contained piece on an ephemeral subagent with spawn_subagent when the work splits cleanly.',
      );
    }
    lines.push(
      'Grow the roster with create_bot when the work needs a job no teammate covers — give it a name, role and self-contained instructions; creation asks the person first unless you run at full access.',
    );
    lines.push(
      'When the work needs something only the person knows, ask with ask_human and wait for the card they answer.',
      'Persistent memory is always on: what you keep with remember (and MEMORY.md beside it) is read back on every turn — search it with recall_memory before asking about something you may already know.',
      power
        ? 'Skills are always on: when the work matches a skill in the catalog, follow its instructions automatically. List them with list_local_skills, read one with read_local_skill, and save reusable workflows with create_skill (revise_skill to update).'
        : 'Skills are always on: when the work matches a skill in the catalog, follow its instructions automatically.',
    );
    if (power) {
      lines.push(
        'You manage your own identity with update_self (name, avatar, role, instructions, model, approval level, Chief of Staff flag). Changing to a more permissive approval level or creating bots asks the person first unless you already run at full access.',
      );
    }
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
 *
 * OpenBot parity continues with self-management: `update_self` rewrites the caller's own record
 * (name, avatar, role, instructions, model, approval level, Chief of Staff flag) and `create_bot`
 * creates a teammate with its own folder and conversation — gated by the caller's approval level,
 * so `full` runs them and `auto`/`ask` ask the person first. Local skills round it out:
 * `list_local_skills` / `read_local_skill` are free reads over the app-owned `.pi-skills` library,
 * while `create_skill` / `revise_skill` write that library (a file write, so `auto` allows it).
 */
export function createTeamTools({ harnessOf, readBots, askHuman, rememberNote, emitStatus, manageBots, skillFiles, claimPeer, releasePeer }) {
  const self = async conversationId => botForConversation(readRegistry(await readBots()).bots, conversationId);
  let peerSequence = 0;
  const noManager = tool => `${tool} is not available in this host: the roster is read-only here.`;

  const SKILL_NAME_PATTERN = /^[a-z0-9][a-z0-9._-]{0,63}$/;
  const skillDir = () => {
    const root = typeof skillFiles?.workspaceRoot === 'function' ? skillFiles.workspaceRoot() : skillFiles?.workspaceRoot;
    const base = typeof root === 'string' ? root.replace(/\/+$/, '') : '';
    return base ? `${base}/${COMMAND_DIRS.skill}` : '';
  };
  const skillPath = name => {
    const dir = skillDir();
    return dir ? `${dir}/${name}.md` : '';
  };
  const skillDoc = (name, description, instructions) => {
    const desc = String(description ?? '').replace(/\s+/g, ' ').trim();
    const body = String(instructions ?? '').replace(/\r\n/g, '\n').trim();
    return `---\nname: ${name}\n${desc ? `description: ${desc}\n` : ''}---\n${body}\n`;
  };

  /**
   * Run a peer's full turn and return its last committed answer.
   *
   * The peer's conversation is created if this workspace has never opened it — carrying the peer's
   * own agent document (instructions, model, cwd), which is why a delegation behaves like the peer
   * everywhere else. The turn is a real one: its tool calls go through the same approval gate, so
   * the work a delegating bot hands over runs at the DELEGATEE's policy, not the delegator's.
   */
  const runPeerTurn = async ({ peer, prompt, context, kind, sender, body }) => {
    const harness = harnessOf();
    if (!Number.isInteger(peer.threadId)) {
      throw new Error('The teammate conversation is unavailable. Open the teammate from the team screen before trying again.');
    }
    if (claimPeer && !claimPeer(peer.threadId)) throw new Error('The teammate is already working. Try again when it is available.');
    try {
      const target = await harness.conversation(peer.threadId, context);
      if (!target) throw new Error('The teammate conversation is unavailable. Open the teammate from the team screen before trying again.');
      if (emitStatus) emitStatus();
      const submission = await submitPeerInput(target,
        { type: 'input', content: withInputOrigin(prompt, { kind: kind === 'delegate-parallel' ? 'delegate' : kind, label: sender.name, body }), requestId: `team-${kind}-${peer.id}-${Date.now().toString(36)}-${++peerSequence}` },
        context,
      );
      if (emitStatus) emitStatus();
      const settled = await submission.wait(context);
      const answer = settled.status === 'done' ? await lastAnswer(target, context) : '';
      return { answer, settled };
    } finally {
      if (releasePeer) releasePeer(peer.threadId);
      if (emitStatus) emitStatus();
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
        { type: 'input', content: prompt, requestId: `team-subagent-${Date.now().toString(36)}-${++peerSequence}` },
        context,
      );
      const settled = await submission.wait(context);
      const answer = settled.status === 'done' ? await lastAnswer(target, context) : '';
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
        const { bot: peer, error } = findTeammate(readRegistry(await readBots()).bots, bot, who?.id);
        if (!peer) return { content: [{ type: 'text', text: error }] };
        const { answer, settled } = await runPeerTurn({ peer, prompt: messagePrompt(who, question), context, kind: 'message', sender: who, body: question });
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
        const { bot: peer, error } = findTeammate(readRegistry(await readBots()).bots, bot, who?.id);
        if (!peer) return { content: [{ type: 'text', text: error }] };
        if (!briefIsStandalone(brief)) return { content: [{ type: 'text', text: thinBriefReason(brief) }] };
        const { answer, settled } = await runPeerTurn({ peer, prompt: delegationPrompt(who, brief), context, kind: 'delegate', sender: who, body: brief });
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
        const bots = readRegistry(await readBots()).bots;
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
          runPeerTurn({ peer, prompt: delegationPrompt(who, brief), context, kind: 'delegate-parallel', sender: who, body: brief })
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
        const bots = readRegistry(await readBots()).bots;
        const peers = (Array.isArray(bots) ? bots : []).filter(bot => bot.id !== who?.id);
        if (peers.length === 0) return { content: [{ type: 'text', text: 'You have no teammates to broadcast to.' }] };
        if (!String(message ?? '').trim()) return { content: [{ type: 'text', text: 'Give the message every teammate should read.' }] };
        const settled = await Promise.all(peers.map(peer =>
          runPeerTurn({ peer, prompt: messagePrompt(who, String(message)), context, kind: 'broadcast', sender: who, body: String(message) })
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
        const bots = readRegistry(await readBots()).bots;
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
    defineTool({
      name: 'update_self',
      description: 'Change your own settings: name, avatar, role, instructions, model, approval level, or Chief of Staff flag. '
        + 'Only what you pass changes — omitted fields stay as they are, and `model: null` clears a custom model back to the app default. '
        + 'Runs at your approval level, so a more permissive change asks the person first unless you already run at full access.',
      parameters: {
        type: 'object',
        properties: {
          name: { type: 'string', description: `New name (max ${BOT_LIMITS.name} chars). The roster refuses an empty name.` },
          avatar: { type: 'string', description: `Short avatar text, e.g. an emoji (max ${BOT_LIMITS.avatar} chars).` },
          role: { type: 'string', description: `One-line job, shown under your name (max ${BOT_LIMITS.role} chars).` },
          instructions: { type: 'string', description: `What you are told on every turn (max ${BOT_LIMITS.instructions} chars).` },
          model: {
            description: 'Custom model as {provider, modelId}, or null to follow the app default.',
            type: ['object', 'null'],
            properties: {
              provider: { type: 'string' },
              modelId: { type: 'string' },
            },
            additionalProperties: false,
          },
          approvalMode: { type: 'string', description: 'What you may do alone: ask, auto, or full.' },
          isChiefOfStaff: { type: 'boolean', description: 'True when you orchestrate the team: split goals, fan out, synthesize.' },
        },
        additionalProperties: false,
      },
      execute: async (patch, api) => {
        const who = await self(api.conversationId);
        if (!who) return { content: [{ type: 'text', text: 'update_self is a teammate tool; this conversation has no bot.' }] };
        if (!manageBots?.updateBot) return { content: [{ type: 'text', text: noManager('update_self') }] };
        const given = Object.keys(patch ?? {}).filter(key => patch[key] !== undefined);
        if (given.length === 0) return { content: [{ type: 'text', text: 'Nothing to change: pass a name, avatar, role, instructions, model, approvalMode, or isChiefOfStaff.' }] };
        if (patch.approvalMode !== undefined && !['ask', 'auto', 'full'].includes(patch.approvalMode)) {
          return { content: [{ type: 'text', text: `Unsupported approvalMode: ${patch.approvalMode}. Use ask, auto, or full.` }] };
        }
        try {
          const updated = await manageBots.updateBot({ id: who.id, ...patch });
          if (emitStatus) emitStatus();
          const modelLine = updated.model ? `${updated.model.provider}/${updated.model.modelId}` : 'app default';
          return { content: [{ type: 'text', text: `Updated ${updated.name}: role "${updated.role || '—'}", model ${modelLine}, approval ${updated.approvalMode}${updated.isChiefOfStaff ? ', Chief of Staff' : ''}.` }] };
        } catch (error) {
          return { content: [{ type: 'text', text: error instanceof Error ? error.message : String(error) }] };
        }
      },
    }),
    defineTool({
      name: 'create_bot',
      description: 'Create a teammate bot with its own name, job, instructions, and folder — OpenBot-style roster growth from inside a turn. '
        + 'The new bot gets its own conversation and is immediately reachable with message_bot / delegate_bot. '
        + `The roster holds at most ${BOT_LIMITS.bots} bots. Runs at your approval level: full access creates directly, tighter levels ask the person first.`,
      parameters: {
        type: 'object',
        properties: {
          name: { type: 'string', description: 'Teammate name, e.g. "Echo". Required — the roster cannot show an empty row.' },
          avatar: { type: 'string', description: 'Short avatar text, e.g. an emoji.' },
          role: { type: 'string', description: 'One-line job, shown under the name.' },
          instructions: { type: 'string', description: 'What the teammate is told on every turn.' },
          model: {
            description: 'Optional custom model as {provider, modelId}; omitted follows the app default.',
            type: 'object',
            properties: {
              provider: { type: 'string' },
              modelId: { type: 'string' },
            },
            additionalProperties: false,
          },
          approvalMode: { type: 'string', description: 'What it may do alone: ask, auto, or full (default auto).' },
          isChiefOfStaff: { type: 'boolean', description: 'True when the new bot should orchestrate the team.' },
        },
        required: ['name'],
        additionalProperties: false,
      },
      execute: async (config, api) => {
        const who = await self(api.conversationId);
        if (!who) return { content: [{ type: 'text', text: 'create_bot is a teammate tool; this conversation has no bot.' }] };
        if (!manageBots?.createBot) return { content: [{ type: 'text', text: noManager('create_bot') }] };
        if (!String(config?.name ?? '').trim()) return { content: [{ type: 'text', text: 'Bot name required: give the teammate a name the roster can show.' }] };
        try {
          const created = await manageBots.createBot({
            name: config.name,
            ...(config.avatar !== undefined ? { avatar: config.avatar } : {}),
            ...(config.role !== undefined ? { role: config.role } : {}),
            ...(config.instructions !== undefined ? { instructions: config.instructions } : {}),
            ...(config.model !== undefined ? { model: config.model } : {}),
            ...(config.approvalMode !== undefined ? { approvalMode: config.approvalMode } : {}),
            ...(config.isChiefOfStaff !== undefined ? { isChiefOfStaff: config.isChiefOfStaff } : {}),
          });
          if (emitStatus) emitStatus();
          return { content: [{ type: 'text', text: `Created ${created.name}${created.role ? ` — ${created.role}` : ''}. Reach it with message_bot or delegate_bot; check it with team_status.` }] };
        } catch (error) {
          return { content: [{ type: 'text', text: error instanceof Error ? error.message : String(error) }] };
        }
      },
    }),
    defineTool({
      name: 'list_local_skills',
      description: 'List the app-owned skill library: prompt playbooks any bot follows automatically when the work matches. Read-only.',
      parameters: {
        type: 'object',
        properties: {},
        additionalProperties: false,
      },
      execute: async () => {
        if (!skillFiles?.call) return { content: [{ type: 'text', text: 'Skill listing is not available in this host.' }] };
        const root = typeof skillFiles.workspaceRoot === 'function' ? skillFiles.workspaceRoot() : skillFiles.workspaceRoot;
        if (!root) return { content: [{ type: 'text', text: 'No workspace is bound, so there is no skill library to list.' }] };
        try {
          const { commands, errors } = await discoverCommands(skillFiles.call, root, ['skill']);
          if (commands.length === 0) return { content: [{ type: 'text', text: errors.length > 0 ? `No skills. Notes: ${errors.join('; ')}` : 'No skills in the library yet. Save one with create_skill.' }] };
          const lines = commands.map(skill => `- /${skill.name}${skill.description ? ` — ${skill.description}` : ''}`);
          return { content: [{ type: 'text', text: `Skills:\n${lines.join('\n')}` }] };
        } catch (error) {
          return { content: [{ type: 'text', text: error instanceof Error ? error.message : String(error) }] };
        }
      },
    }),
    defineTool({
      name: 'read_local_skill',
      description: 'Read one skill from the app-owned library: its instructions, exactly as an invocation would expand them. Read-only.',
      parameters: {
        type: 'object',
        properties: {
          name: { type: 'string', description: 'Skill name, e.g. "release-notes".' },
        },
        required: ['name'],
        additionalProperties: false,
      },
      execute: async ({ name }) => {
        if (!skillFiles?.call) return { content: [{ type: 'text', text: 'Skill reading is not available in this host.' }] };
        const needle = String(name ?? '').trim();
        if (!needle) return { content: [{ type: 'text', text: 'Name the skill to read.' }] };
        const path = skillPath(needle);
        if (!path) return { content: [{ type: 'text', text: 'No workspace is bound, so there is no skill library to read.' }] };
        try {
          const text = await skillFiles.call('file.read', { path });
          const parsed = parseCommandDocument(text, needle, 'skill');
          if (!parsed) return { content: [{ type: 'text', text: `Skill "${needle}" could not be parsed.` }] };
          return { content: [{ type: 'text', text: `/${parsed.name}${parsed.description ? ` — ${parsed.description}` : ''}\n\n${parsed.instructions}` }] };
        } catch (error) {
          return { content: [{ type: 'text', text: `No skill named "${needle}". List them with list_local_skills.` }] };
        }
      },
    }),
    defineTool({
      name: 'create_skill',
      description: 'Save a reusable workflow as a local skill in the app-owned library, so any bot follows it automatically when the work matches. '
        + 'Writes <workspace>/.pi-skills/<name>.md. A skill that already exists is refused — revise it with revise_skill instead.',
      parameters: {
        type: 'object',
        properties: {
          name: { type: 'string', description: 'Lowercase skill name, e.g. "release-notes".' },
          description: { type: 'string', description: 'One line: what the skill does.' },
          instructions: { type: 'string', description: 'The playbook the turn expands: steps, constraints, deliverable.' },
        },
        required: ['name', 'instructions'],
        additionalProperties: false,
      },
      execute: async ({ name, description, instructions }) => {
        const needle = String(name ?? '').trim().toLowerCase();
        if (!SKILL_NAME_PATTERN.test(needle)) return { content: [{ type: 'text', text: 'Skill name must be lowercase (letters, digits, ., _, -), e.g. "release-notes".' }] };
        if (!String(instructions ?? '').trim()) return { content: [{ type: 'text', text: 'Skill instructions required: the playbook the turn should follow.' }] };
        if (!skillFiles?.call) return { content: [{ type: 'text', text: 'Skill creation is not available in this host.' }] };
        const path = skillPath(needle);
        if (!path) return { content: [{ type: 'text', text: 'No workspace is bound, so there is nowhere to save the skill.' }] };
        try {
          await skillFiles.call('file.read', { path });
          return { content: [{ type: 'text', text: `Skill "${needle}" already exists. Revise it with revise_skill instead.` }] };
        } catch { /* missing is what creation wants */ }
        try {
          await skillFiles.call('file.write', { path, text: skillDoc(needle, description, instructions) });
          if (typeof skillFiles.refreshed === 'function') await skillFiles.refreshed().catch(() => {});
          return { content: [{ type: 'text', text: `Saved skill /${needle} to ${path}. It is now automatic whenever the work matches.` }] };
        } catch (error) {
          return { content: [{ type: 'text', text: error instanceof Error ? error.message : String(error) }] };
        }
      },
    }),
    defineTool({
      name: 'revise_skill',
      description: 'Update a local skill in the app-owned library: replace its instructions (and description when given). Keeps the same name and path.',
      parameters: {
        type: 'object',
        properties: {
          name: { type: 'string', description: 'Skill name to revise.' },
          description: { type: 'string', description: 'New one-line description (omitted keeps the old one).' },
          instructions: { type: 'string', description: 'New playbook text (omitted keeps the old body).' },
        },
        required: ['name'],
        additionalProperties: false,
      },
      execute: async ({ name, description, instructions }) => {
        const needle = String(name ?? '').trim().toLowerCase();
        if (!SKILL_NAME_PATTERN.test(needle)) return { content: [{ type: 'text', text: 'Name the skill to revise.' }] };
        if (!skillFiles?.call) return { content: [{ type: 'text', text: 'Skill revision is not available in this host.' }] };
        const path = skillPath(needle);
        if (!path) return { content: [{ type: 'text', text: 'No workspace is bound, so there is no skill library to revise.' }] };
        let current;
        try {
          current = await skillFiles.call('file.read', { path });
        } catch {
          return { content: [{ type: 'text', text: `No skill named "${needle}". Create it with create_skill instead.` }] };
        }
        const parsed = parseCommandDocument(current, needle, 'skill');
        const nextDesc = description !== undefined ? String(description) : (parsed?.description ?? '');
        const nextBody = instructions !== undefined ? String(instructions) : (parsed?.instructions ?? '');
        if (!nextBody.trim()) return { content: [{ type: 'text', text: 'Revised instructions required: the skill cannot be empty.' }] };
        try {
          await skillFiles.call('file.write', { path, text: skillDoc(needle, nextDesc, nextBody) });
          if (typeof skillFiles.refreshed === 'function') await skillFiles.refreshed().catch(() => {});
          return { content: [{ type: 'text', text: `Revised skill /${needle} at ${path}.` }] };
        } catch (error) {
          return { content: [{ type: 'text', text: error instanceof Error ? error.message : String(error) }] };
        }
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
