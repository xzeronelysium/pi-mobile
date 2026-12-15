# Architecture

Pi Mobile pairs a native Android UI with the Pi Durable JavaScript runtime. Kotlin owns the app lifecycle and platform access; the packaged runtime runs in an app-owned WebView.

## System map

```text
Jetpack Compose UI            PiService (always-on foreground service)
      │ events and requests         │ schedules and runs
      ▼                             ▼
              RuntimeOwner ──── JobDaemon
                    │
                    ▼
DurableRuntime ── NativeRuntimeHost (WebView)
                         │
                    Pi Durable
                         │ AndroidNative bridge
          ┌──────────────┼──────────────┐
          ▼              ▼              ▼
   NativeFileSystem  NativeShell  NativeStorage
          │              │              │
    workspace I/O    /system/bin/sh   SQLite
```

## Components

- **Android UI** — Kotlin and Jetpack Compose under `app/src/main/java/dev/pi/mobile`.
- **Runtime source** — JavaScript modules under `runtime/src`.
- **Runtime bundle** — esbuild produces `app/src/main/assets/native-runtime/runtime.js`, which the app loads locally. The APK includes the generated bundle and the isolated JavaScript sandbox assets.
- **Model metadata** — pi-ai ships the runnable provider/model catalogue and its API wiring. `catalog-sync.mjs` refreshes the metadata pi-ai does not own (context/output limits, cost, modalities, reasoning and the explicit effort ladder) from models.dev on the user-requested provider refresh; `catalog-store.mjs` caches the overlay in SQLite with its ETag, and `providers.mjs` projects it into the picker rows without replacing curated pi-ai values.
- **WebView host** — `NativeRuntimeHost` loads the runtime; `DurableRuntime` exposes the UI-facing operations and typed events.
- **Platform adapters** — Kotlin implements workspace file operations, bounded shell execution and streaming, HTTP transport, SQLite-backed storage, credential protection, and lifecycle cleanup.
- **Workspace store** — sessions are workspace-bound: each resolved workspace owns a durable SQLite database named from its canonical-path digest, and the app remembers the last conversation separately for each one. Switching workspace opens that workspace's store instead of reusing an app-wide session list.

## Bots

A bot is an identity that owns a conversation, not a conversation with a name. Its record is
`{id, name, role, instructions, model, approvalMode, folder, threadId}` (`runtime/src/bots.mjs`), and
it is stored in the app's own JSON store behind the `bots.read` / `bots.write` bridge ops — **not** in
a table in the durable database, because that database is per workspace (`WorkspaceIdentity.databaseName`): a bot must not disappear because the person pointed the app at a different project
folder.

The two halves therefore meet in one place, `runtime/src/host/bots.mjs`:

- **The conversation.** `openBot` resolves the bot's `threadId` in the current store; when it is
  absent (first visit to a workspace) a conversation is created for the bot and the id recorded back.
  Its agent document carries the bot's `instructions`, its model and its `cwd`.
- **The computer.** `pi.agent.cwd` is the bot's folder, `<filesDir>/bots/<botId>`. Pi Durable builds
  each turn's environment from that field (its `buildEnv` reads `AgentDoc.cwd` and calls
  `HarnessOptions.env`), and the host's env builder hands the resulting directory to `NativeIoRouter`, whose allowed roots are the bound
  workspace, the app-private fallback and the bot root. So a bot's files are app-private by default,
  reachable with no permission, and a shared folder remains an explicit grant rather than the place a
  bot starts. The folder is created before the record is written, and the id is generated rather than
  derived from the name, so renaming a bot cannot move its files.

The roster, the create/edit dialog and the "which bot is open" mark are Kotlin state
(`chat/BotList.kt`, `chat/BotDialog.kt`, `chat/BotSurface.kt`), driven by the `bots` frame. Which row
is current is derived from the session surface (`SessionList.currentId`), never from the record: a bot
does not know whether it is on screen.

## Always on and jobs

