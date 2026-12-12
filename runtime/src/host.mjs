// The app-facing Pi native host.
//
// This factory is the one public entry point (`index.mjs` hands it to the WebView). It owns the
// long-lived services that cannot be rebuilt per call — the SQLite facade, the durable harness, the
// model collection and the tool registry — and composes the domain surfaces below it:
//
//   state.mjs      the open conversation, its durable event stream and transcript projection
//   providers.mjs  model catalog, credentials, sign-in and the one-shot operations
//   sessions.mjs   transcript reads, send, session switching, queue/usage/export
//   commands.mjs   app-owned skills and templates
//   mcp.mjs        configured MCP servers over Streamable HTTP
//   flows.mjs      the flow catalogue, authored specs and their runs
//
// Keeping those apart means a change to, say, sign-in never has to be reviewed against session
// switching, and the line-level diffs stay small enough to test.

import { Harness, ToolTask, createRegistry, defineExtension, hook } from '@earendil-works/pi-durable';
import { SqliteStorage } from '@earendil-works/pi-durable/storage/sqlite';
import { createModels } from '@earendil-works/pi-ai/models';
import { BACKGROUND_CONTEXT } from '@earendil-works/chord/context';
import { createEditTool, createReadTool, createWriteTool } from '@earendil-works/pi-durable/tools';
import { createSqliteDatabase } from './sqlite.mjs';
import { createAndroidExecutionEnv } from './env.mjs';
import { createCredentialStore } from './credentials.mjs';
import { createModelsStore } from './models-store.mjs';
import { createBridgeFetch, withBridgeFetch } from './fetch.mjs';
import { createFetchTools } from './fetch-tool.mjs';
import { createBrowserTools } from './browser-tool.mjs';
import { createLightpandaTools } from './lightpanda-tool.mjs';
import { createSearchTools } from './search-tool.mjs';
import { createAndroidShellTools } from './shell-tool.mjs';
import { createJsTools } from './js-tools.mjs';
import { createPyTools } from './py-tools.mjs';
import { createSandboxInfo } from './sandbox-info.mjs';
import { createRunScriptTools } from './run-script-tool.mjs';
import { installProviders, installModelMetadata, setCatalogOverlay, getCatalogOverlay, updateProviderCatalog } from './providers.mjs';
import { createCatalogStore } from './catalog-store.mjs';
import { createCatalogSync } from './catalog-sync.mjs';
import { installLiveDiscovery } from './live-catalog.mjs';
import { installOAuthFlows } from './oauth-flows.mjs';
import { createMcpManager } from './mcp.mjs';
import { message } from './host/util.mjs';
import { createHostState } from './host/state.mjs';
import { createProviderSurface } from './host/providers.mjs';
import { createSessionSurface } from './host/sessions.mjs';
import { createCommandSurface } from './host/commands.mjs';
import { createBotSurface } from './host/bots.mjs';
import { createApprovalGate } from './host/approvals.mjs';
import { createTeamSurface } from './host/team.mjs';
import { createJobsExtension } from './jobs.mjs';
import { APPROVAL_EXTENSION_NAME } from './approval.mjs';
import { createMcpSurface } from './host/mcp.mjs';

import { createFlowSurface } from './host/flows.mjs';
import { skillsSection } from './skills.mjs';
import { autonomySection } from './autonomy.mjs';

const context = BACKGROUND_CONTEXT;

/** Extensions that exist only when the person turns the power pack on. */
const ADVANCED_EXTENSION_NAMES = Object.freeze([
  'team-advanced',
  'js-sandbox',
  'py-sandbox',
  'sandbox-info',
  'scripts',
  'lightpanda',
  'flows',
]);

