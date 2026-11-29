package dev.pi.mobile.chat

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The session list: selection and ordering. */
class SessionListReducerTest {
  private fun value(current: String?, vararg rows: JSONObject): JSONObject {
    val array = JSONArray()
    rows.forEach { array.put(it) }
    return JSONObject().put("current", current).put("rows", array)
  }

  private fun row(
    id: String,
    name: String = id,
    created: Long = 0L,
    modified: Long = 0L,
    messageCount: Int = 0,
    owner: String? = null,
    current: Boolean = false,
  ): JSONObject = JSONObject().apply {
    put("id", id)
    put("name", name)
    put("created", created)
    put("modified", modified)
    put("messageCount", messageCount)
    if (owner != null) put("owner", owner)
    put("current", current)
  }

  @Test fun parsesEveryFieldOfThePayload() {
    val state = SessionListReducer.fromValue(value("b", row("b", "Beta", created = 10L, modified = 900L, messageCount = 4, owner = "task-1", current = true)))
    assertEquals("b", state.currentId)
    assertEquals(1, state.rows.size)
    val only = state.rows.single()
    assertEquals("b", only.id)
    assertEquals("Beta", only.name)
    assertEquals(10L, only.created)
    assertEquals(900L, only.modified)
    assertEquals(4, only.messageCount)
    assertEquals("task-1", only.owner)
    assertTrue(only.current)
  }

  @Test fun anAbsentOrNullPayloadIsAnEmptyListRatherThanACrash() {
    assertTrue(SessionListReducer.fromValue(null).rows.isEmpty())
    val missing = SessionListReducer.fromValue(JSONObject())
    assertTrue(missing.rows.isEmpty())
    assertNull(missing.currentId)
  }

  @Test fun rowsWithoutAnIdAreDroppedAndABlankNameFallsBackToTheId() {
    val state = SessionListReducer.fromValue(value(null, row("", "nameless"), row("keep")))
    assertEquals(listOf("keep"), state.rows.map { it.id })
    assertEquals("keep", state.rows.single().name)
  }

  @Test fun theCurrentSessionSortsFirstThenMostRecentlyModified() {
    // The payload order is deliberately not the display order.
    val state = SessionListReducer.fromValue(
      value(
        "a",
        row("c", modified = 300L),
        row("a", modified = 100L),
        row("b", modified = 500L),
      ),
    )
    assertEquals(listOf("a", "b", "c"), state.rows.map { it.id })
  }

  @Test fun aPayloadWithoutACurrentIdFallsBackToTheRowFlaggedCurrent() {
    val state = SessionListReducer.fromValue(value(null, row("a", modified = 500L), row("b", modified = 100L, current = true)))
    assertEquals("b", state.currentId)
    assertEquals("b", state.rows.first().id)
  }

  @Test fun tiesKeepThePayloadOrderSoTheListNeverJitters() {
    val state = SessionListReducer.fromValue(value(null, row("a", modified = 100L), row("b", modified = 100L), row("c", modified = 100L)))
    assertEquals(listOf("a", "b", "c"), state.rows.map { it.id })
  }

  @Test fun selectingASessionMarksExactlyOneRowCurrent() {
    val state = SessionListReducer.fromValue(value("a", row("a"), row("b")))
    val selected = SessionListReducer.select(state, "b")
    assertEquals("b", selected.currentId)
    assertEquals(listOf("b"), selected.rows.filter { it.current }.map { it.id })
    // An unknown or cleared id leaves nothing selected rather than a stale row.
    assertNull(SessionListReducer.select(state, "zzz").currentId)
    assertNull(SessionListReducer.select(state, null).currentId)
    assertTrue(SessionListReducer.select(state, "b").rows.none { it.id == "a" && it.current })
  }

}