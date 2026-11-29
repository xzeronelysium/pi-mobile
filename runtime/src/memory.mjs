// Persistent agent memory: the files a bot keeps about its person, and the search over them.
//
// dusk bot's rule, kept: memory is a file a person can open and edit — not a store, not a sync.
// Every bot owns two files in its own folder:
//
//   NOTES.md  — dated one-line notes via `remember` (the transcript already holds the rest).
//   MEMORY.md — durable long-form memory: preferences, facts, standing instructions.
//
// Both are read back into every one of the bot's requests by the `memory`/`team` sections, so an
// edit the person made between two turns is in the second turn. Nothing is cached past a request.
// `recall_memory` searches both files without running a turn, so a bot can look something up
// without disturbing anyone.

/** The dated-notes file `remember` appends to. */
export const NOTES_FILENAME = 'NOTES.md';

/** The long-form memory file a bot (and a person) can edit directly. */
export const MEMORY_FILENAME = 'MEMORY.md';

/** Where a bot's dated notes live: in its own folder, a file the person can open and edit. */
export function notesPath(bot) {
  return bot?.folder ? `${bot.folder.replace(/[\\/]+$/, '')}/${NOTES_FILENAME}` : '';
}

/** Where a bot's long-form memory lives: beside its notes, same editability. */
export function memoryPath(bot) {
  return bot?.folder ? `${bot.folder.replace(/[\\/]+$/, '')}/${MEMORY_FILENAME}` : '';
}

/** The dated line `remember` appends. One line per note: notes that need paragraphs are two notes. */
export function noteLine(text, now = new Date()) {
  return `- ${now.toISOString().slice(0, 10)} ${text.replace(/\s+/g, ' ').trim()}`;
}

/** Split a memory file into searchable lines, dropping blanks. */
export function parseMemoryLines(text) {
  return String(text ?? '')
    .split(/\r?\n/)
    .map(line => line.trim())
    .filter(Boolean);
}

function tokensOf(text) {
  return String(text ?? '')
    .toLowerCase()
    .split(/[^a-z0-9]+/g)
    .filter(token => token.length >= 3);
}

/** Keyword overlap between a line and a query: cheap, deterministic, no model call. */
export function scoreMemoryLine(line, queryTokens) {
  const hay = new Set(tokensOf(line));
  let score = 0;
  for (const token of queryTokens) if (hay.has(token)) score += 1;
  return score;
}

/**
 * The lines of a memory file most relevant to a query, best first.
 *
 * Pure recall over what the bot already kept — no turn runs, no teammates disturbed.
 */
export function recallLines(text, query, { limit = 5 } = {}) {
  const lines = parseMemoryLines(text);
  const tokens = tokensOf(query);
  if (tokens.length === 0 || lines.length === 0) return [];
  const capped = Number.isInteger(limit) && limit > 0 ? limit : 5;
  return lines
    .map((line, index) => ({ line, index, score: scoreMemoryLine(line, tokens) }))
    .filter(entry => entry.score > 0)
    .sort((a, b) => b.score - a.score || a.index - b.index)
    .slice(0, capped)
    .map(entry => entry.line);
}

/** The memory block rendered into the prompt: notes first, then long-form memory. */
export function formatMemoryBlock({ notes = '', memory = '' } = {}) {
  const parts = [];
  const cleanNotes = String(notes ?? '').trim();
  const cleanMemory = String(memory ?? '').trim();
  if (cleanNotes) parts.push(`Notes you have kept about this person and how they like things done:\n${cleanNotes}`);
  if (cleanMemory) parts.push(`Long-term memory (standing facts, preferences, instructions):\n${cleanMemory}`);
  return parts.join('\n\n');
}

import { section } from '@earendil-works/pi-durable';
import { botForConversation } from './approval.mjs';
import { readRegistry } from './bots.mjs';

/**
 * The `memory` section: persistent memory, always active.
 *
 * Rendered for every bot-owned conversation — and nothing for an ordinary session, which has no
 * bot folder to read from. Both files are read at render time, so an edit between turns lands in
 * the next request. The guidance is part of the section because memory that is never written might
 * as well not exist: the bot is told to keep one line per durable fact via `remember`, and to
 * edit MEMORY.md directly for standing instructions.
 */
export function memorySection({ readBots, readNotes, readMemory }) {
  return section('memory', async input => {
    const bots = readRegistry(await readBots()).bots;
    const bot = botForConversation(bots, input.conversationId);
    if (!bot) return undefined;
    const [notes, memory] = await Promise.all([
      readNotes(bot).catch(() => ''),
      (readMemory ? readMemory(bot) : Promise.resolve('')).catch(() => ''),
    ]);
    const block = formatMemoryBlock({ notes, memory });
    const lines = [
      'Persistent memory is always on: what you keep is read back on every turn.',
      'Keep one dated line per durable fact with remember (how the person likes things done, who someone is, a fact a future turn needs).',
      'Never note a secret; never note what the transcript already holds.',
    ];
    if (block.trim()) lines.push('', block.trim());
    else lines.push('No memory kept yet. When you learn something durable, keep it with remember.');
    return lines.join('\n');
  }, { tag: true });
}

/**
 * The memory tools. `remember` lives with the team tools (it is a file write beside the other
 * writes); `recall_memory` lives here: a read-only search over the bot's own files that never
 * runs a turn, so looking something up costs nothing and disturbs nobody.
 */
export function createMemoryTools({ readBots, recallMemory }) {
  const self = async conversationId => botForConversation(readRegistry(await readBots()).bots, conversationId);
  return [
    {
      name: 'recall_memory',
      description: 'Search your own persistent memory (NOTES.md and MEMORY.md) for lines relevant to a query. '
        + 'Use it before asking the person something you may already have kept, and before starting work that past notes constrain. '
        + 'Read-only: it never writes, never runs another turn, and never asks anyone anything.',
      parameters: {
        type: 'object',
        properties: {
          query: { type: 'string', description: 'What to look up, in your own words.' },
          limit: { type: 'number', description: 'How many matching lines to return (default 5, max 10).' },
        },
        required: ['query'],
        additionalProperties: false,
      },
      execute: async ({ query, limit }, api) => {
        const who = await self(api.conversationId);
        if (!who) return { content: [{ type: 'text', text: 'recall_memory is a teammate tool; this conversation has no bot.' }] };
        if (!String(query ?? '').trim()) return { content: [{ type: 'text', text: 'Give a query to search your memory for.' }] };
        const capped = Number.isInteger(limit) ? Math.min(Math.max(limit, 1), 10) : 5;
        const matches = await recallMemory(who, String(query), { limit: capped });
        if (!matches || matches.length === 0) return { content: [{ type: 'text', text: 'No matching memory. Continue with what you have, or keep it with remember when you learn it.' }] };
        return { content: [{ type: 'text', text: matches.map(line => `- ${line}`).join('\n') }] };
      },
    },
  ];
}
