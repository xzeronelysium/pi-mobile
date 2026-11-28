#!/usr/bin/env node
// The Pi relay: the phone-side bridge between the Android app and the real Pi.
//
// WHY THIS EXISTS
// Pi's RPC mode is stdio JSONL (`pi --mode rpc`), and Termux cannot hand another app its process
// stdio. So a small process inside Termux owns the child and exposes it on loopback with a token;
// the app connects as a client. The relay adds no protocol of its own beyond the handshake and a
// ping/pong, so everything the app reads is Pi's own record stream — a client that works against
// `pi --mode rpc` on a laptop works against this.
//
// THE TWO RULES THAT MATTER
// 1. Framing is LF only. Pi's own docs warn that Node's `readline` also splits on U+2028/U+2029,
//    which are legal inside a JSON string, so this file splits bytes itself.
// 2. Loopback and a token, always. The relay is a shell on the phone; it never listens on an
//    interface a network can reach, and it refuses a client that does not present the minted token.
//
// ONE CLIENT, ONE CHILD
// A second client is refused rather than multiplexed: two clients on one agent would interleave
// prompts into one session, which is the bug this whole design avoids by giving each bot its own
// process. When the client goes away the child is stopped and the state file is removed, so a stale
// port can never look live.

import { spawn } from 'node:child_process';
import { chmodSync, existsSync, mkdirSync, realpathSync, rmSync, writeFileSync } from 'node:fs';
import { homedir } from 'node:os';
import { createServer } from 'node:net';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const VERSION = 1;

/** Split a growing byte buffer into complete LF-terminated records, keeping the remainder. */
export function takeLines(state, chunk) {
  state.buffer = state.buffer.length === 0 ? chunk : Buffer.concat([state.buffer, chunk]);
  const lines = [];
  for (;;) {
    const at = state.buffer.indexOf(0x0a);
    if (at < 0) break;
    let line = state.buffer.subarray(0, at);
    state.buffer = state.buffer.subarray(at + 1);
    // A CRLF client is accepted; the CR is not part of the record.
    if (line.length > 0 && line[line.length - 1] === 0x0d) line = line.subarray(0, line.length - 1);
    if (line.length > 0) lines.push(line.toString('utf8'));
  }
  // A client that never sends a newline must not grow this without bound.
  if (state.buffer.length > 8 * 1024 * 1024) throw new Error('record too large');
  return lines;
}

/**
 * How to start Pi: a command plus argv to put before Pi's own arguments.
 *
 * The order is earned, not stylistic:
 *  1. `node <npm's cli.js>` — the npm global install's launcher is born broken on Termux: npm writes
 *     `#!/usr/bin/env node` and Termux has no `/usr/bin`, so spawning `pi` there fails with
 *     "bad interpreter" / ENOENT. The cli.js the launcher would run needs no shebang at all, and
 *     spawning it with node is byte-for-byte the same program.
 *  2. `pi` on PATH — for a shebang a person or `termux-fix-shebang` already fixed, and for laptops.
 *  3. The installer's own `~/.pi/agent/bin/pi` — which on this phone turned out to be a wrapper
 *     pointing at a release directory that no longer exists, so it is last, never first.
 */
export function resolvePi(requested, env = process.env, prefix = '/data/data/com.termux/files/usr') {
  if (requested !== 'pi') return { command: requested, prepend: [] };
  const cli = join(prefix, 'lib', 'node_modules', '@earendil-works', 'pi-coding-agent', 'dist', 'bundle', 'cli.js');
  if (existsSync(cli)) return { command: 'node', prepend: [cli] };
  for (const dir of String(env.PATH ?? '').split(':').filter(Boolean)) {
    const candidate = join(dir, 'pi');
    if (existsSync(candidate)) return { command: candidate, prepend: [] };
  }
  const installed = join(homedir(), '.pi', 'agent', 'bin', 'pi');
  if (existsSync(installed)) return { command: installed, prepend: [] };
  return { command: 'pi', prepend: [] };
}

export function parseArgs(argv) {
  const options = {
    port: 0,
    token: '',
    state: '',
    log: '',
    pi: 'pi',
    cwd: process.cwd(),
    piArgs: ['--mode', 'rpc', '--no-session'],
    wakeLock: true,
  };
  for (let index = 0; index < argv.length; index += 1) {
    const arg = argv[index];
    const next = () => {
      const value = argv[index + 1];
      if (value === undefined) throw new Error(`${arg} needs a value`);
      index += 1;
      return value;
    };
    switch (arg) {
      case '--port': options.port = Number(next()); break;
      case '--token': options.token = next(); break;
      case '--state': options.state = next(); break;
      case '--log': options.log = next(); break;
      case '--pi': options.pi = next(); break;
      case '--cwd': options.cwd = next(); break;
      // Repeated: one argument of the pi command line each time.
      case '--pi-arg': options.piArgs.push(next()); break;
      case '--no-wake-lock': options.wakeLock = false; break;
      case '--version': options.version = true; break;
      default: throw new Error(`Unknown argument: ${arg}`);
    }
  }
  return options;
}

