// The relay, tested the way it is used: a real socket, a real child process, and — when Pi is
// installed on this machine — the real `pi --mode rpc` on the other end.
//
// The framing rules get their own tests because they are the part that silently corrupts data when
// they are wrong: a split record, a CRLF client, a U+2028 inside a JSON string.

import test from 'node:test';
import assert from 'node:assert/strict';
import { connect } from 'node:net';
import { mkdtemp, readFile, rm, stat } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { spawn } from 'node:child_process';
import { parseArgs, startRelay, takeLines } from '../pi-relay.mjs';

const TOKEN = 'test-token-0123456789abcdef';

// ---------------------------------------------------------------------------------------------
// Framing
// ---------------------------------------------------------------------------------------------

test('records are split on LF only, and a half record waits for the rest', () => {
  const state = { buffer: Buffer.alloc(0) };
  assert.deepEqual(takeLines(state, Buffer.from('{"a":1}\n{"b"')), ['{"a":1}']);
  assert.deepEqual(takeLines(state, Buffer.from(':2}\n')), ['{"b":2}']);
  assert.deepEqual(takeLines(state, Buffer.from('')), []);
});

test('an empty line is not a record, and CRLF is accepted', () => {
  const state = { buffer: Buffer.alloc(0) };
  assert.deepEqual(takeLines(state, Buffer.from('\r\n{"a":1}\r\n\n')), ['{"a":1}']);
});

test('a JSON string may contain U+2028 and stay one record', () => {
  // The reason the relay does not use readline: it would split this line.
  const state = { buffer: Buffer.alloc(0) };
  const line = JSON.stringify({ text: 'a\u2028b\u2029c' });
  assert.deepEqual(takeLines(state, Buffer.from(`${line}\n`)), [line]);
});

test('a record that never ends is refused instead of buffered forever', () => {
  const state = { buffer: Buffer.alloc(0) };
  assert.throws(() => takeLines(state, Buffer.alloc(9 * 1024 * 1024, 0x61)), /record too large/);
});

// ---------------------------------------------------------------------------------------------
// Arguments
// ---------------------------------------------------------------------------------------------

test('resolvePi runs the npm cli.js with node, because npm shebangs are born broken on Termux', async () => {
  const { mkdir, writeFile } = await import('node:fs/promises');
  const { resolvePi } = await import('../pi-relay.mjs');
  // A non-pi request is never rewritten: an explicit binary is the caller's own choice.
  assert.deepEqual(resolvePi('/usr/local/bin/node'), { command: '/usr/local/bin/node', prepend: [] });

  // A stand-in for Termux's npm tree: the cli.js exists, and so does a `pi` on PATH whose shebang
  // (`#!/usr/bin/env node`) no Termux can execute. The cli.js must win, because the PATH entry is
  // exactly the file the phone cannot run.
  const prefix = await mkdtemp(join(tmpdir(), 'pi-prefix-'));
  const cli = join(prefix, 'lib', 'node_modules', '@earendil-works', 'pi-coding-agent', 'dist', 'bundle', 'cli.js');
  await mkdir(dirname(cli), { recursive: true });
  await writeFile(cli, '// cli\n');
  const binDir = join(prefix, 'bin');
  await mkdir(binDir, { recursive: true });
  await writeFile(join(binDir, 'pi'), '#!/usr/bin/env node\n');

  const resolved = resolvePi('pi', { PATH: `${binDir}:/system/bin` }, prefix);
  assert.equal(resolved.command, 'node');
  assert.deepEqual(resolved.prepend, [cli]);

  // Without the npm tree, a `pi` on PATH is trusted — that is a laptop, where the shebang works.
  const onPath = resolvePi('pi', { PATH: `${binDir}:/system/bin` }, join(prefix, 'absent'));
  assert.equal(onPath.command, join(binDir, 'pi'));
  await rm(prefix, { recursive: true, force: true });
});

test('arguments default to loopback RPC with no session, and repeat for pi args', () => {
  const options = parseArgs(['--port', '9000', '--token', TOKEN, '--state', '/tmp/s.json', '--cwd', '/w', '--pi-arg', '--model', '--pi-arg', 'x']);
  assert.equal(options.port, 9000);
  assert.equal(options.cwd, '/w');
  assert.deepEqual(options.piArgs, ['--mode', 'rpc', '--no-session', '--model', 'x']);
  assert.equal(options.wakeLock, true);
  assert.throws(() => parseArgs(['--port']), /needs a value/);
  assert.throws(() => parseArgs(['--wat']), /Unknown argument/);
});

