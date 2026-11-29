package dev.pi.mobile.chat

import org.json.JSONArray
import org.json.JSONObject

/**
 * One conversation the host knows about.
 *
 * Mirrors the `conversations` payload rows (`{id, name, created, modified, messageCount, owner,
 * current}`) the host pushes over the bridge. Timestamps are epoch milliseconds.
 */
data class SessionRow(
  val id: String,
  val name: String,
  val created: Long = 0L,
  val modified: Long = 0L,
  val messageCount: Int = 0,
  val owner: String? = null,
  val current: Boolean = false,
)

/** The session list: which conversation is selected plus the rows in display order. */
data class SessionList(
  val currentId: String? = null,
  val rows: List<SessionRow> = emptyList(),
) {
  val current: SessionRow? get() = rows.firstOrNull { it.id == currentId }
}

/**
 * Pure projection of the `conversations` bridge payload: selection and stable ordering (current
 * first, then most recently modified).
 */
object SessionListReducer {
  fun fromValue(value: JSONObject?): SessionList {
    if (value == null) return SessionList()
    val rows = rowsOf(value.optJSONArray("rows"))
    val declared = text(value.optString("current"))
    val currentId = declared ?: rows.firstOrNull { it.current }?.id
    return SessionList(currentId, order(rows, currentId))
  }

  /** Current first, then most recently modified; equal keys keep payload order (stable sort). */
  fun order(rows: List<SessionRow>, currentId: String?): List<SessionRow> =
    rows.sortedWith(
      compareByDescending<SessionRow> { it.id == currentId }.thenByDescending { it.modified },
    )

  /** Select a session (or clear the selection with null). An unknown id selects nothing. */
  fun select(state: SessionList, id: String?): SessionList {
    val target = id?.takeIf { candidate -> state.rows.any { it.id == candidate } }
    val rows = state.rows.map { it.copy(current = it.id == target) }
    return SessionList(target, order(rows, target))
  }

  private fun rowsOf(array: JSONArray?): List<SessionRow> {
    if (array == null) return emptyList()
    return buildList {
      for (index in 0 until array.length()) {
        val row = array.optJSONObject(index) ?: continue
        val id = row.optString("id")
        if (id.isBlank()) continue
        add(
          SessionRow(
            id = id,
            name = row.optString("name").ifBlank { id },
            created = row.optLong("created").coerceAtLeast(0L),
            modified = row.optLong("modified").coerceAtLeast(0L),
            messageCount = row.optInt("messageCount").coerceAtLeast(0),
            owner = text(row.optString("owner")),
            current = row.optBoolean("current"),
          ),
        )
      }
    }
  }

  /** A JSON `null` (which `optString` may report as the text "null") is an absent value. */
  private fun text(value: String): String? = value.takeIf { it.isNotBlank() && it != "null" }
}
