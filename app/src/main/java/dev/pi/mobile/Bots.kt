package dev.pi.mobile

import dev.pi.mobile.chat.ApprovalReducer
import dev.pi.mobile.chat.HumanAskReducer
import dev.pi.mobile.chat.BotDialogReducer
import dev.pi.mobile.chat.BotRow
import dev.pi.mobile.chat.ChatModelOption
import dev.pi.mobile.chat.ModelKind
import dev.pi.mobile.chat.SettingsUiReducer
import org.json.JSONObject

// ---------------------------------------------------------------------------
// Bots: the roster, the create/edit dialog and opening a teammate
// ---------------------------------------------------------------------------

/**
 * The roster is the app's own, not the workspace's: these re-read the registry the host holds and
 * emit the active and archived frames the UI keeps separately.
 */
internal fun MainActivity.requestBots() {
  runtime?.bots()
  runtime?.hiddenBots()
}

/** Open the dialog in create mode. */
internal fun MainActivity.newBot() {
  botDialog = BotDialogReducer.create()
}

/** Open the dialog on an existing bot, carrying its record in. */
internal fun MainActivity.editBot(row: BotRow) {
  botDialog = BotDialogReducer.edit(row)
}

internal fun MainActivity.closeBotDialog() {
  botDialog = BotDialogReducer.close()
}

/** The model a new bot records: whatever the composer is set to, so its first turn runs on it. */
private fun MainActivity.selectedModelJson(): JSONObject? {
  val option = selectedModel() ?: return null
  return JSONObject().put("provider", option.provider).put("modelId", option.modelId)
}

/** The catalog entry a bot's own model names, or null when the catalog cannot offer it any more. */
private fun MainActivity.botModelOption(row: BotRow): ChatModelOption? {
  val provider = row.provider?.takeIf { it.isNotBlank() } ?: return null
  val modelId = row.modelId?.takeIf { it.isNotBlank() } ?: return null
  return catalog[ModelKind.Chat].orEmpty().firstOrNull { it.provider == provider && it.modelId == modelId }
}

/**
 * Save the dialog.
 *
 * Creating a bot is one call: the runtime makes its folder, opens its conversation and records it.
 * Editing is one call too, and it sends only what the dialog owns — a rename must not reset the
 * bot's model or its computer. The dialog closes on the call, not on the reply: the reply is the
 * roster frame that replaces the row this dialog came from.
 */
internal fun MainActivity.saveBot(): Boolean {
  val state = botDialog
  if (!BotDialogReducer.canSave(state, busy)) return false
  if (runtime == null || !ready) {
    noticeDialog = "The runtime is still starting."
    return false
  }
  if (state.draft?.editingId != null) {
    BotDialogReducer.updatePayload(state)?.let { runtime?.updateBot(it) }
  } else {
    // Creating opens that bot's conversation. Drop the previous transcript first so the chat the
    // home navigates to is not the session that was on screen a moment ago.
    resetForSessionChange()
    runtime?.createBot(
      name = BotDialogReducer.name(state),
      role = BotDialogReducer.role(state),
      instructions = BotDialogReducer.instructions(state),
      model = selectedModelJson(),
      approvalMode = BotDialogReducer.approvalMode(state),
      isChiefOfStaff = BotDialogReducer.isChiefOfStaff(state),
    )
  }
  botDialog = BotDialogReducer.close()
  return true
}

/** Take a bot out of the roster. Its conversation and its files stay. */
internal fun MainActivity.archiveBot(row: BotRow) {
  runtime?.archiveBot(row.id)
}

/** Bring a hidden bot back. The runtime emits both rosters; no local patch needed. */
internal fun MainActivity.restoreBot(row: BotRow) {
  runtime?.restoreBot(row.id)
}

/**
 * The model the open bot will run on next.
 *
 * The composer and the record change together. A later open would otherwise put the old model back,
 * and the next turn would disagree with the panel.
 */
internal fun MainActivity.assignBotModel(row: BotRow, option: ChatModelOption) {
  settings = SettingsUiReducer.selectModel(settings, option)
  runtime?.updateBot(
    JSONObject()
      .put("id", row.id)
      .put("model", JSONObject().put("provider", option.provider).put("modelId", option.modelId)),
  )
}

/** How much this bot may do alone. One field, so the job and the model stay as they are. */
internal fun MainActivity.setBotApprovalMode(row: BotRow, mode: String) {
  if (mode != "ask" && mode != "auto" && mode != "full") return
  runtime?.updateBot(JSONObject().put("id", row.id).put("approvalMode", mode))
}

/**
 * Open a bot: one call resolves (or creates) its conversation, switches the runtime to it and asks
 * for the frames the screen needs.
 *
 * The composer follows the bot's own model when the catalog still offers it — otherwise the roster
 * would say one thing and the next turn would run another, because `send` always states the model
 * it is given. A bot with no model, or one its provider no longer lists, leaves the selection alone.
 */
internal fun MainActivity.openBot(row: BotRow): Boolean {
  if (busy) return false
  if (runtime == null || !ready) {
    noticeDialog = "The runtime is still starting."
    return false
  }
  resetForSessionChange()
  runtime?.openBot(row.id)
  requestSessionSurface()
  botModelOption(row)?.let { settings = SettingsUiReducer.selectModel(settings, it) }
  return true
}

// ---------------------------------------------------------------------------
// Approvals: the one card that can hold a run
// ---------------------------------------------------------------------------

/**
 * Answer the approval card the tool call is blocked on.
 *
 * The card is closed first: the gate's reply is asynchronous, and a second tap must not answer a call
 * that is already decided. The runtime writes "always allow" onto the bot's record before the tool
 * runs, so the permission survives a restart.
 */
internal fun MainActivity.answerApproval(approved: Boolean, always: Boolean) {
  val card = approval.card ?: return
  if (!ApprovalReducer.canAnswer(approval, card.requestId, busy = false)) return
  approval = ApprovalReducer.settled(approval, card.requestId)
  runtime?.answerApproval(card.requestId, approved, always)
}

/**
 * Answer the question card the run is blocked on.
 *
 * Null declines it: a dismissal is a real answer the model reads ("continue with what you have"),
 * never a dropped one. The card is closed before the reply is sent, so a double tap answers once.
 */
internal fun MainActivity.answerHuman(text: String?) {
  val card = humanAsk.card ?: return
  humanAsk = HumanAskReducer.settled(humanAsk, card.requestId)
  runtime?.answerHuman(card.requestId, text)
}
