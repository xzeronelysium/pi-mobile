import test from 'node:test';
import assert from 'node:assert/strict';
import { DatabaseSync } from 'node:sqlite';

test('a second conversation can run while the first is waiting on its provider', async () => {
  const { createPiNative } = await import('../src/host.mjs');
  const native = fakeNative();
  const calls = [];
  let release;
  const gate = new Promise(resolve => { release = resolve; });
  const host = createPiNative(native.bridge, { autoRefresh: false, fetch: async () => {
    calls.push(true);
    await gate;
    throw new Error('test provider stopped');
  } });
  let first, second;
  try {
    const firstId = (await host.init()).conversationId;
    first = host.send({ apiKey: 'test-key', modelId: 'gpt-4.1', prompt: 'first', requestId: 'one' });
    for (let i = 0; i < 100 && calls.length < 1; i++) await new Promise(resolve => setTimeout(resolve, 10));
    assert.equal(calls.length, 1, 'first request starts');
    await assert.rejects(host.send({ apiKey: 'test-key', modelId: 'gpt-4.1', prompt: 'duplicate', requestId: 'same' }), /already active/);
    const secondId = (await host.newSession()).conversationId;
    second = host.send({ apiKey: 'test-key', modelId: 'gpt-4.1', prompt: 'second', requestId: 'two' });
    for (let i = 0; i < 100 && calls.length < 2; i++) await new Promise(resolve => setTimeout(resolve, 10));
    assert.equal(calls.length, 2, 'second request starts independently');
    await host.openSession({ conversationId: firstId });
    await host.history();
    assert.equal(native.events.filter(e => e.event === 'history').at(-1).conversationId, firstId);
    await host.openSession({ conversationId: secondId });
    await host.history();
    assert.equal(native.events.filter(e => e.event === 'history').at(-1).conversationId, secondId);
    release();
    await Promise.all([first, second]);
    assert.equal(native.events.find(e => e.event === 'settled' && e.requestId === 'one').conversationId, firstId);
    assert.equal(native.events.find(e => e.event === 'settled' && e.requestId === 'two').conversationId, secondId);
  } finally {
    release();
    await Promise.allSettled([first, second].filter(Boolean));
    await host.close();
    native.db.close();
  }
});

function fakeNative(db = new DatabaseSync(':memory:')) {
  const events = [], requests = [];
  // Stand-in for the Android Keystore vault (KeystoreCredentialStore.kt): sealed payloads keyed by
  // provider id, never a plaintext column in the conversation database.
  const vault = new Map();
  const call = async (op, args = {}) => {
    requests.push({ op, args });
    const params = (args.params ?? []).map(p => p?.base64 ? Buffer.from(p.base64, 'base64') : p);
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
    if (op === 'shell.exec') return { stdout: args.command === 'printf native-shell-ok' ? 'native-shell-ok' : 'pi-native-probe', stderr: '', exitCode: 0 };
    if (op === 'shell.capabilities') return { maxOutputBytes: 256 * 1024, maxStreamBytes: 8 * 1024 * 1024, defaultTimeoutMs: 30_000, maxTimeoutMs: 120_000 };
    throw new Error(`Unexpected op ${op}`);
  };
  // Mirrors runtime/src/bridge.mjs: the envelope key is `event`, built from the emit type.
  return { db, events, requests, vault, bridge: { call, emit: ({ type, ...fields }) => events.push({ event: type, ...fields }), subscribe: () => () => {} } };
}

test('real Pi harness persists application probe across reopen without model generation', async () => {
  const { createPiNative } = await import('../src/host.mjs');
  const native = fakeNative();
  const host = createPiNative(native.bridge, { autoRefresh: false });
  const ready = await host.init({ probeShell: true });
  assert.equal(ready.ready, true);
  assert.equal(ready.probe.kind, 'app.native.probe');
  assert.equal(ready.probe.model, undefined);
  assert.equal(ready.shell.stdout, 'native-shell-ok');
  assert.equal(native.events.find(e => e.event === 'ready').probe.id, ready.probe.id);
  assert.deepEqual(native.events.find(e => e.event === 'ready').value, ready);
  assert.equal((await host.history()).items.length, 1);
  const snapshot = await host.snapshot();
  assert.equal(snapshot.entries[0].id, ready.probe.id);
  assert.equal(native.events.some(e => e.event === 'snapshot' && e.value.entries[0].id === ready.probe.id), true);
  assert.equal(native.events.some(e => e.event === 'message' && Array.isArray(e.value?.rows)), true);
  assert.equal(native.events.some(e => e.event === 'message' && 'events' in e), false,
    'the raw durable events must not ride the frame: the projection is the whole payload');
  await host.close();
  const reopened = createPiNative(native.bridge, { autoRefresh: false });
  const second = await reopened.init();
  assert.equal(second.previousProbe.id, ready.probe.id);
  assert.equal((await reopened.history()).items.length, 2);
  await reopened.close(); native.db.close();
});

