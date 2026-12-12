import test from 'node:test';
import assert from 'node:assert/strict';
import { createCatalogStore } from '../src/catalog-store.mjs';
import {
  createCatalogSync,
  effortLevels,
  projectModelsDev,
  providerAlias,
  MAX_CATALOG_BYTES,
} from '../src/catalog-sync.mjs';
import { modelRows, setCatalogOverlay } from '../src/providers.mjs';
import { createSqliteDatabase } from '../src/sqlite.mjs';
import { createNativeHost } from './support/host-native.mjs';

const FIXTURE = {
  anthropic: {
    id: 'anthropic',
    models: {
      'claude-opus-4-6': {
        limit: { context: 1_000_000, output: 128_000 },
        cost: { input: 10, output: 50, cache_read: 1, cache_write: 12.5 },
        modalities: { input: ['text', 'image', 'pdf'], output: ['text'] },
        reasoning: true,
        reasoning_options: [
          { type: 'effort', values: ['none', 'low', 'medium', 'high', 'xhigh', 'max'] },
          { type: 'budget_tokens', min: 1024 },
        ],
      },
      'claude-haiku-4-5': {
        limit: { context: 200_000, output: 64_000 },
        reasoning: true,
        reasoning_options: [{ type: 'budget_tokens', min: 1024 }],
      },
    },
  },
  'fireworks-ai': {
    id: 'fireworks-ai',
    models: {
      'fw-model': { limit: { context: 32_000, output: 4_096 }, reasoning: false },
    },
  },
  unrelated: {
    id: 'unrelated',
    models: { nope: { limit: { context: 1_000 } } },
  },
};

const jsonResponse = (body, { status = 200, etag = null } = {}) => new Response(
  typeof body === 'string' ? body : JSON.stringify(body),
  { status, headers: etag ? { etag } : {} },
);

function memoryStore({ overlay = {}, etag = null, fetchedAt = null } = {}) {
  const state = {
    overlay, meta: { etag, fetchedAt }, saves: 0,
  };
  return {
    state,
    async load() { return { overlay: state.overlay, meta: state.meta }; },
    async save({ overlay: next, etag: nextEtag, fetchedAt: nextFetchedAt }) {
      state.saves += 1;
      state.overlay = next;
      state.meta = { etag: nextEtag, fetchedAt: nextFetchedAt };
    },
  };
}

test('projection maps limits, cost, modalities, reasoning and effort for known providers only', () => {
  const overlay = projectModelsDev(FIXTURE, { providerIds: ['anthropic', 'fireworks'] });
  assert.deepEqual(Object.keys(overlay).sort(), ['anthropic', 'fireworks-ai']);
  const opus = overlay.anthropic['claude-opus-4-6'];
  assert.equal(opus.contextWindow, 1_000_000);
  assert.equal(opus.maxTokens, 128_000);
  assert.deepEqual(opus.cost, { input: 10, output: 50, cacheRead: 1, cacheWrite: 12.5 });
  assert.deepEqual(opus.input, ['text', 'image', 'pdf']);
  assert.deepEqual(opus.output, ['text']);
  assert.equal(opus.reasoning, true);
  assert.deepEqual(opus.thinkingLevels, ['off', 'low', 'medium', 'high', 'xhigh', 'max']);
  // A budget-only model declares no ladder; pi-ai's own projection stays authoritative.
  assert.equal(overlay.anthropic['claude-haiku-4-5'].thinkingLevels, undefined);
  assert.equal(overlay['fireworks-ai']['fw-model'].reasoning, false);
});

test('effortLevels keeps only the known ladder, mapping none to off', () => {
  assert.deepEqual(
    effortLevels([{ type: 'effort', values: ['none', 'low', 'bogus', 'high'] }]),
    ['off', 'low', 'high'],
  );
  assert.deepEqual(
    effortLevels([{ type: 'effort', values: ['none'] }]),
    ['off'],
  );
  assert.equal(effortLevels([{ type: 'toggle' }]), undefined);
  assert.equal(effortLevels([{ type: 'effort', values: ['bogus'] }]), undefined);
  assert.equal(effortLevels(undefined), undefined);
});

test('provider aliases resolve the models.dev spelling', () => {
  assert.equal(providerAlias('fireworks'), 'fireworks-ai');
  assert.equal(providerAlias('together'), 'togetherai');
  assert.equal(providerAlias('vercel-ai-gateway'), 'vercel');
  assert.equal(providerAlias('anthropic'), 'anthropic');
});

test('modelRows fills gaps, keeps curated values and applies the explicit effort ladder', () => {
  setCatalogOverlay(projectModelsDev(FIXTURE, { providerIds: ['anthropic', 'fireworks'] }));
  try {
    const base = modelRows([{
      provider: 'anthropic',
      id: 'claude-opus-4-6',
      name: 'Claude Opus 4.6',
      reasoning: true,
      // A curated window/cost: the overlay must not replace them.
      contextWindow: 922_000,
      cost: { input: 5, output: 25 },
      input: ['text'],
      thinkingLevelMap: { off: null, low: 'low' },
    }])[0];
    assert.equal(base.contextWindow, 922_000, 'curated context window wins');
    assert.deepEqual(base.cost, { input: 5, output: 25 }, 'curated cost wins');
    assert.equal(base.maxTokens, 128_000, 'missing maxTokens is filled');
    assert.deepEqual(base.input, ['text'], 'a present modality list is kept');
    assert.deepEqual(base.output, ['text'], 'a missing output modality is filled');
    assert.deepEqual(base.thinkingLevels, ['low', 'medium', 'high', 'xhigh', 'max'],
      'metadata respects the adapter’s explicit off restriction');

    // The alias path: a pi-ai provider row is enriched by the models.dev spelling.
    const aliased = modelRows([{ provider: 'fireworks', id: 'fw-model', name: 'FW' }])[0];
    assert.equal(aliased.contextWindow, 32_000);
    assert.equal(aliased.reasoning, false);

    // No overlay entry: the row is untouched.
    const untouched = modelRows([{ provider: 'anthropic', id: 'unknown-model', name: 'Unknown' }])[0];
    assert.equal(untouched.contextWindow, undefined);
    assert.deepEqual(untouched.thinkingLevels, ['off']);
  } finally {
    setCatalogOverlay({});
  }
});

