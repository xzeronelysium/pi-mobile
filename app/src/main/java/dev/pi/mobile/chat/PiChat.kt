package dev.pi.mobile.chat

import org.json.JSONArray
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

/**
 * A dialog Pi asked for over the extension UI.
 *
 * `select`, `confirm`, `input` and `editor` block the turn until the client answers with the same
 * id. The fields here are only the ones Pi actually sends; a missing title or option list stays
 * empty rather than being invented.
 */
data class PiDialog(
  val id: String,
  val method: String,
  val title: String = "",
  val message: String = "",
  val options: List<String> = emptyList(),
  val placeholder: String = "",
  val prefill: String = "",
)

/** The Termux Pi chat: rows in order, the streaming tail, and whether a turn is in flight. */
data class PiChatState(
  val rows: List<PiChatRow> = emptyList(),
  val busy: Boolean = false,
  /** The model Pi reports, so the header says what is actually answering. */
  val model: String = "",
  val sessionId: String = "",
  val draft: String = "",
  /** The dialog the turn is paused on, if Pi is waiting for one. */
  val dialog: PiDialog? = null,
) {
  val canSend: Boolean get() = draft.isNotBlank() && !busy && dialog == null
}

/**
 * Pure fold over the relay's record stream.
 *
 * Every record Pi's RPC mode emits is handled. Dialog methods (`select`, `confirm`, `input`,
 * `editor`) become [PiDialog] so the screen can answer them; a turn stays paused until that answer
 * goes back as `extension_ui_response`. Fire-and-forget methods that change what the person sees
 * (`notify`, `set_editor_text`) are applied here too.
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
            val literal = piContentText(message.opt("content"))
            if (literal.isEmpty()) state
            else upsert(state, PiChatRow(id = message.optString("id").ifBlank { "u-${state.rows.size}" }, kind = "user", text = literal))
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
            text = preview(record.opt("args"), 160),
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
            text = preview(
              record.optJSONObject("result")?.opt("content")?.let { piContentText(it) } ?: rows[index].text,
              400,
            ),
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
      "extension_ui_request" -> applyExtension(state, record)
      "auth" -> state
      else -> {
        // Records the chat does not render (queue updates, compaction) pass it by.
        state
      }
    }
  }

  private fun applyExtension(state: PiChatState, record: JSONObject): PiChatState {
    val method = record.optString("method")
    val id = record.optString("id").ifBlank { "ui-${state.rows.size}" }
    return when (method) {
      "select", "confirm", "input", "editor" -> state.copy(
        dialog = PiDialog(
          id = id,
          method = method,
          title = record.optString("title"),
          message = record.optString("message"),
          options = stringList(record.optJSONArray("options")),
          placeholder = record.optString("placeholder"),
          prefill = record.optString("prefill"),
        ),
      )
      "notify" -> {
        val message = record.optString("message")
        if (message.isBlank()) state
        else upsert(
          state,
          PiChatRow(
            id = id,
            kind = "notice",
            text = message,
            error = record.optString("notifyType") == "error",
          ),
        )
      }
      // Pi asked to put text in the composer. The person's draft is replaced, which is what the
      // command means: the editor's contents become this string.
      "set_editor_text" -> state.copy(draft = record.optString("text"))
      else -> state
    }
  }

  fun setDraft(state: PiChatState, draft: String): PiChatState = state.copy(draft = draft)

  fun clearDraft(state: PiChatState): PiChatState = state.copy(draft = "")

  fun clearDialog(state: PiChatState): PiChatState = state.copy(dialog = null)

  /**
   * The status line a `get_state` response earns.
   *
   * Streaming records do not change it: the home card and the sheet keep the last fact Pi reported
   * instead of flashing "working" on every text delta.
   */
  fun probeStatus(records: List<JSONObject>): String? {
    var line: String? = null
    for (record in records) {
      if (record.optString("type") != "response" || record.optString("command") != "get_state") continue
      val data = record.optJSONObject("data")
      line = if (record.optBoolean("success")) {
        val model = data?.optJSONObject("model")?.optString("name")?.takeIf { it.isNotBlank() }
          ?: data?.optJSONObject("model")?.optString("id").orEmpty()
        val session = data?.optString("sessionId")?.take(8).orEmpty()
        listOf("Pi answered", session, model).filter { it.isNotBlank() }.joinToString(" · ")
      } else {
        "Pi refused get_state: ${record.optString("error")}"
      }
    }
    return line
  }

  /** The prompt command for a message, with the queueing behavior Pi requires while busy. */
  fun promptCommand(id: String, message: String, busy: Boolean): JSONObject {
    val command = JSONObject().put("id", id).put("type", "prompt").put("message", message)
    // Pi refuses a bare prompt while it is streaming; a queued one arrives when the run ends.
    if (busy) command.put("streamingBehavior", "followUp")
    return command
  }

  /** A dialog method: Pi is blocked until `extension_ui_response` with this id. */
  fun isDialog(record: JSONObject): Boolean =
    record.optString("type") == "extension_ui_request" &&
      listOf("select", "confirm", "input", "editor").contains(record.optString("method"))

  /** `confirm` answers with `confirmed`. Yes and no are both answers; dismiss is [cancelResponse]. */
  fun confirmResponse(id: String, confirmed: Boolean): JSONObject =
    JSONObject().put("type", "extension_ui_response").put("id", id).put("confirmed", confirmed)

  /** `select`, `input` and `editor` answer with the string the person chose or typed. */
  fun valueResponse(id: String, value: String): JSONObject =
    JSONObject().put("type", "extension_ui_response").put("id", id).put("value", value)

  /** Dismiss. Pi treats this as no answer: `undefined` for select/input/editor, `false` for confirm. */
  fun cancelResponse(id: String): JSONObject =
    JSONObject().put("type", "extension_ui_response").put("id", id).put("cancelled", true)
}

/**
 * Text out of a Pi content value.
 *
 * A user message is sometimes a string and sometimes a list of blocks (`{type, text}`). Both are
 * what the person typed; the JSON of the blocks is not.
 */
internal fun piContentText(content: Any?): String {
  if (content == null || content == JSONObject.NULL) return ""
  return when (content) {
    is String -> content.trim()
    is JSONArray -> {
      val parts = ArrayList<String>(content.length())
      for (index in 0 until content.length()) {
        val piece = piContentText(content.opt(index))
        if (piece.isNotEmpty()) parts.add(piece)
      }
      parts.joinToString("\n").trim()
    }
    is JSONObject -> content.optString("text").trim()
    else -> content.toString().trim()
  }
}

private fun stringList(array: JSONArray?): List<String> {
  if (array == null) return emptyList()
  return buildList {
    for (index in 0 until array.length()) {
      val value = array.optString(index)
      if (value.isNotBlank()) add(value)
    }
  }
}

/** A short preview of a tool argument or result. Objects are their JSON, not a blank string. */
private fun preview(value: Any?, limit: Int): String {
  if (value == null || value == JSONObject.NULL) return ""
  val text = when (value) {
    is String -> value
    else -> value.toString()
  }
  return text.take(limit)
}