test('refreshed provider catalog survives a runtime restart offline before ready', async () => {
  const { createPiNative } = await import('../src/host.mjs');
  const native = fakeNative();
  const originalFetch = globalThis.fetch;
  const remote = {
    id: 'account-only-model', name: 'Account model', reasoning: true,
    input: ['text', 'image'], contextWindow: 123456, maxTokens: 8192,
    cost: { input: 1, output: 2, cacheRead: 0, cacheWrite: 0 },
    thinkingLevelMap: { off: null, low: 'low', high: 'high', max: null },
  };
  let networkCalls = 0;
  globalThis.fetch = async input => {
    // The catalog sync also uses the transport; this test counts the provider's own catalog call.
    if (!String(input?.url ?? input).includes('models.dev')) networkCalls++;
    return Response.json({ baseUrl: 'https://catalog.test/v1', models: [remote] });
  };
  let host;
  try {
    host = createPiNative(native.bridge, { autoRefresh: false });
    await host.init();
    await host.setKey({ provider: 'radius', apiKey: 'catalog-secret' });
    assert.deepEqual((await host.refresh({ provider: 'radius', force: true })).errors, []);
    const refreshed = await host.models({ provider: 'radius' });
    assert.deepEqual(refreshed.models.map(model => model.id), [remote.id]);
    assert.equal((await host.providers()).find(provider => provider.id === 'radius').counts.chat, 1);
    await host.close();
    // A restart must restore even without credentials, with no network check or graceful save.
    native.vault.clear();
    globalThis.fetch = async () => { networkCalls++; throw new Error('OFFLINE'); };
    host = createPiNative(native.bridge, { autoRefresh: false });
    const ready = await host.init();
    assert.deepEqual(await host.models({ provider: 'radius' }), refreshed);
    assert.equal(ready.providers.find(provider => provider.id === 'radius').counts.chat, 1);
    assert.equal(networkCalls, 1);
    assert.equal(native.requests.some(request => request.op.startsWith('sql.') && JSON.stringify(request).includes('catalog-secret')), false);
    await host.setKey({ provider: 'radius', apiKey: 'catalog-secret' });
    const failed = await host.refresh({ provider: 'radius', force: true });
    assert.match(failed.errors.find(error => error.id === 'radius').message, /OFFLINE/);
    assert.deepEqual(await host.models({ provider: 'radius' }), refreshed);
    // An intentionally empty remote list replaces the baseline and stays empty after restart.
    globalThis.fetch = async () => Response.json({ baseUrl: 'https://catalog.test/v1', models: [] });
    assert.deepEqual((await host.refresh({ provider: 'radius', force: true })).errors, []);
    await host.close();
    host = createPiNative(native.bridge, { autoRefresh: false });
    await host.init();
    assert.deepEqual((await host.models({ provider: 'radius' })).models, []);
    assert.equal((await host.providers()).find(provider => provider.id === 'radius').counts.total, 0);
  } finally {
    globalThis.fetch = originalFetch;
    await host?.close();
    native.db.close();
  }
});

