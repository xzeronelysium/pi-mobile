// True multi-agent teamwork: the Chief of Staff orchestrator, fan-out, broadcast and ephemeral
// subagents — proven against the real engine, like the one-to-one tools already were.

import test from 'node:test';
import assert from 'node:assert/strict';
import { BACKGROUND_CONTEXT } from '@earendil-works/chord/context';
import { createModels } from '@earendil-works/pi-ai/models';
import { fauxAssistantMessage, fauxProvider, fauxToolCall } from '@earendil-works/pi-ai/providers/faux';
import { Harness, MemoryStorage, createRegistry, defineExtension } from '@earendil-works/pi-durable';
import {
  COS_GUIDANCE,
  findChiefOfStaff,
  isChiefOfStaff,
  teamStatusText,
  teamSection,
} from '../src/team.mjs';
import { isChiefOfStaff as isChiefRecord, newBot, patchBot, projectBot } from '../src/bots.mjs';

const BOTS = [
  { id: 'bot_cos', name: 'Atlas', role: 'Chief of Staff — orchestrate the team', folder: '/bots/cos', threadId: 10, approvalMode: 'full', isChiefOfStaff: true },
  { id: 'bot_a', name: 'Nova', role: 'prices', folder: '/bots/bot_a', threadId: 11, approvalMode: 'full' },
  { id: 'bot_b', name: 'Echo', role: 'inbox', folder: '/bots/bot_b', threadId: 12, approvalMode: 'full' },
];

test('the Chief of Staff is the explicit flag, or the role text that names it', () => {
  assert.equal(isChiefOfStaff(BOTS[0]), true);
  assert.equal(isChiefOfStaff(BOTS[1]), false);
  assert.equal(isChiefOfStaff({ id: 'x', name: 'Rivet', role: 'chief of staff' }), true);
  assert.equal(findChiefOfStaff(BOTS).id, 'bot_cos');
  assert.equal(findChiefOfStaff([BOTS[1]]), null);
  assert.ok(COS_GUIDANCE.includes('Chief of Staff'));
  assert.ok(teamStatusText(BOTS, 'bot_cos').includes('Nova'));
  assert.ok(teamStatusText(BOTS, 'bot_cos').includes('Chief of Staff') === false, 'the chief is not its own teammate');
  assert.equal(teamStatusText([], 'x'), 'No teammates.');
});

test('the bot record carries the orchestrator flag and projects it back', () => {
  const cos = newBot({ name: 'Atlas', role: 'orchestrate', isChiefOfStaff: true }, { id: 'bot_cos', folder: '/f' });
  assert.equal(cos.isChiefOfStaff, true);
  assert.equal(isChiefRecord(cos), true);
  const worker = newBot({ name: 'Nova' }, { id: 'bot_a', folder: '/f' });
  assert.equal(worker.isChiefOfStaff, false);
  assert.equal(patchBot(worker, { isChiefOfStaff: true }).isChiefOfStaff, true);
  assert.equal(projectBot({ id: 'bot_cos', name: 'Atlas', isChiefOfStaff: true }).isChiefOfStaff, true);
  assert.equal(projectBot({ id: 'bot_a', name: 'Nova' }).isChiefOfStaff, false);
});

test('the team section guides the Chief of Staff and names the fan-out tools', async () => {
  const section = teamSection({
    readBots: async () => BOTS,
    readNotes: async () => '',
  });
  const cos = await section.render({ conversationId: 10 }, BACKGROUND_CONTEXT);
  assert.ok(cos.includes('You are Atlas'));
  assert.ok(cos.includes('Chief of Staff'));
  assert.ok(cos.includes('delegate_parallel'));
  assert.ok(cos.includes('spawn_subagent'));
  const worker = await section.render({ conversationId: 11 }, BACKGROUND_CONTEXT);
  assert.ok(worker.includes('You are Nova'));
  assert.ok(worker.includes('Chief of Staff is Atlas') || worker.includes('Atlas'));
});

async function withTeamHarness(run, { responses } = {}) {
  const context = BACKGROUND_CONTEXT;
  const faux = fauxProvider();
  const models = createModels();
  models.setProvider(faux.provider);
  const registry = createRegistry();
  let harness;
  const notes = new Map();
  const botsRef = { bots: [] };
  const { createTeamTools } = await import('../src/team.mjs');
  const tools = createTeamTools({
    harnessOf: () => harness,
    readBots: async () => botsRef.bots,
    askHuman: async () => ({ text: 'yes' }),
    rememberNote: async (bot, line) => { notes.set(bot.id, (notes.get(bot.id) ?? '') + line + '\n'); return true; },
    emitStatus: () => {},
  });
  registry.install(defineExtension({ name: 'team', tools }));
  harness = await Harness.open(new MemoryStorage(), {
    models,
    registry,
    settings: { retry: { enabled: false }, compaction: { enabled: false }, stream: { transport: 'sse', maxRetries: 0 } },
  }, context);
  const agent = { model: { provider: faux.provider.id, modelId: faux.getModel().id } };
  try {
    const cos = await harness.createConversation({ ownership: { kind: 'ownerless' }, agent }, context);
    const nova = await harness.createConversation({ ownership: { kind: 'ownerless' }, agent }, context);
    const echo = await harness.createConversation({ ownership: { kind: 'ownerless' }, agent }, context);
    botsRef.bots = [
      { ...BOTS[0], threadId: cos.id },
      { ...BOTS[1], threadId: nova.id },
      { ...BOTS[2], threadId: echo.id },
    ];
    if (responses) faux.setResponses(responses(faux));
    await run({ context, harness, faux, cos, nova, echo, botsRef, notes });
  } finally {
    await harness.close(context).catch(() => {});
  }
}

