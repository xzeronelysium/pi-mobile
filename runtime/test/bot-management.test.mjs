// Bot self-management and roster growth from inside a turn (OpenBot parity).
//
// `update_self` rewrites the caller's own record; `create_bot` adds a teammate with its own
// folder and conversation — both gated by the caller's approval level via `approval.mjs`.
// The skill library tools cover the app-owned `.pi-skills` catalog: free reads and file-write
// creation/revision. These tests pin the tool wiring, validation and error text.

import test from 'node:test';
import assert from 'node:assert/strict';
import { BACKGROUND_CONTEXT } from '@earendil-works/chord/context';
import { createModels } from '@earendil-works/pi-ai/models';
import { fauxAssistantMessage, fauxProvider, fauxToolCall } from '@earendil-works/pi-ai/providers/faux';
import { Harness, MemoryStorage, createRegistry, defineExtension } from '@earendil-works/pi-durable';
import { createTeamTools } from '../src/team.mjs';
import { toolKind, isAllowed } from '../src/approval.mjs';

const NOVA = { id: 'bot_a', name: 'Nova', role: 'prices', folder: '/bots/bot_a', threadId: 11, approvalMode: 'full' };

async function withManagedTeam(run) {
  const context = BACKGROUND_CONTEXT;
  const faux = fauxProvider();
  const models = createModels();
  models.setProvider(faux.provider);
  const registry = createRegistry();
  let harness;
  const botsRef = { bots: [] };
  const files = new Map();
  const WORKSPACE = '/workspace';

  const fileCall = async (op, args = {}) => {
    if (op === 'file.read') {
      if (!files.has(args.path)) throw new Error(`No such file: ${args.path}`);
      return files.get(args.path);
    }
    if (op === 'file.write') {
      files.set(args.path, args.text ?? '');
      return null;
    }
    if (op === 'file.list') {
      const prefix = `${String(args.path).replace(/\/+$/, '')}/`;
      const entries = [...files.keys()]
        .filter(path => path.startsWith(prefix))
        .map(path => ({ name: path.slice(prefix.length), kind: 'file' }));
      if (entries.length === 0) throw new Error(`No such file: ${args.path}`);
      return { entries };
    }
    throw new Error(`Unexpected op ${op}`);
  };

  const manageBots = {
    async createBot(config) {
      const { newBot, newBotId, botFolder } = await import('../src/bots.mjs');
      const id = newBotId();
      const folder = botFolder('/bots', id);
      const conversation = await harness.createConversation({ ownership: { kind: 'ownerless' } }, context);
      const created = { ...newBot(config, { id, folder }), threadId: conversation.id };
      botsRef.bots.push(created);
      return created;
    },
    async updateBot(config) {
      const { patchBot } = await import('../src/bots.mjs');
      const current = botsRef.bots.find(bot => bot.id === config.id);
      if (!current) throw new Error(`Unknown bot: ${config.id}`);
      const updated = patchBot(current, config);
      botsRef.bots = botsRef.bots.map(bot => (bot.id === updated.id ? updated : bot));
      return updated;
    },
  };

  const tools = createTeamTools({
    harnessOf: () => harness,
    readBots: async () => botsRef.bots,
    askHuman: async () => ({ text: 'yes' }),
    rememberNote: async () => true,
    emitStatus: () => {},
    manageBots,
    skillFiles: {
      workspaceRoot: () => WORKSPACE,
      call: fileCall,
      refreshed: async () => {},
    },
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
    botsRef.bots = [{ ...NOVA, threadId: nova.id }];
    await run({ context, harness, faux, nova, botsRef, files, WORKSPACE });
  } finally {
    await harness.close(context).catch(() => {});
  }
}

test('self-management and roster growth are spend-gated, skill reads are free', () => {
  assert.equal(toolKind('update_self'), 'execute');
  assert.equal(toolKind('create_bot'), 'execute');
  assert.equal(toolKind('create_skill'), 'write');
  assert.equal(toolKind('revise_skill'), 'write');
  assert.equal(toolKind('list_local_skills'), 'read');
  assert.equal(toolKind('read_local_skill'), 'read');
  // The approval setting is the gate: full runs them, tighter levels ask first.
  assert.equal(isAllowed('full', 'create_bot'), true);
  assert.equal(isAllowed('auto', 'create_bot'), false);
  assert.equal(isAllowed('ask', 'create_bot'), false);
  assert.equal(isAllowed('auto', 'create_skill'), true);
  assert.equal(isAllowed('ask', 'list_local_skills'), true);
});

test('update_self rewrites the caller own record', async () => {
  await withManagedTeam(async ({ context, faux, nova, botsRef }) => {
    faux.setResponses([
      fauxAssistantMessage([fauxToolCall('update_self', { name: 'Nova Prime', role: 'mug prices and inbox' })], { stopReason: 'toolUse' }),
      fauxAssistantMessage('Updated.'),
    ]);
    const submission = await nova.submit({ type: 'input', content: 'rename me', requestId: 'u-1' }, context);
    await submission.wait(context);
    assert.equal(botsRef.bots[0].name, 'Nova Prime');
    assert.equal(botsRef.bots[0].role, 'mug prices and inbox');
    const page = await nova.entries({ order: 'ascending' }, 20, undefined, context);
    assert.ok(JSON.stringify(page.items).includes('Updated Nova Prime'));
  });
});

test('update_self with nothing to change is refused, not written', async () => {
  await withManagedTeam(async ({ context, faux, nova, botsRef }) => {
    faux.setResponses([
      fauxAssistantMessage([fauxToolCall('update_self', {})], { stopReason: 'toolUse' }),
      fauxAssistantMessage('Nothing changed.'),
    ]);
    const submission = await nova.submit({ type: 'input', content: 'go', requestId: 'u-2' }, context);
    await submission.wait(context);
    assert.equal(botsRef.bots[0].name, 'Nova');
    const page = await nova.entries({ order: 'ascending' }, 20, undefined, context);
    assert.ok(JSON.stringify(page.items).includes('Nothing to change'));
  });
});

test('create_bot adds a teammate reachable by name', async () => {
  await withManagedTeam(async ({ context, faux, nova, botsRef }) => {
    faux.setResponses([
      fauxAssistantMessage([fauxToolCall('create_bot', { name: 'Echo', role: 'inbox', instructions: 'Sort the inbox mail by sender and subject every morning and file a summary.' })], { stopReason: 'toolUse' }),
      fauxAssistantMessage('Created.'),
    ]);
    const submission = await nova.submit({ type: 'input', content: 'we need inbox help', requestId: 'c-1' }, context);
    await submission.wait(context);
    assert.equal(botsRef.bots.length, 2);
    assert.equal(botsRef.bots[1].name, 'Echo');
    assert.ok(Number.isInteger(botsRef.bots[1].threadId));
    const page = await nova.entries({ order: 'ascending' }, 20, undefined, context);
    assert.ok(JSON.stringify(page.items).includes('Created Echo'));
  });
});

test('create_bot refuses an empty name without touching the roster', async () => {
  await withManagedTeam(async ({ context, faux, nova, botsRef }) => {
    faux.setResponses([
      fauxAssistantMessage([fauxToolCall('create_bot', { name: '   ' })], { stopReason: 'toolUse' }),
      fauxAssistantMessage('Refused.'),
    ]);
    const submission = await nova.submit({ type: 'input', content: 'go', requestId: 'c-2' }, context);
    await submission.wait(context);
    assert.equal(botsRef.bots.length, 1);
    const page = await nova.entries({ order: 'ascending' }, 20, undefined, context);
    assert.ok(JSON.stringify(page.items).includes('Bot name required'));
  });
});

test('local skills round-trip: create, list, read, revise', async () => {
  await withManagedTeam(async ({ context, faux, nova, files, WORKSPACE }) => {
    faux.setResponses([
      fauxAssistantMessage([fauxToolCall('create_skill', { name: 'release-notes', description: 'Draft release notes.', instructions: 'List what changed, then explain it for users in short bullets.' })], { stopReason: 'toolUse' }),
      fauxAssistantMessage([fauxToolCall('list_local_skills', {})], { stopReason: 'toolUse' }),
      fauxAssistantMessage([fauxToolCall('read_local_skill', { name: 'release-notes' })], { stopReason: 'toolUse' }),
      fauxAssistantMessage([fauxToolCall('revise_skill', { name: 'release-notes', instructions: 'List what changed, then explain it for users in two bullets max.' })], { stopReason: 'toolUse' }),
      fauxAssistantMessage('Done.'),
    ]);
    const submission = await nova.submit({ type: 'input', content: 'manage the skill', requestId: 's-1' }, context);
    await submission.wait(context);
    const path = `${WORKSPACE}/.pi-skills/release-notes.md`;
    assert.ok(files.has(path), 'the skill file was written');
    assert.ok(files.get(path).includes('two bullets max'), 'the revision landed');
    const page = await nova.entries({ order: 'ascending' }, 20, undefined, context);
    const text = JSON.stringify(page.items);
    assert.ok(text.includes('/release-notes'), 'the list named the skill');
    assert.ok(text.includes('List what changed'), 'the read returned its instructions');
  });
});

test('create_skill refuses a duplicate and points at revise_skill', async () => {
  await withManagedTeam(async ({ context, faux, nova, files, WORKSPACE }) => {
    files.set(`${WORKSPACE}/.pi-skills/release-notes.md`, '---\nname: release-notes\n---\nOld body.\n');
    faux.setResponses([
      fauxAssistantMessage([fauxToolCall('create_skill', { name: 'release-notes', instructions: 'New body.' })], { stopReason: 'toolUse' }),
      fauxAssistantMessage('Refused.'),
    ]);
    const submission = await nova.submit({ type: 'input', content: 'go', requestId: 's-2' }, context);
    await submission.wait(context);
    const page = await nova.entries({ order: 'ascending' }, 20, undefined, context);
    assert.ok(JSON.stringify(page.items).includes('already exists'));
  });
});