test('send rejects missing credentials, uses in-memory OpenAI auth and exposes provider failures', async () => {
  const { createPiNative } = await import('../src/host.mjs');
  const native = fakeNative(); const host = createPiNative(native.bridge, { autoRefresh: false });
  await host.init();
  await assert.rejects(host.send({ modelId: 'gpt-4.1', prompt: 'hello', requestId: 'missing' }), /API key/);
  assert.equal((await host.history()).items.length, 1);
  const originalFetch = globalThis.fetch; let authorization;
  globalThis.fetch = async (input, options) => {
    authorization = new Headers(options?.headers ?? input.headers).get('authorization');
    throw new Error('TEST_TRANSPORT_OFFLINE');
  };
  try {
    const result = await host.send({ apiKey: 'test-key-not-a-production-credential', modelId: 'gpt-4.1', prompt: 'hello', requestId: 'request-1' });
    assert.equal(result.status, 'unanswered');
    assert.equal(authorization, 'Bearer test-key-not-a-production-credential');
    assert.equal(native.events.some(e => e.event === 'settled' && e.requestId === 'request-1'), true);
    const stored = native.requests.filter(request => JSON.stringify(request).includes('test-key-not-a-production-credential'));
    // The key reaches only the Keystore vault op; it is never a SQL parameter and never a row.
    assert.equal(stored.length > 0 && stored.every(request => request.op === 'credential.put'), true);
    assert.equal(native.requests.some(request => request.op.startsWith('sql.') && JSON.stringify(request).includes('test-key-not-a-production-credential')), false);
    assert.equal(native.vault.has('openai'), true);
    assert.equal(JSON.stringify(await host.snapshot()).includes('test-key-not-a-production-credential'), false);
    await host.abort();
  } finally { globalThis.fetch = originalFetch; await host.close(); native.db.close(); }
});

test('shell capability probe checks exit status and exact native output', async () => {
  const { createPiNative } = await import('../src/host.mjs');
  const native = fakeNative(); const host = createPiNative(native.bridge, { autoRefresh: false });
  const result = await host.probe();
  assert.equal(result.shell.stdout, 'native-shell-ok');
  assert.deepEqual(native.requests.at(-1).args, { command: 'printf native-shell-ok', timeoutMs: 2000, requestId: 'capability-probe' });
  const broken = createPiNative({ call: async () => ({ exitCode: 1, stdout: '', stderr: 'denied' }), emit: () => {} });
  await assert.rejects(broken.probe(), /Shell capability probe failed/);
  native.db.close();
});

test('provider catalog is the built-in pi-ai set and a key is scoped to that provider', async () => {
  const { createPiNative } = await import('../src/host.mjs');
  const native = fakeNative();
  const host = createPiNative(native.bridge, { autoRefresh: false });
  const ready = await host.init();
  const ids = ready.providers.map(provider => provider.id);
  for (const id of ['openai', 'anthropic', 'google', 'xai', 'openrouter']) {
    assert.equal(ids.includes(id), true, id);
    assert.equal(ready.providers.find(provider => provider.id === id).apiKey, true);
  }
  await assert.rejects(host.send({ provider: 'not-a-provider', apiKey: 'k', modelId: 'gpt-4.1', prompt: 'hello', requestId: 'bad-provider' }), /Unknown provider/);
  const originalFetch = globalThis.fetch;
  let seen;
  globalThis.fetch = async (input, options) => {
    seen = { url: String(input?.url ?? input), headers: new Headers(options?.headers ?? input.headers) };
    throw new Error('TEST_TRANSPORT_OFFLINE');
  };
  try {
    const result = await host.send({ provider: 'anthropic', apiKey: 'test-anthropic-key', modelId: 'claude-fable-5', prompt: 'hello', requestId: 'anthropic-1' });
    assert.equal(result.status, 'unanswered');
    assert.match(seen.url, /api\.anthropic\.com/);
    assert.equal(seen.headers.get('x-api-key'), 'test-anthropic-key');
    assert.equal(JSON.stringify(await host.snapshot()).includes('test-anthropic-key'), false);
    assert.equal((await host.providers()).find(provider => provider.id === 'anthropic').apiKey, true);
    assert.equal((await host.providers()).find(provider => provider.id === 'openai').oauth, true);
    // Subscription sign-in is no longer blanket-refused; the upstream flow runs and reports its own
    // precondition (ChatGPT sign-in needs this installation's stable device id).
    await assert.rejects(host.login({ provider: 'openai', type: 'oauth' }), /device ID/);
    assert.equal((await host.providers()).find(provider => provider.id === 'openai').oauthMechanismKnown, true);
    const listed = await host.models({ provider: 'openai' });
    assert.equal(listed.models.some(model => model.id === 'gpt-4.1'), true);
    // The Model sheet renders these rows directly, so the catalog metadata has to survive the
    // host op itself and not only the projection function.
    const chat = listed.models.find(model => model.id === 'gpt-4.1');
    assert.equal(chat.contextWindow > 0, true);
    assert.equal(chat.maxTokens > 0, true);
    assert.equal(Array.isArray(chat.input), true);
    assert.equal(typeof chat.cost.input, 'number');
    // The picker mirrors the runtime: this non-reasoning model supports only off.
    assert.deepEqual(chat.thinkingLevels, ['off']);
    assert.equal(listed.models.some(model => Array.isArray(model.thinkingLevels)), true);
    const images = await host.generateImages({ provider: 'openai', modelId: 'not-an-image-model', prompt: 'x' });
    assert.match(images.error, /image model/);
    const saved = await host.setKey({ provider: 'openai', apiKey: 'stored-openai-key' });
    assert.equal(saved.type, 'api_key');
    await host.close();
    const again = createPiNative(native.bridge, { autoRefresh: false });
    await again.init();
    const originalFetch = globalThis.fetch;
    let authorization;
    globalThis.fetch = async (input, options) => {
      authorization = new Headers(options?.headers ?? input.headers).get('authorization');
      throw new Error('TEST_TRANSPORT_OFFLINE');
    };
    try {
      const reused = await again.send({ prompt: 'again', requestId: 'stored-key', modelId: 'gpt-4.1' });
      assert.equal(reused.status, 'unanswered');
      assert.equal(authorization, 'Bearer stored-openai-key');
      await again.logout({ provider: 'openai' });
      await assert.rejects(again.send({ prompt: 'gone', requestId: 'after-logout', modelId: 'gpt-4.1' }), /needs an API key or subscription sign-in/);
    } finally { globalThis.fetch = originalFetch; await again.close(); }
  } finally { globalThis.fetch = originalFetch; await host.close(); native.db.close(); }
});