/** A log file that is appended to, created private: stderr can contain prompts and paths. */
function makeLogger(path) {
  if (!path) return () => {};
  return line => {
    try {
      writeFileSync(path, `${new Date().toISOString()} ${line}\n`, { flag: 'a', mode: 0o600 });
    } catch { /* a log that cannot be written must never stop the relay */ }
  };
}

/** Loopback only. A relay reachable from the LAN is a shell on the phone with no password. */
const isLoopback = address => address === '127.0.0.1' || address === '::1' || address === '::ffff:127.0.0.1';

export async function startRelay(options, { log = () => {} } = {}) {
  if (!options.token || options.token.length < 16) throw new Error('a token of at least 16 characters is required');
  const logLine = makeLogger(options.log);

  const piBinary = resolvePi(options.pi);
  const argv = [...piBinary.prepend, ...options.piArgs];
  logLine(`pi binary: ${piBinary.command} ${piBinary.prepend.join(' ')} (requested ${options.pi})`);
  const child = spawn(piBinary.command, argv, {
    cwd: options.cwd,
    stdio: ['pipe', 'pipe', 'pipe'],
    env: process.env,
  });

  /** @type {{ socket: import('node:net').Socket | null }} */
  const session = { socket: null };
  const clients = new Set();

  child.on('error', error => {
    logLine(`pi spawn failed: ${error.message}`);
    log(`pi spawn failed: ${error.message}`);
    // The relay exists to own a Pi process; with none to own, a listening port would be a lie the
    // app could connect to. Take the state file away and let the socket close with the process.
    removeState();
    process.exit(1);
  });
  child.stderr.on('data', chunk => {
    for (const line of chunk.toString('utf8').split('\n')) if (line.trim()) logLine(`pi stderr: ${line}`);
  });

  let childExit;
  const exited = new Promise(resolveExit => {
    child.on('exit', (code, signal) => {
      childExit = { code, signal };
      logLine(`pi exited code=${code} signal=${signal}`);
      for (const client of clients) client.end();
      resolveExit(childExit);
    });
  });

  // Pi's records go to the one client. Framing is preserved as bytes — the child's own newlines are
  // the records — and a write to a socket that just died is dropped rather than thrown.
  child.stdout.on('data', chunk => {
    const socket = session.socket;
    if (!socket || socket.destroyed) return;
    try { socket.write(chunk); } catch { /* the client went away mid-write */ }
  });

  /** Remove the handshake file: a port that is listed must be a port that is listening. */
  const removeState = () => {
    if (!options.state) return;
    try { rmSync(options.state, { force: true }); } catch { /* already gone */ }
  };

  const server = createServer(socket => {
    if (!isLoopback(socket.remoteAddress)) { socket.destroy(); return; }
    if (session.socket) {
      socket.end(`${JSON.stringify({ type: 'auth', ok: false, error: 'busy' })}\n`);
      return;
    }
    clients.add(socket);
    const state = { buffer: Buffer.alloc(0), authed: false };
    socket.on('error', () => socket.destroy());
    socket.on('close', () => {
      clients.delete(socket);
      if (session.socket !== socket) return;
      // The one client left: stop the child and take the state file away, so a stale port cannot
      // look live to the next launch.
      session.socket = null;
      logLine('client disconnected; stopping pi');
      child.kill('SIGTERM');
      setTimeout(() => { if (child.exitCode === null) child.kill('SIGKILL'); }, 2000).unref();
      removeState();
      // The app starts a fresh relay for every Start (a new token, a new port), so a relay that
      // outlives its client is not a reconnect target — it is an orphan holding a socket and a
      // wake lock. Exit instead: the loopback port closes, the state file is gone, and Termux's
      // task list stays empty. The two-second grace exists for the kill, not for a new client.
      setTimeout(() => process.exit(0), 2500);
    });
    socket.on('data', chunk => {
      let lines;
      try { lines = takeLines(state, chunk); } catch (error) {
        logLine(`framing error: ${error.message}`);
        socket.destroy();
        return;
      }
      for (const line of lines) {
        if (!state.authed) {
          let record;
          try { record = JSON.parse(line); } catch { record = null; }
          if (!record || record.type !== 'auth') {
            socket.end(`${JSON.stringify({ type: 'auth', ok: false, error: 'auth required' })}\n`);
            return;
          }
          if (record.token !== options.token) {
            logLine('auth refused: wrong token');
            socket.end(`${JSON.stringify({ type: 'auth', ok: false, error: 'token refused' })}\n`);
            return;
          }
          state.authed = true;
          session.socket = socket;
          socket.write(`${JSON.stringify({ type: 'auth', ok: true, relay: { version: VERSION, pid: process.pid, pi: child.pid ?? null, cwd: resolve(options.cwd) } })}\n`);
          continue;
        }
        // A keep-alive that never reaches Pi: the client has to be able to tell a dead socket from a
        // quiet agent, and a prompt is too expensive to use as a heartbeat.
        let record;
        try { record = JSON.parse(line); } catch { record = null; }
        if (record?.type === 'ping') { socket.write(`${JSON.stringify({ type: 'pong', at: Date.now() })}\n`); continue; }
        if (!child.stdin.writable) { socket.end(`${JSON.stringify({ type: 'relay', error: 'pi is not running' })}\n`); return; }
        child.stdin.write(`${line}\n`);
      }
    });
  });

  const port = await new Promise((resolvePort, reject) => {
    server.once('error', reject);
    server.listen(options.port, '127.0.0.1', () => resolvePort(server.address().port));
  });
  logLine(`listening on 127.0.0.1:${port}, pi pid=${child.pid ?? 'none'}`);

  if (options.state) {
    mkdirSync(dirname(options.state), { recursive: true });
    writeFileSync(options.state, `${JSON.stringify({
      version: VERSION,
      port,
      token: options.token,
      pid: process.pid,
      piPid: child.pid ?? null,
      cwd: resolve(options.cwd),
      startedAt: Date.now(),
    }, null, 2)}\n`, { mode: 0o600 });
    try { chmodSync(options.state, 0o600); } catch { /* the file system may not support it */ }
  }

  // Termux's wake lock keeps the process off the battery manager's chopping block while a bot works.
  // Best effort: absent (or on a laptop) it is simply a command that is not found.
  const termux = command => {
    try {
      const helper = spawn(command, [], { stdio: 'ignore' });
      helper.on('error', () => {});
    } catch { /* not Termux */ }
  };
  if (options.wakeLock && process.env.TERMUX_VERSION) termux('termux-wake-lock');

  const close = async () => {
    server.close();
    for (const client of clients) client.destroy();
    if (child.exitCode === null) child.kill('SIGTERM');
    removeState();
    if (options.wakeLock && process.env.TERMUX_VERSION) termux('termux-wake-unlock');
  };

  return { port, child, server, close, exited, get childExit() { return childExit; } };
}

