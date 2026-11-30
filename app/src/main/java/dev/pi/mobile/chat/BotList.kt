package dev.pi.mobile.chat

import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/**
 * One bot in the roster: an identity that owns a conversation, not the conversation itself.
 *
 * Mirrors the `bots` payload rows (`runtime/src/bots.mjs`): `{id, name, role, instructions, model,
 * approvalMode, threadId, activity}`. A field the payload does not carry stays absent or defaulted —
 * nothing is invented for a bot whose record never said it.
 */
data class BotRow(
  val id: String,
  val name: String,
  /** The one-line "what it does", shown under the name. Empty when the person wrote none. */
  val role: String = "",
  /** The job in the model's own words: what this bot is told on every turn. */
  val instructions: String = "",
  val provider: String? = null,
  val modelId: String? = null,
  /** What it may do without asking; the tool gate enforces it. */
  val approvalMode: ApprovalMode = ApprovalMode.DEFAULT,
  /** The conversation its turns land in, as a string like every other session id in the UI. */
  val threadId: String? = null,
  /** True while this bot's conversation is the one on screen. */
  val current: Boolean = false,
  /** `working` | `waiting-on-you` | `idle`, from the runtime's own task list. Absent means unknown. */
  val activity: String = "",
) {
  /** The roster dot's colour: honest for each state, quiet when there is nothing to say. */
  val isWorking: Boolean get() = activity == "working"
  val isWaiting: Boolean get() = activity == "waiting-on-you"
  /** The model line the roster shows: `provider/model`, or a plain "app default". */
  val modelLine: String
    get() = if (provider.isNullOrBlank() || modelId.isNullOrBlank()) "" else "$provider/$modelId"

  /** Two characters for the avatar: the name's initials, never a fabricated image. */
  val initials: String
    get() = name.split(' ', '-', '_')
      .filter { it.isNotBlank() }
      .take(2)
      .joinToString("") { it.take(1).uppercase(Locale.US) }
      .ifEmpty { name.take(2).uppercase(Locale.US) }
}

/** The roster: bots in display order, plus which bot (if any) is open right now. */
data class BotList(val rows: List<BotRow> = emptyList()) {
  val current: BotRow? get() = rows.firstOrNull { it.current }
}

/**
 * Pure projection of the `bots` bridge payload.
 *
 * The host sends newest-first already; this keeps that order instead of re-sorting, so the roster a
 * reader saw does not reshuffle when one bot is edited. The open bot is marked by its conversation
 * id ([currentThread]), because "open" is a property of the session surface, not of the record.
 */
object BotListReducer {
  fun fromValue(value: JSONObject?, currentThread: String? = null): BotList {
    val array = value?.optJSONArray("bots") ?: JSONArray()
    val rows = ArrayList<BotRow>(array.length())
    for (index in 0 until array.length()) {
      val row = array.optJSONObject(index)?.let { rowOf(it, currentThread) } ?: continue
      rows.add(row)
    }
    return BotList(rows)
  }

  private fun rowOf(json: JSONObject, currentThread: String?): BotRow? {
    val id = json.optString("id").trim()
    val name = json.optString("name").trim()
    if (id.isEmpty() || name.isEmpty()) return null
    val model = json.optJSONObject("model")
    val thread = json.optLong("threadId").takeIf { json.has("threadId") && !json.isNull("threadId") }?.toString()
    return BotRow(
      id = id,
      name = name,
      role = json.optString("role").trim(),
      instructions = json.optString("instructions"),
      provider = model?.optString("provider")?.takeIf { it.isNotBlank() },
      modelId = model?.optString("modelId")?.takeIf { it.isNotBlank() },
      // An unknown level reads as `ask`: the record is the runtime's, and a level this build does not
      // know is one it cannot safely claim is permissive.
      approvalMode = ApprovalMode.ofWire(json.optString("approvalMode")),
      threadId = thread,
      current = thread != null && thread == currentThread,
      activity = json.optString("activity").takeIf { it == "working" || it == "waiting-on-you" || it == "idle" } ?: "",
    )
  }

  /** Mark the bot whose conversation is open; every other row keeps its own timestamp. */
  fun select(state: BotList, currentThread: String?): BotList =
    BotList(state.rows.map { it.copy(current = it.threadId != null && it.threadId == currentThread) })


  /** What the roster says under a bot's name: its job, else its model, else nothing. */
  fun subtitle(row: BotRow): String = when {
    row.role.isNotBlank() -> row.role
    row.modelLine.isNotBlank() -> row.modelLine
    else -> ""
  }

  /**
   * The line under a working bot: what it is doing, in the words both dusk bot and OpenBot use.
   * Idle has nothing to add, so the job stays the only line.
   */
  fun statusLine(row: BotRow): String = when {
    row.isWaiting -> "Needs you"
    row.isWorking -> "Working"
    else -> ""
  }

  /**
   * The home's one-line team state, in the same vocabulary as the roster: how many teammates there
   * are, who needs a person, who is at work, and who orchestrates. Empty and quiet teams say the count only.
   */
  fun teamSummary(rows: List<BotRow>): String {
    if (rows.isEmpty()) return "No teammates yet"
    val waiting = rows.count { it.isWaiting }
    val working = rows.count { it.isWorking }
    val needs = when {
      waiting == 0 -> ""
      waiting == 1 -> "1 needs you"
      else -> "$waiting need you"
    }
    val busy = if (working > 0) "$working working" else ""
    val count = "${rows.size} ${if (rows.size == 1) "bot" else "bots"}"
    return listOf(count, needs, busy).filter { it.isNotBlank() }.joinToString(" · ")
  }

  /**
   * Contacts that need a person come first, then ones at work, then the rest.
   * Within a band the roster order is kept, so a frame does not reshuffle idle bots.
   */
  fun attentionFirst(rows: List<BotRow>): List<BotRow> {
    val waiting = ArrayList<BotRow>()
    val working = ArrayList<BotRow>()
    val rest = ArrayList<BotRow>()
    for (row in rows) {
      when {
        row.isWaiting -> waiting.add(row)
        row.isWorking -> working.add(row)
        else -> rest.add(row)
      }
    }
    return waiting + working + rest
  }

}
