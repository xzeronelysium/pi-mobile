# Changelog

Notable changes to pi-bot are documented here. Entries are grouped by release; dates use `YYYY-MM-DD`.

## Unreleased

- Conversations can run independently: switching teammates keeps turns running, retains per-chat
  drafts, and routes completion and approval events without changing another chat's state.
- Refined the empty team screen and floating navigation with clearer proportions and a more
  prominent first action.
- Provider discovery applies fresh model metadata before listing, queues sign-in refreshes that
  overlap another refresh, and uses the same reasoning-effort capabilities for the picker and
  runtime. New models with unknown reasoning options no longer inherit another model's levels.
- Added a restrained editorial palette and serif name treatment across the roster and chat header.
- Refined the team and chat surfaces with softer neutral glass, matching teammate initials,
  quieter edges, and a separate add action below the roster.
- Teammate handoffs refuse a busy conversation and withdraw an input that remains queued, instead
  of leaving the calling bot waiting indefinitely for a run that did not start.
- Teammate messages, handoffs and scheduled runs carry their origin into the timeline and appear
  as compact event cards instead of looking like messages typed by the person.
- Bots are instructed to answer concisely and skip routine process narration. The timeline hides
  routine tool and thinking steps and interim bot messages, showing only each completed turn's
  final answer; failures remain visible.
- Conversations use blue outgoing bubbles with white text, a centered contact avatar, and compact
  previews for long messages that expand on request. Short outgoing bubbles fit their contents.
- The team screen and shared surfaces use a layered, cool-toned glass treatment, with a centered
  mark, an add row in the roster and floating navigation.
- The team screen now shows its activity summary and offers a direct add button when a roster
  exists. Startup has its own state, and activity labels sit beneath each teammate's job so names
  have more room on narrow screens.
- The chat is iMessage to the edge: blue outgoing bubbles and grey incoming bubbles with tails,
  grouped runs with tight spacing, a typing bubble while a reply's first token is on its way, a
  glass navigation bar with one round chevron and no wordmark beside it, a glass composer with a
  circular plus and send, and a glass More sheet. The team screen opens on the centred mark — a
  Didone pi in warm ivory, hairline crossbar and tapered stems, with no container — instead of the
  word "Team".
- The whole interface is now in the platform's own idiom: a 34 pt large title over a grouped,
  inset card list; a navigation bar with a blue back label, a centred title and one action; blue
  outgoing chat bubbles against plain assistant prose; a filled composer with a circular send and
  a stop while a reply runs; iOS alerts in place of Material dialogs; grouped settings sheets that
  hug their content; green switches; and system blue, green, orange and red for selection, work,
  attention and destruction. Type is the system sans face throughout — monospace remains only for
  code and machine output. The terminal look is gone.
- Ease-of-use pass on the two screens. A chat has a back control in its header instead of only an
  unselected bottom tab; the schedule band is always present, so a bot with no jobs offers its first
  schedule in one tap rather than three through About; a running reply can be stopped even with text
  already typed; a bot can be archived from About (its chat and folder are kept, and MORE already
  restores it); and a settings row that flips a switch shows its state instead of a chevron.
- The screen and the wire now agree on the model. The model, effort and footnote the chat shows come
  from one answer — the open bot's own model while the catalog offers it, otherwise the app's
  selection — and that same answer is what a turn is sent with. Before, a bot whose model the catalog
  no longer listed showed one model and ran another, and the effort picker offered levels for a model
  that was not the one about to run.
- A roster row always answers a tap. Stepping back into the chat that is currently working is now a
  plain navigation, and opening a different bot while a reply is running says so instead of doing
  nothing.
- Floating layers take a soft corner and the MORE sheet rises and settles instead of appearing at
  once; the page grid stays square, and both follow the system's reduced-motion setting.
- Removed state and helpers nothing on screen used: the typed API-key draft and `setKey`, and five
  helpers only their tests called. A local command that ran no longer raises a notice.
