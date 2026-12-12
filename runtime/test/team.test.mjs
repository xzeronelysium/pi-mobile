// The team layer: notes, briefs, the roster text, statuses, and — the part the two apps this is
// modelled on are really about — one bot's tool running a teammate's full turn on the real engine.

import test from 'node:test';
import assert from 'node:assert/strict';
import { BACKGROUND_CONTEXT } from '@earendil-works/chord/context';
import { createModels } from '@earendil-works/pi-ai/models';
import { fauxAssistantMessage, fauxProvider, fauxToolCall } from '@earendil-works/pi-ai/providers/faux';
import { Harness, MemoryStorage, createRegistry, defineExtension } from '@earendil-works/pi-durable';
import { projectTranscript } from '../src/ui.mjs';
import {
  MIN_BRIEF_CHARS,
  botStatuses,
  briefIsStandalone,
  delegationPrompt,
  findTeammate,
  messagePrompt,
  noteLine,
  lastAnswer,
  submitPeerInput,
  notesPath,
  teamSection,
  thinBriefReason,
} from '../src/team.mjs';

const BOTS = [
  { id: 'bot_a', name: 'Nova', role: 'prices', folder: '/bots/bot_a', threadId: 11, approvalMode: 'full' },
  { id: 'bot_b', name: 'Echo', role: 'inbox', folder: '/bots/bot_b', threadId: 12, approvalMode: 'full' },
];

test('a failed peer turn never reuses a previous answer', async () => {
  const peer = { entries: async () => ({ items: [
    { id: 20, model: [{ role: 'user', content: 'new question' }] },
    { id: 10, model: [{ role: 'assistant', content: [{ type: 'text', text: 'old answer' }] }] },
  ] }) };
  assert.equal(await lastAnswer(peer, BACKGROUND_CONTEXT), '');
});

test('tool-call narration is not a peer final answer', async () => {
  const peer = { entries: async () => ({ items: [
    { id: 21, model: [{ role: 'assistant', content: [{ type: 'text', text: 'working' }, { type: 'toolCall', id: 't' }] }] },
    { id: 20, model: [{ role: 'user', content: 'new question' }] },
  ] }) };
  assert.equal(await lastAnswer(peer, BACKGROUND_CONTEXT), '');
});

test('a teammate handoff rejects a busy target instead of silently queuing forever', async () => {
  let draft;
  const target = { submit: async value => { draft = value; throw new Error('ConversationBusy'); } };
  await assert.rejects(submitPeerInput(target, { content: 'hello', requestId: 'r' }, {}), /ConversationBusy/);
  assert.equal(draft.whenBusy, 'reject');
});

test('a handoff withdraws an orphaned queued input instead of waiting for it', async () => {
  let withdrawn = false;
  const target = { submit: async () => ({
    status: async () => ({ status: 'queued' }),
    abort: async () => { withdrawn = true; return 'aborted'; },
  }) };
  await assert.rejects(submitPeerInput(target, { content: 'hello', requestId: 'r' }, {}), /queued/);
  assert.equal(withdrawn, true);
});

test('a note is one dated line in the bot\'s own folder, where a person can edit it', () => {
  assert.equal(notesPath(BOTS[0]), '/bots/bot_a/NOTES.md');
  assert.equal(notesPath(null), '');
  assert.equal(noteLine('wants  prices  short', new Date('2026-11-28T10:00:00Z')), '- 2026-11-28 wants prices short');
  // dusk's rule, kept: the notes are the person's to read and edit — a file, not a store.
  assert.equal(notesPath(BOTS[0]).endsWith('NOTES.md'), true);
});

test('a delegation brief that cannot stand alone is refused with the reason it can act on', () => {
  assert.equal(briefIsStandalone('do the thing we discussed'), false);
  assert.equal(briefIsStandalone('x'.repeat(MIN_BRIEF_CHARS)), true);
  const reason = thinBriefReason('soon');
  assert.equal(reason.includes('cannot see this conversation'), true);
  assert.equal(reason.includes('every figure, name, link and constraint'), true);
});

