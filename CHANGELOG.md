# Changelog

Notable changes to Pi for Android are documented here. Entries are grouped by release; dates use `YYYY-MM-DD`.

## Unreleased

- The model picker opened from the team or from a bot's About page closes when it is dismissed.
  Connecting a provider returns to that picker. It no longer opens the old settings index
  (workspace, thinking effort, templates, extensions, MCP).
- The home is a contact list. A bot is one job and one chat: tapping it opens that chat, with the
  name and the job in the header and the model and approval level on an About page. Messages go to
  that bot. A message while it is working waits its turn. Bots that need you sit at the top of the
  list. Creating a bot opens its chat. The old session client — files, sessions, and the model dock —
  is no longer where a bot opens. The Termux Pi stays as the computer at the foot of the list.
- The Termux chat and the home clear the status bar, the gesture bar and the keyboard. The Termux
  transcript follows the latest row, the composer takes more than one line, and an empty chat says
  where the message will go. Dialogs Pi asks for (`select`, `confirm`, `input`, `editor`) render on
  screen and are answered in Pi's own response shape; a notification from Pi shows as a row, and
  `set_editor_text` fills the composer. Stop stays stopped for the rest of the launch. The embedded
  composer's model line names the model that send actually uses. Opening or creating a bot waits
  until the runtime can take the call, and editing a bot from the home stays on the home. The
  conversation header has a Home control back to the roster.