// ---------------------------------------------------------------------------------------------
// Over a socket
// ---------------------------------------------------------------------------------------------

/** A fake Pi: echoes every stdin record back as `{type:'echo', record}` and answers `get_state`. */
const FAKE_PI = `
let buffer = '';
process.stdin.on('data', chunk => {
  buffer += chunk.toString('utf8');
  for (;;) {
    const at = buffer.indexOf('\\n');
    if (at < 0) break;
    const line = buffer.slice(0, at);
    buffer = buffer.slice(at + 1);
    if (!line.trim()) continue;
    const record = JSON.parse(line);
    if (record.type === 'get_state') {
      process.stdout.write(JSON.stringify({ id: record.id, type: 'response', command: 'get_state', success: true, data: { fake: true } }) + '\\n');
    } else {
      process.stdout.write(JSON.stringify({ type: 'echo', record }) + '\\n');
    }
  }
});
`;

/** One client line at a time, with the same LF-only framing the relay uses. */
function client(port) {
  const socket = connect({ port, host: '127.0.0.1' });
  const state = { buffer: Buffer.alloc(0) };
  const lines = [];
  const waiters = [];
  socket.on('data', chunk => {
    for (const line of takeLines(state, chunk)) {
      const record = JSON.parse(line);
      const waiter = waiters.shift();
      if (waiter) waiter(record); else lines.push(record);
    }
  });
  const next = () => new Promise((resolve, reject) => {
    if (lines.length > 0) { resolve(lines.shift()); return; }
    const timer = setTimeout(() => reject(new Error('timed out waiting for a record')), 5000);
    waiters.push(record => { clearTimeout(timer); resolve(record); });
  });
  return {
    next,
    send: record => socket.write(`${JSON.stringify(record)}\n`),
    close: () => socket.end(),
    socket,
    received: () => lines.length,
  };
}

async function withFakeRelay(run) {
  const dir = await mkdtemp(join(tmpdir(), 'pi-relay-'));
  const stateFile = join(dir, 'relay.json');
  const relay = await startRelay({
    port: 0,
    token: TOKEN,
    state: stateFile,
    log: join(dir, 'relay.log'),
    pi: process.execPath,
    piArgs: ['-e', FAKE_PI],
    cwd: dir,
    wakeLock: false,
  });
  try {
    await run({ relay, dir, stateFile });
  } finally {
    await relay.close();
    await rm(dir, { recursive: true, force: true });
  }
}

test('the state file is private, names the port, and goes away with the client', async () => {
  await withFakeRelay(async ({ relay, stateFile }) => {
    const raw = await readFile(stateFile, 'utf8');
    const value = JSON.parse(raw);
    assert.equal(value.port, relay.port);
    assert.equal(value.token, TOKEN);
    assert.equal(value.version, 1);
    const mode = (await stat(stateFile)).mode & 0o777;
    assert.equal(mode, 0o600, 'the token must not be world readable');

    const link = client(relay.port);
    link.send({ type: 'auth', token: TOKEN });
    const auth = await link.next();
    assert.equal(auth.ok, true);
    assert.equal(auth.relay.cwd !== undefined, true);
    link.close();
    await new Promise(resolve => setTimeout(resolve, 200));
    await assert.rejects(stat(stateFile), /ENOENT/, 'a port that is gone must not stay listed');
  });
});

test('a client without the token is refused and gets nothing else', async () => {
  await withFakeRelay(async ({ relay }) => {
    const link = client(relay.port);
    link.send({ type: 'auth', token: 'wrong-token-0123456789' });
    const auth = await link.next();
    assert.equal(auth.ok, false);
    assert.equal(auth.error, 'token refused');
    // The child's stream must not reach a refused client.
    link.send({ type: 'get_state', id: 'x' });
    await new Promise(resolve => setTimeout(resolve, 100));
    assert.equal(link.received(), 0);
    link.close();
  });
});

