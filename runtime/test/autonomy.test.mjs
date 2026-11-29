// OpenBot-style autonomous capabilities: the standing rules, always active.
//
// Autonomy here is not a daemon — the phone has no background scheduler — it is a property of the
// runtime: persistent memory, automatic skills, teamwork primitives, and asking the person only
// when blocked. This section keeps those rules in front of the model on every request.

import test from 'node:test';
import assert from 'node:assert/strict';
import { BACKGROUND_CONTEXT } from '@earendil-works/chord/context';
import { AUTONOMY_RULES, autonomySection } from '../src/autonomy.mjs';

test('the autonomous rules name memory, skills, teamwork and asking last', () => {
  assert.ok(AUTONOMY_RULES.includes('Persistent memory is always on'));
  assert.ok(AUTONOMY_RULES.includes('Skills select themselves'));
  assert.ok(AUTONOMY_RULES.toLowerCase().includes('delegate'));
  assert.ok(AUTONOMY_RULES.includes('Ask the person only when blocked'));
  assert.ok(AUTONOMY_RULES.includes('schedule_job'));
});

test('the autonomy section renders for bot chats and ordinary sessions alike', async () => {
  const bots = [{ id: 'bot_a', name: 'Nova', role: 'prices', folder: '/bots/bot_a', threadId: 11 }];
  const section = autonomySection({ readBots: async () => bots });
  const mine = await section.render({ conversationId: 11 }, BACKGROUND_CONTEXT);
  assert.equal(typeof mine, 'string');
  assert.ok(mine.includes('You are Nova'));
  assert.ok(mine.includes('Act autonomously'));
  const session = await section.render({ conversationId: 999 }, BACKGROUND_CONTEXT);
  assert.equal(typeof session, 'string');
  assert.ok(session.includes('Work autonomously'));
});
