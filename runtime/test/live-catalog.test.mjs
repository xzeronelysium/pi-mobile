// Live provider model discovery: listing parsers, additive merging and the host round-trip.
//
// A provider launch after the pi-ai bump must appear without a manual tap, survive a restart
// offline, and never remove the curated baseline — these tests pin all three, plus the
// auto-refresh triggers (sign-in kick and stale-catalog kick) that make discovery automatic.

import test from 'node:test';
import assert from 'node:assert/strict';
import { DatabaseSync } from 'node:sqlite';
import { createModels } from '@earendil-works/pi-ai/models';
import {
  buildExtras,
  cleanModelId,
  completeExtra,
  discoverProvider,
  fetchLiveIds,
  idsFromGoogleDocument,
  idsFromOpenAiDocument,
  installLiveDiscovery,
  liveStrategy,
  overlayIdsFor,
} from '../src/live-catalog.mjs';
import { installProviders, setCatalogOverlay } from '../src/providers.mjs';

const jsonResponse = (body, { status = 200 } = {}) => new Response(JSON.stringify(body), { status });

test('cleanModelId keeps chat ids and drops junk and non-chat endpoints', () => {
  assert.equal(cleanModelId('gpt-4.1'), 'gpt-4.1');
  assert.equal(cleanModelId('  claude-x  '), 'claude-x');
  assert.equal(cleanModelId('models/gemini-2.5-flash'), 'models/gemini-2.5-flash');
  assert.equal(cleanModelId(''), undefined);
  assert.equal(cleanModelId('has space'), undefined);
  assert.equal(cleanModelId('x'.repeat(201)), undefined);
  assert.equal(cleanModelId('whisper-1'), undefined);
  assert.equal(cleanModelId('tts-1-hd'), undefined);
  assert.equal(cleanModelId('dall-e-3'), undefined);
  assert.equal(cleanModelId('text-embedding-3-small'), undefined);
  assert.equal(cleanModelId('omni-moderation-latest'), undefined);
  assert.equal(cleanModelId('gpt-4o-transcribe'), undefined);
  assert.equal(cleanModelId('gpt-4o-realtime-preview'), undefined);
  assert.equal(cleanModelId(42), undefined);
});

test('list parsers read both shapes, dedupe and skip non-chat rows', () => {
  assert.deepEqual(
    idsFromOpenAiDocument({ data: [{ id: 'a' }, { id: 'a' }, { id: 'whisper-1' }, { id: '  ' }] }),
    ['a'],
  );
  assert.deepEqual(idsFromOpenAiDocument({ data: 'nope' }), []);
  assert.deepEqual(idsFromOpenAiDocument(null), []);
  assert.deepEqual(
    idsFromGoogleDocument({ models: [{ name: 'models/gemini-x' }, { name: 'publishers/google/models/gemini-y' }] }),
    ['gemini-x', 'gemini-y'],
  );
  assert.deepEqual(idsFromGoogleDocument({}), []);
});

test('list discovery ignores a malformed success response and non-chat Google models', async () => {
  const result = await fetchLiveIds({ providerId: 'xai', baseUrl: 'https://example.test/v1',
    transport: async () => jsonResponse({ message: 'login required' }) });
  assert.equal(result.listed, false);
  assert.deepEqual(idsFromGoogleDocument({ models: [
    { name: 'models/gemini', supportedGenerationMethods: ['generateContent'] },
    { name: 'models/veo', supportedGenerationMethods: ['predict'] },
  ] }), ['gemini']);
});

test('liveStrategy speaks the special protocols and skips the unlistable', () => {
  assert.equal(liveStrategy('anthropic'), 'anthropic');
  assert.equal(liveStrategy('google'), 'google');
  assert.equal(liveStrategy('openrouter'), 'openrouter');
  assert.equal(liveStrategy('openai'), 'openai');
  assert.equal(liveStrategy('xai'), 'openai');
  assert.equal(liveStrategy('radius'), 'none');
  assert.equal(liveStrategy('amazon-bedrock'), 'none');
});

test('buildExtras adds only unknown ids on the most common chat api', () => {
  const baseline = [
    { provider: 'p', id: 'a', api: 'api-one' },
    { provider: 'p', id: 'b', api: 'api-two' },
    { provider: 'p', id: 'c', api: 'api-one' },
  ];
  assert.deepEqual(buildExtras({ providerId: 'p', baseline, ids: ['a', 'new-1', 'new-1'] }), [
    { provider: 'p', id: 'new-1', name: 'new-1', api: 'api-one', input: ['text'], reasoning: false, thinkingLevelMap: undefined, piDiscovered: true },
  ]);
  assert.deepEqual(buildExtras({ providerId: 'p', baseline: [], ids: ['x'] }), []);
  assert.deepEqual(buildExtras({ providerId: 'p', baseline, ids: [] }), []);
});