- Simplified the product to two screens. **Team** is the roster; **Agent** is one teammate's
  timeline, with the next scheduled run in a band above it and every schedule reachable from About.
  The Chat tab and the global Jobs screen are gone; jobs are the teammate's clock. The agent's MORE
  sheet is three routes (About, Model, Settings), the home's is three (New bot, Model, Settings), and
  the settings index is Model, Effort, Stay on and Advanced.
- First run is onboarding: with no model the empty roster offers the model picker; once a model is
  selected it offers the first teammate. A new bot is a name and a job; instructions and approval
  are depth on About. New bots default to `auto` (reads and edits free, execution and the network
  ask) instead of `full`.
- The core runtime is now files, shell, fetch, the WebView browser, search, memory, `ask_human`,
  the job clock, direct bot-to-bot teamwork (`message_bot`, `delegate_bot`, `delegate_parallel`,
  `broadcast`, `team_status`, `spawn_subagent`) and roster growth (`create_bot`), with Chief of
  Staff guidance. Script sandboxes, Lightpanda, flows, MCP, `update_self` and skill authoring sit
  behind one Settings → Advanced → Power tools switch, off by default. The app passes
  `advancedTools` on `init`; the runtime uninstalls the pack before the harness opens and the
  team/autonomy sections render a core version that never names a missing tool. Added runtime tests
  for the core/power split and the core sections.
- Bots no longer use the person as a middleman: teammates contact and delegate to each other
  directly, and a bot asked to grow the team can create the new teammate itself. The core prompt
  says both, and the autonomy rules share one set of clauses between core and Advanced so the two
  cannot drift. Fixed the autonomy section reading the power flag at creation time, which had kept
  the core rules from rendering in the app.
- Fixed every turn failing with `Cannot read properties of undefined (reading 'includes')` when the
  selected model came from live discovery. Discovered and restored catalog rows now inherit the
  model fields pi-ai needs (endpoint, input modalities, cost, limits, compat) from the provider's
  chat template, instead of being a bare `{provider, id, api}` row.
- Removed the queue and context panels, the in-chat teammate switcher, archive/hide, image and
  classifier operations, the model visibility checklist (search, connect and select remain), and
  the Workspace sheet's template/extension/MCP entries from the main surface. The dead data layer
  went with them: the session drawer/list, entry tree, usage and queue projections, and export are
  gone from the Kotlin client and their reducers/tests deleted; the runtime still emits those
  frames, and the client ignores them without turning them into unknown-event log lines. The old
  `docs/images/jobs.png` capture is removed.
- Rebuilt the UI around one visual system: a single palette, type scale and spacing scale in
  `theme/`, shared components in `theme/Components.kt` (`PiScreenFrame`, `PiSheetHandle`,
  `PiEmptyState`, `PiInlineError`, `PiLiveRule`, `piPressable`), one sheet handle, one press
  treatment, and 56 dp targets with non-colour selected states across every screen.
- Renamed the product to **pi-bot** and replaced the supplied mark with `pi_bot_mark.xml`
  (monochrome in-app, gold launcher, white notification silhouette). Regenerated every
  `docs/images/*` capture from the current build.
- Localised all UI text into `res/values/strings.xml` (250 strings + 1 plural) with `@StringRes`
  for enum and back labels. The `checkDesign` Gradle task enforces the visual invariant with one
  automated check in place of prose design docs.
- Production cleanup: removed unused imports and resources, duplicate component definitions, dead
  tokens and a redundant `LiveRule` alias; switched boxed state to primitive state; added proper
  plurals; zero lint errors. Verified with 586 unit tests, lint, compile and assemble.

- Refactored the always-on and jobs layer for a smaller, single-source surface. The runtime has one
  construction path and its ready/busy state is derived instead of mirrored; the activity, the
  service and the daemon share one job file through a store whose read-modify-write is serialized
  and whose writes report failure; the service has one start helper and one teardown path, with the
  API-24 dead branch and an unused runtime flag gone. The job editor is its own file beside the bot
  editor and both use one shared text field; the interval floor the agent's tools enforce now
  matches the host (15 minutes); jobs summary wording lives in one pure helper used by the home,
  the notification and the tests; and `nextLabel` names the day for intervals that are days away
  instead of always saying "tomorrow".
