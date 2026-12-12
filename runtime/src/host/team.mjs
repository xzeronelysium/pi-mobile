// The team surface's host wiring: the parts that need the bridge, the harness or the app store.
//
// One thing this module owns that the tools cannot: `human.ask` is HELD, exactly like a tool approval
// and a sign-in prompt — the bridge call does not return until a person answers, and the tool round
// is paused on a real reply rather than a poll. The card that answers it is the same Kotlin dialog
// family as the approval card, because it is the same interaction: a run, stopped, waiting on a
// person, with a timeout that is a refusal rather than an implicit yes.
//
// The waiting-on-you map is here too, because both cards — an approval and a question — mark the
// same thing: a conversation held open by a person. Statuses read it, so the roster's
// "waiting-on-you" is true for either.

import { botStatuses, notesPath, createTeamTools, teamSection } from '../team.mjs';
import { memoryPath, recallLines } from '../memory.mjs';
import { createMemoryTools } from '../memory.mjs';
import { newRequestId } from '../approval.mjs';
import { activeBots } from '../bots.mjs';
import { message } from './util.mjs';

/** How long a question waits for its person before it is dismissed. */
export const HUMAN_ASK_TIMEOUT_MS = 15 * 60 * 1000;

/** The maximum choices one card offers: a phone dialog is answerable in one thumb. */
const MAX_CHOICES = 4;

export function createTeamSurface({ bridge, context, harnessOf, readBots, manageBots, skillFiles, claimPeer, releasePeer, advanced = () => true }) {
  /** Conversations with a card a person must answer: approvals mark this too. */
  const waitingFor = new Set();

  const askHuman = async ({ conversationId, botId, botName, question, choices }) => {
    const requestId = newRequestId((askHuman.sequence = (askHuman.sequence ?? 0) + 1));
    const options = (Array.isArray(choices) ? choices : [])
      .map(choice => String(choice ?? '').replace(/\s+/g, ' ').trim())
      .filter(Boolean)
      .slice(0, MAX_CHOICES);
    const request = {
      requestId,
      conversationId: Number(conversationId),
      ...(botId ? { botId } : {}),
      ...(botName ? { botName } : {}),
      question: String(question ?? '').trim().slice(0, 500),
      ...(options.length > 0 ? { choices: options } : {}),
    };
    waitingFor.add(Number(conversationId));
    emitRoster();
    bridge.emit({ type: 'human.ask', value: request });
    let timer;
    const timeout = new Promise(resolve => {
      timer = setTimeout(() => resolve({ declined: true, timedOut: true }), HUMAN_ASK_TIMEOUT_MS);
      if (typeof timer?.unref === 'function') timer.unref();
    });
    try {
      const answer = await Promise.race([
        bridge.call('human.ask', request).catch(error => ({ declined: true, reason: message(error) })),
        timeout,
      ]);
      if (answer?.declined === true) {
        bridge.emit({ type: 'human.settled', requestId, declined: true });
        return answer;
      }
      bridge.emit({ type: 'human.settled', requestId, declined: false });
      return answer;
    } finally {
      clearTimeout(timer);
      waitingFor.delete(Number(conversationId));
      emitRoster();
    }
  };

  /** Append one dated line to the bot's NOTES.md, creating the file on first note. */
  const rememberNote = async (bot, line) => {
    const path = notesPath(bot);
    if (!path) return false;
    try {
      let existing = '';
      try {
        existing = await bridge.call('file.read', { path });
      } catch { /* the first note has nothing to append to */ }
      const next = existing.endsWith('\n') || existing === '' ? `${existing}${line}\n` : `${existing}\n${line}\n`;
      await bridge.call('file.write', { path, text: next });
      return true;
    } catch (error) {
      bridge.emit({ type: 'error', operation: 'remember', message: message(error) });
      return false;
    }
  };

  const readNotes = async bot => {
    const path = notesPath(bot);
    if (!path) return '';
    try {
      return await bridge.call('file.read', { path });
    } catch {
      return '';
    }
  };

  /** Long-form memory beside the notes: standing facts a person (or the bot) edited by hand. */
  const readMemory = async bot => {
    const path = memoryPath(bot);
    if (!path) return '';
    try {
      return await bridge.call('file.read', { path });
    } catch {
      return '';
    }
  };

  /** Search both memory files without running a turn: recall is a read, not a delegation. */
  const recallMemory = async (bot, query, { limit } = {}) => {
    const [notes, memory] = await Promise.all([readNotes(bot), readMemory(bot)]);
    const combined = [notes, memory].filter(Boolean).join('\n');
    return recallLines(combined, query, { limit });
  };

  /**
   * The roster with each bot's activity, pushed as the `bots` frame the TEAM section renders.
   *
   * Returns the value it pushed, because the host's `bots()` is this call and its callers — the
   * Kotlin sheet and the tests — read the roster from the return as well as the frame.
   */
  const emitRoster = async () => {
    // `readBots` already returns the registry shape `{bots: [...]}`; `activeBots` takes that shape.
    const bots = activeBots(await readBots());
    const activity = await botStatuses({ harness: harnessOf(), bots, waitingFor, context });
    const value = { bots: bots.map(bot => ({ ...bot, activity: activity[bot.id] ?? 'idle' })) };
    bridge.emit({ type: 'bots', value });
    return value;
  };

  const allTools = [
    ...createTeamTools({
      harnessOf,
      readBots,
      askHuman,
      rememberNote,
      emitStatus: () => void emitRoster().catch(() => {}),
      manageBots,
      skillFiles,
      claimPeer,
      releasePeer,
    }),
    // Persistent-memory recall: read-only, so it is free at every approval level.
    ...createMemoryTools({ readBots, recallMemory }),
  ];
  // The core team works as a team: ask the person, keep memory, reach peers directly (message,
  // delegate, fan out, broadcast, inspect), spawn an ephemeral worker, and grow the roster with
  // create_bot. Rewriting itself and authoring skills are the power pack.
  const CORE_TOOL_NAMES = new Set([
    'ask_human', 'remember', 'recall_memory', 'create_bot',
    'message_bot', 'delegate_bot', 'delegate_parallel', 'broadcast', 'team_status', 'spawn_subagent',
  ]);
  const coreTools = allTools.filter(tool => CORE_TOOL_NAMES.has(tool.name));
  const advancedTools = allTools.filter(tool => !CORE_TOOL_NAMES.has(tool.name));

  const section = teamSection({ readBots, readNotes, readMemory, advanced });

  return {
    coreTools,
    advancedTools,
    section,
    readNotes,
    readMemory,
    recallMemory,
    /** Approvals and questions mark the same state; the gate calls this. */
    markWaiting: (conversationId, waiting) => {
      const id = Number(conversationId);
      if (waiting) waitingFor.add(id); else waitingFor.delete(id);
    },
    isWaiting: conversationId => waitingFor.has(Number(conversationId)),
    emitRoster,
  };
}