test('a teammate is found by name or prefix, and the error names who exists', () => {
  assert.equal(findTeammate(BOTS, 'echo', 'bot_a').bot.id, 'bot_b');
  assert.equal(findTeammate(BOTS, 'Ec', 'bot_a').bot.id, 'bot_b');
  // A bot never delegates to itself.
  assert.equal(findTeammate(BOTS, 'Nova', 'bot_a').bot, null);
  const miss = findTeammate(BOTS, 'Rivet', 'bot_a');
  assert.equal(miss.error.includes('Echo'), true);
  const alone = findTeammate([BOTS[0]], 'Rivet', 'bot_a');
  assert.equal(alone.error.includes('no teammates'), true);
});

test('the prompts say who is asking and that the answer returns to them', () => {
  const prompt = delegationPrompt(BOTS[0], 'Chart the mug prices.');
  assert.equal(prompt.startsWith('Nova handed you this work: Chart the mug prices.'), true);
  assert.equal(prompt.includes('returned to Nova verbatim'), true);
  assert.equal(messagePrompt(BOTS[0], 'what is 2+2?').startsWith('Nova asks you: what is 2+2?'), true);
});

test('the team section renders a bot its identity, its notes and its teammates — and a session nothing', async () => {
  const section = teamSection({
    readBots: async () => BOTS,
    readNotes: async bot => (bot.id === 'bot_a' ? '- 2026-11-28 wants prices short\n' : ''),
  });
  const mine = await section.render({ conversationId: 11 }, BACKGROUND_CONTEXT);
  assert.equal(typeof mine, 'string', `a bot-owned conversation renders a section; got ${typeof mine}`);
  assert.equal(mine.includes('You are Nova. prices.'), true);
  assert.equal(mine.includes('Echo — inbox'), true);
  assert.equal(mine.includes('wants prices short'), true);
  assert.equal(mine.includes('message_bot'), true);
  assert.equal(mine.includes('ask_human'), true);
  // A session without a bot learns nothing about the roster.
  assert.equal(await section.render({ conversationId: 999 }, BACKGROUND_CONTEXT), undefined);
});

test('a registry document is as good as a list: a bot still knows who it is', async () => {
  // `readBots` is wired to the bot surface, which reads the stored registry document. Handing that
  // document straight to the section used to read as "no bots", which silently stripped every bot
  // of its identity and its teammate tools.
  const section = teamSection({
    readBots: async () => ({ bots: BOTS }),
    readNotes: async () => '',
  });
  const mine = await section.render({ conversationId: 11 }, BACKGROUND_CONTEXT);
  assert.equal(typeof mine, 'string');
  assert.equal(mine.includes('You are Nova.'), true);
  assert.equal(mine.includes('Echo — inbox'), true);
});

test('statuses come from the task list: working while a turn runs, waiting while a card holds one', async () => {
  const harness = {
    inspect: async () => ({ tasks: [{ record: { conversationId: 7 } }], submissions: [] }),
  };
  const waitingFor = new Set([8]);
  const rows = [{ id: 'bot_a', threadId: 7 }, { id: 'bot_b', threadId: 8 }, { id: 'bot_c', threadId: 9 }];
  const statuses = await botStatuses({ harness, bots: rows, waitingFor, context: BACKGROUND_CONTEXT });
  assert.deepEqual(statuses, { bot_a: 'working', bot_b: 'waiting-on-you', bot_c: 'idle' });
  // Waiting wins over working: a held card is the state a person reads first.
  const both = await botStatuses({ harness, bots: [{ id: 'bot_x', threadId: 8 }], waitingFor: new Set([8]), context: BACKGROUND_CONTEXT });
  assert.equal(both.bot_x, 'waiting-on-you');
  // An unread task list is idle, never a thrown error in a roster.
  const broken = await botStatuses({ harness: { inspect: async () => { throw new Error('no'); } }, bots: rows, waitingFor: new Set(), context: BACKGROUND_CONTEXT });
  assert.equal(broken.bot_a, 'idle');
});

// ---------------------------------------------------------------------------------------------
// End to end, on the real engine: Nova's turn hands Echo work, Echo's own turn runs, the answer
// comes back into Nova's tool result — the shape dusk's coordinate_bots and OpenBot's delegate both
// are, proven against Pi Durable instead of asserted.
// ---------------------------------------------------------------------------------------------

