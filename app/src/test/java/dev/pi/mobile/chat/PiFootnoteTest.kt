package dev.pi.mobile.chat

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The MORE footnote is one line on two different screens. Both build it through [piFootnote] and
 * render it through `PiFootnoteLine`, so the text role, order and geometry cannot drift apart.
 */
class PiFootnoteTest {
  @Test fun `home and chat footnotes share one field order and one version`() {
    assertEquals(
      "1 bot · READY · App private · 0.1.0",
      piFootnote(headline = "1 bot", state = "READY", workspace = "App private"),
    )
    assertEquals(
      "xai/grok-4.7 · Low · 132k · 6% · READY · App private · 0.1.0",
      piFootnote(
        headline = "xai/grok-4.7",
        detail = "Low · 132k · 6%",
        state = "READY",
        workspace = "App private",
      ),
    )
  }

  @Test fun `blank fields are dropped so neither screen gets an empty separator`() {
    assertEquals(
      "No teammates yet · STARTING · 0.1.0",
      piFootnote(headline = "No teammates yet", state = "STARTING", workspace = ""),
    )
  }
}
