// The approval ladder and the gate that enforces it.
//
// Two things are being pinned here. The classification is a name table, so it is tested as one — a
// tool added later must land in `unknown` (asked at the safe levels) rather than in a read. And the
// gate is tested through a real tool round on a real harness, because "the run pauses until someone
// taps" is a claim about the tool task, not about this file.

import test from 'node:test';
import assert from 'node:assert/strict';
import { BACKGROUND_CONTEXT } from '@earendil-works/chord/context';
import { createModels } from '@earendil-works/pi-ai/models';
import { fauxAssistantMessage, fauxProvider, fauxToolCall } from '@earendil-works/pi-ai/providers/faux';
import { Harness, MemoryStorage, ToolTask, createRegistry, defineExtension, defineTool, hook } from '@earendil-works/pi-durable';
import {
  APPROVAL_MODES,
  DEFAULT_APPROVAL_MODE,
  approvalRequest,
  botForConversation,
  isAllowed,
  newRequestId,
  summarizeCall,
  toolKind,
} from '../src/approval.mjs';
import { createApprovalGate } from '../src/host/approvals.mjs';
import { newBot } from '../src/bots.mjs';

test('the ladder is ask, auto, full — and auto is the default', () => {
  assert.deepEqual([...APPROVAL_MODES], ['ask', 'auto', 'full']);
  assert.equal(DEFAULT_APPROVAL_MODE, 'auto');
});

test('every tool this app installs is classified, and an unknown name is never a read', () => {
  const cases = {
    read: 'read',
    write: 'write',
    edit: 'write',
    shell: 'execute',
    run_script: 'execute',
    js_run: 'execute',
    py_run: 'execute',
    fetch_url: 'network',
    js_resolve: 'network',
    py_resolve: 'network',
    run_flow: 'execute',
    resume_flow: 'execute',
    list_flows: 'read',
    flow_status: 'read',
    sandbox_capabilities: 'read',
    js_search: 'read',
    js_info: 'read',
    web_search: 'network',
    web_news: 'network',
    browser_open: 'network',
    browser_read: 'network',
    web_read: 'network',
    // The team layer: asking is free, remembering is a write, delegation spends.
    // True multi-agent teamwork adds fan-out, broadcast and ephemeral workers (all spend);
    // introspection and memory recall are free reads. Self-management spends like delegation —
    // the approval setting is the gate — and the skill library reads free while its writes
    // ride with the other file writes.
    ask_human: 'read',
    remember: 'write',
    message_bot: 'execute',
    delegate_bot: 'execute',
    delegate_parallel: 'execute',
    broadcast: 'execute',
    spawn_subagent: 'execute',
    update_self: 'execute',
    create_bot: 'execute',
    team_status: 'read',
    recall_memory: 'read',
    list_local_skills: 'read',
    read_local_skill: 'read',
    create_skill: 'write',
    revise_skill: 'write',
    // A server's tools arrive under their own names: nothing about them is known here.
    someMcpTool: 'unknown',
    '': 'unknown',
    undefined: 'unknown',
  };
  for (const [name, kind] of Object.entries(cases)) assert.equal(toolKind(name), kind, String(name));
  // A bot is never asked for permission to ask, at any level.
  for (const mode of ['ask', 'auto', 'full']) assert.equal(isAllowed(mode, 'ask_human'), true, mode);
});

test('full allows everything, auto allows reads and writes, ask allows only reads', () => {
  const table = [
    // tool,          ask,   auto,  full
    ['read', false, false, false],
    ['write', true, false, false],
    ['shell', true, true, false],
    ['fetch_url', true, true, false],
    ['someMcpTool', true, true, false],
  ];
  for (const [tool, asksAtAsk, asksAtAuto, asksAtFull] of table) {
    assert.equal(!isAllowed('ask', tool), asksAtAsk, `ask/${tool}`);
    assert.equal(!isAllowed('auto', tool), asksAtAuto, `auto/${tool}`);
    assert.equal(!isAllowed('full', tool), asksAtFull, `full/${tool}`);
  }
});

