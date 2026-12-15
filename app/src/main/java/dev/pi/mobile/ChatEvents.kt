package dev.pi.mobile

import android.util.Log
import dev.pi.mobile.backend.ConsoleRedaction
import dev.pi.mobile.backend.RuntimeOwner
import dev.pi.mobile.backend.WorkspaceIdentity
import dev.pi.mobile.chat.ApprovalReducer
import dev.pi.mobile.chat.ApprovalState
import dev.pi.mobile.chat.BotListReducer
import dev.pi.mobile.chat.ChatEntry
import dev.pi.mobile.chat.ComposerDraft
import dev.pi.mobile.chat.ComposerSnapshotReconciler
import dev.pi.mobile.chat.DurableEvent
import dev.pi.mobile.chat.DurableTranscriptReducer
import dev.pi.mobile.chat.HumanAskReducer
import dev.pi.mobile.chat.HumanAskState
import dev.pi.mobile.chat.ModelKind
import dev.pi.mobile.chat.SettingsUiReducer
import dev.pi.mobile.chat.TranscriptFoldReducer
import dev.pi.mobile.chat.TranscriptGrouping

// ---------------------------------------------------------------------------
// Durable event routing and transcript reconciliation
// ---------------------------------------------------------------------------

/**
 * Apply one host frame. Every branch is a state transition on this Activity; the domain decisions
 * themselves live in the pure reducers under `chat/`, so this file only maps events onto them.
 */
