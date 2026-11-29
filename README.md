# pi-bot

**pi-bot** (the Android client formerly called Pi Mobile) is an actively developed client for
Pi AI, built with Kotlin and Jetpack Compose. It runs Pi Durable in an app-owned WebView and delegates filesystem, shell, networking, and persistence work to Android-native adapters. The phone needs no separate Node.js installation or Linux userland.

> **[Get the latest APK](https://github.com/xzeronelysium/pi-mobile/releases/latest)** · [Architecture](docs/architecture.md) · [Browser](docs/browser.md) · [MCP](docs/mcp.md) · [Markdown](docs/markdown.md) · [Contributing](CONTRIBUTING.md) · [Support](SUPPORT.md) · MIT licensed

## Features today

- **Bots** — a teammate with a name, a job in plain words, its own model and a folder of its own
  under app-private storage. Creating a bot creates that folder and its conversation; the roster sits
  above the session list, and a bot's folder is the working directory its turns run in. Each bot
  carries an approval level — `full` (the default, every tool live), `edits, not shell` (reads and
  writes free, execution and network ask) or `ask first` — enforced by a gate on the tool seam: a
  call that needs a person pauses the run on a card with Deny / Allow once / Always allow, and
  "always" is remembered on the bot. Bots manage themselves from inside a turn (`update_self`
  rewrites name, avatar, role, instructions, model, approval level, or CoS flag) and grow the roster
  (`create_bot` makes a teammate with its own folder and conversation) — both spend-gated, so `full`
  runs them and tighter levels ask first. A shared folder (`shared` beside the bot folders) is ensured
  on creation for handoffs, matching OpenBot's shared workspace.
- **The team** — true multi-agent teamwork with a Chief of Staff orchestrator: one-to-one
  (`delegate_bot` hands a teammate a standalone brief and the teammate's own turn runs at the
  teammate's policy, `message_bot` asks one a question), one-to-many (`delegate_parallel` fans
  independent pieces out together, `broadcast` asks every teammate at once, `team_status` lists
  who exists), and ephemeral workers (`spawn_subagent` runs a self-contained piece with no roster
  entry). `ask_human` pauses the run on a question card the person answers in one tap. Mark any
  bot Chief of Staff and it splits goals, fans work out, and synthesizes answers. The roster shows
  who is working, who is waiting on you, and who orchestrates.
- **Always on, with jobs** — Pi runs as a foreground service, so the runtime keeps living after the
  app is closed and comes back after a reboot. A job is a bot, a message and a clock — every N
  minutes or daily at a time — and it runs even with the screen off: the bot's own conversation
  opens, the prompt is sent as that bot at its own approval level, and the outcome lands in that
  chat, in a notification, and in the job's own history. Jobs never interrupt you while the app is
  on screen (they wait), they catch up once after the phone slept through a run, and a tool the bot
  may not use alone becomes an Allow/Deny notification instead of a silent escalation. The switch
  lives on the Jobs screen, which is also where you add, pause, edit and run one now. The team can
  schedule itself too: `schedule_job`, `list_jobs` and `cancel_job` let a bot put its own recurring
  work on the clock, and an agent-created job lands in the same Jobs screen. Scheduling is a write
  in the approval policy; each scheduled run then uses that bot's own level.
- **Memory and skills, always on** — every bot keeps persistent memory (`NOTES.md` dated lines via
  `remember` plus `MEMORY.md` standing facts, both read back every turn and searchable with
  `recall_memory`) and the app-owned skill catalog selects itself (listed every turn, auto-expanded
  on the send path, no `/skill` required; `list/read_local_skills` inspect it, `create/revise_skill`
  author it from inside a turn). Autonomous rules ride every turn: act within policy,
  keep memory, use skills, manage yourself, grow the roster when needed, work through the team, and ask the person only when blocked.
- **Home-first navigation** — the front door is a contact list, the shape dusk bot and OpenBot use.
  A bot is one job and one chat.
- **Chat and sessions** — start conversations and revisit session history.
- **File-aware workspace** — attach files and use the app's Android workspace tools.
- **Provider connections** — API-key setup and supported OAuth flows, depending on provider and device capabilities.
- **Pi Durable runtime** — the app's one backend: Pi Durable in an app-owned WebView, with bots,
  conversations, the model catalogue and every provider sign-in in the app's own vault. No second
  process or separate installation is needed. See [docs/architecture.md](docs/architecture.md).
- **Android-native runtime** — Kotlin file and SQLite adapters, bounded shell execution and streaming through Android's `/system/bin/sh` (`mksh`), and provider networking.
- **Two native browser engines** — a headless WebView a bot can open, read, click, fill and screenshot (`browser_*`), and a bundled Lightpanda 1.0.6 driven by `web_read`/`web_run` (`web_*`). Neither needs a server or an MCP connection; see [docs/browser.md](docs/browser.md).
- **Agent tools and integrations** — URL fetching, script execution, browser JavaScript packages in an isolated Worker, HTTP MCP (a remote Lightpanda server included — see [docs/mcp.md](docs/mcp.md)), app resources, and durable workflows.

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

Real captures from the current build (v1.2.0) running on a phone. The app opens on the team roster; a bot is one job and one chat. The visual rules live in `app/src/main/java/dev/pi/mobile/theme/` and are enforced by `./gradlew :app:checkDesign`.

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
    <img src="docs/images/jobs.png" alt="Scheduled jobs" width="240">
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