test('the card shows the shortest true form of a call and never the whole argument blob', () => {
  assert.equal(summarizeCall('shell', { command: 'ls -la  /tmp' }), 'ls -la /tmp');
  assert.equal(summarizeCall('write', { path: '/data/bots/bot_1/notes.md', content: 'x'.repeat(500) }), '/data/bots/bot_1/notes.md');
  assert.equal(summarizeCall('fetch_url', { url: 'https://example.com' }), 'https://example.com');
  assert.equal(summarizeCall('run_flow', { flow: 'workspace-script-probe' }), 'workspace-script-probe');
  assert.equal(summarizeCall('py_run', { packages: [{ name: 'requests' }] }), 'code with requests');
  assert.equal(summarizeCall('py_run', {}), 'code in the sandbox');
  assert.equal(summarizeCall('someMcpTool', { a: 1, b: 2, c: 3, d: 4, e: 5 }), 'someMcpTool (a, b, c, d)');
  assert.equal(summarizeCall('someMcpTool', {}), 'someMcpTool with no arguments');
  assert.equal(summarizeCall('shell', { command: 'x'.repeat(400) }).length, 200);
});

test('a request carries what the card needs and no argument values', () => {
  const request = approvalRequest({
    requestId: newRequestId(7, 1_000),
    botId: 'bot_1',
    botName: 'Nova',
    conversationId: 42,
    tool: 'shell',
    args: { command: 'curl -H "Authorization: Bearer sk-secret" example.com' },
  });
  assert.equal(request.requestId.startsWith('ap_'), true);
  assert.equal(request.botId, 'bot_1');
  assert.equal(request.tool, 'shell');
  assert.equal(request.kind, 'execute');
  assert.equal(request.summary.includes('sk-secret'), true, 'the summary is what the person must see');
  // …but the arguments are not sent as a field the UI could render or log wholesale.
  assert.equal('args' in request, false);
  assert.equal(request.conversationId, 42);
});

test('a bot is found by its conversation; an ordinary session has no policy of its own', () => {
  const bots = [newBot({ name: 'Nova' }, { id: 'bot_1', folder: '/f' }), { id: 'bot_2', name: 'Echo', threadId: 9 }];
  assert.equal(botForConversation(bots, 9).id, 'bot_2');
  assert.equal(botForConversation(bots, 10), undefined);
  assert.equal(botForConversation(null, 9), undefined);
  // An id that arrives as a numeric string is the same conversation: the bridge and the storage
  // layer disagree about the type, and a bot that cannot be found is a bot without identity.
  assert.equal(botForConversation(bots, '9').id, 'bot_2');
  assert.equal(botForConversation([{ id: 'bot_3', threadId: '9' }], 9).id, 'bot_3');
  // Anything that is not a conversation number is nobody's.
  assert.equal(botForConversation(bots, 'nine'), undefined);
  assert.equal(botForConversation(bots, undefined), undefined);
});

// ---------------------------------------------------------------------------------------------
// The gate, through a real tool round.
// ---------------------------------------------------------------------------------------------

/**
 * A registry with one harmless tool the model can call, plus the gate.
 *
 * The bot list is read through `botsRef` on every call — exactly as the app's store is — so a test
 * can point the policy at the conversation the harness just created, which is the only way to prove
 * the decision is per conversation rather than per host.
 */
async function withGatedHarness({ answer, botsRef = { bots: [] }, tool = 'probe_tool' }, run) {
  const context = BACKGROUND_CONTEXT;
  const faux = fauxProvider();
  const models = createModels();
  models.setProvider(faux.provider);
  const registry = createRegistry();
  const ran = [];
  registry.install(defineExtension({
    name: 'probe-tools',
    tools: [defineTool({
      name: tool,
      description: 'Records that it ran.',
      parameters: { type: 'object', properties: {}, additionalProperties: false },
      execute: async () => { ran.push(tool); return { content: [{ type: 'text', text: 'probe ran' }] }; },
    })],
  }));
  const calls = [];
  const emits = [];
  const remembered = [];
  const bridge = {
    call: async (operation, args) => {
      calls.push({ operation, args });
      if (operation !== 'approval.ask') throw new Error(`unexpected ${operation}`);
      return answer;
    },
    emit: event => emits.push(event),
  };
  registry.install(defineExtension({
    name: 'approval-policy',
    hooks: [hook(ToolTask, {
      beforeTool: createApprovalGate({
        bridge,
        read: async () => ({ bots: botsRef.bots }),
        rememberTool: async (id, name) => { remembered.push([id, name]); },
      }).beforeTool,
    })],
  }));

  const harness = await Harness.open(new MemoryStorage(), {
    models,
    registry,
    settings: { retry: { enabled: false }, compaction: { enabled: false }, stream: { transport: 'sse', maxRetries: 0 } },
  }, context);
  faux.setResponses([
    fauxAssistantMessage([fauxToolCall(tool, {})], { stopReason: 'toolUse' }),
    fauxAssistantMessage('done'),
  ]);
  try {
    const conversation = await harness.createConversation({
      ownership: { kind: 'ownerless' },
      agent: { model: { provider: faux.provider.id, modelId: faux.getModel().id } },
    }, context);
    // The prompt is sent by the test, after it has pointed the policy at this conversation.
    const send = async () => {
      const submission = await conversation.submit({ type: 'input', content: 'go', requestId: 'r1' }, context);
      return submission.wait(context);
    };
    await run({ conversation, harness, context, ran, calls, emits, remembered, botsRef, send });
  } finally {
    await harness.close(context).catch(() => {});
  }
}