test('a message frame carries the incremental rows the UI renders, not a change count alone', async () => {
  const { createPiNative } = await import('../src/host.mjs');
  const native = fakeNative();
  const host = createPiNative(native.bridge, { autoRefresh: false });
  await host.init();
  // The first frame is the snapshot: a full projection, so the UI is never behind before `ready`.
  const seed = native.events.find(e => e.event === 'message');
  assert.equal(seed.value.full, true);
  assert.deepEqual(seed.value.rows, []);
  assert.ok(Array.isArray(seed.value.removed));

  const originalFetch = globalThis.fetch;
  globalThis.fetch = async () => { throw new Error('TEST_TRANSPORT_OFFLINE'); };
  try {
    const result = await host.send({ apiKey: 'test-key-not-a-production-credential', modelId: 'gpt-4.1', prompt: 'hello there', requestId: 'rows-1' });
    assert.equal(result.status, 'unanswered');
  } finally { globalThis.fetch = originalFetch; }

  // The appended user entry rides the `message` event as a row the UI can upsert, so no follow-up
  // whole-transcript read is needed to render it.
  const frames = native.events.filter(e => e.event === 'message' && Array.isArray(e.value?.rows));
  const userRows = frames.flatMap(frame => frame.value.rows).filter(row => row.role === 'user');
  assert.ok(userRows.length >= 1, JSON.stringify(frames));
  assert.ok(userRows.every(row => typeof row.key === 'string' && row.text === 'hello there'), JSON.stringify(userRows));
  assert.equal(userRows.every(row => frameRemovedHasNoClash(frames, row.key)), true);
  // The raw durable events no longer ride the frame: the projection is the entire payload, so the
  // streaming text is not transmitted twice.
  assert.equal(frames.every(frame => !('events' in frame)), true, JSON.stringify(frames));
  await host.close(); native.db.close();
});

const frameRemovedHasNoClash = (frames, key) =>
  frames.every(frame => !(frame.value.removed ?? []).includes(key));