test('refresh stores the projection, uses the ETag and keeps the cache on failures', async () => {
  const store = memoryStore();
  const requests = [];
  let mode = 'ok';
  const transport = async (url, init) => {
    requests.push({ url, headers: init?.headers });
    if (mode === 'throw') throw new Error('OFFLINE');
    if (mode === 'http500') return jsonResponse('nope', { status: 500 });
    if (mode === 'badjson') return jsonResponse('{not json');
    if (init?.headers?.['if-none-match'] === '"v1"') return new Response(null, { status: 304 });
    return jsonResponse(FIXTURE, { etag: '"v1"' });
  };
  const sync = createCatalogSync({ transport, store, providerIds: ['anthropic', 'fireworks'] });

  const first = await sync.refresh();
  assert.equal(first.status, 'updated');
  assert.equal(first.providers, 2);
  assert.equal(first.models, 3);
  assert.equal(store.state.saves, 1);
  assert.equal(store.state.meta.etag, '"v1"');

  const second = await sync.refresh();
  assert.equal(second.status, 'not-modified');
  assert.equal(requests.at(-1).headers['if-none-match'], '"v1"');

  mode = 'throw';
  const failed = await sync.refresh();
  assert.equal(failed.status, 'failed');
  assert.match(failed.error, /OFFLINE/);
  assert.equal(sync.snapshot().models, 3, 'the previous overlay survives a failed refresh');

  mode = 'http500';
  assert.equal((await sync.refresh()).status, 'failed');
  mode = 'badjson';
  assert.equal((await sync.refresh()).status, 'failed');
  mode = 'ok';
  assert.equal((await sync.refresh({ force: true })).status, 'updated');
});

test('refresh is offline by default and refuses an oversized document', async () => {
  const store = memoryStore();
  let calls = 0;
  const sync = createCatalogSync({
    store,
    transport: async () => { calls += 1; return jsonResponse(FIXTURE); },
    providerIds: ['anthropic'],
  });
  assert.equal((await sync.refresh({ allowNetwork: false })).status, 'offline');
  assert.equal(calls, 0);

  const huge = createCatalogSync({
    store,
    transport: async () => jsonResponse('x'.repeat(MAX_CATALOG_BYTES + 1)),
    providerIds: ['anthropic'],
  });
  const result = await huge.refresh();
  assert.equal(result.status, 'failed');
  assert.match(result.error, /too large/);
});

test('restore returns the cached overlay without touching the network', async () => {
  const overlay = projectModelsDev(FIXTURE, { providerIds: ['anthropic'] });
  const store = memoryStore({ overlay, etag: '"v1"', fetchedAt: '2026-11-12T00:00:00.000Z' });
  const sync = createCatalogSync({
    store,
    transport: async () => { throw new Error('must not fetch'); },
    providerIds: ['anthropic'],
  });
  const restored = await sync.restore();
  assert.deepEqual(restored.overlay, overlay);
  assert.equal(restored.fetchedAt, '2026-11-12T00:00:00.000Z');
  assert.equal(restored.models, 2);
});

test('a stalled catalog does not block discovery or publish after its deadline', async () => {
  const store = memoryStore();
  let release;
  const sync = createCatalogSync({ store, timeoutMs: 20,
    transport: () => new Promise(resolve => { release = resolve; }) });
  const result = await sync.refresh();
  assert.equal(result.status, 'failed');
  assert.match(result.error, /timed out/i);
  release(jsonResponse(FIXTURE));
  await new Promise(resolve => setTimeout(resolve, 10));
  assert.equal(store.state.saves, 0);
});

test('the SQLite store round-trips the overlay and its validators', async () => {
  const native = createNativeHost();
  const database = createSqliteDatabase(native.bridge.call);
  const store = createCatalogStore(database);
  const overlay = projectModelsDev(FIXTURE, { providerIds: ['anthropic', 'fireworks'] });
  try {
    await store.save({ overlay, etag: '"v1"', fetchedAt: '2026-11-12T00:00:00.000Z' });
    const loaded = await store.load();
    assert.deepEqual(loaded.overlay, overlay);
    assert.equal(loaded.meta.etag, '"v1"');
    assert.equal(loaded.meta.fetchedAt, '2026-11-12T00:00:00.000Z');

    await store.save({ overlay: { anthropic: {} }, etag: null, fetchedAt: '2026-11-12T01:00:00.000Z' });
    const replaced = await store.load();
    assert.deepEqual(replaced.overlay, { anthropic: {} });
    assert.equal(replaced.meta.etag, null);

    await store.clear();
    assert.deepEqual(await store.load(), { overlay: {}, meta: { etag: null, fetchedAt: null } });
  } finally {
    await database.close();
    native.db.close();
  }
});