/**
 * Is this file the process's entry point?
 *
 * The obvious comparison — `resolve(argv[1]) === resolve(import.meta.url)` — is wrong on the one
 * platform this relay exists for: Android's `/sdcard` is a symlink to `/storage/self/primary`, Node
 * reports the REAL path in `import.meta.url`, and `resolve()` does not follow symlinks. The file then
 * loads as a module, the main block never runs, and the process exits 0 having done nothing — no
 * output, no state file, no clue. Both sides are realpath'd here, which is the comparison that means
 * "same file".
 */
export function isEntryPoint(argvPath, moduleUrl, realpath = realpathSync) {
  if (!argvPath) return false;
  const canonical = path => { try { return realpath(path); } catch { return resolve(path); } };
  return canonical(argvPath) === canonical(fileURLToPath(moduleUrl));
}

const isMain = isEntryPoint(process.argv[1], import.meta.url);
if (isMain) {
  let options;
  try {
    options = parseArgs(process.argv.slice(2));
    if (options.version) {
      process.stdout.write(`pi-relay ${VERSION}\n`);
      process.exit(0);
    }
  } catch (error) {
    process.stderr.write(`pi-relay: ${error.message}\n`);
    process.exit(2);
  }
  startRelay(options, { log: line => process.stderr.write(`pi-relay: ${line}\n`) })
    .then(relay => {
      const shutdown = () => { relay.close().finally(() => process.exit(0)); };
      process.on('SIGTERM', shutdown);
      process.on('SIGINT', shutdown);
      // SIGHUP: the terminal that started us is gone, the bot is not.
      process.on('SIGHUP', () => {});
    })
    .catch(error => {
      process.stderr.write(`pi-relay: ${error.message}\n`);
      process.exit(1);
    });
}