test('the host offers the fetch_url tool, so a send carries it to the model', async () => {
  // The tool only helps if the harness actually offers it. The request body the host builds is the
  // evidence: whatever tools reach the model reach it through here, and a tool that exists but is
  // never registered would be absent from this list.
  const { createPiNative } = await import('../src/host.mjs');
  const native = fakeNative();
  const host = createPiNative(native.bridge, { autoRefresh: false });
  await host.init();
  const originalFetch = globalThis.fetch;
  let body;
  globalThis.fetch = async (input, options) => {
    const raw = options?.body ?? input?.body;
    body = typeof raw === 'string' ? raw : new TextDecoder().decode(raw ?? new Uint8Array());
    throw new Error('TEST_TRANSPORT_OFFLINE');
  };
  try {
    await host.send({ apiKey: 'unit-test-key', modelId: 'gpt-4.1', prompt: 'hello', requestId: 'fetch-tool-1' });
  } finally { globalThis.fetch = originalFetch; await host.close(); native.db.close(); }
  assert.notEqual(body, undefined, 'the outbound request carried the offered tools');
  assert.ok(body.includes('fetch_url'), body.slice(0, 400));
  assert.ok(body.includes('saveToPath'), 'the workspace-save argument is offered too');
  assert.ok(body.includes('https://'), 'and the description names the schemes it accepts');
  assert.ok(body.includes('"shell"'), 'the native Android shell tool is offered');
  assert.equal(body.includes('"bash"'), false, 'the upstream bash tool is not offered');
  assert.ok(body.includes('js_search'), 'the autonomous JS registry search tool is offered');
  assert.ok(body.includes('js_run'), 'the isolated JS sandbox tool is offered');
  assert.ok(body.includes('py_resolve'), 'the PyPI resolver is offered alongside');
  assert.ok(body.includes('py_run'), 'and the Python sandbox tool is offered');
  // True multi-agent teamwork reaches the model too: fan-out, broadcast, introspection and
  // ephemeral workers — plus persistent-memory recall — alongside the one-to-one tools.
  for (const tool of ['"delegate_bot"', '"delegate_parallel"', '"broadcast"', '"team_status"', '"spawn_subagent"', '"recall_memory"', '"remember"']) {
    assert.ok(body.includes(tool), `the team tool ${tool} is offered`);
  }
  // Federated discovery reaches the model too: the agent can find URLs, not just fetch them.
  for (const tool of ['"web_search"', '"web_news"']) {
    assert.ok(body.includes(tool), `the search tool ${tool} is offered`);
  }
  // Automatic skills and autonomy ride every request as sections, not tools: the bundle carries
  // the sections even when no skill document exists yet.
});

test('advancedTools false installs the core and drops the power pack', async () => {
  const { createPiNative } = await import('../src/host.mjs');
  const native = fakeNative();
  const host = createPiNative(native.bridge, { autoRefresh: false });
  await host.init({ probeShell: false, advancedTools: false });
  const originalFetch = globalThis.fetch;
  let body;
  globalThis.fetch = async (input, options) => {
    const raw = options?.body ?? input?.body;
    body = typeof raw === 'string' ? raw : new TextDecoder().decode(raw ?? new Uint8Array());
    throw new Error('TEST_TRANSPORT_OFFLINE');
  };
  try {
    await host.send({ apiKey: 'unit-test-key', modelId: 'gpt-4.1', prompt: 'hello', requestId: 'core-only-1' });
  } finally { globalThis.fetch = originalFetch; await host.close(); native.db.close(); }

  assert.notEqual(body, undefined);
  const payload = JSON.parse(body);
  const names = new Set((payload.tools ?? []).map(tool => tool.function?.name ?? tool.name));
  for (const tool of [
    'read', 'write', 'edit', 'shell', 'fetch_url', 'browser_open', 'web_search',
    'remember', 'recall_memory', 'ask_human', 'schedule_job',
    // Bots reach each other directly in core mode; the person is not the router.
    'message_bot', 'delegate_bot', 'delegate_parallel', 'broadcast', 'team_status', 'spawn_subagent',
    'create_bot',
  ]) {
    assert.equal(names.has(tool), true, `the core tool ${tool} is offered`);
  }
  for (const tool of ['update_self', 'create_skill', 'list_local_skills', 'js_run', 'py_run', 'run_flow', 'web_read']) {
    assert.equal(names.has(tool), false, `the advanced tool ${tool} is absent`);
  }
  // The core payload names teamwork but never a tool the core registry does not hold, and the
  // old "person routes work" line is gone. The bot-facing section text is tested directly in
  // advanced-tools.test.mjs — an ordinary session renders no team section at all.
  assert.equal(body.includes('delegate_parallel'), true);
  assert.equal(body.includes('you cannot message or delegate to the others yourself'), false);
  assert.equal(body.includes('create_skill'), false);
  assert.equal(body.includes('list_local_skills'), false);
});

