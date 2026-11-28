package dev.pi.mobile.chat

import org.json.JSONObject

/**
 * One line of the Termux Pi chat: what the person said, what Pi answered, or what a tool did.
 *
 * The relay chat is deliberately simpler than the embedded transcript: Pi's own transcript lives in
 * Termux, and this is a window onto the live turn — the last words of each kind, in order, with the
 * streaming assistant row growing in place. Rows are keyed by the event ids Pi sends so updates
 * land on the row they belong to.
 */
data class PiChatRow(
  val id: String,
  val kind: String,
  val text: String = "",
  val tool: String = "",
  val error: Boolean = false,
)

/** The Termux Pi chat: rows in order, the streaming tail, and whether a turn is in flight. */
data class PiChatState(
  val rows: List<PiChatRow> = emptyList(),
  val busy: Boolean = false,
  /** The model Pi reports, so the header says what is actually answering. */
  val model: String = "",
  val sessionId: String = "",
  val draft: String = "",
) {
  val canSend: Boolean get() = draft.isNotBlank() && !busy
}

/**
 * Pure fold over the relay's record stream.
 *
 * Every record Pi's RPC mode emits is handled: the ones that build the chat and the ones that would
 * otherwise hang it — an unanswered `extension_ui_request` dialog blocks the turn, so the fold marks
 * it for cancellation rather than leaving a person's prompt stuck behind a dialog nobody rendered.
 */
object PiChatReducer {
  fun fromRecords(state: PiChatState, records: List<JSONObject>): PiChatState {
    var next = state
    for (record in records) next = apply(next, record)
    return next
  }

  private fun upsert(state: PiChatState, row: PiChatRow): PiChatState {
    val rows = state.rows.toMutableList()
    val index = rows.indexOfFirst { it.id == row.id }
    if (index >= 0) rows[index] = row else rows.add(row)
    return state.copy(rows = rows)
  }

  private fun tailAppend(state: PiChatState, text: String): PiChatState {
    if (text.isEmpty()) return state
    val rows = state.rows.toMutableList()
    val index = rows.indexOfLast { it.kind == "stream" }
    if (index >= 0) rows[index] = rows[index].copy(text = rows[index].text + text)
    else rows.add(PiChatRow(id = "stream-${rows.size}", kind = "stream", text = text))
    return state.copy(rows = rows)
  }

  /** The run's answer becomes a normal row once the run ends, so the next one starts a fresh tail. */
  private fun sealStream(state: PiChatState): PiChatState {
    val rows = state.rows.toMutableList()
    val index = rows.indexOfLast { it.kind == "stream" }
    if (index >= 0) rows[index] = rows[index].copy(kind = "assistant", id = "a-$index")
    return state.copy(rows = rows)
  }

  private fun apply(state: PiChatState, record: JSONObject): PiChatState {
    return when (record.optString("type")) {
      "message_start" -> {
        val message = record.optJSONObject("message") ?: return state
        when (message.optString("role")) {
          // The person's own prompt, echoed by Pi: what the chat shows while it waits.
          "user" -> {
            val text = (message.optJSONArray("content") ?: message.opt("content"))
            val literal = text?.toString()?.trim().orEmpty()
            if (literal.isEmpty()) state
            else upsert(state, PiChatRow(id = "u-${state.rows.size}", kind = "user", text = literal))
          }
          else -> state
        }
      }
      "message_update" -> {
        val event = record.optJSONObject("assistantMessageEvent") ?: return state
        if (event.optString("type") == "text_delta") {
          tailAppend(state, event.optString("delta"))
        } else {
          state
        }
      }
      "tool_execution_start" -> {
        val id = record.optString("toolCallId").ifBlank { "t-${state.rows.size}" }
        upsert(
          state,
          PiChatRow(
            id = id,
            kind = "tool",
            tool = record.optString("toolName").ifBlank { "tool" },
            text = record.optString("args")?.take(160) ?: "",
          ),
        )
      }
      "tool_execution_end" -> {
        val id = record.optString("toolCallId").ifBlank { return state }
        val rows = state.rows.toMutableList()
        val index = rows.indexOfFirst { it.id == id }
        if (index >= 0) {
          rows[index] = rows[index].copy(
            kind = "tool",
            error = record.optBoolean("isError"),
            text = (record.optJSONObject("result")?.optJSONArray("content")?.optJSONObject(0)?.optString("text") ?: rows[index].text).take(400),
          )
        }
        state.copy(rows = rows)
      }
      "agent_start" -> state.copy(busy = true)
      "agent_settled", "agent_end" -> {
        // `agent_end` closes one run but retries can follow; only `agent_settled` means quiet.
        val settled = record.optString("type") == "agent_settled"
        sealStream(if (settled) state.copy(busy = false) else state)
      }
      "response" -> {
        val data = record.optJSONObject("data")
        when (record.optString("command")) {
          "get_state" -> if (record.optBoolean("success")) {
            state.copy(
              model = data?.optJSONObject("model")?.optString("name")?.takeIf { it.isNotBlank() }
                ?: data?.optJSONObject("model")?.optString("id").orEmpty(),
              sessionId = data?.optString("sessionId").orEmpty(),
            )
          } else {
            state
          }
          else -> state
        }
      }
      "error" -> {
        val message = record.optString("message").ifBlank { record.optString("error") }
        upsert(state, PiChatRow(id = "e-${state.rows.size}", kind = "error", text = message, error = true))
      }
      "auth" -> state
      else -> {
        // Records the chat does not render (queue updates, compaction, widgets) pass it by.
        state
      }
    }
  }

  fun setDraft(state: PiChatState, draft: String): PiChatState = state.copy(draft = draft)

  fun clearDraft(state: PiChatState): PiChatState = state.copy(draft = "")

  /** The prompt command for a message, with the queueing behavior Pi requires while busy. */
  fun promptCommand(id: String, message: String, busy: Boolean): JSONObject {
    val command = JSONObject().put("id", id).put("type", "prompt").put("message", message)
    // Pi refuses a bare prompt while it is streaming; a queued one arrives when the run ends.
    if (busy) command.put("streamingBehavior", "followUp")
    return command
  }

  /** A dialog Pi asked for that this chat cannot render: cancel it so the turn does not hang. */
  fun isDialog(record: JSONObject): Boolean =
    record.optString("type") == "extension_ui_request" &&
      listOf("select", "confirm", "input", "editor").contains(record.optString("method"))
}