test('full access never reaches the card: the tool runs unprompted', async () => {
  const bot = { ...newBot({ name: 'Nova' }, { id: 'bot_1', folder: '/f' }), threadId: 0 };
  const botsRef = { bots: [] };
  await withGatedHarness({ answer: { approved: true }, botsRef }, async ({ conversation, ran, calls, emits, botsRef, send }) => {
    // `full` is one deliberate choice away from the default; a person can pick it per bot.
    botsRef.bots = [{ ...bot, threadId: conversation.id, approvalMode: 'full' }];
    assert.equal(botsRef.bots[0].approvalMode, 'full');
    await send();
    assert.deepEqual(ran, ['probe_tool']);
    assert.deepEqual(calls, []);
    assert.equal(emits.some(event => event.type === 'approval.ask'), false);
  });
});

test('a level that asks holds the call, and a denial keeps the tool from running', async () => {
  const botsRef = { bots: [] };
  await withGatedHarness({ answer: { approved: false } }, async ({ conversation, ran, calls, emits, botsRef, send }) => {
    botsRef.bots = [{ ...newBot({ name: 'Nova' }, { id: 'bot_1', folder: '/f' }), threadId: conversation.id, approvalMode: 'ask' }];
    await send();
    assert.deepEqual(ran, [], 'a denied tool must not run');
    assert.equal(calls.length, 1, 'the person was asked once');
    assert.equal(calls[0].operation, 'approval.ask');
    assert.equal(calls[0].args.tool, 'probe_tool');
    assert.equal(calls[0].args.kind, 'unknown', 'an unclassified tool is asked about, never assumed safe');
    const asked = emits.find(event => event.type === 'approval.ask');
    assert.equal(asked.value.requestId, calls[0].args.requestId);
    assert.deepEqual(emits.find(event => event.type === 'approval.settled'), { type: 'approval.settled', requestId: asked.value.requestId, approved: false });
  });
});

test('an approval lets the call through, and "always" is written back to the bot', async () => {
  const botsRef = { bots: [] };
  await withGatedHarness({ answer: { approved: true, always: true } }, async ({ conversation, ran, remembered, botsRef, send }) => {
    botsRef.bots = [{ ...newBot({ name: 'Nova' }, { id: 'bot_1', folder: '/f' }), threadId: conversation.id, approvalMode: 'ask' }];
    await send();
    assert.deepEqual(ran, ['probe_tool']);
    assert.deepEqual(remembered, [['bot_1', 'probe_tool']]);
  });
});

test('the remembered tool is not asked about again', async () => {
  const botsRef = { bots: [] };
  await withGatedHarness({ answer: { approved: false } }, async ({ conversation, ran, calls, botsRef, send }) => {
    // The same call, but the bot already carries the permission: no card, and it runs.
    botsRef.bots = [{
      ...newBot({ name: 'Nova' }, { id: 'bot_1', folder: '/f' }),
      threadId: conversation.id,
      approvalMode: 'ask',
      alwaysAllow: ['probe_tool'],
    }];
    await send();
    assert.deepEqual(ran, ['probe_tool']);
    assert.deepEqual(calls, []);
  });
});

test('an ordinary session has no bot, so it uses the safe default and asks', async () => {
  await withGatedHarness({ answer: { approved: false } }, async ({ ran, calls, emits, send }) => {
    await send();
    assert.deepEqual(ran, []);
    assert.equal(calls.length, 1);
    assert.equal(calls[0].operation, 'approval.ask');
    assert.equal(emits.some(event => event.type === 'approval.ask'), true);
  });
});
