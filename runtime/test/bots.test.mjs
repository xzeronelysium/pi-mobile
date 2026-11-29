// The bot surface as the app reaches it: the roster frame, creation, edits and opening a bot's
// conversation. These are the calls Kotlin's DurableRuntimeScripts evaluates, and the payloads the
// Kotlin reducer reads — so a change here must keep the wire shape the app expects.

import test from 'node:test';
import assert from 'node:assert/strict';
import { createNativeHost } from './support/host-native.mjs';
import {
  BOT_LIMITS,
  activeBots,
  archivedBots,
  agentChangeFor,
  botFolder,
  newBot,
  newBotId,
  normalizeText,
  patchBot,
  readRegistry,
  replaceBot,
} from '../src/bots.mjs';

const BOTS_ROOT = '/data/user/0/dev.pi.mobile/files/bots';

async function openHost(options = { botsRoot: BOTS_ROOT }) {
  const { createPiNative } = await import('../src/host.mjs');
  const native = createNativeHost();
  const host = createPiNative(native.bridge, { autoRefresh: false });
  const ready = await host.init(options);
  return { native, host, ready };
}

test('a record is built from what was typed, with the caps enforced rather than truncated silently', () => {
  assert.equal(normalizeText('  Nova   Vale ', 40), 'Nova Vale');
  const long = normalizeText('x'.repeat(100), 20);
  assert.equal(long.length, 20);
  assert.equal(long.endsWith('…'), true);

  const bot = newBot({ name: '  Nova  ', role: 'prices', instructions: 'Line one.\n\nLine two.', model: { provider: 'anthropic', modelId: 'claude' } },
    { id: 'bot_1', folder: botFolder(BOTS_ROOT, 'bot_1'), now: 1000 });
  assert.deepEqual(bot, {
    id: 'bot_1',
    name: 'Nova',
    avatar: '',
    role: 'prices',
    // Instructions keep their own line breaks: collapsing them would rewrite the person's job description.
    instructions: 'Line one.\n\nLine two.',
    model: { provider: 'anthropic', modelId: 'claude' },
    // Full access is the default, as it is in dusk bot: this app ran every tool before the gate
    // existed and a bot must not start by stopping.
    approvalMode: 'full',
    alwaysAllow: [],
    // The Chief of Staff orchestrator flag: false unless the person marks it.
    isChiefOfStaff: false,
    folder: `${BOTS_ROOT}/bot_1`,
    threadId: null,
    createdAt: 1000,
    updatedAt: 1000,
    archived: false,
  });
  assert.throws(() => newBot({ name: '   ' }, { id: 'bot_2', folder: '' }), /Bot name required/);
});

test('a patch replaces what it is given, clears a model with null, and refuses an empty name', () => {
  const bot = newBot({ name: 'Nova', model: { provider: 'p', modelId: 'm' } }, { id: 'bot_1', folder: '/f', now: 1 });
  const renamed = patchBot(bot, { name: 'Echo', model: null }, { now: 2 });
  assert.equal(renamed.name, 'Echo');
  assert.equal(renamed.model, null);
  assert.equal(renamed.role, '');
  assert.equal(renamed.updatedAt, 2);
  assert.equal(bot.name, 'Nova', 'the stored record is not mutated in place');
  assert.throws(() => patchBot(bot, { name: '' }), /Bot name required/);
  assert.throws(() => patchBot(bot, { approvalMode: 'sometimes' }), /Unsupported approval mode/);
  // "Always allow" is a list of tool names on the record: deduplicated, and never a place to store
  // more than a name.
  const allowed = patchBot(bot, { alwaysAllow: ['shell', ' shell ', '', 42, 'write'] }, { now: 3 });
  // A non-string is dropped rather than stringified, and the duplicate is collapsed.
  assert.deepEqual(allowed.alwaysAllow, ['shell', 'write']);
  assert.deepEqual(patchBot(bot, { approvalMode: 'auto' }).approvalMode, 'auto');
});

test('the registry drops a record it cannot read instead of blanking the list', () => {
  const registry = readRegistry({ bots: [
    { id: 'a', name: 'Nova', createdAt: 5 },
    { id: 'b' },
    null,
    { id: 'a', name: 'Duplicate' },
    { id: 'c', name: 'Echo', createdAt: 9 },
  ] });
  assert.deepEqual(registry.bots.map(bot => bot.id), ['a', 'c']);
  assert.deepEqual(activeBots(registry).map(bot => bot.id), ['c', 'a'], 'newest first');
  assert.deepEqual(readRegistry(null), { bots: [] });
});