The runtime is owned by the process, not by a screen. `RuntimeOwner` (`backend/RuntimeOwner.kt`)
holds the one `DurableRuntime`, fans its typed events out to attachable listeners and remembers the
state a late reader needs (`ready`, whether a turn is active, the open conversation). The Activity
attaches in `startRuntime` and detaches in `onDestroy`; `PiService` (`service/PiService.kt`) sets
`serviceHosted`, opens the runtime for the bound workspace when nobody else has, and keeps the
process alive under a persistent notification. There is deliberately one runtime: two WebViews on
the same per-workspace SQLite database would be a corruption, not a feature.

Three entry points start the service, all of them system-allowed: the app when the always-on switch
is on (the default), `PiBootReceiver` after `BOOT_COMPLETED` / `MY_PACKAGE_REPLACED`, and
`JobAlarmReceiver` for the next due job. `JobAlarms` keeps one `AlarmManager` wake-up for the
soonest job — exact when the system permits it, `setAndAllowWhileIdle` otherwise.

A job (`jobs/JobModels.kt`) is `{id, name, botId, prompt, schedule, enabled, last run}` stored in
the app-private `jobs.json` (`jobs/JobStore.kt`), not in a workspace database, for the same reason a
bot is app-level. `JobSchedule` is pure `Calendar` arithmetic (minSdk 24, no desugaring): an
interval counts from the later of creation and the last run, a daily job anchors to today's target
time, and a missed run is due once rather than once per missed window.

`JobDaemon` (`jobs/JobDaemon.kt`) is the only thing that runs a job. It waits for `ready`, opens the
bot's own conversation (`openBot`), waits for the `session` frame that proves the switch, sends the
prompt through the bridge (`send`), and waits for the durable turn to settle. Conversations run
independently — one turn per conversation — but a job still gets the device to itself: the daemon
never starts a job beside a live turn, so it never races a person. A due job is
deferred while `RuntimeOwner` says the UI is visible, which is what "runs when you leave" means.
After a scheduled run the pre-job conversation is restored when no screen is attached; a `Run now`
keeps the bot on screen. While a run is in flight the service's ongoing line says what is running, a
partial wake lock covers the turn, and a bounded timeout turns a hung run into a recorded failure
rather than a forever-busy service.

Approvals are the bot's. The gate reads the bot record on every call, so a job inherits exactly the
level a typed turn would; when a scheduled run pauses on a card with the screen off, the daemon
posts it on the approvals channel with Allow once and Deny, and the gate's own ten-minute timeout
refuses an unanswered card. A question card gets a notification that opens the app; both are
dismissed when the gate settles.

The agent can schedule its own work (`runtime/src/jobs.mjs`): `schedule_job` resolves the bot from
the conversation (or a named teammate), validates one schedule, and calls the `jobs.save` bridge op
(`NativeRuntimeHost.dispatchIo`), which writes the same `jobs.json` and re-arms `JobAlarms`.
`list_jobs` and `cancel_job` are the read and remove halves. The store is the same one the person's
screen edits, so an agent-created job cannot take a different path or skip a check; the approval
policy classifies scheduling as a write, which means `ask first` bots get a card and `full`/`auto`
bots do not.

## The browser

A bot drives a real browser: `runtime/src/browser-tool.mjs` (ten verbs) over `browser.*` bridge ops,
onto `backend/NativeBrowserHost.kt` — one headless WebView of its own, with no `AndroidNative`
bridge, no file/content access, http(s) navigations only, and one page reused across calls. The
engine is the device's own Chromium. A second, bundled engine — Lightpanda 1.0.6 for arm64 — is
driven as native tools by `backend/NativeLightpanda.kt`: a ptrace shim turns Android's fatal
`SIGSYS` seccomp traps into `-ENOSYS`, and `NativeBrowserProxy.kt` supplies DNS through a loopback
tunnel. Verbs, limits, licences and the security posture are in [browser.md](browser.md).

## Web search

