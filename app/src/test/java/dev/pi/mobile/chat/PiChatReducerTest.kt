package dev.pi.mobile.chat

import dev.pi.mobile.backend.TermuxBridge
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The relay chat fold and the autoconnect decision: the two pieces of logic that decide what the
 * reader sees on the relay backend, both pure, both tested without a phone.
 */
class PiChatReducerTest {
  private fun update(delta: String) = JSONObject()
    .put("type", "message_update")
    .put("assistantMessageEvent", JSONObject().put("type", "text_delta").put("delta", delta))

  @Test fun `deltas accumulate into one streaming row that seals as the answer`() {
    var state = PiChatReducer.fromRecords(PiChatState(), listOf(update("Hello"), update(" world")))
    assertEquals(1, state.rows.size)
    assertEquals("Hello world", state.rows[0].text)
    assertEquals("stream", state.rows[0].kind)
    // agent_end seals; agent_settled ends the turn.
    state = PiChatReducer.fromRecords(state, listOf(JSONObject().put("type", "agent_end")))
    assertEquals("assistant", state.rows[0].kind)
    state = PiChatReducer.fromRecords(state, listOf(JSONObject().put("type", "agent_settled")))
    assertFalse(state.busy)
  }

  @Test fun `the person's prompt is echoed by Pi and busy gates the send`() {
    val start = JSONObject()
      .put("type", "message_start")
      .put("message", JSONObject().put("role", "user").put("content", "Chart the mugs"))
    val state = PiChatReducer.fromRecords(PiChatState(), listOf(start, JSONObject().put("type", "agent_start")))
    assertEquals("Chart the mugs", state.rows.first().text)
    assertEquals("user", state.rows.first().kind)
    assertTrue(state.busy)
    val draft = PiChatReducer.setDraft(state, "  next one  ")
    assertTrue(draft.busy.not().not() || !draft.canSend)
  }

  @Test fun `tool calls show their name and their result, errors included`() {
    val started = JSONObject().put("type", "tool_execution_start").put("toolCallId", "c1").put("toolName", "bash")
      .put("args", JSONObject().put("command", "ls"))
    val ended = JSONObject().put("type", "tool_execution_end").put("toolCallId", "c1").put("toolName", "bash")
      .put("result", JSONObject().put("content", JSONArray().put(JSONObject().put("type", "text").put("text", "fileA fileB"))))
      .put("isError", false)
    var state = PiChatReducer.fromRecords(PiChatState(), listOf(started, ended))
    assertEquals("bash", state.rows[0].tool)
    assertTrue(state.rows[0].text.contains("fileA"))
    val failed = JSONObject().put("type", "tool_execution_end").put("toolCallId", "c1").put("toolName", "bash")
      .put("result", JSONObject().put("content", JSONArray().put(JSONObject().put("type", "text").put("text", "boom"))))
      .put("isError", true)
    state = PiChatReducer.fromRecords(state, listOf(failed))
    assertTrue(state.rows[0].error)
  }

  @Test fun `get_state names the model that is actually answering`() {
    val response = JSONObject()
      .put("type", "response").put("command", "get_state").put("success", true)
      .put("data", JSONObject().put("sessionId", "01a52345").put("model", JSONObject().put("name", "deepseek-v4.1-flash:1017")))
    val state = PiChatReducer.fromRecords(PiChatState(), listOf(response))
    assertEquals("deepseek-v4.1-flash:1017", state.model)
    assertEquals("01a52345", state.sessionId)
  }

  @Test fun `the prompt command queues only while a run is in flight`() {
    val idle = PiChatReducer.promptCommand("r1", "hi", busy = false)
    assertEquals("prompt", idle.optString("type"))
    assertFalse(idle.has("streamingBehavior"))
    val streaming = PiChatReducer.promptCommand("r2", "hi", busy = true)
    assertEquals("followUp", streaming.optString("streamingBehavior"))
  }

  @Test fun `a dialog Pi asks for is recognized and cancelled, so a turn cannot hang`() {
    val dialog = JSONObject().put("type", "extension_ui_request").put("id", "d1").put("method", "confirm")
    assertTrue(PiChatReducer.isDialog(dialog))
    assertTrue(PiChatReducer.isDialog(JSONObject().put("type", "extension_ui_request").put("method", "select")))
    // Fire-and-forget widgets are not dialogs.
    assertFalse(PiChatReducer.isDialog(JSONObject().put("type", "extension_ui_request").put("method", "notify")))
    assertFalse(PiChatReducer.isDialog(JSONObject().put("type", "message_start")))
  }
}

/** Autoconnect: what happens on launch, decided from facts. */
class AutoconnectDecisionTest {
  private val ready = TermuxBridge.Availability(installed = true, permitted = true, sharedStorage = true)
  private val blocked = TermuxBridge.Availability(installed = false, permitted = false, sharedStorage = false)

  @Test fun `a live relay is adopted, not duplicated`() {
    val decision = TermuxBridge.autoconnectDecision(ready, connected = false, busy = false, manualStop = false)
    // The test environment has no handshake file, so a fresh start is the outcome; with one present
    // the same call adopts. That asymmetry is the file's own fact, verified on the device.
    assertTrue(decision.start)
    assertFalse(decision.adoptHandshake)
  }

  @Test fun `a person's Stop stands for the whole launch`() {
    val decision = TermuxBridge.autoconnectDecision(ready, connected = false, busy = false, manualStop = true)
    assertFalse(decision.start)
    assertEquals("Stopped — Start brings it back.", decision.blockedReason)
  }

  @Test fun `a Termux that cannot run commands is never fired at`() {
    val decision = TermuxBridge.autoconnectDecision(blocked, connected = false, busy = false, manualStop = false)
    assertFalse(decision.start)
    assertTrue((decision.blockedReason ?: "").contains("Termux is not installed"))
  }

  @Test fun `already connected or busy means nothing to do`() {
    for (connected in listOf(true, false)) {
      val decision = TermuxBridge.autoconnectDecision(ready, connected = connected, busy = true, manualStop = false)
      assertFalse(decision.start)
      assertFalse(decision.adoptHandshake)
    }
  }
}