async function withTeamHarness(run, { peerAnswer = 'The mug prices are charted in prices.csv.', claimPeer } = {}) {
  const context = BACKGROUND_CONTEXT;
  const faux = fauxProvider();
  const models = createModels();
  models.setProvider(faux.provider);
  const registry = createRegistry();
  let harness;
  const notes = new Map();
  const asks = [];
  const botsRef = { bots: [] };

  const { createTeamTools } = await import('../src/team.mjs');
  const tools = createTeamTools({
    harnessOf: () => harness,
    readBots: async () => botsRef.bots,
    askHuman: async ({ question, choices }) => {
      asks.push({ question, choices });
      return { text: 'yes please' };
    },
    rememberNote: async (bot, line) => {
      notes.set(bot.id, (notes.get(bot.id) ?? '') + line + '\n');
      return true;
    },
    emitStatus: () => {},
    claimPeer,
  });
  registry.install(defineExtension({ name: 'team', tools }));

  harness = await Harness.open(new MemoryStorage(), {
    models,
    registry,
    settings: { retry: { enabled: false }, compaction: { enabled: false }, stream: { transport: 'sse', maxRetries: 0 } },
  }, context);
  const agent = { model: { provider: faux.provider.id, modelId: faux.getModel().id } };
  try {
    const nova = await harness.createConversation({ ownership: { kind: 'ownerless' }, agent }, context);
    const echo = await harness.createConversation({ ownership: { kind: 'ownerless' }, agent }, context);
    botsRef.bots = [
      { ...BOTS[0], threadId: nova.id },
      { ...BOTS[1], threadId: echo.id },
    ];
    await run({ context, harness, faux, nova, echo, botsRef, notes, asks });
  } finally {
    await harness.close(context).catch(() => {});
  }
}

test('delegate_bot runs the teammate\'s own turn and returns its answer', async () => {
  const brief = 'Chart the mug prices from the last 24 hours into prices.csv and summarize the trend in two lines.';
  await withTeamHarness(async ({ context, faux, nova, echo, asks }) => {
    faux.setResponses([
      // Nova: hand the work off.
      fauxAssistantMessage([fauxToolCall('delegate_bot', { bot: 'Echo', brief })], { stopReason: 'toolUse' }),
      // Echo's own turn, consumed while the tool runs.
      fauxAssistantMessage('The mug prices are charted in prices.csv.'),
      // Nova: finish, carrying the teammate's result.
      fauxAssistantMessage('Echo charted the prices into prices.csv.'),
    ]);
    const submission = await nova.submit({ type: 'input', content: 'chart the mugs', requestId: 'a-1' }, context);
    const settled = await submission.wait(context);
    assert.equal(settled.status, 'done');

    // The handoff landed in Echo's conversation as a real turn, prompted in Echo's own words.
    const echoPage = await echo.entries({ order: 'ascending' }, 20, undefined, context);
    const echoKinds = echoPage.items.map(entry => entry.kind);
    assert.ok(echoKinds.includes('pi.assistant'), `Echo's turn ran: ${echoKinds}`);
    const echoUser = JSON.stringify(echoPage.items).includes('Nova handed you this work');
    assert.ok(echoUser, 'the brief reached Echo as its own user input');
    const handoff = projectTranscript(echoPage.items).find(row => row.role === 'user');
    assert.ok(handoff.text.startsWith('[[pi-origin:{"kind":"delegate","label":"Nova"'));

    // And Nova's transcript carries the tool result with Echo's answer.
    const novaPage = await nova.entries({ order: 'ascending' }, 20, undefined, context);
    assert.ok(JSON.stringify(novaPage.items).includes('The mug prices are charted in prices.csv.'), 'Echo\'s answer returned to Nova');
    assert.deepEqual(asks, []);
  });
});

test('a claimed teammate is not submitted to by a second caller', async () => {
  await withTeamHarness(async ({ context, faux, nova, echo }) => {
    faux.setResponses([
      fauxAssistantMessage([fauxToolCall('message_bot', { bot: 'Echo', question: 'Hello?' })], { stopReason: 'toolUse' }),
      fauxAssistantMessage('Echo is busy.'),
    ]);
    const submission = await nova.submit({ type: 'input', content: 'ask Echo', requestId: 'busy-peer' }, context);
    await submission.wait(context);
    const page = await echo.entries({ order: 'ascending' }, 20, undefined, context);
    assert.equal(page.items.some(entry => entry.kind === 'pi.user'), false);
  }, { claimPeer: () => false });
});