- The team can schedule its own work. `schedule_job` saves a job that sends a prompt to a teammate
  (the current bot by default) daily at a time or every N minutes; `list_jobs` shows what is
  scheduled with its next and last run; `cancel_job` removes one by id or name. Jobs live in the
  same app-level `jobs.json` the Jobs screen edits, so agent-created and hand-created work are one
  list, and each scheduled turn still runs at the bot's own approval level. Scheduling is a write
  in the approval policy: free at full and edits-not-shell, a card at ask-first. The tools ride
  every request as their own section, and the autonomy rules now say when to schedule instead of
  doing one-off work.
- Always on, with jobs. A foreground service now owns the one durable runtime, so Pi keeps running
  with the screen off and comes back after a reboot; the Activity attaches to that same runtime
  instead of opening its own, and the service notification carries the next run and a Stop action.
  A job is a bot, a prompt and a clock — `Daily · HH:mm` or `Every N` — stored app-level in
  `jobs.json` and run by the service through the bot's own conversation, model, instructions,
  memory and approval level. Due jobs wait while the app is on screen and run when it is not; a
  hardware wake-up (AlarmManager, exact when permitted) is the backup for doze, a partial wake lock
  covers the turn, and the conversation the reader left is restored afterwards. A job paused on a
  tool its bot may not run alone becomes an Allow once / Deny notification instead of bypassing the
  gate. The Jobs screen lists, creates, pauses and runs them, with the always-on switch and the
  battery-exemption hint; the home gains one quiet band and MORE gains an entry. New unit tests
  cover the schedule arithmetic, the job file and the editor.
- The whole app was reviewed and refactored for clarity and upkeep, with no change to what it does.
  Highlights: one colour vocabulary (the theme's `Pi*` tokens — the eight dead aliases and the two
  parallel names for every colour are gone, and nothing outside `theme/Color.kt` declares a colour);
  spacing and object sizes each live in the file that owns their kind (`PiSpace` for rhythm and
  block sizes, `PiGeometry` for glyphs, avatars and bars), with the unused tokens deleted; the
  duplicated dialogs, panel headers and startup notices are each one shared helper (`PiDialog`,
  `PanelHeader`, `requireRuntime`) instead of five or six copies; the transcript's code-fence state
  is projected instead of written during composition; the MORE footnote prints the app's real
  version rather than a stale `0.1.0`; the settings index no longer lists the same sheet twice
  ("Integrations" and "Workspace" both opened "Workspace & resources"); and the phone-first
  marketplace — its screen, catalog, side-loads, share/import plumbing, seed asset, FileProvider
  and the `core-ktx` dependency it required — is gone. Bots, skills in `.pi-skills`, the command
  catalog and MCP in Settings are untouched.
- Build hygiene: the four dependencies the code was already using transitively (Compose foundation
  and runtime, `core-ktx`, `lifecycle-runtime-ktx`) are declared, `kotlinOptions` is replaced with
  the `kotlin.compilerOptions` DSL for Gradle 9, the AGP-8 defaults that were spelled out twice are
  dropped, an ignored `windowSoftInputMode` on `<application>` and a ProGuard rule for `java.lang.Process`
  (a boot-classpath class R8 never touches) are removed, and `targetSdk = 33` now says in the file
  why it is deliberately below `compileSdk`.
- Fixed: a failed bind of a workspace folder now says the persisted grant was refused (it used to be
  swallowed, so the folder silently reverted on the next launch). A `sql.close` from the agent's
  runtime now drops the closed database handle, so the next query opens a fresh one instead of
  failing against a closed connection. A sandbox page that failed to load is rebuilt instead of
  being reused, which used to burn a whole run's timeout on every later call. A timed-out native
  browser run is killed by `close()` and its script file is deleted on every path, not just the
  success path. The device id the ChatGPT sign-in sends is committed synchronously, as its own
  contract already claimed.
