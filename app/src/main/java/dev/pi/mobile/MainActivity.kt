package dev.pi.mobile

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import dev.pi.mobile.backend.CapabilityProbe
import dev.pi.mobile.backend.DurableRuntime
import dev.pi.mobile.backend.RuntimeOwner
import dev.pi.mobile.backend.WorkspaceBinding
import dev.pi.mobile.backend.WorkspaceIdentity
import dev.pi.mobile.backend.hasAllFilesAccess
import dev.pi.mobile.backend.workspaceBinding
import dev.pi.mobile.chat.ApprovalState
import dev.pi.mobile.chat.AttachmentController
import dev.pi.mobile.chat.AttachmentLifecycle
import dev.pi.mobile.chat.AuthBrowserHandoff
import dev.pi.mobile.chat.BotChatScreen
import dev.pi.mobile.chat.BotDialog
import dev.pi.mobile.chat.BotDialogReducer
import dev.pi.mobile.chat.BotDialogState
import dev.pi.mobile.chat.BotList
import dev.pi.mobile.chat.BotListReducer
import dev.pi.mobile.chat.BotsHome
import dev.pi.mobile.chat.ChatEntry
import dev.pi.mobile.chat.ChatModelOption
import dev.pi.mobile.chat.CommandCatalog
import dev.pi.mobile.chat.ComposerDockState
import dev.pi.mobile.chat.ComposerDraft
import dev.pi.mobile.chat.ConversationTree
import dev.pi.mobile.chat.DurableEvent
import dev.pi.mobile.chat.HumanAskReducer
import dev.pi.mobile.chat.HumanAskState
import dev.pi.mobile.chat.InboxState
import dev.pi.mobile.chat.JobDialog
import dev.pi.mobile.chat.JobDialogReducer
import dev.pi.mobile.chat.JobDialogState
import dev.pi.mobile.chat.JobsScreen
import dev.pi.mobile.chat.McpState
import dev.pi.mobile.chat.ModelKind
import dev.pi.mobile.chat.NoticeDialog
import dev.pi.mobile.chat.PendingAttachment
import dev.pi.mobile.chat.PickerSheet
import dev.pi.mobile.chat.SessionDialogsReducer
import dev.pi.mobile.chat.SessionList
import dev.pi.mobile.chat.SettingsUiReducer
import dev.pi.mobile.chat.SettingsUiState
import dev.pi.mobile.chat.TranscriptFoldReducer
import dev.pi.mobile.chat.TranscriptFoldState
import dev.pi.mobile.chat.UsageState
import dev.pi.mobile.chat.activeSessionStore
import dev.pi.mobile.chat.settingsStore
import dev.pi.mobile.jobs.AlwaysOn
import dev.pi.mobile.jobs.PiJob
import dev.pi.mobile.service.PiService
import dev.pi.mobile.theme.PiAITheme

/**
 * The durable-native chat screen.
 *
 * The Activity owns the runtime, the workspace and the session's platform services. Its state is
 * shared by the concern-specific files beside it: durable event routing (`ChatEvents.kt`), the
 * session state (`ChatSessions.kt`), the composer and attachments (`ChatComposer.kt`), the model
 * catalog and sign-in (`ChatModels.kt`), the settings sheets (`ChatSheets.kt`), and the screens
 * (`chat/ChatChrome.kt`, `chat/HomeUi.kt`, `chat/BotChat.kt`). [DurableTranscriptReducer] is the
 * reducer behind the transcript.
 *
 * The Activity drives Pi Durable through [DurableRuntime] and renders the transcript rows the host
 * projects (`runtime/src/ui.mjs` → `DurableTranscriptReducer`). All settings chrome — the sheets,
 * their stack and the live sign-in session — is state in [SettingsUiState] with its transitions in
 * [SettingsUiReducer], so every rule the UI depends on is testable off-device.
 *
 * The rest of the surface has the same shape: the composer dock and the queue/context dialogs read
 * [SessionList], [UsageState] and [InboxState] from the host's events, and every decision they make
 * (what is sendable, which section is expanded, where an export lands) lives in a pure reducer
 * under `chat/`.
 *
 * Provider sign-in is real: the `auth.*` events come from pi-ai's own flows running inside the
 * hidden WebView, and the Connect sheet only renders them and answers their prompts.
 */