export function createPiNative(bridge, options = {}) {
  let opening;
  let closed = false;
  /**
   * The power pack. True by default so a plain host (and every existing test) keeps the full
   * registry; the app passes `advancedTools: false` on init, and the pack is uninstalled before
   * the harness opens. The sections read the same flag so the prompt never names a missing tool.
   */
  let advancedTools = true;
  // Automatic discovery: every provider refreshes itself once a credential exists (live list
  // endpoint where one is known, models.dev union otherwise), on sign-in and whenever the picker
  // reads a stale catalog — never only on a manual tap. Tests pass `autoRefresh: false` to keep
  // network access explicit.
  const autoRefresh = options.autoRefresh !== false;
  const autoRefreshIntervalMs = Number.isFinite(options.autoRefreshIntervalMs) && options.autoRefreshIntervalMs > 0
    ? options.autoRefreshIntervalMs
    : 15 * 60 * 1000;

  // Static OAuth flow registration; without it the providers' lazy loaders cannot resolve in a
  // WebView (no module loader for the bundler-opaque dynamic import).
  installOAuthFlows();
  const credentials = createCredentialStore(bridge.call);
  const database = createSqliteDatabase(bridge.call);
  // Provider HTTP is performed in Kotlin (`fetch.mjs`): the WebView's own fetch leaves from
  // `https://pi.local`, which no provider grants via CORS, so it is refused before a model call.
  // The wrapped collection carries the transport explicitly on every operation pi-durable dispatches
  // (stream, deferred, images, classify); the installed ambient fetch covers the paths that take no
  // option at all (OAuth token refresh, dynamic model listing, the Google SDK).
  const transport = options.fetch ?? createBridgeFetch(bridge);
  const models = withBridgeFetch(createModels({
    credentials,
    modelsStore: createModelsStore(database),
    authContext: { env: async () => undefined, fileExists: async () => false },
  }), transport);
  const catalog = installProviders(models);
  // Every static provider becomes dynamic (live list endpoint or models.dev union); the persisted
  // rows restore offline in `init()` and refresh on the same path `radius` already uses.
  installLiveDiscovery(models, { transport, getOverlay: getCatalogOverlay });
  installModelMetadata(models);
  // Provider model rows stay pi-ai's (that catalogue is what can actually run); models.dev supplies
  // the metadata those rows lack and the explicit effort ladder. The cache is restored offline in
  // `init()`; the network is touched by the explicit refresh and, when enabled, by automatic
  // discovery (sign-in and stale-catalog background refreshes — configured providers only).
  const catalogSync = createCatalogSync({
    transport,
    store: createCatalogStore(database),
    providerIds: catalog.map(row => row.id),
  });

  const registry = createRegistry();
  // The team surface needs the harness before `init()` opens it, so it takes the same lazy
  // accessor every other long-lived service gets.
  const harnessOf = () => state.harness;
  // The upstream file tools (read/write/edit) touch files only through the conversation's
  // ExecutionEnv, which is the Android bridge. The upstream `bash` tool is deliberately NOT
  // installed: Android's `/system/bin/sh` is mksh, not bash, and the app's own tool is the native
  // `shell` below (honest name, host-owned timeout, bounded streaming).
  registry.install(defineExtension({
    name: 'coding-tools',
    tools: [createReadTool(), createWriteTool(), createEditTool()],
  }));
  const shellLimits = () => bridge.call('shell.capabilities');
  // The agent's handle on Android's native shell. The tool is called `shell`, not `bash`, and its
  // limits/timeout come from the Kotlin host (`backend/ShellLimits.kt`) through the reader.
  registry.install(createAndroidShellTools({ shellLimits }));

  const hostState = createHostState({ bridge, context });
  const { state, requireOpen, switchGuard, conversationIdOf, historyFrame, restartEvents, activate, emitConversations, resumeRequested } = hostState;

  // One parent definition of the dependencies every child surface shares. Children take them
  // by shorthand, so no nested factory can drift into its own bridge call or workspace accessor.
  const call = bridge.call;
  const workspaceRoot = () => state.workspaceRoot;

  // The agent's own way to fetch. The harness could previously only reach the network through
  // `/system/bin/curl`, which is a firmware binary (LG ships it; AOSP's base set does not), so a
  // device without it left the agent with no network at all. The tool drives the same Kotlin HTTP
  // client the provider calls use, so fetching is portable and involves no ambient fetch and no
  // CORS. `workspaceRoot` is read per call: the tool is installed before `init()` knows it.
  registry.install(createFetchTools({ transport, call, workspaceRoot }));
  // Browser engine one: a page it can open, read, click and photograph, driven by the app's own
  // headless WebView (`backend/NativeBrowserHost.kt`). Its verbs mirror Lightpanda's, so the same
  // instructions work for the bundled engine installed just below. `workspaceRoot` is read per call
  // for the screenshot default path.
  registry.install(createBrowserTools({ call, workspaceRoot }));
  // The bundled headless engine, behind the same bridge: one PandaScript per call, no MCP server.
  // On a device/ABI without the arm64 binary `web_status` says so, and the WebView tools above
  // remain the default browser.
  registry.install(createLightpandaTools({ call }));
  // Federated keyless discovery: web_search + web_news over the same Kotlin HTTP transport the
  // provider calls and fetch_url use. No API key required; optional Tavily/Serper/Brave keys
  // upgrade ranking when supplied. Results feed straight into fetch_url / browser_open.
  registry.install(createSearchTools({ transport }));
  // The autonomous JS package path: search npm/cdnjs, resolve an exact browser ESM package, and run
  // it in the Kotlin-side sandbox (no app bridge). The registry is the source; there is no
  // hand-curated catalog. `workspaceRoot` is read per call for the same reason as the fetch tool's.
  registry.install(createJsTools({
    transport,
    call,
    workspaceRoot,
  }));
  // The autonomous Python package path, the mirror image of the JS one: resolve a known PyPI name
  // to an exact pinned version, then run Python in the SAME Kotlin-side sandbox Worker (no app
  // bridge) on Pyodide. No PyPI search endpoint exists, so there is no py_search — discovery is
  // model knowledge, taught in the tool descriptions. `workspaceRoot` is read per call as above.
  registry.install(createPyTools({
    transport,
    call,
    workspaceRoot,
  }));
  // The capability report, one read-only tool: what both sandboxes support and where their limits
  // sit, assembled from the constants the tools enforce. The model reads it before choosing a
  // package instead of discovering the limits through failures.
  registry.install(createSandboxInfo());
  // The agent's own way to run a script it wrote. Android will not let an app process execute a file
  // in app storage (SELinux W^X since Android 10: `Permission denied`) and the workspace is mounted
  // `noexec`, so the agent's `./tool.sh` cannot work; `/system/bin/sh <script>` can, in both places,
  // because a script is data to the interpreter. The tool builds that ARGV itself and sends it
  // through the same `shell.exec` op. `workspaceRoot` is read per call for the same reason as the
  // fetch tool's: the tool is installed before `init()` knows it.
  registry.install(createRunScriptTools({
    call,
    workspaceRoot,
    // The shell's limits are the host's, not this side's: `shell.capabilities` answers with the cap
    // and the timeout window `shell.exec` really applies (`backend/ShellLimits.kt`), so the tool
    // reports what the host will do instead of a second copy that can drift from it.
    shellLimits,
  }));

  // The agent's own handle on flows. A flow is data it writes into its workspace
  // (`<workspace>/.pi-flows/<name>.json`, compiled by `flow-spec.mjs`), so authoring needs no new
  // authority — what it needs is to find one, run it, answer a paused step and read a thread back.
  // These four tools are that surface; they reach the SAME runner the host built, so a spec run here
  // is resumable through `resumeFlow` exactly like a shipped flow. Both accessors are read per call,
  // because neither the workspace nor its specs exist until `init()`.
  const flowSurface = createFlowSurface({
    bridge,
    context,
    requireOpen,
    workspaceRoot,
    transport,
    flows: options.flows,
  });
  flowSurface.install(registry);

  const commandSurface = createCommandSurface({
    bridge,
    requireOpen,
    workspaceRoot,
  });
  const providerSurface = createProviderSurface({
    bridge, models, credentials, catalog, catalogSync, requireOpen, autoRefresh, autoRefreshIntervalMs,
  });
  const mcp = createMcpManager({
    call,
    emit: bridge.emit,
    registry,
    // Reach MCP servers from the app's own socket (`fetch.mjs`), not the WebView's. The page's
    // origin is `https://pi.local`; a server that does not answer that Origin with CORS headers
    // would be refused before `initialize` — which is most self-hosted servers, Lightpanda's
    // included. The transport also gives every MCP call the same timeouts and byte limits.
    fetch: transport,
    report: error => bridge.emit({ type: 'error', operation: 'mcp', message: message(error) }),
  });
  const mcpSurface = createMcpSurface({ bridge, mcp });
  const sessionSurface = createSessionSurface({
    bridge,
    models,
    context,
    state,
    requireOpen,
    switchGuard,
    conversationIdOf,
    historyFrame,
    activate,
    emitConversations,
    credentials,
    providerOf: providerSurface.providerOf,
    defaultModelId: providerSurface.defaultModelId,
    skills: commandSurface.skills,
  });

  const botSurface = createBotSurface({
    bridge,
    context,
    state,
    requireOpen,
    activate,
    historyFrame,
    emitConversations,
  });

  // Shared by the team, jobs and autonomy children: one roster reader and one live power-pack flag.
  const readBots = async () => (await botSurface.read()).bots;
  const advanced = () => advancedTools;

  // The team: a bot's teammates, its notes and its cards to the person. Installed before the
  // approval gate so the gate classifies its tools like any other (a delegation runs a turn —
  // spend; a note is a write; a question is free, because a bot must never be blocked from asking).
  // The surface also owns persistent memory (NOTES.md + MEMORY.md) and its recall tool, so memory
  // stays active without any one bot having to ask for it.
  //
  // OpenBot parity: the same surface carries self-management (`update_self`), roster growth
  // (`create_bot`) and the local skill library (`list/read/create/revise_skill`). Creation and
  // self-edits reuse the bot surface so the registry, folder, thread and agent document stay in
  // agreement; skill writes re-read the workspace library so the next turn sees them.
  const teamSurface = createTeamSurface({
    bridge,
    context,
    harnessOf,
    claimPeer: id => {
      if (state.active.has(id)) return false;
      state.active.add(id);
      return true;
    },
    releasePeer: id => state.active.delete(id),
    // The surfaces take a list of bots, not the stored registry document (`{bots: [...]}`).
    readBots,
    manageBots: {
      createBot: config => botSurface.api.createBotRecord(config),
      updateBot: config => botSurface.api.updateBot(config),
    },
    skillFiles: {
      workspaceRoot,
      call,
      refreshed: () => commandSurface.commands().catch(() => undefined),
    },
    advanced,
  });

  // The team extension: the tools above and one section. Selected by the default (every
  // non-skill) selection, so an ordinary session gets the tools and the `team` section renders
  // nothing for it — the roster stays the bots' own. Installed here because the extension carries
  // the surface's own tools and section, which exist once the surface does. True multi-agent
  // Teamwork is core: one-to-one (message_bot, delegate_bot), one-to-many
  // (delegate_parallel, broadcast), introspection (team_status) and ephemeral workers
  // (spawn_subagent) let bots route work between themselves without the person relaying.
  registry.install(defineExtension({
    name: 'team',
    tools: teamSurface.coreTools,
    sections: [teamSurface.section],
  }));
  // The power pack of the team: self-management, roster growth and skill authoring.
  // Uninstalled at init when the person has not turned Advanced on.
  registry.install(defineExtension({
    name: 'team-advanced',
    tools: teamSurface.advancedTools,
  }));

  // Scheduled work the team can own: a job is a prompt on a clock, run by the app's always-on
  // service through the bot's own conversation. The tools live beside the team's because they use
  // the same roster to decide whose job it is; the jobs module owns the wording and validation.
  registry.install(createJobsExtension({
    call,
    readBots,
  }));

  // Automatic skill selection, always active: the app-owned skill catalog rides every request as
  // its own section, so the model follows the matching skill without waiting to be told. An
  // explicit `/skill` invocation still wins on the send path (sessions.mjs auto-expands too).
  registry.install(defineExtension({
    name: 'skills-auto',
    sections: [skillsSection({ listSkills: commandSurface.skills })],
  }));

  // OpenBot-style autonomous capabilities, always active: the standing rules for acting without
  // being told, keeping memory, using skills, working through the team, and asking the person
  // only when blocked. Rendered for bot chats and ordinary sessions alike.
  registry.install(defineExtension({
    name: 'autonomy',
    sections: [autonomySection({
      readBots,
      advanced,
    })],
  }));

  // The approval gate: the one seam that sees every tool, whatever installed it. Installed after the
  // bot surface because the level it enforces is a field on a bot's record, and selected by the
  // default (every installed extension), so no conversation has to opt in to being gated. Its cards
  // mark the conversation waiting-on-you, which is the roster's honest state for a paused run.
  registry.install(defineExtension({
    name: APPROVAL_EXTENSION_NAME,
    hooks: [hook(ToolTask, {
      beforeTool: createApprovalGate({
        bridge,
        read: botSurface.read,
        rememberTool: (id, tool) => botSurface.api.rememberTool(id, tool),
        markWaiting: (conversationId, waiting) => {
          teamSurface.markWaiting(conversationId, waiting);
          void teamSurface.emitRoster().catch(() => {});
        },
      }).beforeTool,
    })],
  }));

  const probeShell = async () => {
    const shell = await bridge.call('shell.exec', { command: 'printf native-shell-ok', timeoutMs: 2000, requestId: 'capability-probe' });
    if (shell?.exitCode !== 0 || shell.stdout !== 'native-shell-ok') throw new Error('Shell capability probe failed');
    return { shell };
  };

  function init(options = {}) {
    if (opening) return opening;
    opening = (async () => {
      // The app decides the default; a host that was not told keeps the full registry so existing
      // callers and tests do not lose tools. The uninstall happens before Harness.open, so every
      // request resolves against exactly what remains.
      advancedTools = options.advancedTools !== false;
      if (!advancedTools) {
        const dropped = new Set(ADVANCED_EXTENSION_NAMES);
        for (const extension of registry.snapshot().installed()) {
          if (dropped.has(extension.name) || extension.name.startsWith('mcp:')) registry.uninstall(extension);
        }
      }
      // One database facade for the whole host, shared with the durable storage: the app has ONE
      // SQLite connection and ONE serial database thread (`sql.begin` refuses a second transaction),
      // so a flow checkpoint and a durable commit have to be ordered through the same queue.
      const storage = await SqliteStorage.open(database);
      await credentials.load();
      // Restore the cached models.dev overlay before any ready/picker event. Offline by design:
      // a cold start shows the last good metadata, and only the explicit refresh reaches the net.
      try {
        const cached = await catalogSync.restore();
        setCatalogOverlay(cached.overlay);
      } catch (error) {
        bridge.emit({ type: 'error', operation: 'models.catalog', message: message(error) });
      }
      // Restore provider-owned catalogs before any ready/picker event, without network or auth
      // refresh. Upstream reports per-provider storage failures without hiding other providers.
      const restored = await models.refresh({ allowNetwork: false });
      for (const [provider, error] of restored.errors) {
        bridge.emit({ type: 'error', operation: 'models.restore', provider, message: message(error) });
      }
      updateProviderCatalog(models, catalog);
      // One environment per harness; the conversation's cwd resolves against its root.
      const env = createAndroidExecutionEnv({
        call,
        cwd: typeof options.workspace === 'string' && options.workspace ? options.workspace : '/',
        subscribe: bridge.subscribe,
      });
      state.workspaceRoot = typeof options.workspace === 'string' && options.workspace ? options.workspace : '/';
      // The app's own bot folders. Every bot works in one directory under this root, so a bot's home
      // is app-private no matter which workspace (project folder) the app is bound to, and the
      // Kotlin router grants that root its own reach. Empty when the host was not told, and then a
      // bot simply records no folder instead of inventing one.
      state.botsRoot = typeof options.botsRoot === 'string' && options.botsRoot ? options.botsRoot : '';
      // The flow layer: superstep scheduling with one checkpoint per boundary, in the same
      // database. The store is kept so the runner can be rebuilt when the workspace's spec set
      // changes. `refresh` compiles `<workspace>/.pi-flows/*.json` into the SAME registry the runner
      // resolves `resumeFlow` by name from, then builds the runner — so an agent-authored spec is
      // runnable, `flows()`-listed, and resumable exactly like a shipped one. A broken spec is
      // reported as an error frame and skipped, never thrown here: one bad file must not fail the
      // launch or hide the specs beside it.
      if (advancedTools) await flowSurface.init(database);
      state.harness = await Harness.open(storage, {
        models,
        registry,
        // Every installed extension is selected by default. Skills are not extensions any more —
        // a skill's instructions expand into the invoking turn's prompt (`skills.mjs`) — so the
        // selection needs no skill filter. Read at each resolution, never copied.
        settings: {
          get extensions() { return registry.snapshot().installed(); },
          retry: { enabled: false },
          compaction: { enabled: false },
          stream: { transport: 'sse', maxRetries: 0 },
        },
        onReport: error => bridge.emit({ type: 'error', message: String(error) }),
        // The harness asks for the environment of the conversation it is about to run, carrying that
        // conversation's own `pi.agent` cwd — which is where a bot's folder arrives. One env object is
        // kept for the whole host because its shell request ids are minted per instance (`s1`, `s2`…),
        // so a second env would answer for the first one's runs; the cwd is therefore set on the one
        // env before every run, and reset to the workspace when a conversation asks for none, so one
        // bot's folder can never leak into another conversation's turn.
        env: ({ cwd } = {}) => {
          env.cwd = typeof cwd === 'string' && cwd ? cwd : state.workspaceRoot;
          return env;
        },
      }, context);
      state.conversation = await state.harness.root(context);
      // A conversation the reader was in when the app last ran is the one to start on — while it
      // still exists. A recorded id that names nothing is never resurrected: the root is the honest
      // default, so a stale preference can neither fail a launch nor reopen something that is gone.
      const resumed = await resumeRequested(options.conversationId);
      if (resumed) state.conversation = resumed;
      const existing = await state.conversation.entries({ order: 'descending' }, 1, undefined, context);
      const probe = await state.conversation.commit(tx => tx.appendEntry(state.conversation.id, { kind: 'app.native.probe', data: { runtime: 'pi-durable', version: '1.1.0' } }), context);
      const verified = await storage.entry(state.conversation.id, probe.id, context);
      if (!verified || verified.entry.kind !== probe.kind) throw new Error('Persistent probe readback failed');
      const shell = options.probeShell ? (await probeShell()).shell : undefined;
      const auth = await providerSurface.api.authState({ quiet: true });
      const value = { ready: true, conversationId: state.conversation.id, providers: catalog, auth, probe: verified.entry, previousProbe: existing.items.find(e => e.kind === 'app.native.probe'), ...(shell ? { shell } : {}) };
      await restartEvents(state.conversation.id);
      bridge.emit({ type: 'ready', ...value, value });
      // The pickers read app-owned files and an app-owned server store. Neither is fatal: a
      // missing skills directory means no skills yet, and a store that was never written is empty.
      await commandSurface.commands().catch(error => bridge.emit({ type: 'error', operation: 'commands', message: message(error) }));
      await mcpSurface.mcpState().catch(error => bridge.emit({ type: 'error', operation: 'mcp', message: message(error) }));
      // The roster is part of the launch, not a screen the reader has to open to fill it.
      await teamSurface.emitRoster().catch(error => bridge.emit({ type: 'error', operation: 'bots', message: message(error) }));
      return value;
    })().catch(error => { bridge.emit({ type: 'error', operation: 'init', message: message(error) }); throw error; });
    return opening;
  }

  /**
   * Release what only this runtime can release.
   *
   * The Kotlin host evaluates this on its teardown path (`NativeRuntimeHost.close()` →
   * `RuntimeTeardown`), with a bounded drain window before the WebView is destroyed under it. It is
   * idempotent — a second close is a no-op — and each resource is released independently, so one
   * failure cannot leave the MCP connections, the event stream and the harness all running. A
   * failure is reported as an `error` frame rather than thrown: this call must not reject while the
   * app is tearing the runtime down, and it must not stop the remaining steps from running either.
   */
  async function close() {
    if (closed) return;
    closed = true;
    const failures = [];
    const step = async (label, run) => {
      try { await run(); } catch (error) { failures.push(`${label}: ${message(error)}`); }
    };
    await step('mcp', () => mcpSurface.close());
    if (state.events) { await step('events', () => state.events.stop()); state.events = undefined; }
    if (state.harness) { await step('harness', () => state.harness.close(context)); }
    state.conversation = undefined;
    if (failures.length > 0) bridge.emit({ type: 'error', operation: 'close', message: failures.join('; ') });
  }

  return {
    probe: probeShell,
    ...providerSurface.api,
    init,
    ...sessionSurface.api,
    ...botSurface.api,
    // The one roster push with activity: the TEAM section and every ask settle route through here.
    bots: () => teamSurface.emitRoster(),
    commands: commandSurface.commands,
    ...mcpSurface,
    ...flowSurface.api,
    close,
  };
}