test('the first record must be the handshake, and commands are forwarded verbatim', async () => {
  await withFakeRelay(async ({ relay }) => {
    const link = client(relay.port);
    link.send({ type: 'not_auth' });
    const refused = await link.next();
    assert.equal(refused.ok, false);
    assert.equal(refused.error, 'auth required');

    const second = client(relay.port);
    second.send({ type: 'auth', token: TOKEN });
    assert.equal((await second.next()).ok, true);

    // A command travels as the bytes the client wrote: the relay is not a protocol translator.
    second.send({ id: 'c1', type: 'get_state' });
    const response = await second.next();
    assert.deepEqual(response, { id: 'c1', type: 'response', command: 'get_state', success: true, data: { fake: true } });

    // …including one it does not understand, which is Pi's business, not the relay's.
    second.send({ id: 'c2', type: 'nonsense', payload: { a: [1, 2] } });
    const echoed = await second.next();
    assert.deepEqual(echoed.record, { id: 'c2', type: 'nonsense', payload: { a: [1, 2] } });
    second.close();
  });
});

test('ping is answered by the relay and never reaches Pi', async () => {
  await withFakeRelay(async ({ relay }) => {
    const link = client(relay.port);
    link.send({ type: 'auth', token: TOKEN });
    await link.next();
    link.send({ type: 'ping' });
    const pong = await link.next();
    assert.equal(pong.type, 'pong');
    assert.equal(typeof pong.at, 'number');
    // A real command after the ping still works, so ping did not disturb the child's stream.
    link.send({ id: 'c1', type: 'get_state' });
    assert.equal((await link.next()).success, true);
    link.close();
  });
});

test('a second client is refused while one is connected', async () => {
  await withFakeRelay(async ({ relay }) => {
    const first = client(relay.port);
    first.send({ type: 'auth', token: TOKEN });
    assert.equal((await first.next()).ok, true);

    const second = client(relay.port);
    second.send({ type: 'auth', token: TOKEN });
    const busy = await second.next();
    assert.equal(busy.ok, false);
    assert.equal(busy.error, 'busy');
    second.close();
    first.close();
  });
});

// ---------------------------------------------------------------------------------------------
// Against the real Pi, when this machine has one.
// ---------------------------------------------------------------------------------------------

test('the real pi answers RPC through the relay', { skip: !process.env.PI_RELAY_REAL }, async () => {
  const dir = await mkdtemp(join(tmpdir(), 'pi-relay-real-'));
  const relay = spawn(process.execPath, [new URL('../pi-relay.mjs', import.meta.url).pathname,
    '--port', '0', '--token', TOKEN, '--state', join(dir, 'relay.json'), '--cwd', dir, '--no-wake-lock',
  ], { stdio: ['ignore', 'ignore', 'pipe'] });
  let stderr = '';
  relay.stderr.on('data', chunk => { stderr += chunk.toString('utf8'); });
  try {
    // Wait for the handshake file instead of a fixed sleep: it is written after listen().
    let state;
    for (let attempt = 0; attempt < 100; attempt += 1) {
      try {
        state = JSON.parse(await readFile(join(dir, 'relay.json'), 'utf8'));
        break;
      } catch { await new Promise(resolve => setTimeout(resolve, 100)); }
    }
    assert.ok(state?.port, `the relay never wrote its state file: ${stderr}`);

    const link = client(state.port);
    link.send({ type: 'auth', token: TOKEN });
    assert.equal((await link.next()).ok, true);

    link.send({ id: 'r1', type: 'get_state' });
    // Pi announces extension widgets before the response; read until the correlated one arrives.
    let response;
    for (let attempt = 0; attempt < 200; attempt += 1) {
      const record = await link.next();
      if (record.type === 'response' && record.id === 'r1') { response = record; break; }
    }
    assert.equal(response?.success, true, `no response through the relay: ${stderr}`);
    assert.equal(typeof response.data.sessionId, 'string');
    link.close();
  } finally {
    relay.kill('SIGTERM');
    await rm(dir, { recursive: true, force: true });
  }
});

// ---------------------------------------------------------------------------------------------
// The shipped copy
// ---------------------------------------------------------------------------------------------

test('the packaged relay asset is byte-for-byte the source Termux will run', async () => {
  // The same rule the WebView runtime's bundle follows: an asset that drifted from its source is a
  // device running last week's relay, which is exactly the bug that is hardest to see from a phone.
  const source = await readFile(new URL('../pi-relay.mjs', import.meta.url));
  const asset = await readFile(new URL('../../app/src/main/assets/pi-relay/pi-relay.mjs', import.meta.url));
  assert.equal(source.length > 0, true);
  assert.equal(asset.equals(source), true, 'rebuild the relay asset: node relay/build.mjs');
});