Discovery before fetching: `runtime/src/search-tool.mjs` (`web_search`, `web_news`)
fans keyless DuckDuckGo, Bing, Mojeek and Wikipedia out together over the same
bridge transport and merges ranked, de-duplicated hits with instant answers and
suggestions. Optional Tavily/Serper/Brave keys upgrade ranking. Verbs, filters,
limits and the security posture are in [search.md](search.md).

## MCP

MCP servers are Streamable HTTP endpoints, reached from the **app's own socket**: the manager
(`runtime/src/mcp.mjs`) is handed the same bridge-backed fetch the provider calls use
(`runtime/src/fetch.mjs`), so a server never has to answer the runtime page's `https://pi.local`
origin with CORS headers. Configuration is app-side (`mcp.servers` / `mcp.save`), one extension per
server, tools named `mcp__<server>__<tool>`. `https` is required because Android refuses cleartext
for this app; a TLS tunnel or reverse proxy in front of a plaintext server is the normal setup. The
recipe for a Lightpanda browser server, and its limits, are in [mcp.md](mcp.md).

## Approvals

`approvalMode` is one of `ask` (only reads are free), `auto` (the default: reads and file writes
free; execution and the network ask) and `full` (every tool live). It is enforced by
`runtime/src/approval.mjs` through one `beforeTool` hook installed
on Pi Durable's tool task — the only seam every tool passes through, the app's own and an MCP
server's alike. A tool the classification does not know is `unknown`, which the two safer levels ask
about; it is never assumed to be a read.

A call that needs a person is held, not polled: `beforeTool` awaits a bridge call (`approval.ask`)
that the Kotlin host keeps open exactly like a sign-in prompt, so the tool round is paused while the
run stays on its own line. The card carries the tool and one summary line — never the whole argument
object, because a command can contain a token. Three answers: deny, allow once, always allow; the
last is written onto the bot's record (`alwaysAllow`) so a restart cannot re-ask what a person already
answered. Ten minutes without an answer is a refusal, so a phone in a pocket cannot hold a run open.

## The team

A bot is not alone: the same registry that names it gives it teammates, and the default team works
as a team. The core team surface is `ask_human`, `remember`, `recall_memory`, the bot-to-bot tools
and `create_bot` (`runtime/src/team.mjs` + `runtime/src/host/team.mjs`), built on one capability this
engine already had: a tool inside one conversation's turn can submit to another conversation and
await its full agent turn — verified against the real engine before a line of it was written. The
person no longer routes work between independent specialists, and a bot can grow the roster itself;
bots reach each other directly.

The multi-agent tools, including the Chief of Staff (CoS) role:

- **Chief of Staff** — a bot flagged `isChiefOfStaff` (or whose role names it) orchestrates: it
  splits a goal into self-contained pieces, fans them out, and synthesizes the answers. The `team`
  section renders its orchestration guidance (`COS_GUIDANCE`) and names the fan-out tools in both
  core and Advanced. The flag lives on the record (`bots.mjs`); it is no longer offered in the
  create dialog and is not a roster badge, so the default UI stays a plain roster.
- **`message_bot`** — ask a teammate a question; their own turn runs, their reply returns as-is.
  A teammate that is already working refuses the request, and an input that would stay queued is
  withdrawn, so the caller gets an error instead of waiting on a turn that never started.
- **`delegate_bot`** — hand a piece of work over. The brief must stand on its own (at least the
  eighty characters of figures, names, links and constraints the work needs) and is refused when it
  is too thin, because the delegatee cannot see the delegator's conversation. The delegation lands
  as the delegatee's own turn — so it runs at the DELEGATEE's approval level, with the delegatee's
  own tools, cwd and model, gated by the same approval hook as everything else.
- **`delegate_parallel`** — hand two to four independent pieces to their teammates at once. Each
  runs its own turn concurrently and the answers return together, named per teammate. The CoS
  fans work out this way instead of serially.
- **`broadcast`** — ask every teammate the same self-contained question at once; replies return
  together, named per teammate. For polls, checks and standups.
