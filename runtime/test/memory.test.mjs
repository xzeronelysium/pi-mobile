// Persistent agent memory: the files, the scoring, and the always-on section.
//
// Memory is a file a person can open and edit — not a store, not a sync. NOTES.md holds dated
// one-liners, MEMORY.md holds standing facts, and `recall_memory` searches both without running a
// turn.

import test from 'node:test';
import assert from 'node:assert/strict';
import { BACKGROUND_CONTEXT } from '@earendil-works/chord/context';
import {
  MEMORY_FILENAME,
  NOTES_FILENAME,
  formatMemoryBlock,
  memoryPath,
  noteLine,
  parseMemoryLines,
  recallLines,
  scoreMemoryLine,
  memorySection,
} from '../src/memory.mjs';
import { notesPath } from '../src/team.mjs';

test('memory lives beside the notes, in the bot folder a person can open', () => {
  const bot = { id: 'bot_a', folder: '/bots/bot_a' };
  assert.equal(NOTES_FILENAME, 'NOTES.md');
  assert.equal(MEMORY_FILENAME, 'MEMORY.md');
  assert.equal(notesPath(bot), '/bots/bot_a/NOTES.md');
  assert.equal(memoryPath(bot), '/bots/bot_a/MEMORY.md');
  assert.equal(memoryPath(null), '');
  assert.equal(noteLine('wants  prices  short', new Date('2026-11-28T10:00:00Z')), '- 2026-11-28 wants prices short');
});

test('recall scores keyword overlap and returns the best lines first', () => {
  const text = '- 2026-11-28 wants mug prices short\n- 2026-11-29 inbox zero before noon\n- unrelated line about weather';
  assert.deepEqual(recallLines(text, 'mug prices', { limit: 5 }), ['- 2026-11-28 wants mug prices short']);
  assert.deepEqual(parseMemoryLines('  a\n\n b \n'), ['a', 'b']);
  assert.equal(scoreMemoryLine('mug prices short', ['mug', 'prices']) > 0, true);
  assert.equal(scoreMemoryLine('weather', ['mug']), 0);
  assert.deepEqual(recallLines(text, '', { limit: 5 }), []);
  assert.deepEqual(recallLines('', 'mug', { limit: 5 }), []);
});

test('the memory block formats both files, and the section is always on for bots', async () => {
  const block = formatMemoryBlock({ notes: '- 2026-11-28 wants prices short', memory: 'Prefers CSV over tables.' });
  assert.ok(block.includes('wants prices short'));
  assert.ok(block.includes('Prefers CSV'));

  const bots = [{ id: 'bot_a', name: 'Nova', role: 'prices', folder: '/bots/bot_a', threadId: 11 }];
  const section = memorySection({
    readBots: async () => bots,
    readNotes: async () => '- 2026-11-28 wants prices short\n',
    readMemory: async () => 'Prefers CSV over tables.\n',
  });
  const mine = await section.render({ conversationId: 11 }, BACKGROUND_CONTEXT);
  assert.equal(typeof mine, 'string');
  assert.ok(mine.includes('Persistent memory is always on'));
  assert.ok(mine.includes('wants prices short'));
  assert.ok(mine.includes('Prefers CSV'));
  assert.equal(await section.render({ conversationId: 999 }, BACKGROUND_CONTEXT), undefined);
});