test('archivedBots lists only hidden records, most recently changed first', () => {
  const registry = readRegistry({ bots: [
    { id: 'a', name: 'Nova', createdAt: 5, updatedAt: 5, archived: true },
    { id: 'b', name: 'Echo', createdAt: 9, updatedAt: 9, archived: true },
    { id: 'c', name: 'Quill', createdAt: 1, updatedAt: 1 },
  ] });
  assert.deepEqual(activeBots(registry).map(bot => bot.id), ['c']);
  assert.deepEqual(archivedBots(registry).map(bot => bot.id), ['b', 'a']);
});

test('replaceBot keeps the other records in order and refuses an unknown id', () => {
  const registry = { bots: [newBot({ name: 'A' }, { id: 'a', folder: '', now: 1 }), newBot({ name: 'B' }, { id: 'b', folder: '', now: 2 })] };
  const next = replaceBot(registry, patchBot(registry.bots[0], { name: 'A2' }, { now: 3 }));
  assert.deepEqual(next.bots.map(bot => [bot.id, bot.name]), [['a', 'A2'], ['b', 'B']]);
  assert.throws(() => replaceBot(registry, { id: 'zzz', name: 'x' }), /Unknown bot/);
});

test('an id is generated, not derived from the name, so renaming cannot move a folder', () => {
  const ids = new Set(Array.from({ length: 50 }, () => newBotId()));
  assert.equal(ids.size, 50);
  assert.equal([...ids].every(id => /^bot_[a-z0-9]+$/.test(id)), true);
  assert.equal(botFolder(BOTS_ROOT, 'bot_1'), `${BOTS_ROOT}/bot_1`);
  assert.equal(botFolder('/r/', 'bot_1'), '/r/bot_1');
  assert.equal(botFolder('', 'bot_1'), '');
});

test('the host exposes the roster and emits it at launch', async () => {
  const { native, host } = await openHost();
  try {
    for (const name of ['bots', 'hiddenBots', 'restoreBot', 'createBot', 'updateBot', 'openBot', 'archiveBot']) {
      assert.equal(typeof host[name], 'function', name);
    }
    const value = await host.bots();
    assert.deepEqual(value, { bots: [] });
    const frame = native.events.filter(event => event.event === 'bots').at(-1);
    assert.deepEqual(frame.value, { bots: [] });
  } finally { await host.close(); native.db.close(); }
});

test('createBot makes the folder first, then the conversation, then the record', async () => {
  const { native, host, ready } = await openHost();
  try {
    const bot = await host.createBot({ name: 'Nova', role: 'mug prices', instructions: 'You are Nova.', model: { provider: 'anthropic', modelId: 'claude-sonnet' } });
    // The folder exists before anything was recorded: a bot is never created without its computer.
    // The shared folder teammates hand files through is ensured alongside it (best-effort).
    assert.deepEqual(native.madeFolders, [`${BOTS_ROOT}/${bot.id}`, `${BOTS_ROOT}/shared`]);
    assert.equal(bot.folder, `${BOTS_ROOT}/${bot.id}`);
    assert.equal(Number.isInteger(bot.threadId), true);
    assert.notEqual(bot.threadId, ready.conversationId);

    const listed = await host.bots();
    assert.equal(listed.bots.length, 1);
    assert.equal(listed.bots[0].name, 'Nova');
    // The app store holds the record, not the durable database: the registry is app-level.
    assert.equal(native.bots.length, 1);

    // The bot's own conversation reached the drawer with the bot's name, so the two surfaces agree.
    const sessions = await host.sessions();
    const row = sessions.rows.find(candidate => candidate.id === String(bot.threadId));
    assert.equal(row.name, 'Nova');
    assert.equal(row.current, true, 'creating a bot opens its chat');
  } finally { await host.close(); native.db.close(); }
});

test('createBot refuses an empty name and a full roster', async () => {
  const { native, host } = await openHost();
  try {
    await assert.rejects(host.createBot({ name: '  ' }), /Bot name required/);
    for (let index = 0; index < BOT_LIMITS.bots; index += 1) await host.createBot({ name: `Bot ${index}` });
    await assert.rejects(host.createBot({ name: 'One too many' }), new RegExp(`may keep ${BOT_LIMITS.bots} bots`));
  } finally { await host.close(); native.db.close(); }
});

