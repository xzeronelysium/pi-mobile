> **Status: superseded.** The app's embedded Pi Durable runtime is now its one backend (see
> [architecture.md](architecture.md)); the Termux relay described below was removed. This document
> is kept as a record of a design that was considered, not as a plan to execute. The standalone
> `relay/` sources remain in the tree for reference; nothing in the app builds or launches them.

# Running the real Pi as the backend

This is the plan for replacing the app's embedded runtime with Pi itself, running on the phone under
Termux. It is written down before any of it is built, because the decision it implies — which process
owns the agent loop — is the largest one this app makes.

## Why

The app currently ships a *reimplementation* of a slice of Pi: `@earendil-works/pi-durable` running in
an app-owned WebView, with Kotlin adapters standing in for the operating system (files, a bounded
`/system/bin/sh`, SQLite, HTTP). That was the right call for shipping, and it has cost a real set of
things the agent cannot do:

| | embedded runtime (today) | Pi under Termux |
| --- | --- | --- |
| shell | `mksh`, no coreutils assumptions | real `bash`, coreutils, `git`, `python`, `jq`… |
| tools | the app's subset (`read/write/edit/shell/run_script/fetch_url/js_run/py_run`) | Pi's own, plus every extension and MCP server |
| skills / templates / MCP | the app's own parsers | Pi's own loaders |
| sessions | the app's durable store | Pi's session format, forking, compaction |
| approvals | the app's gate (just built) | Pi's project trust + extension UI dialogs |
| update path | rebuild the APK | `npm i -g` inside Termux |

