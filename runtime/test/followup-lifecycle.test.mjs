import test from 'node:test';
import assert from 'node:assert/strict';
import { createSessionSurface } from '../src/host/sessions.mjs';

test('a queued follow-up keeps its own conversation and emits its completion', async () => {
  let finish;
  const done = new Promise(resolve => { finish = resolve; });
  const submitted = { id: 9, status: async () => ({ status: 'queued' }), wait: () => done };
  const original = { id: 1, submit: async () => submitted };
  const current = { id: 2 };
  const events = [];
  const state = { conversation: current, harness: {
    conversation: async id => id === 1 ? original : undefined,
    submission: async () => submitted,
  } };
  const { api } = createSessionSurface({ state, context: {}, requireOpen() {}, bridge: { emit: event => events.push(event) } });
  await api.followUp({ text: 'next', conversationId: 1, requestId: 'queued-1', trackTurn: true });
  assert.ok(events.some(e => e.type === 'submitted' && e.conversationId === 1 && e.requestId === 'queued-1'));
  finish({ status: 'done' });
  for (let i = 0; i < 10 && !events.some(e => e.type === 'settled'); i++) await new Promise(resolve => setTimeout(resolve, 1));
  assert.ok(events.some(e => e.type === 'settled' && e.conversationId === 1 && e.requestId === 'queued-1'));
});