- **`team_status`** — list who exists and what each one does (read-only, no turn runs). Check it
  before promising work to anyone.
- **`spawn_subagent`** — run a self-contained piece on an ephemeral subagent: a full agent turn
  on a throwaway conversation with no roster entry, inheriting the requester's folder, then its
  answer returns verbatim. OpenBot-style autonomy for pieces no roster bot covers.
- **`update_self`** — change your own settings mid-turn: name, avatar, role, instructions, model,
  approval level, or Chief of Staff flag. Only what you pass changes; `model: null` clears back to
  the app default. Runs at your own approval level, so a more permissive change asks the person
  first unless you already run at full access.
- **`create_bot`** — create a teammate from inside a turn, with its own folder and conversation:
  name required, role and instructions self-contained, immediately reachable with `message_bot` /
  `delegate_bot`. Same 24-bot cap and folder-then-thread-then-record order as the UI path, but no
  screen switch. `full` creates directly; `auto` / `ask` ask the person first — the approval
  setting is the gate.
- **`list_local_skills` / `read_local_skill`** — read the app-owned `.pi-skills` library (free at
  every approval level, like `team_status` and `recall_memory`).
- **`create_skill` / `revise_skill`** — save a reusable workflow as a local skill, or update one.
  Writes `<workspace>/.pi-skills/<name>.md`; a duplicate name is refused in favour of `revise_skill`.
  File writes, so `auto` allows them and `ask` asks first — OpenBot's local-skill authoring without a new authority.
- **`ask_human`** — pause the run on a question card (choices or free text). Held across the
  bridge exactly like an approval; dismissed and timed-out cards are real answers, never implicit
  ones. A bot is never asked for permission to ask — asking costs the person's attention, not the
  phone — so it is classified with the reads.
- **`remember`** — one dated line into the bot's own `NOTES.md`, in its own folder, read back into
  every one of its requests by the `team` section. dusk bot's memory, as a file a person can open
  and edit.
- **`recall_memory`** — search the bot's own `NOTES.md` + `MEMORY.md` without running a turn.
  Read-only, so looking something up costs nothing and disturbs nobody.
- **The `team` section** — renders each bot its identity, its CoS guidance, its notes and
  long-form memory, its teammates and the fan-out tools, and nothing at all for a conversation
  no bot owns: an ordinary session never learns the roster exists.

What is always on, and what is Advanced:

- **Persistent memory always on** (`runtime/src/memory.mjs`): every bot owns `NOTES.md` (dated
  one-liners via `remember`) plus `MEMORY.md` (standing facts a person can edit directly). Both
  are read back into every request; `recall_memory` searches both. Nothing is cached past a
  request, so an edit between turns lands in the next turn.
- **Automatic skill selection always on** (`runtime/src/skills.mjs`): the app-owned skill catalog
  rides every request as the `skills-auto` section, and plain language that clearly matches a
  skill is auto-expanded on the send path (`autoSkillPrompt`) exactly as an explicit `/skill`
  would be. The model is told to follow the matching skill without waiting to be told.
- **Autonomous core rules always on** (`runtime/src/autonomy.mjs`): act within policy, keep
  memory, use skills automatically, put recurring work on the clock with `schedule_job`, work
  through the team directly, grow the roster with `create_bot`, and ask the person only when
  blocked. This is the core section; it names only tools the core registry holds.
- **Advanced only** (`update_self`, skill authoring, flows, sandboxes, MCP, Lightpanda): the same
  primitives exist, but they are installed only when the person turns the power pack on. Teamwork,
  roster growth and CoS/fan-out guidance are core in both modes; the core section never names
  self-management or skill-authoring tools.

The roster's status chips (`working` / `waiting-on-you` / `idle`) come from the harness's own live
task list — the one source that cannot lie — with a held card (an approval or a question) winning
over working. The tools sit in the approval ladder where their cost puts them: delegation,
fan-out, broadcast and subagents with the shell and the sandboxes (each runs a turn, which is
spend), notes with the file writes, questions, team status and memory recall free.