- The front of the app is the team, not a conversation. A new home opens on the Termux Pi card and
  the roster — the shape both dusk bot and OpenBot converged on, because the thing a person manages
  is who is working — with the embedded conversations one row below. A bot opens its chat; back
  returns to the home. The relay connects itself now: on launch and on resume the app adopts a
  listening relay or starts one, one attempt per launch, and a person's Stop stands for the rest of
  it. A chat with the real Pi answers through the relay: prompts stream as rows (tool calls included,
  with the model in the header coming from Pi's own `get_state`), and dialogs Pi asks for are
  cancelled rather than left hanging a turn. On this backend the app's settings stop pretending: the
  Model sheet carries the notice that the model and its sign-in live in Termux (`pi login`), and the
  composer's model line reads "Pi in Termux". Verified on device: autoconnect on launch, a prompt
  answered by the real Pi — which ran `bash` in Termux itself on its first reply — and the back
  stack closing chat → home.
- Bots are a team. `delegate_bot` hands a teammate work with a brief that must stand on its own (the
  delegatee cannot see the delegator's conversation, and a thin brief is refused with the reason);
  the teammate's own agent turn runs inside the delegator's tool call — on the real engine, verified
  before the layer was written — and its answer returns as the tool result. Because the delegation is
  the delegatee's own turn, it runs at the delegatee's approval level with the delegatee's tools.
  `message_bot` consults a teammate in one reply. `ask_human` pauses the run on a question card
  (choices or free text, held across the bridge exactly like an approval; a dismissal or timeout is
  a declined answer the model reads, never an implicit yes) and is never itself gated — a bot is not
  asked for permission to ask. `remember` appends one dated line to the bot's NOTES.md, which the
  `team` prompt section reads back into every one of its requests; a conversation no bot owns
  renders no section and never learns the roster exists. The roster gains activity chips —
  working / waiting-on-you / idle — read from the harness's live task list, where a held card wins.
  Two hard-won fixes on the way: a `PiRelayClient` race that dropped records delivered in the same
  TCP segment as the handshake, and a JUnit overload trap in the new tests.
- The Pi backend, phase one: a relay that owns the real `pi --mode rpc` process and exposes it on
  loopback with a per-launch token, shipped as an APK asset and started inside Termux through
  `RUN_COMMAND`. The app writes the relay and its token into shared storage, fires the intent, waits
  for the handshake file and connects with a byte-framed JSONL client (LF only, so a U+2028 inside a
  prompt cannot split a record). The sheet reports what it really read — Termux installed,
  `RUN_COMMAND` granted, shared storage — and offers one-tap "Install Pi" (`pkg install nodejs git`
  plus the npm package) with its log tailed on screen. A missing `pi` is reported as itself, not as a
  dead connection: the handshake carries the child's pid. Termux must allow external apps
  (`allow-external-apps=true`), which no app can set; the sheet says so instead of failing silently.
  Verified on device end to end: Start connects, the real Pi answers `get_state` with its session id
  and model, and Stop tears the relay down cleanly — the whole loop driven from the app's own sheet.
  Five device-found bugs fixed on the way: Android 11 package visibility, a `ComponentName` that
  does not expand its leading dot, a session action that asked Termux to open itself, npm's
  `#!/usr/bin/env node` shebang that Termux cannot run (the relay now starts Pi as
  `node …/cli.js`), and an uncaught `InterruptedException` that killed the app at the moment a
  start succeeded. — two bugs found and fixed on the way: Android 11 package
  visibility (`<queries>`) and a `ComponentName` that did not expand its leading dot.
- Bots: the app's first teammate. A bot is an identity — a name, a job in plain words, a model, an
  approval policy and a folder of its own under app-private storage — that owns an ordinary durable
  conversation, so everything sessions already do (fork, compact, queue, export) applies to it
  unchanged. The registry lives in the app's own store (`bots.json`, not a per-workspace table) so a
  bot survives binding a different project folder, and opening a bot that has not run in the current
  workspace creates its conversation there instead of resurrecting an id from another store. A bot's
  folder becomes the turn's working directory through `pi.agent.cwd`, which the harness already
  resolves per conversation; the Kotlin router grants the bot root its own reach, so a bot's computer
  is app-private whether or not a project folder is bound. The roster sits above the session list in
  the history drawer, with a create/edit dialog for the name, the job and how much it may do alone
  at three levels — `full` (the default, and the app's behaviour until now), `auto` (reads and
  writes free, execution and network ask) and `ask` (only reads are free) — enforced by a `beforeTool`
  hook on the tool task, which is the one seam every tool passes through. A call that needs a person
  pauses the run on a card with Deny / Allow once / Always allow, held across the bridge exactly like
  a sign-in prompt; "always" is written onto the bot's record so a restart cannot re-ask. Ignoring a
  card is a refusal after ten minutes, never an implicit yes. No background execution, no bot-to-bot
  messaging and no notification surface yet — those are the next steps, and
  [docs/pi-backend.md](docs/pi-backend.md) sets out the path for the last two through Termux and the
  real Pi RPC server.
- Model metadata refreshes independently of pi-ai releases: the user-requested provider refresh
  also fetches models.dev's public catalogue and uses it to fill context/output limits, cost,
  modalities, the reasoning flag and the model's explicit effort ladder. The result is cached in
  SQLite with an ETag and restored offline; curated pi-ai values stay authoritative, a failed or
  aborted refresh keeps the previous overlay, and no per-provider metadata is hand-written.
- Bump the bundled pi-ai catalogue to 1.5.2 (new models and one more provider) and declare the
  `pi-mcp` dependency the MCP client always needed, so a clean install still resolves it.
- The sandbox runtimes answer with structure and honesty: a structured failure report — phase
  (boot / install / execution), the interpreter's own error type and message, and the user-code
  line when a frame proves one — instead of a Pyodide/WebAssembly traceback blob or a JS stack
  exposing worker internals; the full internal trace rides in the result details as debugging
  material. Both tools now render verified output records (path, bytes, SHA-256 checked against
  the file system) in one identical `[outputs]` format regardless of interpreter. A
  `sandbox_capabilities` tool reports what the sandboxes support and where their limits sit
  (interpreter versions, package purity, the egress allowlist, size and timeout caps), assembled
  from the enforced constants so the report cannot drift from enforcement. Lockfiles record the
  runtime beside the dependencies (Pyodide and the WebView version), and a plain package name
  reuses the last good lock's pin with no network round trip; explicit versions bypass the lock.
- Python joins the JS sandbox, the same way: `py_resolve` pins an exact PyPI version (pure-wheel
  verdict included — py_search has no analogue because PyPI retired its search endpoint), and
  `py_run` boots Pyodide (CPython on WebAssembly, pinned at v0.26.2 from jsDelivr) in the SAME
  isolated Worker — no app bridge, declared inputs as memoryviews and outputs through the shared
  `piWrite`, an async body, and every resolved package hashed into `.pi-py/lock.json`. micropip
  installs pure-Python wheels from PyPI; numpy, pandas and friends ship inside Pyodide itself;
  cold-start stays per run on purpose (the spawn-and-die guarantee comes first).
- `js_run` gains workspace modules: the agent writes reusable `.mjs` files into the workspace and
  declares them, and the run body reaches them as `piModules` — real ESM that may import other
  declared modules with relative specifiers. The sandbox serves them under a per-run token URL with
  no bridge access, refuses undeclared ones by name, and hashes each loaded module into
  `.pi-js/lock.json` so reused code is auditable across runs. The body can key a module by the path
  exactly as declared (URL files keep their real directory, aliases replace only the basename) and
  also by its resolved absolute path; the tool descriptions now teach the one-shot/reuse patterns
  with working examples.

## 1.1.0 — 2026-10-18

- Update application version to 1.1.0 (version code 2).
- Add a left-edge workspace file drawer: browse the bound workspace with breadcrumbs and a
  per-folder filter, preview Markdown, code, text and images inline, attach any file to the prompt,
  copy its absolute path, or hand it to another app through a read-only FileProvider grant.
- Bind sessions to workspaces: each bound folder now owns its durable conversation store and its
  remembered session, so switching workspace no longer resumes or lists another workspace's
  conversations. The first workspace opened after upgrading adopts the old shared database once;
  switching workspace also clears the previous workspace's transcript, queue, tree, session list,
  staged attachments and file drawer.
- Rework assistant markdown rendering: nested and task lists, grouped quotes, aligned tables,
  strikethrough, bare-URL links, hard breaks and escapes are now parsed; code blocks gained syntax
  colouring, a copy action, horizontal scrolling and long-block collapsing.
- Refresh the README with real device screenshots, current capabilities, build steps, and security notes.
- Expand the architecture guide with the current native-host and runtime boundaries.
- Improve settings search and persist model preferences and provider catalogs across launches.
- Refine provider setup and provider/model preferences in settings.
- Improve Markdown correctness, accessibility and incremental rendering while assistant output streams;
  add targeted rendering tests and document QA coverage.
- Add focused regression coverage for workspace identity, session stores, file browsing and attachment UI.

## 1.0.0 — 2026-10-18

- First public release of Pi Mobile for Android.
- Kotlin and Jetpack Compose app hosting Pi Durable in an app-owned WebView.
- Native Android workspace, shell, persistence, provider and integration surfaces.
- Signed APK and SHA-256 checksum published on GitHub Releases.