- Removed dead code the app no longer reaches: the session-drawer presentation helpers (search,
  relative time, age bands), the composer's old chevron menu state, the HTML export constant the
  runtime never offered, and unused repository accessors. `SessionListReducer`,
  `SettingsUiReducer`, `BotList` and `SessionDialogsReducer` are now only what the current screens
  read.
- Build hygiene: the four dependencies the code was already using transitively (Compose foundation
  and runtime, `core-ktx`, `lifecycle-runtime-ktx`) are declared, `kotlinOptions` is replaced with
  the `kotlin.compilerOptions` DSL for Gradle 9, the AGP-8 defaults that were spelled out twice are
  dropped, an ignored `windowSoftInputMode` on `<application>` and a ProGuard rule for `java.lang.Process`
  (a boot-classpath class R8 never touches) are removed, and `targetSdk = 33` now says in the file
  why it is deliberately below `compileSdk`.
- Fixed: a failed bind of a workspace folder now says the persisted grant was refused (it used to be
  swallowed, so the folder silently reverted on the next launch). A `sql.close` from the agent's
  runtime now drops the closed database handle, so the next query opens a fresh one instead of
  failing against a closed connection. A sandbox page that failed to load is rebuilt instead of
  being reused, which used to burn a whole run's timeout on every later call. A timed-out native
  browser run is killed by `close()` and its script file is deleted on every path, not just the
  success path. The device id the ChatGPT sign-in sends is committed synchronously, as its own
  contract already claimed.
- Removed dead code the app no longer reaches: the session-drawer presentation helpers (search,
  relative time, age bands), the composer's old chevron menu state, the HTML export constant the
  runtime never offered, and unused repository accessors. `SessionListReducer`,
  `SettingsUiReducer`, `BotList` and `SessionDialogsReducer` are now only what the current screens
  read.
- Every provider is dynamically discovered now, not just Radius. Each static built-in catalog keeps
  its curated rows, and a per-provider refresh unions in whatever the account's list endpoint
  serves that the frozen catalog lacks (OpenAI-compatible `GET /models` with an origin fallback,
  plus dedicated shapes for Anthropic, Google and OpenRouter; providers with no listable endpoint
  union the models.dev ids instead) — so a model that launches after the pi-ai bump appears on its
  own. Discovered rows reuse the provider's own most common chat API and gain context, price and
  effort metadata through the existing models.dev overlay; obvious non-chat ids (audio, embedding,
  image, realtime) are skipped, discoveries persist per provider and restore offline, and a failed
  refresh keeps what already worked. Discovery runs itself: a background refresh on sign-in and
  whenever the picker reads a stale catalog (15-minute throttle), and the app re-reads the catalogs
  when the refresh lands — no manual refresh, re-login or restart needed. Manual refresh still
  works and resets the throttle.