test('initialization failure emits error and does not claim readiness', async () => {
  const { createPiNative } = await import('../src/host.mjs');
  const events = [];
  const host = createPiNative({ call: async () => { throw new Error('SQLITE_UNAVAILABLE'); }, emit: ({ type, ...fields }) => events.push({ event: type, ...fields }) });
  await assert.rejects(host.init(), /SQLITE_UNAVAILABLE/);
  assert.equal(events.some(e => e.event === 'ready'), false);
  assert.equal(events.find(e => e.event === 'error').message, 'SQLITE_UNAVAILABLE');
});

/**
 * `close()` is the runtime's own teardown: the Kotlin host evaluates it on the app's teardown path
 * (`NativeRuntimeHost.close()` → `RuntimeTeardown`, with a bounded drain window before the WebView is
 * destroyed). Nothing used to evaluate it at all, so none of this ran; these tests pin what the host
 * now gets when it does.
 */
test('close() really closes the runtime, and a second close is a no-op', async () => {
  const { createPiNative } = await import('../src/host.mjs');
  const native = fakeNative();
  const host = createPiNative(native.bridge, { autoRefresh: false });
  await host.init();
  assert.equal((await host.history()).items.length, 1);

  await host.close();
  // Closed, not merely idle: the conversation the runtime was holding is released.
  await assert.rejects(host.history(), /not initialized/i);

  // The app closes a runtime from both teardown paths it has (a workspace change, then onDestroy),
  // and a rejected teardown would surface as an unhandled rejection inside the WebView.
  await host.close();
  await host.close();
  native.db.close();
});

test('close() before init is a no-op, and a runtime started after a close still works', async () => {
  const { createPiNative } = await import('../src/host.mjs');
  const native = fakeNative();
  // A WebView that never finished loading still has a host, and the app still closes it.
  const never = createPiNative(native.bridge, { autoRefresh: false });
  await never.close();
  await never.close();

  // The restart path: a new runtime over the same storage starts, reads and closes cleanly.
  const first = createPiNative(native.bridge, { autoRefresh: false });
  const ready = await first.init();
  await first.close();
  await assert.rejects(first.history(), /not initialized/i);

  const second = createPiNative(native.bridge, { autoRefresh: false });
  const reopened = await second.init();
  assert.equal(reopened.ready, true);
  assert.equal(reopened.previousProbe.id, ready.probe.id);
  assert.equal((await second.history()).items.length, 2);
  await second.close();
  native.db.close();
});

test('a failing teardown step is reported, not thrown, so the release still finishes', async () => {
  const { createPiNative } = await import('../src/host.mjs');
  const native = fakeNative();
  // The conversation database goes away under the runtime mid-teardown: the app's own teardown can
  // race the SQL worker, and `harness.close()` flushes through the bridge. A step that fails must not
  // reject `close()` — the host's drain window would be spent on an unhandled rejection inside the
  // WebView — and must not skip the steps after it.
  const original = native.bridge.call;
  let failing = false;
  native.bridge.call = async (op, args = {}) => {
    if (failing && String(op).startsWith('sql.')) throw new Error('SQLITE_GONE');
    return original(op, args);
  };
  const host = createPiNative(native.bridge, { autoRefresh: false });
  await host.init();
  failing = true;

  await host.close();
  const reported = native.events.filter(e => e.event === 'error');
  assert.equal(reported.length, 1, 'the failure is reported once, as a frame, never thrown');
  assert.equal(reported[0].operation, 'close');
  assert.match(reported[0].message, /SQLITE_GONE/);
  // And the teardown still finished: nothing is left holding the conversation.
  await assert.rejects(host.history(), /not initialized/i);
});

test('close() tolerates storage that has already gone away', async () => {
  const { createPiNative } = await import('../src/host.mjs');
  const native = fakeNative();
  const host = createPiNative(native.bridge, { autoRefresh: false });
  await host.init();
  native.db.close();
  await host.close();
  await assert.rejects(host.history(), /not initialized/i);
});

export { fakeNative };
