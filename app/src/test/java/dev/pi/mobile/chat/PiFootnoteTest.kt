package dev.pi.mobile.chat

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The MORE footnote is one line on two different screens. Both build it through [piFootnote] and
 * render it through `PiFootnoteLine`, so the text role, order and geometry cannot drift apart.
 */
class PiFootnoteTest {
  @Test fun `home and chat footnotes share one field order`() {
    // The version follows the headline so it can never orphan onto the reserved second line.
    assertEquals(
      "1 bot · 1.2.0 · READY · App private",
      piFootnote(headline = "1 bot", state = "READY", workspace = "App private", version = "1.2.0"),
    )
    assertEquals(
      "xai/grok-4.7 · 1.2.0 · Low · 132k · 6% · READY · App private",
      piFootnote(
        headline = "xai/grok-4.7",
        detail = "Low · 132k · 6%",
        state = "READY",
        workspace = "App private",
        version = "1.2.0",
      ),
    )
  }

  @Test fun `blank fields are dropped so neither screen gets an empty separator`() {
    assertEquals(
      "No teammates yet · 1.2.0 · STARTING",
      piFootnote(headline = "No teammates yet", state = "STARTING", workspace = "", version = "1.2.0"),
    )
  }
}