test('a missing teammate conversation is not replaced with an unconfigured agent', async () => {
  await withTeamHarness(async ({ context, faux, nova, botsRef }) => {
    botsRef.bots[1] = { ...botsRef.bots[1], threadId: 999999 };
    faux.setResponses([
      fauxAssistantMessage([fauxToolCall('message_bot', { bot: 'Echo', question: 'Hello?' })], { stopReason: 'toolUse' }),
      fauxAssistantMessage('Echo is unavailable.'),
    ]);
    const submission = await nova.submit({ type: 'input', content: 'ask Echo', requestId: 'missing-peer' }, context);
    await submission.wait(context);
    const page = await nova.entries({ order: 'ascending' }, 20, undefined, context);
    assert.match(JSON.stringify(page.items), /teammate conversation is unavailable/i);
  });
});

test('a thin brief is refused, and the teammate\'s turn never runs', async () => {
  await withTeamHarness(async ({ context, faux, nova, echo }) => {
    faux.setResponses([
      fauxAssistantMessage([fauxToolCall('delegate_bot', { bot: 'Echo', brief: 'do the thing we discussed' })], { stopReason: 'toolUse' }),
      fauxAssistantMessage('I rewrote the brief and handed it over.'),
    ]);
    const submission = await nova.submit({ type: 'input', content: 'go', requestId: 'a-2' }, context);
    await submission.wait(context);
    const novaPage = await nova.entries({ order: 'ascending' }, 20, undefined, context);
    assert.ok(JSON.stringify(novaPage.items).includes('at least 80'), 'the refusal teaches the missing length');
    // Echo was never disturbed: its conversation has only the creation entry.
    const echoPage = await echo.entries({ order: 'ascending' }, 20, undefined, context);
    assert.equal(echoPage.items.some(entry => entry.kind === 'pi.assistant'), false);
  });
});

test('message_bot consults a teammate in one reply', async () => {
  await withTeamHarness(async ({ context, faux, nova, echo }) => {
    faux.setResponses([
      fauxAssistantMessage([fauxToolCall('message_bot', { bot: 'Echo', question: 'How many unread?' })], { stopReason: 'toolUse' }),
      fauxAssistantMessage('Twelve unread.'),
      fauxAssistantMessage('Echo says twelve.'),
    ]);
    const submission = await nova.submit({ type: 'input', content: 'check', requestId: 'a-3' }, context);
    await submission.wait(context);
    // The question is the teammate's own input, so it is the teammate's transcript that holds it.
    const echoPage = await echo.entries({ order: 'ascending' }, 20, undefined, context);
    assert.ok(JSON.stringify(echoPage.items).includes('Nova asks you: How many unread?'), 'Echo read the question');
    const question = projectTranscript(echoPage.items).find(row => row.role === 'user');
    assert.ok(question.text.startsWith('[[pi-origin:{"kind":"message","label":"Nova"'));
    const novaPage = await nova.entries({ order: 'ascending' }, 20, undefined, context);
    assert.ok(JSON.stringify(novaPage.items).includes('Twelve unread.'), 'the reply came back to Nova');
  });
});

test('ask_human waits for the person and carries their answer', async () => {
  await withTeamHarness(async ({ context, faux, nova, asks }) => {
    faux.setResponses([
      fauxAssistantMessage([fauxToolCall('ask_human', { question: 'Include discontinued mugs?', choices: ['Yes', 'No'] })], { stopReason: 'toolUse' }),
      fauxAssistantMessage('Including them.'),
    ]);
    const submission = await nova.submit({ type: 'input', content: 'go', requestId: 'a-4' }, context);
    await submission.wait(context);
    assert.deepEqual(asks, [{ question: 'Include discontinued mugs?', choices: ['Yes', 'No'] }]);
    const page = await nova.entries({ order: 'ascending' }, 20, undefined, context);
    assert.ok(JSON.stringify(page.items).includes('The person answered: yes please'), 'the card\'s answer reached the model');
  });
});

test('remember keeps a line the next turn of the same bot can read', async () => {
  await withTeamHarness(async ({ context, faux, nova, notes }) => {
    faux.setResponses([
      fauxAssistantMessage([fauxToolCall('remember', { note: 'wants prices short' })], { stopReason: 'toolUse' }),
      fauxAssistantMessage('Kept.'),
    ]);
    const submission = await nova.submit({ type: 'input', content: 'go', requestId: 'a-5' }, context);
    await submission.wait(context);
    const kept = notes.get('bot_a') ?? '';
    assert.match(kept, /^- \d{4}-\d{2}-\d{2} wants prices short\n$/, 'one dated line was kept');
  });
});
