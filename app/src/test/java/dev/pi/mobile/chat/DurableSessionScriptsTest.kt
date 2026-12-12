package dev.pi.mobile.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The session surface's bridge calls, against the operations the simplified app uses:
 * `openSession`, `newSession` and `followUp`.
 *
 * Conversation ids are integers, so a numeric id must travel as a JSON number; anything else
 * travels as text for the runtime to reject rather than act on the wrong conversation.
 */
class DurableSessionScriptsTest {
  @Test fun everySessionOpNamesTheRealRuntimeMethod() {
    assertTrue(DurableRuntimeScripts.newSession().startsWith("window.PiNative.newSession()"))
    assertTrue(DurableRuntimeScripts.openSession("7").contains("window.PiNative.openSession("))
    assertTrue(DurableRuntimeScripts.followUp("hi").contains("window.PiNative.followUp("))
  }

  @Test fun everySessionOpIsGuarded() {
    val scripts = listOf(
      DurableRuntimeScripts.openSession("1"),
      DurableRuntimeScripts.newSession(),
      DurableRuntimeScripts.followUp("hello"),
    )
    scripts.forEach { assertTrue(it, it.contains("catch(e=>AndroidNative.postMessage")) }
    // A turn guard builds its error event from JSON, so the failure can carry its request and
    // conversation; the other guards spell it as an object literal.
    scripts.forEach {
      assertTrue(it, it.contains("event:'error'") || it.contains("\"event\":\"error\""))
    }
  }

  /** The runtime refuses a non-integer id, so a numeric string has to arrive as a number. */
  @Test fun numericIdsTravelAsJsonNumbersAndOthersAsText() {
    assertTrue(DurableRuntimeScripts.openSession("7").contains("\"conversationId\":7"))
    assertTrue(DurableRuntimeScripts.openSession("root").contains("\"conversationId\":\"root\""))
  }

  @Test fun aFollowUpCarriesItsTextAndItsRequestId() {
    val followUp = DurableRuntimeScripts.followUp("and then")
    assertTrue(followUp.contains("\"text\":\"and then\""))
    assertTrue(followUp.contains("\"requestId\":\""))
    assertFalse(followUp.contains("\"mode\""))
  }

  @Test fun aHostileIdCannotBreakOutOfTheCall() {
    val hostile = "x\") ; AndroidNative.postMessage('pwned') //"
    val script = DurableRuntimeScripts.openSession(hostile)
    assertTrue(script.contains("\\\""))
    assertFalse(script.contains("\"); AndroidNative.postMessage('pwned') //"))
    assertEquals(1, script.split("catch(e=>AndroidNative.postMessage").size - 1)
  }
}
