package dev.pi.mobile.chat

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import dev.pi.mobile.PiIcons
import dev.pi.mobile.theme.PiAITheme
import dev.pi.mobile.theme.PiForeground
import dev.pi.mobile.theme.PiScreenFrame
import dev.pi.mobile.theme.PiSecondary
import dev.pi.mobile.theme.PiSpace
import dev.pi.mobile.theme.PiType

/**
 * Debug-only: renders the chat chrome over sample text so the bars can be looked at without a
 * teammate existing on the device. Not part of the app.
 */
class ChromePreviewActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    setContent {
      PiAITheme { Preview() }
    }
  }
}

@Composable
private fun Preview() {
  PiScreenFrame {
    Box(Modifier.fillMaxSize()) {
      SampleTranscript()
      ChatHeader(
        title = "Echo",
        subtitle = "Research · summaries",
        avatarInitials = "EK",
        backLabel = "Team",
        onBack = {},
        actionLabel = "More",
        actionGlyph = PiIcons.more,
        onAction = {},
        live = false,
        modifier = Modifier.align(Alignment.TopCenter),
      )
      ComposerDock(
        draft = "",
        busy = false,
        ready = true,
        placeholder = "Message Echo…",
        onDraft = {},
        onSend = {},
        onStop = {},
        footer = {},
        modifier = Modifier.align(Alignment.BottomCenter),
      )
    }
  }
}

@Composable
private fun SampleTranscript() {
  Column(
    Modifier.fillMaxSize().padding(horizontal = PiSpace.Screen, vertical = PiSpace.x16),
    verticalArrangement = Arrangement.spacedBy(PiSpace.x4),
  ) {
    Text("Weekly summary filed under notes/week-50.md.", style = PiType.Prose, color = dev.pi.mobile.theme.PiError)
    Text("Where is last quarter's ledger?", style = PiType.Prose, color = PiSecondary)
    Text("Read the 14-page draft. Two claims lack a source and the budget table does not add up.", style = PiType.Prose, color = PiForeground)
    Text("The risky parts are the revenue forecast and the hiring plan.", style = PiType.Prose, color = PiForeground)
    Spacer(Modifier.weight(1f))
  }
}