test('completeExtra gives a discovered id the model fields pi-ai needs to build a request', () => {
  const template = {
    id: 'hy4', name: 'Hy4', provider: 'opencode-go', api: 'openai-completions',
    baseUrl: 'https://catalog.example/v1', input: ['text', 'image'], cost: { input: 1 },
    contextWindow: 1000, maxTokens: 100, reasoning: true, compat: { maxTokensField: 'max_tokens' },
  };
  const row = completeExtra({ provider: 'opencode-go', id: 'hy4-flash', name: 'hy4-flash', api: 'openai-completions' }, template, 'https://account.example/v1');
  // The account endpoint wins over the template, and every unguarded field pi-ai reads is present.
  assert.equal(row.baseUrl, 'https://account.example/v1');
  assert.deepEqual(row.input, ['text', 'image']);
  assert.equal(row.compat.maxTokensField, 'max_tokens');
  assert.deepEqual(row.cost, { input: 1 });
  assert.equal(row.contextWindow, 1000);
  assert.equal(row.maxTokens, 100);
  assert.equal(row.reasoning, true);
  // What the row already carries is never downgraded.
  const kept = completeExtra({ provider: 'p', id: 'x', input: ['text'], baseUrl: 'https://own.example' }, template, 'https://other.example');
  assert.deepEqual(kept.input, ['text']);
  assert.equal(kept.baseUrl, 'https://own.example');
});

test('a newly discovered model does not inherit another model’s reasoning levels', () => {
  const baseline = [{ provider: 'p', id: 'old', api: 'openai-completions', reasoning: true,
    thinkingLevelMap: { low: 'low', high: 'high', max: 'max' } }];
  const [row] = buildExtras({ providerId: 'p', baseline, ids: ['new'] });
  assert.equal(row.reasoning, false);
  assert.equal(row.thinkingLevelMap, undefined);
});

test('overlayIdsFor reads both provider spellings through the plausibility filter', () => {
  const overlay = {
    'fireworks-ai': { 'fw-new': {}, 'whisper-1': {} },
    fireworks: { 'fw-alias-new': {} },
  };
  assert.deepEqual(overlayIdsFor('fireworks', overlay).sort(), ['fw-alias-new', 'fw-new']);
  assert.deepEqual(overlayIdsFor('openai', overlay), []);
  assert.deepEqual(overlayIdsFor('openai', null), []);
});

test('discoverProvider trusts a successful listing and ignores the overlay beside it', async () => {
  const baseline = [{ provider: 'xai', id: 'grok-4', api: 'openai-responses' }];
  const transport = async () => jsonResponse({ data: [{ id: 'grok-4' }, { id: 'grok-5' }, { id: 'whisper-1' }] });
  const overlay = { xai: { 'overlay-only': {}, 'grok-4': {} } };
  const extras = await discoverProvider({
    providerId: 'xai', baseline, credential: { type: 'api_key', key: 'k' },
    baseUrl: 'https://api.x.ai/v1', transport, overlay,
  });
  assert.deepEqual(extras, [
    { provider: 'xai', id: 'grok-5', name: 'grok-5', api: 'openai-responses', baseUrl: 'https://api.x.ai/v1', input: ['text'], reasoning: false, thinkingLevelMap: undefined, piDiscovered: true },
  ]);
});

test('discoverProvider falls back to the overlay when the listing fails or is skipped', async () => {
  const baseline = [{ provider: 'meta', id: 'm1', api: 'openai-completions' }];
  const failing = async () => { throw new Error('OFFLINE'); };
  const overlay = { meta: { 'm2': {}, 'm1': {} } };
  assert.deepEqual(
    (await discoverProvider({ providerId: 'meta', baseline, credential: { type: 'api_key', key: 'k' }, baseUrl: 'https://api.meta.ai/v1', transport: failing, overlay })).map(m => m.id),
    ['m2'],
  );
  // Skipped providers never touch the network.
  let calls = 0;
  const counting = async () => { calls += 1; return jsonResponse({}); };
  assert.deepEqual(
    (await discoverProvider({ providerId: 'amazon-bedrock', baseline, credential: { type: 'api_key', key: 'k' }, baseUrl: '', transport: counting, overlay: { 'amazon-bedrock': { 'b2': {} } } })).map(m => m.id),
    ['b2'],
  );
  assert.equal(calls, 0);
});