Not built yet, deliberately: rooms (several bots sharing one thread) and an org chart of who may
delegate to whom. Delegation is already safe to leave open because a delegation costs the
delegator's turn and the delegatee's policy; a room is a shared transcript and needs turn-taking
rules this layer does not have yet.

## The front door

The app has two screens. The front door is the contact list; a row is a bot. Opening it shows that
bot's timeline: the name and the job in the header, the next scheduled run, the transcript, and a
message field. Chat and scheduled runs are the same conversation, not two destinations. The model,
the approval level and the schedules live on the bot's About page, and a change there is written
onto the bot, which is what the next turn runs. The model picker opened from the list or from About
is that picker alone: dismissing it closes it, and connecting a provider returns to it.

A first run with no model says so and offers the model picker; once a model is selected, the empty
roster offers "New bot". A new bot starts at `auto` (reads and writes free, execution and network
ask) and needs only a name and a job; its long instructions and approval level are depth on About.
`sendToBot` delivers the message to the embedded runtime on the bot's own model. A message sent while
a turn is in flight is a follow-up, so it waits rather than steering the turn. Bots that are waiting
on a person are listed first. Creating a bot opens its conversation in the same call.

The embedded runtime is the app's **one backend** — there is no second Pi process to connect to.
Background execution is the foreground service's job: a due job opens the bot's own conversation,
runs the turn with the screen off, and restores the conversation the person left (see "Always on and
jobs"). Bot-to-bot messaging and delegation are core, not Advanced: teammates route work between
themselves, and the person is asked only when a tool needs approval.

## Advanced

The default registry is the product: files (`read`/`write`/`edit`), `shell`, `fetch_url`, the
WebView browser, `web_search`/`web_news`, memory (`remember`/`recall_memory`), `ask_human`, the
`schedule_job`/`list_jobs`/`cancel_job` clock, bot-to-bot teamwork (`message_bot`, `delegate_bot`,
`delegate_parallel`, `broadcast`, `team_status`, `spawn_subagent`) and roster growth (`create_bot`).
The power pack — `js_*`, `py_*`, `run_script`, Lightpanda (`web_*`), flows, MCP, `update_self` and
skill authoring — is installed only when Settings → Advanced → Power tools is on.
The app passes `advancedTools` on `init`; the runtime uninstalls the pack before the harness opens,
and the `team`/`autonomy` sections render a core version that never names a missing tool. Off is the
default, so a first run is small and the prompt does not pay for capabilities the person did not ask
for.

No Node.js executable or packaged shell is shipped; the arm64 build bundles only the glibc loader
and libraries its headless browser needs. Commands use Android's `/system/bin/sh` (mksh). Command
availability and permissions therefore vary by device and app/workspace configuration.

## Runtime development

Runtime source lives in `runtime/src`; `runtime/test/build.test.mjs` is the fresh-build check for the shipped bundle. Commands, local checks and instrumentation tests are in [CONTRIBUTING.md](../CONTRIBUTING.md#local-checks).

## Security model and limitations

The JavaScript runtime is not the platform security boundary. File operations pass through Kotlin adapters with workspace/path checks; shell commands run as the app UID and **are not sandboxed**. The app currently requests `MANAGE_EXTERNAL_STORAGE`, a sensitive permission with Android/Google Play policy implications.

Autonomous JavaScript runs in a separate Worker without the `AndroidNative` bridge and only receives declared inputs/outputs. Declared workspace modules are served to that Worker as real ESM under a per-run URL space and carry no bridge access either. Python runs take the same shape on Pyodide: the interpreter boots in that same Worker, `micropip` installs pinned pure-Python packages from PyPI, and neither the interpreter nor the packages can reach the bridge. This narrows access but does not make arbitrary third-party code trustworthy. See the [README security notes](../README.md#security-and-permissions) before installing or using the app with sensitive data.