- The agent's browser no longer loses pages it clicked into. `browser_click` used to run
  `element.click()` in the page: a script click carries no user activation, so WebView recorded the
  navigation it started as a history entry the back button refuses to visit — `copyBackForwardList`
  listed the page while `canGoBack()` said there was nothing to go back to, and `browser_back` either
  skipped over it or reported a fabricated "No page to go back to". Clicks (and Enter on a form
  control, which now taps the form's submit control) are dispatched as trusted touch input at the
  element's measured centre — scaled by the page's own `devicePixelRatio` and corrected for the
  visual viewport's scroll offset, which is what puts the tap on the element on a phone-width
  viewport. A target with no visible box, or one a cookie wall or modal covers, is refused with the
  reason (what covers it) instead of being script-clicked behind it. `browser_back`/`browser_forward` decide from the back/forward list rather than
  `canGoBack()`, and only resolve when the entry they targeted is the current one. The browser's
  operations are also serialized: a model that issues a read and a click in one round used to race
  them on the single shared WebView, which is how a submit could report "still on the form" after
  the POST had already gone through. A link or submit now waits for a navigation that has to commit
  (rather than the 800 ms toggle window) before answering. `BrowserHostDeviceTest` covers both
  regressions on a real WebView: back after a click returns to the clicked page, and back after an
  Enter submit returns to the filled form.

- Skill invocations no longer invalidate the provider's prompt cache. The invoking turn used to
  select the skill as a durable prompt *section*: one `pi.system` entry added it for the turn and a
  removal patch took it away on the next one, and every system-prompt change makes the provider
  re-read the prompt from the system block onward — so each skill invocation re-wrote the whole
  conversation as cache writes, twice. Measured end to end through the real send path with the
  provider's own cache order (tools → system → messages): a later turn after a skill invocation
  read back only 15–24% of what it sent, where ordinary turns read back ~97%. Skills are now
  prompt *expansions*, the CLI's own mechanism and the one `UserMessagePresentation.kt` was built
  to parse: the invocation is expanded into the turn's prompt inside a `<skill name="…"
  location="…">` block (transcript shows the badge and the user's words; older raw-invocation
  entries still badge correctly), the system prompt is never rewritten, and every request after a
  skill turn reads back the full previous prompt. Later turns now measure 96–97% per request and
  climb past 98% as the conversation grows — the only misses left are the turn's own new text,
  which does not exist yet to be cached. Also on the send path: the agent document is re-pointed
  only when the model or effort actually changed, instead of a durable `configure` checkpoint on
  every message. `host-cache.test.mjs` locks the contract: byte-identical tools and system prompt
  across every request, append-only transcript, ≥90% per later turn and ≥90% session-wide.
- The usage footer reports the session's cache hit rate next to the context share —
  `↑12k ↓3k R500 $0.123 45.2%/200k cache 92%` on the dock, `12k · 45% · cache 92%` in MORE —
  computed from the ledger as cache reads over `input + cacheRead + cacheWrite` (the prompt size
  every provider's counters add up to); a reported-but-uncached prompt reads as a real `cache 0%`,
  and nothing is shown before any prompt traffic exists.

- Two native browser engines, and neither needs a server. `browser_*` drives a dedicated headless
  WebView — open, read, links, click, fill, press, scroll, back, screenshot, status — keeping one
  page and its cookies between calls. `web_*` drives a bundled Lightpanda 1.0.6 arm64 ELF: a small
  ptrace shim turns Android's fatal `SIGSYS` seccomp traps into `-ENOSYS` so unmodified glibc runs,
  a loopback proxy supplies DNS and CONNECT tunnelling, and one PandaScript runs as one process.
  Both families are gated as network egress. Verified on device: real HTTPS pages read through both
  engines, clicks/submit-navigation, viewport PNG screenshots, and 9 instrumentation tests.
- MCP requests now leave through the app's own Kotlin HTTP client instead of the WebView's `fetch`,
  so a self-hosted server needs no CORS headers for the `https://pi.local` origin. The MCP sheet
  states the remaining cleartext restriction honestly. The bundled engine, the shim, the proxy, the
  AGPL-3.0 source offer and the two tool families are documented in `docs/browser.md` and
  `docs/mcp.md`; stale Termux-era feature claims were removed from the README and architecture doc.
- The app is now Pi Durable, full stop: the Termux relay backend is gone. The "Pi in Termux"
  computer row, its relay chat, the autoconnect that started a Pi process inside Termux, the
  `pi auth login`/`logout` hand-offs, the Pi-backend dialog and every surface that reported on
  the relay have been removed with it — PiBackendActions.kt, chat/PiChat.kt, backend/PiRelayClient.kt
  and backend/TermuxBridge.kt no longer exist, and
  the manifest no longer asks for Termux's RUN_COMMAND permission or package visibility. The
  embedded runtime is the one backend: bots, conversations, the model catalog and provider sign-ins
  all run inside the app, the Model sheet lists only the embedded runtime's sections, and the
  Connect sheet's rows all sign into the app's own vault. The removal was verified on device: the
  home screen has no COMPUTER section, the Model sheet shows the app's own groups, and the relay
  never starts.
- A logout in the app's own vault now shows immediately, everywhere. Two bugs made it look
  like nothing happened: `setKey`/`logout` report the one provider they touched, but the UI
  treated every `auth.state` frame as the full sweep — so one logout replaced the whole
  stored-sign-ins list with a single row and the Connect sheet's "Stored sign-ins" section
  vanished until the next unrelated refresh; and the catalog re-request the logout handler
  fired raced ahead of the credential delete, capturing the pre-logout state — so the Model
  sheet kept listing the logged-out provider's models with no way for the person to tell.
  `AuthState` now carries a `full` flag (sweep vs single-provider update): a sweep still
  replaces the list, a single update merges its row in and re-requests the catalogs **after**
  the change has landed in the store, and the logout handler no longer triggers its own
  losing race. Verified on device: OpenAI and OpenCode Go logged out of the embedded
  runtime's vault in one tap each (the vault file on disk went from three entries to just
  `xai`), the Model sheet dropped both sections the moment the second logout landed, and
  only the Termux live models plus the kept xAI section remain.
