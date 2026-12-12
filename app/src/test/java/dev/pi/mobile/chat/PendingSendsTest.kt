package dev.pi.mobile.chat

import org.junit.Assert.*
import org.junit.Test

class PendingSendsTest {
  @Test fun preparationReservesItsConversationAndOnlyItsOwnResultCanSettleIt() {
    val pending = PendingSends()
    val first = ComposerDraft("first")
    assertTrue(pending.start(1, "r1", first))
    assertFalse(pending.start(1, "r2", ComposerDraft("second")))
    assertNull(pending.finish(1, "r2"))
    assertEquals(first, pending.finish(1, "r1"))
    assertTrue(pending.start(1, "r3", ComposerDraft("third")))
  }
}
