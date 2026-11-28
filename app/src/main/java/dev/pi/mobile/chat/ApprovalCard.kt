package dev.pi.mobile.chat

import org.json.JSONObject

/**
 * One approval card: a tool call the bot's level did not allow, waiting for a person.
 *
 * The fields are exactly what the gate sends (`runtime/src/approval.mjs`): the tool, what it is about
 * to do in one line, and which bot is asking. The arguments are not here on purpose — a command can
 * carry a token, and the card only has to say enough for a decision.
 */
data class ApprovalRow(
  /** The gate's request id; answering a card with any other id releases nothing. */
  val requestId: String,
  val tool: String,
  /** What the call will do, in the gate's own shortest-true-form words. */
  val summary: String,
  /** `read` | `write` | `execute` | `network` | `unknown` — the card's one-word kind. */
  val kind: String = "",
  /** The bot asking, when the conversation belongs to one. */
  val botName: String = "",
  val botId: String? = null,
) {
  /** The title: who is asking and about what. */
  val title: String
    get() = if (botName.isBlank()) "Allow $tool?" else "$botName wants to run $tool"

  /** The line under it: the call itself, and its kind when the gate classified one. */
  val body: String
    get() = if (kind.isBlank()) summary else "$summary  ·  $kind"
}

/** The single card on screen. Only one call is ever held at a time: the tool task runs calls in order. */
data class ApprovalState(val card: ApprovalRow? = null) {
  val isOpen: Boolean get() = card != null
}

/**
 * Pure projection of the `approval.ask` / `approval.settled` frames.
 *
 * The runtime announces the card and holds the tool call; the app never guesses when a card is done.
 * `settled` clears it — including the case where the gate gave up on its own timeout, which is why the
 * card must be dismissible without answering.
 */
object ApprovalReducer {
  fun fromValue(value: JSONObject?): ApprovalState {
    val row = value ?: return ApprovalState()
    val requestId = row.optString("requestId").trim()
    val tool = row.optString("tool").trim()
    if (requestId.isEmpty() || tool.isEmpty()) return ApprovalState()
    return ApprovalState(
      ApprovalRow(
        requestId = requestId,
        tool = tool,
        summary = row.optString("summary").trim().ifEmpty { tool },
        kind = row.optString("kind").trim(),
        botName = row.optString("botName").trim(),
        botId = row.optString("botId").trim().takeIf { it.isNotEmpty() },
      ),
    )
  }

  /** The card was answered (or the gate timed out); nothing is on screen any more. */
  fun settled(state: ApprovalState, requestId: String?): ApprovalState {
    val current = state.card ?: return state
    if (requestId != null && requestId != current.requestId) return state
    return ApprovalState()
  }

  /** True only for the card that is actually on screen: a stale tap must not answer a newer call. */
  fun canAnswer(state: ApprovalState, requestId: String, busy: Boolean = false): Boolean =
    !busy && state.card?.requestId == requestId
}
