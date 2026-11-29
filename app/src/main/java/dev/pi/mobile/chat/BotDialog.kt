package dev.pi.mobile.chat

import org.json.JSONObject

/**
 * What the create/edit dialog is holding: either a new bot or one being changed.
 *
 * A draft, not a record: nothing here reaches the runtime until the person saves, so an abandoned
 * edit can never half-write a bot. [editingId] is what tells the two modes apart — the same dialog
 * creates and edits, which is what keeps one set of fields in one place.
 */
data class BotDraft(
  val editingId: String? = null,
  val name: String = "",
  val role: String = "",
  val instructions: String = "",
  /**
   * A new bot starts at the app's own default level. A record we did not read, by contrast, reads
   * as [ApprovalMode.DEFAULT] — an absent field must never be read as permission.
   */
  val approvalMode: ApprovalMode = ApprovalMode.Full,
  /** True when this bot orchestrates the team as Chief of Staff: split, fan out, synthesize. */
  val isChiefOfStaff: Boolean = false,
  /** True while the save is in flight, so a double tap cannot create two bots. */
  val saving: Boolean = false,
)

/** The dialog's own state: closed when [draft] is null. */
data class BotDialogState(val draft: BotDraft? = null) {
  val isOpen: Boolean get() = draft != null
  val isEditing: Boolean get() = draft?.editingId != null
}

/**
 * Pure transitions for the bot dialog.
 *
 * Every rule the UI depends on lives here so it is testable without a device: when a save is
 * allowed, what a create sends, and that editing keeps the bot's id. The model is deliberately not
 * part of the draft — a new bot records the model the app is currently set to, and an existing bot
 * keeps the one already on its record — so the roster and the composer never disagree.
 */
object BotDialogReducer {
  /** Create mode: empty fields, and the app's own default level — full access, as before the gate. */
  fun create(): BotDialogState = BotDialogState(BotDraft())

  /** Edit mode: the record's own values, with the id that makes the save an update. */
  fun edit(row: BotRow): BotDialogState = BotDialogState(
    BotDraft(
      editingId = row.id,
      name = row.name,
      role = row.role,
      instructions = row.instructions,
      approvalMode = row.approvalMode,
      isChiefOfStaff = row.isChiefOfStaff,
    ),
  )

  fun close(): BotDialogState = BotDialogState()

  fun setName(state: BotDialogState, name: String): BotDialogState =
    state.copy(draft = state.draft?.copy(name = name))

  fun setRole(state: BotDialogState, role: String): BotDialogState =
    state.copy(draft = state.draft?.copy(role = role))

  fun setInstructions(state: BotDialogState, instructions: String): BotDialogState =
    state.copy(draft = state.draft?.copy(instructions = instructions))

  fun setApprovalMode(state: BotDialogState, mode: ApprovalMode): BotDialogState {
    val draft = state.draft ?: return state
    return state.copy(draft = draft.copy(approvalMode = mode))
  }

  fun setChiefOfStaff(state: BotDialogState, chief: Boolean): BotDialogState {
    val draft = state.draft ?: return state
    return state.copy(draft = draft.copy(isChiefOfStaff = chief))
  }

  /** A save is allowed while the dialog is open, the name is real text, and nothing is in flight. */
  fun canSave(state: BotDialogState, busy: Boolean): Boolean {
    val draft = state.draft ?: return false
    return !busy && !draft.saving && draft.name.trim().isNotEmpty()
  }

  /** The name the save will use: trimmed, so a record never carries the spaces around it. */
  fun name(state: BotDialogState): String = state.draft?.name?.trim().orEmpty()

  fun role(state: BotDialogState): String = state.draft?.role?.trim().orEmpty()

  fun instructions(state: BotDialogState): String = state.draft?.instructions?.trim().orEmpty()

  fun approvalMode(state: BotDialogState): ApprovalMode = state.draft?.approvalMode ?: ApprovalMode.DEFAULT

  fun isChiefOfStaff(state: BotDialogState): Boolean = state.draft?.isChiefOfStaff ?: false

  /**
   * The update payload: the id plus the fields this dialog owns. Fields it does not own (the model,
   * the folder, the thread) are absent, and the runtime leaves what it is not given — so changing a
   * bot's name cannot silently reset its computer.
   */
  fun updatePayload(state: BotDialogState): JSONObject? {
    val draft = state.draft ?: return null
    val id = draft.editingId ?: return null
    return JSONObject()
      .put("id", id)
      .put("name", name(state))
      .put("role", role(state))
      .put("instructions", instructions(state))
      .put("approvalMode", draft.approvalMode.wire)
      .put("isChiefOfStaff", draft.isChiefOfStaff)
  }

  /** The create payload: what a new bot records, including whether it orchestrates the team. */
  fun createPayload(state: BotDialogState): JSONObject? {
    val draft = state.draft ?: return null
    if (draft.editingId != null) return null
    return JSONObject()
      .put("name", name(state))
      .put("role", role(state))
      .put("instructions", instructions(state))
      .put("approvalMode", draft.approvalMode.wire)
      .put("isChiefOfStaff", draft.isChiefOfStaff)
  }

  /** The title the dialog shows: the mode, in the same words the roster uses. */
  fun title(state: BotDialogState): String = if (state.isEditing) "Edit bot" else "New bot"
}