internal fun MainActivity.handle(event: DurableEvent) {
  when (event) {
  is DurableEvent.Loaded -> Unit
  is DurableEvent.Ready -> {
    ready = true
    // A job may already own the runtime when this screen attaches to it.
    busy = RuntimeOwner.isConversationActive(event.conversationId)
    providers = event.providers
    // Whatever the host actually opened is the conversation this app comes back to next launch:
    // the id it resumed when there was one, and the honest fallback when the recorded one was gone.
    event.conversationId?.let { recordActiveConversation(it) }
    runtime?.history()
    requestCatalogs()
    requestRoster()
    // The app-owned commands and the MCP server list, so both surfaces have rows as soon as the
    // runtime is up rather than on first open.
    runtime?.commands()
  }
  // A whole-history read rebuilds the transcript; a page of a longer conversation is merged, so the
  // read can never delete the rows it does not carry (the settle/load/switch reconcile).
  is DurableEvent.History ->
    if (event.conversationId == null || event.conversationId == activeConversationId) {
      applyTranscript(reconcileOptimistic(DurableTranscriptReducer.applyHistory(transcript, event.rows, event.complete)))
    }
  // The frame carries the rows the UI renders, so it merges them by id instead of re-requesting
  // the whole transcript. `history()` stays the reconciliation read on settle/switch/error.
  is DurableEvent.Message ->
    if (event.conversationId == null || event.conversationId == activeConversationId) mergeMessage(event)
  is DurableEvent.Submitted -> {
    if (event.conversationId == null || event.conversationId == activeConversationId) busy = true
    requestRoster()
    // The daemon marks the job running in the same turn; the agent's schedule line shows that
    // state now instead of waiting for a timer.
    refreshJobs()
  }
  is DurableEvent.Settled -> {
    pendingFollowUps.remove(event.requestId)
    if (event.conversationId == null || event.conversationId == activeConversationId) {
      busy = RuntimeOwner.isConversationActive(activeConversationId)
    }
    // A manual job run finishes in the service, which owns the record; re-read it so the agent's
    // schedule line stops saying "Running" the moment it is not.
    refreshJobs()
    // The run consumed the sent chips; text is cleared only if the field still matches what went
    // out, and a chip the user added after sending is kept.
    settlePendingSend(failed = false, conversationId = event.conversationId ?: activeConversationId, requestId = event.requestId)
    if (event.conversationId == null || event.conversationId == activeConversationId) runtime?.history()
    requestRoster()
  }
  is DurableEvent.Failure -> {
    // A turn that failed mid-stream can leave an optimistic bubble or a half-rendered row behind;
    // the whole-history read is the reconciliation path, so the transcript never drifts for good.
    val currentSend = event.operation == "send" && (event.conversationId == null || event.conversationId == activeConversationId)
    val inFlight = currentSend && busy
    if (currentSend) busy = RuntimeOwner.isConversationActive(activeConversationId)
    refreshJobs()
    // A failed send puts the exact text and chips back, but newer input wins.
    if (event.operation == "send") {
      val followUp = event.requestId?.let { pendingFollowUps.remove(it) }
      if (followUp != null) restoreFollowUp(followUp.first, followUp.second)
      else settlePendingSend(failed = true, conversationId = event.conversationId ?: activeConversationId, requestId = event.requestId)
    }
    noticeDialog = event.message.ifBlank { "Backend error" }
    if (inFlight && ready) runtime?.history()
  }
  // The roster. Marked against the conversation that is open, which the runtime reports —
  // a bot's record does not know whether it is the one on screen.
  is DurableEvent.Bots -> {
    bots = BotListReducer.select(event.list, activeConversationId?.toString())
    busy = conversationIsWorking(activeConversationId)
  }
  is DurableEvent.HiddenBots -> hiddenBots = event.list
  // The gate is blocked on this card until it is answered, so it takes the screen.
  is DurableEvent.ApprovalAsk ->
    event.state.card?.requestId?.let {
      pendingInteractions[it] = event
      showNextInteraction()
    }
  is DurableEvent.ApprovalSettled -> {
    pendingInteractions.remove(event.requestId)
    approval = ApprovalReducer.settled(approval, event.requestId)
    showNextInteraction()
  }
  // A question card takes the screen the same way an approval does: the run is stopped on it.
  is DurableEvent.HumanAsk ->
    event.state.card?.requestId?.let {
      pendingInteractions[it] = event
      showNextInteraction()
    }
  is DurableEvent.HumanSettled -> {
    pendingInteractions.remove(event.requestId)
    humanAsk = HumanAskReducer.settled(humanAsk, event.requestId)
    showNextInteraction()
  }
  // The app-owned commands: the composer's skills-only autocomplete and the Resources sheet read
  // these rows. Nothing here expands a skill — the host expands it into the invoking turn's prompt.
  is DurableEvent.Commands -> commands = event.catalog.copy(loading = false)
  is DurableEvent.Mcp -> mcp = event.state
  // Every switch — open, new, fork — is reported here, and the newest choice is what a later launch
  // resumes. Reset keeps the same conversation, so nothing changes for it.
  is DurableEvent.Switched -> event.id.toLongOrNull()?.let { recordActiveConversation(it) }
  // Every model of every provider is kept, so a hidden row can always be shown again and a
  // provider that is not signed in still reports how many models it has.
  is DurableEvent.Models -> keep(event.type) { catalog = catalog + (it to event.rows) }
  is DurableEvent.Available -> keep(event.type) { available = available + (it to event.rows) }
  is DurableEvent.Refresh -> {
    if (event.errors.isNotEmpty()) {
      Log.println(Log.INFO, ConsoleRedaction.TAG, ConsoleRedaction.redact("refresh errors: ${event.errors.joinToString("; ")}"))
    }
    // A refresh (manual or the runtime's automatic discovery) may have added models the picker
    // has never seen: re-read the catalogs now that the change has landed, so a new model appears
    // without another tap. The re-read itself never triggers a refresh loop — the throttle lives
    // on the runtime side, and a fresh kick is minutes away.
    requestCatalogs()
  }
  is DurableEvent.AuthState -> {
    if (event.full) {
      authRows = event.rows
    } else {
      // A single-provider frame means `setKey`/`logout` just landed a credential change, so the
      // model lists and the auth sweep are stale — any refresh the change itself triggered raced
      // ahead of it and captured the pre-change state. Merge the row into the list (the sweep this
      // re-request provokes replaces it wholesale) and ask for fresh catalogs now that the change
      // is durable.
      for (row in event.rows) {
        val index = authRows.indexOfFirst { it.provider == row.provider }
        authRows = if (index < 0) authRows + row else authRows.toMutableList().also { it[index] = row }
      }
      requestCatalogs()
    }
  }
  is DurableEvent.AuthStarted -> {
    if (settings.signIn == null) {
      // A flow started by the host without a matching UI action still gets a live session.
      settings = SettingsUiReducer.startSignIn(settings, event.provider, event.name, event.authType, event.subscription)
      authGeneration = settings.loginGeneration
    }
  }
  is DurableEvent.AuthNotice -> {
    // Decide on the pre-update state (its `openedUrl` is what makes the launch single-shot), then
    // record the notice so the sheet shows the URL and the manual reopen button.
    authHandoff.onNotice(settings, authGeneration, event)
    settings = SettingsUiReducer.applyNotice(settings, authGeneration, event)
  }
  is DurableEvent.AuthPrompt -> settings = SettingsUiReducer.applyPrompt(settings, authGeneration, event)
  is DurableEvent.AuthPromptDone -> settings = SettingsUiReducer.promptAnswered(settings, event.requestId)
  is DurableEvent.AuthSettled -> {
    settings = SettingsUiReducer.authSettled(settings, authGeneration, event)
    requestCatalogs()
  }
  is DurableEvent.AuthFailed -> settings = SettingsUiReducer.authFailed(settings, authGeneration, event)
  is DurableEvent.AuthFinished -> {
    settings = SettingsUiReducer.authFinished(settings, authGeneration, event)
    runtime?.authState()
  }
  is DurableEvent.AuthResolved -> Unit
  // A frame this build has no arm for is surfaced, never silently dropped: the flow frames (and any
  // future host event) reach the console with their type and raw payload, so nothing the runtime
  // emits can go invisible. It carries no product meaning here — the flow layer is typed elsewhere.
  is DurableEvent.Unknown -> Log.println(
    Log.INFO,
    ConsoleRedaction.TAG,
    ConsoleRedaction.redact("unknown.event type=${event.type} ${event.payload}"),
  )
  }
  // Read once per frame, so a sheet that gates on it cannot go stale while a turn starts or ends.
  anyTurnActive = RuntimeOwner.turnActive
}