- The caches the UI holds about the Termux Pi are refreshed facts, not leftovers. On every
  connect, resume and Connect-sheet open the app now re-asks the backend for everything it
  caches — state, models, thinking levels, conversation, commands — plus one new probe: the
  provider ids Termux's own credential store (`~/.pi/agent/auth.json`) holds **right now**, read
  fresh from disk inside Termux through the RUN_COMMAND channel (the same one that starts the
  relay). That last probe is the fix for the stale-provider bug: a logout done beside the running
  Pi process never showed, because the process serves a cached model snapshot and the app had no
  way to see the store. The Connect sheet now lists "Signed in inside Termux" with a log-out
  button per provider — `pi auth logout` needs no terminal, so it runs in Termux's background, a
  fresh probe confirms the store changed, and the backend restarts itself (quiet chat only) so the
  model list follows. A failed probe is never read as "signed out of everything": a bad or
  missing answer keeps the last known list. Verified on device: the probe answered `xai` fresh
  from the store, and the sheet shows it live. (The probe deliberately avoids the RPC `bash`
  command: on this phone an extension's `user_bash` handler hangs that path entirely — proven by
  an `echo` that never came back, while the same commands answer instantly without extensions.)
- The Termux Pi chat answers, and every way it could silently not answer is now said out loud.
  The send path itself was the first bug: a socket write on the main thread is forbidden on
  Android, so every prompt, model switch and dialog answer died as
  `NetworkOnMainThreadException` before reaching the relay — fixed with one dedicated writer
  thread in the relay client. The second was silence: a send the dead socket refused swallowed the
  draft and looked like "Pi ignored me" — now the draft comes back, the status says the relay is
  gone, and Start is offered. Verified on device across every shape: a direct answer, a thinking
  block plus answer, and the extension-driven run that thinks, calls `bash` and then answers —
  each as transcript rows, with the send accepted, the run's events and the final assistant text
  all visible in the `PiRuntimeConsole` log channel that diagnosed all of this.
- The Termux Pi backend is two-way, and its own surface is mapped: the Model sheet
  lists the models Termux actually has (41 on this phone, per Pi's own `get_available_models`) and
  a tap sends `set_model` — answered by Pi or, when an extension's `model_select` handler hangs the
  switch, said by a 10s watchdog instead of a dead tap. The Pi chat gained new / compact / stop and
  a thinking-level cycle over the ladder the answering model declares, and renders thinking rows,
  tool partials, queue counts, compaction and retry facts, streamed `bash` output and refused
  commands as rows. Opening onto a live session fills the chat from `get_messages` history. The
  backend's own discoveries are mapped too: `get_commands` (extensions, templates, skills — 22
  here) and the model count show in the backend sheet and in Connect. Sign-in is two-way as well:
  searching a provider in Connect offers "Sign <provider> in inside Termux", which opens Termux
  with `pi auth login <provider> --no-browser` as a real interactive session (verified on device —
  Termux front, Pi's own answer in it); the credential lands in Termux's `~/.pi/agent/auth.json`,
  and coming back re-asks the relay what it now offers. Sign-outs and model switches the app makes
  arrive as Pi's own events, so the header is Pi's word, never the app's guess — including the
  session's display name, which now titles the Pi chat when Pi has set one.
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
