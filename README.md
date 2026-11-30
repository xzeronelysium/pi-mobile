# pi-bot

**pi-bot** (the Android client formerly called Pi Mobile) is an actively developed client for
Pi AI, built with Kotlin and Jetpack Compose. It runs Pi Durable in an app-owned WebView and delegates filesystem, shell, networking, and persistence work to Android-native adapters. The phone needs no separate Node.js installation or Linux userland.

> **[Get the latest APK](https://github.com/xzeronelysium/pi-mobile/releases/latest)** · [Architecture](docs/architecture.md) · [Simplification](docs/simplification.md) · [Browser](docs/browser.md) · [MCP](docs/mcp.md) · [Markdown](docs/markdown.md) · [Contributing](CONTRIBUTING.md) · [Support](SUPPORT.md) · MIT licensed

## Features today

- **Bots** — a teammate with a name, a job in plain words, its own model and a folder of its own
  under app-private storage. Creating a bot creates that folder and its conversation; the app opens
  on the roster, and a bot's folder is the working directory its turns run in. Each bot
  carries an approval level — `edits, not shell` (the default: reads and writes free, execution and
  network ask), `full` (every tool live) or `ask first` — enforced by a gate on the tool seam: a
  call that needs a person pauses the run on a card with Deny / Allow once / Always allow, and
  "always" is remembered on the bot. A shared folder (`shared` beside the bot folders) is ensured
  on creation for handoffs.
- **Advanced, only when asked** — the default agent is small: files, shell, one browser, search,
  memory, questions and a clock. Sandboxes, flows, MCP, a second browser, delegation and
  self-management are one switch in Settings → Advanced; off, they are not installed in the
  runtime and the prompt never names them.
- **The team** — the roster, by default, is a set of independent specialists: the person is the
  orchestrator and routes work by opening the teammate it belongs to. `ask_human` pauses a run on a
  question card the person answers in one tap. Delegation, fan-out, broadcast, ephemeral workers
  and the Chief of Staff role are part of the Advanced pack; they are the power version of the same
  roster, not the first-run product.
- **Always on, with jobs** — Pi runs as a foreground service, so the runtime keeps living after the
  app is closed and comes back after a reboot. A job is a bot, a message and a clock — every N
  minutes or daily at a time — and it runs even with the screen off: the bot's own conversation
  opens, the prompt is sent as that bot at its own approval level, and the outcome lands in that
  chat, in a notification, and in the job's own history. Jobs never interrupt you while the app is
  on screen (they wait), they catch up once after the phone slept through a run, and a tool the bot
  may not use alone becomes an Allow/Deny notification instead of a silent escalation. A schedule
  belongs to its teammate: the next run rides above that teammate's timeline, and About → Jobs
  lists, adds, pauses, edits and runs one now. There is no separate global Jobs screen. The team
  can schedule itself too: `schedule_job`, `list_jobs` and `cancel_job` let a bot put its own
  recurring work on the clock, and an agent-created job lands on the same teammate. Scheduling is a
  write in the approval policy; each scheduled run then uses that bot's own level.
- **Memory and skills, always on** — every bot keeps persistent memory (`NOTES.md` dated lines via
  `remember` plus `MEMORY.md` standing facts, both read back every turn and searchable with
  `recall_memory`) and the app-owned skill catalog selects itself (listed every turn, auto-expanded
  on the send path, no `/skill` required). Skill authoring (`create/revise_skill` and the read
  tools) is part of Advanced. The core autonomous rules ride every turn: act within policy, keep
  memory, use skills, put recurring work on the clock, and ask the person only when blocked.
- **Two screens** — the front door is the roster, the shape dusk bot and OpenBot use. A teammate
  opens its own timeline: chat, runs, approvals and the next scheduled turn in one place. There is
  no separate Chat tab and no separate Jobs screen.
- **One timeline per teammate** — chat, scheduled runs, approvals and outcomes are one conversation,
  not a session drawer and a separate chat.
- **File-aware workspace** — attach files and use the app's Android workspace tools.
- **Provider connections** — API-key setup and supported OAuth flows, depending on provider and device capabilities.
- **Pi Durable runtime** — the app's one backend: Pi Durable in an app-owned WebView, with bots,
  conversations, the model catalogue and every provider sign-in in the app's own vault. No second
  process or separate installation is needed. See [docs/architecture.md](docs/architecture.md).
- **Android-native runtime** — Kotlin file and SQLite adapters, bounded shell execution and streaming through Android's `/system/bin/sh` (`mksh`), and provider networking.
- **One browser, one web path** — a headless WebView a bot can open, read, click, fill and screenshot (`browser_*`), plus keyless search and `fetch_url`. The bundled Lightpanda 1.0.6 (`web_read`/`web_run`) is part of Advanced; see [docs/browser.md](docs/browser.md).
- **Federated web search** — keyless `web_search` (general) and `web_news` (fresh items) fan DuckDuckGo, Bing, Mojeek and Wikipedia out together and merge ranked, de-duplicated hits with instant answers and related searches. Optional Tavily/Serper/Brave keys upgrade ranking when supplied. Hits open in `fetch_url` / `browser_open` / `web_read`; see [docs/search.md](docs/search.md).
- **Agent tools and integrations** — the core is files, shell, fetch, one browser and search. The
  Advanced pack adds script execution, isolated browser JavaScript and Python packages, HTTP MCP
  (see [docs/mcp.md](docs/mcp.md)), app resources and durable workflows.

Capabilities vary by provider and environment. Consult the app's capability report and source; upstream Pi features are not automatically available on Android. This independent project is not affiliated with or endorsed by Pi, Nous Research, or connected providers.

## Architecture

```text
              PiService (foreground, always-on) ── JobDaemon ── JobAlarms
                        │                          │
Jetpack Compose UI      │ events / requests        │ jobs.json
      │                 ▼                          ▼
      └──────► RuntimeOwner ── DurableRuntime ── NativeRuntimeHost (WebView)
                                                         │
                                                    Pi Durable
                                                         │ AndroidNative bridge
                              ┌──────────────┬───────────┴───────────┐
                              ▼              ▼                       ▼
                       NativeFileSystem  NativeShell            NativeStorage
                              │              │                       │
                        workspace I/O   /system/bin/sh            SQLite
```

The UI and the service attach to the same `RuntimeOwner`; there is exactly one runtime, so a job
and a person can never open two WebViews on the same database. See
[docs/architecture.md](docs/architecture.md) for the always-on and jobs design.

Runtime source lives in `runtime/src`; esbuild generates the JavaScript asset at `app/src/main/assets/native-runtime/runtime.js`. No Node binary or separate shell is bundled. See [docs/architecture.md](docs/architecture.md) for component and security details.

## Screenshots

Real captures from v1.2.0 running on a phone. The app opens on the team roster; a bot is one job
and one chat. The unreleased tree removes the Chat tab and the global Jobs screen — the captures
below predate that change. The visual rules live in `app/src/main/java/dev/pi/mobile/theme/` and are
enforced by `./gradlew :app:checkDesign`.

<p align="center">
  <img src="docs/images/overview.jpg" alt="pi-bot: team roster, a bot's chat, and the settings sheet" width="900">
</p>

<details>
  <summary>Every screen</summary>
  <p align="center">
    <img src="docs/images/home.png" alt="Team roster" width="240">
    <img src="docs/images/chat-home.png" alt="A bot's chat, empty" width="240">
    <img src="docs/images/sessions.png" alt="Team MORE sheet" width="240">
  </p>
  <p align="center">
    <img src="docs/images/settings.png" alt="Settings sheet" width="240">
    <img src="docs/images/model-setup.png" alt="Model picker" width="240">
  </p>
  <p align="center">
    <img src="docs/images/provider-connect.png" alt="Provider sign-in" width="240">
  </p>
</details>

Status-bar details were cropped from the composite. The individual captures show a demo bot and no provider credentials.

## Download

Get the latest signed APK from [GitHub Releases](https://github.com/xzeronelysium/pi-mobile/releases/latest). Each release includes a SHA-256 checksum; verify it before installing. Keep the release signing keystore backed up securely so future updates remain installable.

> This is an early project under active development. Back up important workspace data and do not assume desktop Pi features are all available on Android.

## Build from source

### Requirements

- Android SDK with API 36 platform/build tools
- JDK 17
- Node.js 22+ and npm for runtime development and tests

Set `ANDROID_HOME` or add the SDK location in a local `local.properties` file (not committed).

```sh
# Android unit tests and debug APK (from repository root)
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleDebug

# JavaScript runtime tests and bundle
cd runtime
npm ci
npm test
npm run build
```

The runtime build regenerates the asset under `app/src/main/assets/native-runtime/`. Commit the generated asset whenever runtime source or dependencies change. The runtime suite tests functionality and checks that the shipped bundle matches a fresh build. To test on a connected emulator or Android phone:

```sh
./gradlew :app:connectedDebugAndroidTest
```

### Signed release build

Gradle reads these environment variables for release signing: `ANDROID_KEYSTORE_FILE`, `ANDROID_KEY_ALIAS`, `ANDROID_KEYSTORE_PASSWORD`, and `ANDROID_KEY_PASSWORD`. Keep the keystore and passwords out of Git; do not put secrets directly in shell history. Once they are set securely:

```sh
./gradlew :app:assembleRelease
```

The APK is created at `app/build/outputs/apk/release/app-release.apk`. Update `versionName` and increment `versionCode` for each release. Follow [the release guide](docs/releasing.md), then verify the assets on GitHub. See [CHANGELOG.md](CHANGELOG.md) for release history.

## Security and permissions

- **Broad storage permission:** the app declares `MANAGE_EXTERNAL_STORAGE` for workspace access. This is sensitive and subject to Android/Google Play policy. Review it before granting access; Play distribution may require a policy-compliant alternative.
- **Shell is not a sandbox:** commands run through Android's `/system/bin/sh` using the app's UID. File tools apply workspace path rules, but those rules do not confine the shell process.
- **JavaScript packages are untrusted:** `js_run` executes package code in a separate WebView Worker without the Android bridge and exposes only declared input/output paths. Declared workspace modules (`piModules`) are served into that same Worker as code with no more trust than the run itself; the host hashes each into `.pi-js/lock.json`. This limits access; it does not make arbitrary packages trustworthy.
- **Python runs on the same terms:** `py_run` boots Pyodide (CPython compiled to WebAssembly) in that same bridge-less Worker; `py_resolve` pins exact PyPI versions and `micropip` installs pure-Python wheels, hashed into `.pi-py/lock.json`. Native C-extension wheels do not install; prebuilt packages (numpy, pandas, pillow) ship with Pyodide.
- **Model metadata:** provider refreshes also fetch the public models.dev catalogue (no credentials) to fill in context, price, modality and effort details for known models; the mapped result is cached in the app database, and a failed fetch keeps the previous cache. Providers also discover their own new models live: signing in, or opening the picker on a stale catalog, refreshes that provider's list in the background (config-keyed, throttled), and the picker re-reads when it lands — a newly launched model appears without a manual refresh.
- **Credential handling:** provider credentials use Android Keystore-backed protection. Never commit credentials, signing keys, `local.properties`, or private user data.

See [NOTICE](NOTICE) for third-party notices and licensing. The project is available under the [MIT License](LICENSE). For questions, see [SUPPORT.md](SUPPORT.md); for private vulnerability reports, see [SECURITY.md](SECURITY.md).
