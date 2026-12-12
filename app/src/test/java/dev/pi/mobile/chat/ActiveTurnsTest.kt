package dev.pi.mobile.chat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ActiveTurnsTest {
  @Test fun oneConversationSettlingDoesNotStopAnother() {
    val turns = ActiveTurns()
    turns.start("first", 1)
    turns.start("second", 2)
    turns.finish("first")
    assertFalse(turns.contains(1))
    assertTrue(turns.contains(2))
    assertTrue(turns.any)
    turns.finish("second")
    assertFalse(turns.any)
  }
}
