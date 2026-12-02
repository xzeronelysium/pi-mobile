// The simplification contract: the power pack is installed as its own extension, bot-to-bot
// teamwork is part of the core, and the core sections never name a tool the core registry lacks.

import test from 'node:test';
import assert from 'node:assert/strict';
import { BACKGROUND_CONTEXT } from '@earendil-works/chord/context';
import { createTeamSurface } from '../src/host/team.mjs';
import { autonomySection } from '../src/autonomy.mjs';
import { teamSection } from '../src/team.mjs';

const BOTS = {
  bots: [
    { id: 'bot_a', name: 'Nova', role: 'prices', folder: '/bots/bot_a', threadId: 11 },
    { id: 'bot_b', name: 'Echo', role: 'inbox', folder: '/bots/bot_b', threadId: 12 },
  ],
};

test('the team splits into a core and a power pack', () => {
  const surface = createTeamSurface({
    bridge: { call: async () => ({}), emit: () => {} },
    context: BACKGROUND_CONTEXT,
    harnessOf: () => ({}),
    readBots: async () => BOTS,
    manageBots: {},
    skillFiles: {},
    advanced: () => false,
  });
  assert.deepEqual(surface.coreTools.map(tool => tool.name).sort(), [
    'ask_human', 'broadcast', 'create_bot', 'delegate_bot', 'delegate_parallel', 'message_bot',
    'recall_memory', 'remember', 'spawn_subagent', 'team_status',
  ]);
  for (const name of ['update_self', 'create_skill', 'list_local_skills']) {
    assert.equal(surface.coreTools.some(tool => tool.name === name), false, name);
    assert.equal(surface.advancedTools.some(tool => tool.name === name), true, name);
  }
});

test('the core team section routes work between bots, not through the person', async () => {
  const section = teamSection({
    readBots: async () => BOTS,
    readNotes: async () => '',
    readMemory: async () => '',
    advanced: () => false,
  });
  const text = await section.render({ conversationId: 11 }, BACKGROUND_CONTEXT);
  assert.equal(typeof text, 'string');
  assert.equal(text.includes('You are Nova'), true);
  assert.equal(text.includes('the person does not relay between you'), true);
  for (const name of ['message_bot', 'delegate_bot', 'delegate_parallel', 'broadcast', 'team_status', 'spawn_subagent', 'create_bot']) {
    assert.equal(text.includes(name), true, `the core section names ${name}`);
  }
  assert.equal(text.includes('create_skill'), false);
  // The other core tools it holds are still named.
  assert.equal(text.includes('ask_human'), true);
  assert.equal(text.includes('remember'), true);
  assert.equal(text.includes('recall_memory'), true);
});

test('the core autonomy rules name teamwork and the clock, not advanced tools', () => {
  const section = autonomySection({ readBots: async () => BOTS, advanced: () => false });
  return section.render({ conversationId: 11 }, BACKGROUND_CONTEXT).then(text => {
    assert.equal(text.includes('schedule_job'), true);
    assert.equal(text.includes('delegate_bot'), true);
    assert.equal(text.includes('broadcast'), true);
    assert.equal(text.includes('create_bot'), true);
    assert.equal(text.includes('update_self'), false);
    assert.equal(text.includes('create_skill'), false);
    assert.equal(text.includes('list_local_skills'), false);
  });
});