test('delegate_parallel fans independent pieces out together', async () => {
  const briefNova = 'Chart the mug prices from the last 24 hours into prices.csv and summarize the trend in two lines for the report due today.';
  const briefEcho = 'Triage the inbox to zero and list every message about mug prices with sender, subject and time for the report due today.';
  await withTeamHarness(async ({ context, faux, cos, nova, echo }) => {
    faux.setResponses([
      fauxAssistantMessage([fauxToolCall('delegate_parallel', { delegations: [{ bot: 'Nova', brief: briefNova }, { bot: 'Echo', brief: briefEcho }] })], { stopReason: 'toolUse' }),
      fauxAssistantMessage('Nova did prices.'),
      fauxAssistantMessage('Echo did inbox.'),
      fauxAssistantMessage('Both pieces are done.'),
    ]);
    const submission = await cos.submit({ type: 'input', content: 'fan out the report', requestId: 'p-1' }, context);
    await submission.wait(context);
    const cosPage = await cos.entries({ order: 'ascending' }, 20, undefined, context);
    const text = JSON.stringify(cosPage.items);
    assert.ok(text.includes('Nova did prices.'), 'first delegatee answer returned');
    assert.ok(text.includes('Echo did inbox.'), 'second delegatee answer returned');
    const novaPage = await nova.entries({ order: 'ascending' }, 20, undefined, context);
    assert.ok(JSON.stringify(novaPage.items).includes('handed you this work'), 'Nova ran its own turn');
    const echoPage = await echo.entries({ order: 'ascending' }, 20, undefined, context);
    assert.ok(JSON.stringify(echoPage.items).includes('handed you this work'), 'Echo ran its own turn');
  });
});

test('broadcast asks every teammate at once and team_status never runs a turn', async () => {
  await withTeamHarness(async ({ context, faux, cos, nova, echo }) => {
    faux.setResponses([
      fauxAssistantMessage([fauxToolCall('broadcast', { message: 'What is blocking you today? Answer in one line for the standup.' })], { stopReason: 'toolUse' }),
      fauxAssistantMessage('Nothing blocking.'),
      fauxAssistantMessage('Waiting on prices.'),
      fauxAssistantMessage([fauxToolCall('team_status', {})], { stopReason: 'toolUse' }),
      fauxAssistantMessage('Noted.'),
    ]);
    const first = await cos.submit({ type: 'input', content: 'poll the team', requestId: 'b-1' }, context);
    await first.wait(context);
    const second = await cos.submit({ type: 'input', content: 'who exists', requestId: 'b-2' }, context);
    await second.wait(context);
    const cosPage = await cos.entries({ order: 'ascending' }, 30, undefined, context);
    const text = JSON.stringify(cosPage.items);
    assert.ok(text.includes('Nothing blocking.'), 'first teammate reply returned');
    assert.ok(text.includes('Waiting on prices.'), 'second teammate reply returned');
    assert.ok(text.includes('Your teammates:'), 'team_status listed the roster without running a turn');
    // team_status runs no turns: Nova and Echo hold only the broadcast turn each.
    const novaCount = (await nova.entries({ order: 'ascending' }, 30, undefined, context)).items.filter(e => e.kind === 'pi.assistant').length;
    assert.equal(novaCount, 1);
  });
});

test('spawn_subagent runs a throwaway worker with no roster entry', async () => {
  await withTeamHarness(async ({ context, faux, cos }) => {
    faux.setResponses([
      fauxAssistantMessage([fauxToolCall('spawn_subagent', { task: 'Summarize the last 24 hours of mug prices into two lines for the standup report due today, with the CSV path.' })], { stopReason: 'toolUse' }),
      fauxAssistantMessage('Prices are flat, csv at prices.csv.'),
      fauxAssistantMessage('Subagent says flat.'),
    ]);
    const submission = await cos.submit({ type: 'input', content: 'research ahead', requestId: 's-1' }, context);
    await submission.wait(context);
    const cosPage = await cos.entries({ order: 'ascending' }, 20, undefined, context);
    assert.ok(JSON.stringify(cosPage.items).includes('Prices are flat'), 'subagent answer returned verbatim');
  });
});