test('fetchLiveIds tries the origin fallback and stops on a refused key', async () => {
  const seen = [];
  const transport = async url => {
    seen.push(url);
    if (url.endsWith('/inference/models')) return jsonResponse({}, { status: 404 });
    return jsonResponse({ data: [{ id: 'f-new' }] });
  };
  const result = await fetchLiveIds({ providerId: 'fireworks', baseUrl: 'https://api.fireworks.ai/inference', credential: { type: 'api_key', key: 'k' }, transport });
  assert.equal(result.listed, true);
  assert.deepEqual(result.ids, ['f-new']);
  assert.deepEqual(seen, ['https://api.fireworks.ai/inference/models', 'https://api.fireworks.ai/v1/models']);

  const denied = async () => jsonResponse({ message: 'bad key' }, { status: 401 });
  assert.deepEqual(await fetchLiveIds({ providerId: 'xai', baseUrl: 'https://api.x.ai/v1', credential: { type: 'api_key', key: 'bad' }, transport: denied }), { ids: [], listed: false });
});

test('provider discovery follows Google and Anthropic pagination', async () => {
  for (const providerId of ['google', 'anthropic']) {
    const urls = [];
    const transport = async url => {
      urls.push(String(url));
      if (providerId === 'google') return jsonResponse(urls.length === 1
        ? { models: [{ name: 'models/first' }], nextPageToken: 'next+token' }
        : { models: [{ name: 'models/second' }] });
      return jsonResponse(urls.length === 1
        ? { data: [{ id: 'first' }], has_more: true, last_id: 'next+id' }
        : { data: [{ id: 'second' }], has_more: false });
    };
    const result = await fetchLiveIds({ providerId, baseUrl: 'https://example.test/v1', transport });
    assert.deepEqual(result.ids, ['first', 'second']);
    assert.equal(urls.length, 2);
    assert.match(urls[1], providerId === 'google' ? /pageToken=next%2Btoken/ : /after_id=next%2Bid/);
  }
});

test('installLiveDiscovery patches static providers and leaves radius alone', async () => {
  const models = createModels();
  installProviders(models);
  const radiusBefore = models.getProviders().find(p => p.id === 'radius');
  let liveTransport = async () => jsonResponse({ data: [] });
  const patched = installLiveDiscovery(models, { transport: (...args) => liveTransport(...args), getOverlay: () => ({}) });
  assert.ok(patched.includes('xai'));
  assert.ok(patched.includes('openai'));
  assert.ok(!patched.includes('radius'));
  const xai = models.getProviders().find(p => p.id === 'xai');
  assert.equal(typeof xai.refreshModels, 'function');
  assert.equal(typeof radiusBefore.refreshModels, 'function');

  // Offline restore brings back stored extras; the network phase unions live ids additively.
  const baselineIds = new Set(models.getModels('xai').map(m => m.id));
  const stored = [{ provider: 'xai', id: 'grok-stored', name: 'grok-stored', api: 'openai-responses' }];
  let published;
  const publish = async pub => { published = pub; pub.update?.(); return true; };
  await xai.refreshModels({ stored: { models: stored }, allowNetwork: false, publish, signal: new AbortController().signal, baseUrl: 'https://api.x.ai/v1' });
  const restoredRow = models.getModels('xai').find(m => m.id === 'grok-stored');
  assert.ok(restoredRow, 'offline restore brings the stored id back');
  assert.ok(Array.isArray(restoredRow.input) && restoredRow.input.length > 0, 'restored rows keep the modalities pi-ai reads');
  assert.ok(typeof restoredRow.baseUrl === 'string' && restoredRow.baseUrl.length > 0, 'restored rows keep an endpoint');

  const live = async url => (String(url).includes('models.dev') ? jsonResponse({}) : jsonResponse({ data: [{ id: 'grok-live' }] }));
  liveTransport = live;
  await xai.refreshModels({
    stored: { models: [...stored, ...(published?.persist?.models ?? [])] },
    allowNetwork: true, publish,
    credential: { type: 'api_key', key: 'k' },
    signal: new AbortController().signal, baseUrl: 'https://api.x.ai/v1',
  });
  const ids = models.getModels('xai').map(m => m.id);
  assert.ok(ids.includes('grok-stored'), 'stored extras survive the network phase');
  assert.ok(ids.includes('grok-live'), 'live ids join the catalog');
  for (const id of baselineIds) assert.ok(ids.includes(id), `baseline keeps ${id}`);
  const persisted = published.persist.models.map(m => m.id);
  assert.ok(persisted.includes('grok-stored') && persisted.includes('grok-live'));
  assert.ok(persisted.every(id => !baselineIds.has(id)), 'the store holds extras only');
});