/** Apply a model-list event to the state for its model type. */
internal fun MainActivity.keep(type: String, apply: (ModelKind) -> Unit) {
  ModelKind.ofWire(type)?.let(apply)
}

/** Replace the transcript and keep the open-work set bounded to the runs now on screen. */
internal fun MainActivity.applyTranscript(entries: List<ChatEntry>) {
  transcript = entries
  transcriptFollowEpoch++
  transcriptFold = TranscriptFoldReducer.reconcile(transcriptFold, TranscriptGrouping.group(entries))
}

/**
 * Merge one incremental transcript frame: upsert its rows by id and retire the transient rows it
 * names. A frame that changed nothing is dropped without touching the transcript. The composer's
 * optimistic rows go the moment a durable row for their turn lands.
 */
internal fun MainActivity.mergeMessage(event: DurableEvent.Message) {
  val merged = DurableTranscriptReducer.applyMessage(transcript, event.rows, event.removed, event.full, event.snapshot)
  val superseded = if (event.snapshot || event.rows.any { it is ChatEntry.User }) optimisticRowIds else emptySet()
  val next = if (superseded.isEmpty()) merged else merged.filterNot { it.id in superseded }
  if (next === transcript) return
  if (superseded.isNotEmpty()) optimisticRowIds = emptySet()
  applyTranscript(next)
}

/**
 * The host named the conversation it is reading: keep it for this workspace's next launch.
 *
 * A switch this screen did not ask for (a job opening its bot's chat) arrives without
 * [resetForSessionChange] first, so what was typed in the chat being left is kept here as well.
 */
internal fun MainActivity.recordActiveConversation(id: Long) {
  if (activeConversationId != id) {
    activeConversationId?.let { draftsByConversation[it] = ComposerDraft(draft, attachments) }
    val saved = draftsByConversation.remove(id) ?: ComposerDraft("")
    draft = saved.text
    attachments = saved.attachments
  }
  activeConversationId = id
  busy = conversationIsWorking(id)
  workspace?.let { activeSession.record(WorkspaceIdentity.key(it.root.path), id) }
}

/** A whole-history rebuild already supersedes the composer's optimistic rows; forget their ids. */
internal fun MainActivity.reconcileOptimistic(entries: List<ChatEntry>): List<ChatEntry> {
  if (optimisticRowIds.isEmpty()) return entries
  val staged = optimisticRowIds
  optimisticRowIds = emptySet()
  return entries.filterNot { it.id in staged }
}

/**
 * Reconcile the composer once a send settles.
 *
 * On success the run consumed the sent chips, and the text is cleared only when the field still
 * matches what went out — a chip the user added afterwards is kept. On failure the exact text and
 * chips come back, but only while the field is still blank and the chips still equal the sent set;
 * anything typed since wins.
 */
internal fun MainActivity.settlePendingSend(failed: Boolean, conversationId: Long?, requestId: String?) {
  val id = conversationId ?: return
  val sent = pendingSends.finish(id, requestId) ?: return
  val onScreen = id == activeConversationId
  val current = if (onScreen) ComposerDraft(text = draft, attachments = attachments)
    else draftsByConversation[id] ?: ComposerDraft("")
  val next = if (failed) {
    ComposerSnapshotReconciler.afterError(sent, current)
  } else {
    ComposerSnapshotReconciler.afterSettle(sent, current)
  }
  if (onScreen) { draft = next.text; attachments = next.attachments }
  else draftsByConversation[id] = ComposerDraft(next.text, next.attachments)
  if (failed) {
    // The turn never ran, so the files belong to the composer again, not to history.
    attachmentLifecycle.unmarkAccepted(sent.attachments)
  } else {
    attachmentLifecycle.consumeAccepted(next.consumedAttachmentIds)
  }
}

internal fun MainActivity.conversationIsWorking(id: Long?): Boolean =
  RuntimeOwner.isConversationActive(id) || (id != null && bots.rows.any {
    it.threadId == id.toString() && (it.isWorking || it.isWaiting)
  })

/** Keep a rejected queued message alongside newer text rather than silently losing either. */
internal fun MainActivity.restoreFollowUp(id: Long, text: String) {
  val current = if (id == activeConversationId) ComposerDraft(draft, attachments)
    else draftsByConversation[id] ?: ComposerDraft("")
  val restored = listOf(text, current.text).filter { it.isNotBlank() }.joinToString("\n\n")
  if (id == activeConversationId) draft = restored
  else draftsByConversation[id] = ComposerDraft(restored, current.attachments)
}

/** Keep concurrent questions and approvals in order so none is hidden behind another dialog. */
internal fun MainActivity.showNextInteraction() {
  val first = pendingInteractions.values.firstOrNull()
  when (first) {
    is DurableEvent.ApprovalAsk -> {
      if (approval.card?.requestId != first.state.card?.requestId) approval = first.state
      humanAsk = HumanAskState()
    }
    is DurableEvent.HumanAsk -> {
      if (humanAsk.card?.requestId != first.state.card?.requestId) humanAsk = first.state
      approval = ApprovalState()
    }
    else -> {
      approval = ApprovalState()
      humanAsk = HumanAskState()
    }
  }
}