class MainActivity : ComponentActivity() {
  internal lateinit var binding: WorkspaceBinding
  internal var workspace by mutableStateOf<WorkspaceBinding.Resolved?>(null)
  internal var allFilesAccess by mutableStateOf(false)

  internal var runtime: DurableRuntime? = null
  /** Bumped on every (re)start so events from a closed runtime cannot touch the UI. */
  internal var runtimeEpoch = 0L

  internal var ready by mutableStateOf(false)
  internal var busy by mutableStateOf(false)
  internal var transcript by mutableStateOf<List<ChatEntry>>(emptyList())
  /**
   * Ids of the rows [dispatchSend] staged optimistically (the user's own bubble, shown before the
   * host confirms it). A durable row for the turn replaces them, exactly as a whole-history rebuild
   * already drops them, so an incremental frame never leaves a second copy on screen.
   */
  internal var optimisticRowIds = emptySet<String>()
  internal var draft by mutableStateOf("")
  /** A notice the user must read: an export's path, why nothing was exported, or a failure. */
  internal var noticeDialog by mutableStateOf<String?>(null)

  /** Bumped on every content change so the transcript's sticky auto-follow re-triggers. */
  internal var transcriptFollowEpoch by mutableStateOf(0L)

  /** The composer's staged general files, in chip order. */
  internal var attachments by mutableStateOf<List<PendingAttachment>>(emptyList())

  /** Which folded agent-work runs are open; pruned to the runs actually on screen. */
  internal var transcriptFold by mutableStateOf(TranscriptFoldState())

  /**
   * The exact text and chips that left the composer on the last send, held until the run settles.
   * A failed send restores them only while the composer is still blank and the chips still match;
   * newer input always wins.
   */
  internal var pendingSend by mutableStateOf<ComposerDraft?>(null)

  /** Staged files stay on disk for tools and history; this owns when an idle chip may be deleted. */
  internal val attachmentLifecycle = AttachmentLifecycle()

  /** Picks, staging and the startup sweep; the chips and notice stay Activity state. */
  internal val attachmentController by lazy {
    AttachmentController(
      contentResolver = contentResolver,
      scope = lifecycleScope,
      stagingRoot = ::stagingRoot,
      attachments = { attachments },
      update = { attachments = it },
      notice = { noticeDialog = it },
    )
  }

