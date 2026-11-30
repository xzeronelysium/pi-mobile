package dev.pi.mobile.chat

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The session frames `runtime/src/host.mjs` emits that still have a typed meaning: activation and
 * the payload-free operation notices. The conversation list is deliberately ignored.
 */
class DurableSessionEventTest {

  @Test fun anActivationNamesTheConversationNowBeingRead() {
    val event = DurableEvent.parse(JSONObject().put("event", "session").put("conversationId", "9")) as DurableEvent.Switched
    assertEquals("9", event.id)
  }

  @Test fun anUnrelatedEventIsNeverGuessedIntoARealOne() {
    // `switched` is not a frame this build knows (the real activation frame is `session`), and an
    // invented name matches none: neither is guessed into a product event. Both are surfaced as
    // [DurableEvent.Unknown] with their own type rather than dropped.
    val unrelated = DurableEvent.parse(JSONObject().put("event", "something.new")) as DurableEvent.Unknown
    assertEquals("something.new", unrelated.type)
    val switched = DurableEvent.parse(JSONObject().put("event", "switched")) as DurableEvent.Unknown
    assertEquals("switched", switched.type)
  }
}
