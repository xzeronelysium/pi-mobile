import test from 'node:test';
import assert from 'node:assert/strict';
import { createProviderSurface } from '../src/host/providers.mjs';
import { getCatalogOverlay, setCatalogOverlay } from '../src/providers.mjs';

test('fresh metadata is installed before provider discovery runs', async () => {
  let seen;
  const models = { getProviders: () => [], refresh: async () => {
    seen = getCatalogOverlay(); return { errors: new Map() };
  } };
  const overlay = { demo: { fresh: { reasoning: true } } };
  const catalogSync = { refresh: async () => ({ status: 'updated', overlay }), snapshot: () => ({}) };
  const surface = createProviderSurface({ bridge: { emit() {} }, models, catalog: [], catalogSync, autoRefresh: false });
  try {
    await surface.api.refresh();
    assert.deepEqual(seen, overlay);
  } finally { setCatalogOverlay({}); }
});

test('signing in during another refresh queues that provider for discovery', async () => {
  let release;
  const blocked = new Promise(resolve => { release = resolve; });
  const calls = [];
  const providers = [{ id: 'p', name: 'P', auth: { apiKey: {} } }];
  const models = {
    getProviders: () => providers, getAllModels: () => [], getModels: () => [],
    refresh: async options => { calls.push(options.providers ?? 'all'); if (calls.length === 1) await blocked; return { errors: new Map() }; },
  };
  const catalogSync = { refresh: async () => ({ status: 'not-modified' }), snapshot: () => ({}) };
  const credentials = { modify: async (_id, fn) => fn() };
  const surface = createProviderSurface({ bridge: { emit() {} }, models, catalog: [], catalogSync, credentials });
  await surface.api.models();
  await surface.api.setKey({ provider: 'p', apiKey: 'key' });
  release();
  for (let i = 0; i < 30 && calls.length < 2; i++) await new Promise(resolve => setTimeout(resolve, 5));
  assert.deepEqual(calls, ['all', ['p']]);
});