function fakeNative(db = new DatabaseSync(':memory:')) {
  const events = [];
  const vault = new Map();
  const call = async (op, args = {}) => {
    const params = (args.params ?? []).map(p => (p?.base64 ? Buffer.from(p.base64, 'base64') : p));
    if (op === 'credential.list') return [...vault].map(([provider, payload]) => ({ provider, payload }));
    if (op === 'credential.put') { vault.set(args.provider, args.payload); return null; }
    if (op === 'credential.delete') { vault.delete(args.provider); return null; }
    if (op === 'sql.exec') return db.exec(args.sql);
    if (op === 'sql.begin') return db.exec('BEGIN IMMEDIATE');
    if (op === 'sql.commit') return db.exec('COMMIT');
    if (op === 'sql.rollback') return db.exec('ROLLBACK');
    if (op === 'sql.close') return;
    if (op === 'sql.run') { db.prepare(args.sql).run(...params); return null; }
    if (op === 'sql.get') return db.prepare(args.sql).get(...params) ?? null;
    if (op === 'sql.all') return db.prepare(args.sql).all(...params);
    if (op === 'shell.exec') return { stdout: '', stderr: '', exitCode: 0 };
    if (op === 'shell.capabilities') return { maxOutputBytes: 1, maxStreamBytes: 1, defaultTimeoutMs: 1, maxTimeoutMs: 1 };
    throw new Error(`Unexpected op ${op}`);
  };
  return { db, events, bridge: { call, emit: ({ type, ...fields }) => events.push({ event: type, ...fields }), subscribe: () => () => {} } };
}

const listTransport = (extraIds = []) => async (url, init) => {
  if (String(url).includes('models.dev')) return jsonResponse({});
  if (init?.headers?.authorization !== 'Bearer live-key') return jsonResponse({ message: 'bad key' }, { status: 401 });
  return jsonResponse({ data: [{ id: 'grok-4' }, ...extraIds.map(id => ({ id }))] });
};

test('a provider launch appears on refresh and survives a restart offline', async () => {
  const { createPiNative } = await import('../src/host.mjs');
  const native = fakeNative();
  let host;
  try {
    host = createPiNative(native.bridge, { fetch: listTransport(['grok-9']), autoRefresh: false });
    await host.init();
    const before = await host.models({ provider: 'xai' });
    assert.ok(!before.models.some(m => m.id === 'grok-9'));
    await host.setKey({ provider: 'xai', apiKey: 'live-key' });
    assert.deepEqual((await host.refresh({ provider: 'xai' })).errors, []);
    const after = await host.models({ provider: 'xai' });
    assert.ok(after.models.some(m => m.id === 'grok-9'));
    const row = after.models.find(m => m.id === 'grok-9');
    assert.equal(row.provider, 'xai');
    assert.ok(typeof row.api === 'string' && row.api.length > 0, 'discovered rows dispatch through a real api');
    assert.equal(row.input, undefined, 'unverified template modalities are not shown as model facts');
    await host.close();
    // Restart with no network: the discovered row restores from the store before ready.
    host = createPiNative(native.bridge, {
      fetch: async () => { throw new Error('OFFLINE'); },
      autoRefresh: false,
    });
    await host.init();
    assert.ok((await host.models({ provider: 'xai' })).models.some(m => m.id === 'grok-9'));
  } finally {
    await host?.close();
    native.db.close();
  }
  setCatalogOverlay({});
});

test('sign-in kicks discovery by itself and the picker re-reads after it lands', async () => {
  const { createPiNative } = await import('../src/host.mjs');
  const native = fakeNative();
  let host;
  try {
    host = createPiNative(native.bridge, { fetch: listTransport(['grok-auto']), autoRefresh: true, autoRefreshIntervalMs: 60_000 });
    await host.init();
    await host.setKey({ provider: 'xai', apiKey: 'live-key' });
    const deadline = Date.now() + 10_000;
    let found = false;
    while (Date.now() < deadline) {
      // eslint-disable-next-line no-await-in-loop
      const rows = (await host.models({ provider: 'xai' })).models;
      if (rows.some(m => m.id === 'grok-auto')) { found = true; break; }
      // eslint-disable-next-line no-await-in-loop
      await new Promise(resolve => setTimeout(resolve, 100));
    }
    assert.equal(found, true, 'the sign-in background refresh discovers the launch');
    assert.ok(native.events.some(e => e.event === 'refresh'), 'completion emits the refresh frame the UI re-reads on');
  } finally {
    await host?.close();
    native.db.close();
  }
  setCatalogOverlay({});
});