test('updateBot patches the record and renames the bot conversation with it', async () => {
  const { native, host } = await openHost();
  try {
    const bot = await host.createBot({ name: 'Nova' });
    const updated = await host.updateBot({ id: bot.id, name: 'Echo', role: 'inbox', instructions: 'Sort mail.', approvalMode: 'auto' });
    assert.equal(updated.name, 'Echo');
    assert.equal(updated.approvalMode, 'auto');
    assert.equal((await host.bots()).bots[0].name, 'Echo');
    const sessions = await host.sessions();
    assert.equal(sessions.rows.find(candidate => candidate.id === String(bot.threadId)).name, 'Echo');
    await assert.rejects(host.updateBot({ id: 'bot_missing', name: 'x' }), /Unknown bot/);
  } finally { await host.close(); native.db.close(); }
});

test('openBot switches to the bot conversation and emits the history frame the transcript reads', async () => {
  const { native, host } = await openHost();
  try {
    const bot = await host.createBot({ name: 'Nova' });
    const opened = await host.openBot({ id: bot.id });
    assert.equal(opened.conversationId, bot.threadId);
    assert.equal(opened.created, false);
    assert.equal(native.events.some(event => event.event === 'session' && event.conversationId === bot.threadId), true);
    const history = native.events.filter(event => event.event === 'history').at(-1);
    assert.deepEqual(Object.keys(history.value).sort(), ['items', 'rows']);
    await assert.rejects(host.openBot({ id: 'bot_missing' }), /Unknown bot/);
  } finally { await host.close(); native.db.close(); }
});

test('a bot whose recorded thread belongs to another workspace gets a conversation here', async () => {
  const { native, host } = await openHost();
  try {
    // Stand in for a bot first used in a store this one does not have: the id names nothing.
    await host.bots();
    native.bridge.call('bots.write', { bots: [{ id: 'bot_elsewhere', name: 'Rivet', threadId: 987654, createdAt: 1, updatedAt: 1 }] });
    const opened = await host.openBot({ id: 'bot_elsewhere' });
    assert.equal(opened.created, true);
    assert.notEqual(opened.conversationId, 987654);
    // The new thread is written back, so the next open reuses it instead of creating a third.
    assert.equal((await host.bots()).bots[0].threadId, opened.conversationId);
    const again = await host.openBot({ id: 'bot_elsewhere' });
    assert.equal(again.conversationId, opened.conversationId);
    assert.equal(again.created, false);
  } finally { await host.close(); native.db.close(); }
});

test('archiveBot leaves the roster without destroying the conversation', async () => {
  const { native, host } = await openHost();
  try {
    const bot = await host.createBot({ name: 'Nova' });
    await host.archiveBot({ id: bot.id });
    assert.deepEqual((await host.bots()).bots, []);
    const sessions = await host.sessions();
    assert.equal(sessions.rows.some(row => row.id === String(bot.threadId)), true);
  } finally { await host.close(); native.db.close(); }
});

test('a hidden bot is listed by hiddenBots and restoreBot brings the same record back', async () => {
  const { native, host } = await openHost();
  try {
    const bot = await host.createBot({ name: 'Nova', role: 'inbox' });
    await host.archiveBot({ id: bot.id });

    const hidden = await host.hiddenBots();
    assert.deepEqual(hidden.bots.map(row => row.id), [bot.id]);
    assert.equal(hidden.bots[0].role, 'inbox', 'the job survives the archive');
    assert.equal(native.events.filter(event => event.event === 'hiddenBots').at(-1).value.bots.length, 1);

    const restored = await host.restoreBot({ id: bot.id });
    assert.equal(restored.archived, false);
    assert.equal(restored.threadId, bot.threadId, 'the conversation is the same one');
    assert.equal(restored.folder, bot.folder, 'the folder is the same one');
    assert.deepEqual((await host.bots()).bots.map(row => row.id), [bot.id]);
    assert.deepEqual((await host.hiddenBots()).bots, []);
  } finally { await host.close(); native.db.close(); }
});

test('the agent change is what makes a bot run as itself, in its own folder', () => {
  const bot = newBot(
    { name: 'Nova', instructions: 'You are Nova.', model: { provider: 'anthropic', modelId: 'claude' } },
    { id: 'bot_1', folder: `${BOTS_ROOT}/bot_1` },
  );
  // `cwd` is the bot's computer: pi-durable builds the turn's environment from `pi.agent.cwd`, and
  // the host's env builder hands that to the router, so this field is the whole mechanism.
  assert.deepEqual(agentChangeFor(bot), {
    model: { provider: 'anthropic', modelId: 'claude' },
    instructions: 'You are Nova.',
    cwd: `${BOTS_ROOT}/bot_1`,
  });

  // A bot without a model follows the app's selection; clearing the text clears the instructions
  // rather than leaving the previous job in place.
  const bare = newBot({ name: 'Echo' }, { id: 'bot_2', folder: '/f' });
  assert.deepEqual(agentChangeFor(bare), { instructions: null, cwd: '/f' });
});