Pi 1.7 ships an official [Termux guide](https://github.com/earendil-works/pi/blob/main/docs/termux.md)
and an [RPC mode](https://github.com/earendil-works/pi/blob/main/docs/rpc.md) built for exactly this
case: "language-independent integrations, process isolation, IDEs, and custom user interfaces". The
Android app is a custom user interface.

## The shape

```
Compose UI  ──►  PiBackend (Kotlin)  ──TCP/WS + token──►  relay (node, inside Termux)
                                                              │  stdin/stdout JSONL
                                                              ▼
                                                      pi --mode rpc
                                                      (per bot: its own folder + session dir)
```

Three processes, one boundary that matters: **the app never parses a shell's output or runs an agent
turn itself**. It sends RPC commands and renders the event stream.

### The relay

Termux cannot hand another app its process stdio, so something inside Termux has to speak to the
phone. A ~150-line Node script is enough:

- spawns `pi --mode rpc --no-session --session-dir <bot-session-dir>` in the bot's folder,
- forwards stdin lines unchanged to the app over `127.0.0.1:<port>`, and app lines to stdin,
- authenticates with a token minted per launch,
- holds `termux-wake-lock` for its lifetime and exits when the last client disconnects,
- writes `{"port": …, "token": …}` into shared storage (`/sdcard/Android/media/dev.pi.mobile/relay.json`)
  so the app can find it, with a fixed fallback port when shared storage was not granted.

One relay per bot gives per-bot parallelism for free: separate processes, separate folders, separate
sessions — the shape dusk bot uses (a computer per bot) rather than one process multiplexing.

### Getting it installed

The app cannot install Termux, and Termux cannot be embedded. The bootstrap is therefore explicit and
one-time:

1. The app checks `PackageManager` for `com.termux`. Missing → a screen that opens F-Droid or the
   Termux GitHub releases. **The Play Store build is deprecated and must not be used.**
2. The user enables `allow-external-apps=true` in `~/.termux/termux.properties`. This is required for
   another app to run `RUN_COMMAND`, and it cannot be set from outside.
3. The app declares `com.termux.permission.RUN_COMMAND` and fires one intent:

   ```sh
   pkg install -y nodejs git && npm i -g --ignore-scripts @earendil-works/pi-coding-agent
   ```

   with `com.termux.RUN_COMMAND_BACKGROUND=true` so it survives the terminal being closed.
4. Sign-in happens **inside Pi** (`pi login`, or the relay forwards the URL/device code to the app's
   existing auth sheet). The app's Keystore vault stops being the credential store: Pi's own
   configuration is, in Termux's `$HOME`. That is a real change in the trust model and it is the
   reason this stays opt-in.

### What the app keeps

- The Compose UI, its reducers, the roster, the transcript.
- The bots: a bot stays a record with a name, a job, a model, an approval level and a folder. On this
  backend its folder *is* a real directory Pi runs in, its job is written to `AGENTS.md` in that
  folder, and its session is Pi's.
- The approval card. Pi has no per-tool gate of its own (`docs/security.md`: "it does not ask for
  approval before every tool call"), but Pi extensions ask through `ctx.ui.select/confirm`, which in
  RPC mode arrive as `extension_ui_request` records. The same Kotlin card answers them — one UI, two
  producers.
- The embedded runtime, as the fallback for a phone without Termux. Two backends behind one
  `DurableEvent` vocabulary is the point of that vocabulary existing.

## Event mapping

The app already renders `DurableEvent`s. Pi's RPC stream maps onto them:

| Pi RPC | app frame |
| --- | --- |
| `prompt` / `steer` / `follow_up` commands | `send`, `steer`, `followUp` |
| `message_update`, `agent_start`, `agent_end` | `message` (projected rows) |
| `tool_execution_start` / `_update` / `_end` | `tool` rows inside `message` |
| `agent_settled` | `settled` |
| `extension_ui_request` (`select`, `confirm`, `input`) | `approval.ask` / `auth.prompt` |
| `get_state`, `get_entries`, `get_tree` | `history`, `tree`, `usage` |
| `new_session`, `fork`, `clone`, `switch_session` | `newSession`, `forkSession`, `openSession` |
| `compact`, `set_auto_compaction` | `compactSession`, `session.compacted` |
| `bash` / `abort_bash` | `shell.exec` (for the app's own probes) |

A new Kotlin type, `PiBackend`, implements the same interface `DurableRuntime` exposes today. The UI
does not learn a second vocabulary.

## Phasing

1. **Relay + connect (read-only).** Start `pi --mode rpc` in one folder from a debug screen, stream
   messages into a throwaway view. Proves the transport, the token handshake and the shared-storage
   file.
2. **Bots on the backend.** Bot create/open/send through RPC, `AGENTS.md` written from the job, one
   relay per bot folder. The roster is unchanged.
3. **Parity.** Sessions, forking, compaction, models, usage — each frame mapped and tested against a
   real `pi` on device.
4. **Approvals through extension UI.** The gate moves from `beforeTool` to a Pi extension that asks
   `ctx.ui.confirm`; the Kotlin card already renders it.
5. **Always-on.** The app's foreground service keeps the relay's socket warm; Termux's wake lock keeps
   the process alive; a completion notification is a `notify` extension call. Without this a bot still
   stops when the screen does.

## Verified on the phone (A001LG, Android 11)

**The loop works end to end**: Start → the relay runs in Termux → the real `pi --mode rpc` boots →
the app connects on loopback → `get_state` returns the session id and the model → the sheet reads
`Pi answered · 01a52345 · deepseek-v4.1-flash:1017` → Stop → the relay stops Pi (exit 143) and
removes its state file. Pi on the phone uses the person's own `~/.pi/agent` configuration, so the
model that answered is whatever they already use.

Phase 1 is built and was driven on the device, end to end, with the app's own UI:

| step | result |
| --- | --- |
| `relay/pi-relay.mjs` against a real `pi --mode rpc` on a laptop | ✅ `get_state` answered through the socket, 13 tests |
| relay staged into `/sdcard/Pi` by the app | ✅ `pi-relay.mjs` + `token`, mode 0600 |
| `allow-external-apps` | ✅ set once in the Termux terminal (`echo allow-external-apps=true >> ~/.termux/termux.properties && termux-reload-settings`) |
| `RUN_COMMAND` intent delivered and executed | ✅ relay boots in the background; Termux never opens on the reader's screen |
| **Install Pi** button | ✅ `pkg install nodejs git libicu` + `npm i -g @earendil-works/pi-coding-agent` + `termux-fix-shebang`, log tailed on the sheet; `pi --version` → **1.7.0** |
| Start | ✅ connected, `get_state` answered, Stop tears it down cleanly |

Five real bugs the phone found, all fixed:

- **Package visibility.** Since Android 11, `getPackageInfo("com.termux")` returns nothing unless the
  manifest declares `<queries><package android:name="com.termux" /></queries>`. The sheet reported
  "Termux is not installed" on a phone that had it.
- **`ComponentName` does not expand a leading dot.** `ComponentName("com.termux", ".app.RunCommandService")`
  is a class that does not exist, and the system answers `Unable to start service … not found`. The
  service name has to be fully qualified.
- **Session action `"0"` opened Termux on every Start.** Termux's own numbering is
  `0 = SWITCH_TO_NEW_SESSION_AND_OPEN_ACTIVITY` — the intent was literally asking for the terminal to
  come to the front. Now `"2"`: switch but never open, so even if a background flag is ever ignored,
  the reader's screen never changes.
- **npm shebangs are born broken on Termux.** `npm i -g` writes `#!/usr/bin/env node` and Termux has
  no `/usr/bin`, so the `pi` it leaves in its bin directory dies as "bad interpreter". The relay now
  resolves Pi as `node <prefix>/lib/node_modules/…/dist/bundle/cli.js` first — the same file, no
  shebang — and the install button runs `termux-fix-shebang` so the terminal's `pi` works too.
- **Kotlin parses `$` inside raw strings.** A shell's `$PREFIX` pasted into `"""…"""` is a template
  the compiler rejects (and `Build` can silently install the previous APK while it does). Shell
  variables in embedded scripts are spelled out as literal paths.
- **The crash on Start was mine.** `awaitHandshake` found the relay in ~400 ms and interrupted a
  12-second hint thread whose `Thread.sleep` threw an uncaught `InterruptedException` — and an
  uncaught exception on *any* thread kills the process. The reader watched the app vanish at the
  exact moment the relay answered. Every sleep that can be interrupted now owns its interrupt.

**Install Pi** runs the documented Termux setup
(`pkg install -y nodejs git`, `npm i -g --ignore-scripts @earendil-works/pi-coding-agent`) with its
output tailed into `/sdcard/Pi/install.log`, and **Start** runs the relay. The app reports a missing
`pi` distinctly from a missing relay: the handshake carries the child's pid, and a `null` pid becomes
"the relay is running, but Pi is not installed in Termux" rather than a connection to nothing.

## Risks, stated plainly

- **`allow-external-apps` is manual.** There is no way to set it from the app; onboarding has to say so.
- **Termux is a separate app the user maintains.** It can be updated, uninstalled or killed by the
  battery manager. The relay must reconnect or report, never silently look idle.
- **Credential storage moves.** Keys live in Termux's `$HOME` with Termux's permissions, not in the
  app's Keystore. Sideloading already, but this is a second trust boundary; the app should say so once.
- **Two backends, two bugs.** Keeping the WebView path alive is deliberate (no-Termux phones), and it
  costs a compatibility surface. `DurableEvent` is what keeps that cost contained.
- **Memory.** One Node process per bot is the price of real parallelism; a phone with six bots is six
  processes and six model contexts. The roster should show it.