  /**
   * The general-file picker: any document type, picked through the system UI and staged into the
   * workspace. Registered before `onCreate` returns, as the activity-result API requires.
   */
  internal val attachmentPicker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
    attachmentController.stage(uris)
  }

  /**
   * The notification permission the always-on service needs to be visible. A refusal is not fatal:
   * the service and the jobs still run, and the notice says exactly what is hidden.
   */
  internal val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
    if (granted) {
      // The service may have started its notification while the permission was missing; ask it to
      // draw the current line now that the person can see it.
      PiService.refresh(this)
    } else {
      noticeDialog = "Notifications are off, so Pi's ongoing status and job cards stay hidden. Scheduled jobs still run."
    }
  }

  /**
   * The workspace folder picker: a SAF document tree, whose grant is persisted before it is bound.
   *
   * Binding the tree is what makes the picked directory the real `cwd` the agent's tools run in.
   * Primary shared storage only resolves to a real path when All files access is granted; otherwise
   * [WorkspaceBinding.bindSafTree] falls back to an app-private mirror and the notice says exactly
   * that — no promise of a path Android will not hand over.
   */
  internal val openWorkspaceTree = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
    if (uri == null) return@registerForActivityResult
    val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    // The grant must outlive this process or the folder silently reverts at the next launch, so a
    // refusal is reported rather than swallowed.
    val persisted = runCatching { contentResolver.takePersistableUriPermission(uri, flags) }.isSuccess
    val docId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull()
    if (docId == null) {
      noticeDialog = "Could not read the picked folder."
      return@registerForActivityResult
    }
    val label = docId.substringAfterLast(':').substringAfterLast('/').ifBlank { "folder" }
    binding.bindSafTree(uri.toString(), docId, label).fold(
      onSuccess = { resolved ->
        // `startRuntime` resolves and installs the new workspace; assigning it here would make the
        // reset delete staged chips against the new directory instead of the one they live in.
        noticeDialog = when {
          !persisted ->
            "Folder bound for this session only: Android refused the persistent grant, so it will not survive a restart."
          resolved.kind == WorkspaceBinding.Kind.SAF_MIRROR ->
            "Folder bound as an app-private mirror (no stable path). Enable all files access to use primary storage paths directly."
          else -> "Workspace: ${resolved.root.path}"
        }
        startRuntime()
      },
      onFailure = { error -> noticeDialog = error.message ?: "Could not bind folder" },
    )
  }

  private val preferences by lazy { settingsStore(this) }
  private var settingsState by mutableStateOf(SettingsUiState())
  internal var settings: SettingsUiState
    get() = settingsState
    set(value) {
      preferences.record(value)
      settingsState = value
    }
  internal var providers by mutableStateOf<List<DurableEvent.CatalogProvider>>(emptyList())
  internal var authRows by mutableStateOf<List<DurableEvent.AuthRow>>(emptyList())
  /** Every model the providers list, by kind: the picker's reachable catalog. */
  internal var catalog by mutableStateOf<Map<ModelKind, List<ChatModelOption>>>(emptyMap())
  /** The authenticated subset, by kind: what the picker offers for selection. */
  internal var available by mutableStateOf<Map<ModelKind, List<ChatModelOption>>>(emptyMap())
  internal var operationKind by mutableStateOf(ModelKind.Image)
  internal var operationModels by mutableStateOf<Map<ModelKind, String>>(emptyMap())
  internal var imagePrompt by mutableStateOf("")
  internal var classifyState by mutableStateOf("""{"text":"hello"}""")
  internal var classifyQuestion by mutableStateOf("Is this a greeting?")

  /** The conversation the host is reading, as it reports it; what the roster marks as current. */
  internal var activeConversationId: Long? = null

  /**
   * Where the app was when it was last open. The host resumes it at launch while it still exists, and
   * every `ready`/`session` frame re-records whatever the host actually opened — so a switch is what a
   * later launch comes back to, and a stale record replaces itself with the truth.
   */
  internal val activeSession by lazy { activeSessionStore(this) }
  internal var sessions by mutableStateOf(SessionList())
  /**
   * The roster. Held apart from [sessions] on purpose: a bot is an identity that owns a
   * conversation, and its record lives in the app's own store rather than in this workspace's
   * database — the two lists refresh for different reasons and must not be confused.
   */
  internal var bots by mutableStateOf(BotList())
  /** Archived teammates. Not deleted: MORE lists these so one tap brings a bot back. */
  internal var hiddenBots by mutableStateOf(BotList())
  /**
   * What the team does on a clock: app-level records, like the roster and for the same reason — a
   * job must survive binding a different project folder. The service owns running them; the screen
   * only reads and writes the file.
   */
  internal var jobs by mutableStateOf<List<PiJob>>(emptyList())
  internal var jobDialog by mutableStateOf(JobDialogState())
  internal var alwaysOn by mutableStateOf(true)
  internal var batteryExempt by mutableStateOf(true)
  internal var tree by mutableStateOf(ConversationTree())
  internal var usage by mutableStateOf(UsageState())
  internal var inbox by mutableStateOf(InboxState())
  /** The bot dialog: closed unless a create or edit is on screen. */
  internal var botDialog by mutableStateOf(BotDialogState())
  /** The approval card the run is paused on, if one is waiting. */
  internal var approval by mutableStateOf(ApprovalState())
  /** The question card a bot is waiting on, if one is asking. */
  internal var humanAsk by mutableStateOf(HumanAskState())
  /** The front of the app: the roster home, or the conversation behind it. */
  internal var screen by mutableStateOf(HomeScreen.Home)
  internal var compactInstructions by mutableStateOf("")

  /** The app-owned commands the host discovered: skills (prompt expansions) and templates. */
  internal var commands by mutableStateOf(CommandCatalog(loading = true))

  /** The MCP servers the host has configured, and what each is doing right now. */
  internal var mcp by mutableStateOf(McpState())

  /**
   * What the composer's command surfaces are filtering on: the slash token, the Resources sheet's
   * query and the MCP sheet's tool query. One place, because each sheet is a single field.
   */
  internal var commandQuery by mutableStateOf("")

  /**
   * The generation of the login whose callbacks the UI is still waiting on. Captured from the
   * state `startSignIn` returns; a callback carrying anything else belongs to an abandoned flow.
   */
  internal var authGeneration by mutableStateOf(0L)

  /**
   * The OAuth browser hand-off. A notice carrying a sign-in URL (or a device verification page)
   * opens the OS browser itself — the user is not expected to tap "open in browser". The hand-off
   * dispatches once per login and URL, so a replayed event or a recomposition cannot launch twice.
   */
  internal val authHandoff = AuthBrowserHandoff { url -> openInBrowser(url) }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    // This is a screen launch: a due job must not grab the runtime before the person is even on it.
    RuntimeOwner.setUiVisible(true)
    settingsState = preferences.restore()
    // Edge to edge: transparent system bars and no contrast enforcement, so Compose window
    // insets are the real ones every surface insets against.
    enableEdgeToEdge()
    binding = workspaceBinding(this)
    workspace = binding.resolve()
    setContent {
      PiAITheme {
        // One projection of the roster per frame: the home, the chat header and the switcher must
        // all read the same "who is open" answer.
        val roster = BotListReducer.select(bots, sessions.currentId)
        // The front of the app is the team; a conversation is what a row of it opens.
        when (screen) {
          HomeScreen.Home -> {
            BotsHome(
              bots = roster,
              hidden = hiddenBots,
              ready = ready,
              workspaceLabel = workspaceLabel(workspace),
              jobsLine = if (jobs.isNotEmpty() || alwaysOn) jobsLine() else null,
              onOpenJobs = ::openJobs,
              onOpenBot = { if (openBot(it)) screen = HomeScreen.Chat },
              onNewBot = { newBot() },
              onOpenModels = { settings = SettingsUiReducer.openSheet(settings, PickerSheet.Model) },
              onOpenChat = {
                // Resume the open conversation; if no bot owns the current session, open the first
                // teammate so the Chat tab never lands on an empty "New bot" screen.
                val target = roster.current ?: roster.rows.firstOrNull()
                if (target != null && roster.current == null) openBot(target)
                screen = HomeScreen.Chat
              },
              onOpenSettings = { settings = SettingsUiReducer.openSheet(settings, PickerSheet.Index) },
              onRestore = ::restoreBot,
            )
            noticeDialog?.let { message ->
              NoticeDialog("Notice", message) { noticeDialog = null }
            }
          }
          HomeScreen.Chat -> {
            val openBot = roster.current
            BotChatScreen(
              bot = openBot,
              transcript = transcript,
              fold = transcriptFold,
              followEpoch = transcriptFollowEpoch,
              skills = commands.skills,
              draft = draft,
              busy = busy,
              ready = ready,
              attachments = attachments,
              approval = approval,
              humanAsk = humanAsk,
              notice = noticeDialog,
              dock = ComposerDockState(
                // The bot's own model, so the dock and the record cannot disagree; a bot with no
                // model falls back to the composer's selection, exactly as its first turn would.
                model = openBot?.modelLine?.takeIf { it.isNotBlank() }
                  ?: selectedModel()?.name
                  ?: settings.selectedModel,
                effort = settings.effort,
                usage = usage,
                inbox = inbox,
              ),
              bots = roster,
              hidden = hiddenBots,
              compactInstructions = compactInstructions,
              workspaceLabel = workspaceLabel(workspace),
              onDraft = { draft = it },
              onSend = ::sendToBot,
              onStop = { runtime?.abort() },
              onAttach = { attachmentPicker.launch(arrayOf("*/*")) },
              onRemoveAttachment = ::removeAttachment,
              onToggleWork = { key -> transcriptFold = TranscriptFoldReducer.toggleWork(transcriptFold, key) },
              onToggleTool = { id -> transcript = TranscriptFoldReducer.toggleTool(transcript, id) },
              onOpenAttachment = ::openAttachment,
              onBack = { screen = HomeScreen.Home },
              onEdit = { editBot(it) },
              onHide = {
                archiveBot(it)
                screen = HomeScreen.Home
              },
              onNewBot = { newBot() },
              onRestore = ::restoreBot,
              onSwitchBot = { row ->
                // The switch is a real conversation open: the runtime refuses it while a turn is
                // running, and its own notice explains why rather than silently changing nothing.
                openBot(row)
              },
              onModel = { settings = SettingsUiReducer.openSheet(settings, PickerSheet.Model) },
              onApproval = { row, mode -> setBotApprovalMode(row, mode) },
              onApprove = { always -> answerApproval(approved = true, always = always) },
              onDeny = { answerApproval(approved = false, always = false) },
              onAnswerHuman = { text -> answerHuman(text) },
              onHumanTyped = { humanAsk = HumanAskReducer.setTyped(humanAsk, it) },
              onDeclineHuman = { answerHuman(null) },
              onDismissNotice = { noticeDialog = null },
              onChevron = { settings = SettingsUiReducer.openSheet(settings, PickerSheet.Index) },
              onWithdraw = { id ->
                inbox = SessionDialogsReducer.withdraw(inbox, id)
                runtime?.withdraw(id)
              },
              onRefreshQueue = { requestInbox() },
              onCompactInstructions = { compactInstructions = it },
              onCompact = {
                runtime?.compactSession(SessionDialogsReducer.compactNote(compactInstructions))
                compactInstructions = ""
              },
              onResetContext = { runtime?.resetSession(null) },
            )
          }
          HomeScreen.Jobs -> {
            JobsScreen(
              jobs = jobs,
              bots = roster.rows,
              alwaysOn = alwaysOn,
              batteryExempt = batteryExempt,
              runningJobId = jobs.firstOrNull { it.lastStatus == "running" }?.id,
              onBack = { screen = HomeScreen.Home },
              onNewJob = ::newJob,
              onEditJob = ::editJob,
              onToggleAlwaysOn = ::setAlwaysOn,
              onToggleJob = ::toggleJob,
              onBatterySettings = ::requestBatteryExemption,
            )
          }
        }
        if (jobDialog.isOpen) {
          JobDialog(
            state = jobDialog,
            bots = roster.rows,
            onName = { value -> jobDialog = JobDialogReducer.setName(jobDialog, value) },
            onBot = { id -> jobDialog = JobDialogReducer.setBot(jobDialog, id) },
            onPrompt = { value -> jobDialog = JobDialogReducer.setPrompt(jobDialog, value) },
            onKind = { kind -> jobDialog = JobDialogReducer.setKind(jobDialog, kind) },
            onEvery = { value -> jobDialog = JobDialogReducer.setEvery(jobDialog, value) },
            onTime = { value -> jobDialog = JobDialogReducer.setTime(jobDialog, value) },
            onEnabled = { enabled -> jobDialog = JobDialogReducer.setEnabled(jobDialog, enabled) },
            onSave = ::saveJob,
            onRun = { jobDialog.draft?.existing?.let { runJobNow(it) } },
            onDelete = { jobDialog.draft?.existing?.let { deleteJob(it) } },
            onDismiss = ::closeJobDialog,
          )
        }
        if (botDialog.isOpen) {
          BotDialog(
            state = botDialog,
            busy = busy,
            onName = { text -> botDialog = BotDialogReducer.setName(botDialog, text) },
            onRole = { text -> botDialog = BotDialogReducer.setRole(botDialog, text) },
            onInstructions = { text -> botDialog = BotDialogReducer.setInstructions(botDialog, text) },
            onApproval = { mode -> botDialog = BotDialogReducer.setApprovalMode(botDialog, mode) },
            onChiefOfStaff = { chief -> botDialog = BotDialogReducer.setChiefOfStaff(botDialog, chief) },
            onSave = {
              val creating = botDialog.draft?.editingId == null
              if (saveBot() && creating) screen = HomeScreen.Chat
            },
            onDismiss = { closeBotDialog() },
          )
        }
        SettingsSheetHost()
      }
    }
    startRuntime()
    refreshJobs()
    // Always-on is the default arrangement: bring the service up with the first screen so the
    // runtime that is already opening is the one the service keeps, not a second one later.
    if (alwaysOn) {
      PiService.start(this)
      requestNotificationPermission()
    }
    if (intent?.getBooleanExtra(EXTRA_OPEN_JOBS, false) == true) screen = HomeScreen.Jobs
    onBackPressedDispatcher.addCallback(this) {
      when (screen) {
        HomeScreen.Chat, HomeScreen.Jobs -> screen = HomeScreen.Home
        else -> finish()
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    if (intent.getBooleanExtra(EXTRA_OPEN_JOBS, false)) {
      refreshJobs()
      screen = HomeScreen.Jobs
    }
  }

  override fun onStart() {
    super.onStart()
    RuntimeOwner.setUiVisible(true)
    // A job may have taken the runtime while this screen was away; the composer must not pretend
    // it can send into a live turn.
    busy = RuntimeOwner.turnActive
    refreshJobs()
  }

  override fun onStop() {
    // The daemon reads this: a due job waits while the app is on screen and runs when it is not.
    RuntimeOwner.setUiVisible(false)
    // Wake the service's clock now rather than at the next tick: leaving the app is what makes a
    // waiting job runnable this second. It is already a foreground service while always-on is on,
    // so a nudge from the background is allowed.
    PiService.refresh(this)
    super.onStop()
  }

  override fun onResume() {
    super.onResume()
    allFilesAccess = hasAllFilesAccess()
    val resolved = binding.resolve()
    // All-files access or the bound folder itself can change while the app is in the background.
    // The runtime was opened for the previous resolution, so a different cwd is a different
    // workspace — and therefore a different session store. Restart rather than let the tools and
    // the session list keep pointing at a workspace the chrome no longer names.
    val changed = workspace?.let { WorkspaceIdentity.key(it.root.path) != WorkspaceIdentity.key(resolved.root.path) } == true
    // A restart clears staged files against the workspace being left; installing the new
    // resolution first would make that cleanup look in the wrong directory.
    if (changed && runtime != null) startRuntime() else workspace = resolved
    refreshJobs()
  }

  override fun onDestroy() {
    runtimeEpoch++
    // The runtime outlives this screen: the service keeps it while always-on is on, and a job that
    // started before the screen closed is allowed to finish. Only an idle runtime with nobody left
    // to work for is released here.
    RuntimeOwner.detach(this)
    runtime = null
    if (!AlwaysOn.isEnabled(this) && !RuntimeOwner.turnActive) RuntimeOwner.close()
    super.onDestroy()
  }

  /** One runtime per workspace; a restart bumps [runtimeEpoch] so stale events are ignored. */
  internal fun startRuntime() {
    // Nothing on screen belongs to the workspace being left: its transcript, queue, tree, usage,
    // session list and staged files are all cleared while the old workspace is still
    // known, so cleanup uses the directory those files really live in. The new runtime re-reads its own.
    resetForWorkspaceChange()
    val resolved = binding.resolve()
    workspace = resolved
    allFilesAccess = hasAllFilesAccess()
    // The workspace the agent is about to see is the one worth sweeping: staged copies of the user's
    // own files live inside it, so nothing else bounds them.
    pruneStagedAttachments()
    runtimeEpoch++
    ready = false
    busy = false
    // The pre-workspace build kept every conversation in one database. The first workspace this
    // build opens adopts that file whole; every other workspace starts with its own empty store.
    // Runs before the runtime can open the database, so the move never races a live connection.
    val databaseName = WorkspaceIdentity.databaseName(resolved.root.path)
    getDatabasePath(databaseName).parentFile?.let { directory ->
      WorkspaceIdentity.migrateLegacyDatabase(directory, databaseName)
    }
    // The resume request is scoped to this workspace. The host also reads a workspace-scoped
    // database, so this id can only name a conversation that this workspace actually owns.
    val resume = activeSession.recorded(WorkspaceIdentity.key(resolved.root.path))
    // The process owns the runtime; this screen attaches to it. When the service already opened the
    // same workspace, this joins that instance and replays its `ready`, which is what lets the app
    // come back to a runtime that kept working while the screen was off.
    val epoch = runtimeEpoch
    val listener: (DurableEvent) -> Unit = { event ->
      runOnUiThread { if (epoch == runtimeEpoch) handle(event) }
    }
    val next = RuntimeOwner.open(this, resolved.root, resume, this, listener)
    runtime = next
    busy = RuntimeOwner.turnActive
    // Prove what this app's own process can do — which exec routes work for a file it wrote, and which
    // PATH binaries its uid may actually run — from inside its own SELinux domain, then drop the
    // report in the bound workspace for the agent to read. Off the main thread, fire-and-forget; one
    // summary line goes to logcat on the existing console tag. The reach comes from the router this
    // runtime is really using ([DurableRuntime.reach]), so the report cannot state a root set the app
    // is not routing through.
    CapabilityProbe.forApp(this, resolved.root, reachSource = next::reach).runDetached()
  }

  companion object {
    /** A notification's tap asks for the Jobs screen instead of whatever conversation was last open. */
    const val EXTRA_OPEN_JOBS = "dev.pi.mobile.extra.OPEN_JOBS"
  }
}
