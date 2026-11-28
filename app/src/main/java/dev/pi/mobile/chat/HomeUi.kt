package dev.pi.mobile.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pi.mobile.PiAccent
import dev.pi.mobile.PiBackendState
import dev.pi.mobile.PiBackground
import dev.pi.mobile.PiError
import dev.pi.mobile.PiForeground
import dev.pi.mobile.PiHairline
import dev.pi.mobile.PiSecondary
import dev.pi.mobile.PiSurface
import dev.pi.mobile.theme.PiLabel
import dev.pi.mobile.theme.PiRule
import dev.pi.mobile.theme.PiSpace
import dev.pi.mobile.theme.PiType

/**
 * The front of the app: the team, not a conversation.
 *
 * This is the shape both apps this product is modelled on converged on — dusk bot opens on its
 * contacts, OpenBot on its bot list — because the thing a person manages is *who is working*, and a
 * transcript is what one of them did. The home carries three groups, in the order a person needs
 * them: the Termux Pi (the real agent, connected or not, one tap from its chat), the roster (each
 * bot with its live state), and the maker of new bots. The embedded conversation list stays where
 * it was, one row down, for the backend that still uses it.
 */
@Composable
internal fun BotsHome(
  workspaceLine: String,
  bots: BotList,
  piBackend: PiBackendState,
  onOpenBot: (BotRow) -> Unit,
  onEditBot: (BotRow) -> Unit,
  onArchiveBot: (BotRow) -> Unit,
  onNewBot: () -> Unit,
  onOpenPiChat: () -> Unit,
  onOpenPiSheet: () -> Unit,
  onOpenSessions: () -> Unit,
) {
  Column(Modifier.fillMaxSize().background(PiBackground)) {
    // The header carries the workspace, because the folder is still where everything runs.
    Row(
      Modifier.fillMaxWidth().heightIn(min = PiSpace.Header).padding(horizontal = PiSpace.Screen),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text("Pi", style = PiType.Title, color = PiForeground)
      Spacer(Modifier.weight(1f))
      Text(workspaceLine, style = PiType.Meta, color = PiSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    PiRule()
    LazyColumn(Modifier.fillMaxSize()) {
      // The real Pi first: on this backend the app is its client, and its state is the first fact.
      item(key = "pi-card") {
        PiCard(state = piBackend, onOpenChat = onOpenPiChat, onOpenSheet = onOpenPiSheet)
      }
      item(key = "team-label") {
        PiLabel(
          if (bots.isEmpty) "TEAM" else "TEAM · ${bots.rows.size}",
          color = PiSecondary,
          modifier = Modifier.padding(start = PiSpace.Screen, top = PiSpace.x3, bottom = PiSpace.x1),
        )
      }
      if (bots.isEmpty) {
        item(key = "no-bots") {
          HomeNote("No bots yet. A bot has a job, its own folder and its own model — and can hand work to the others.")
        }
      } else {
        items(bots.rows.size, key = { bots.rows[it].id }) { index ->
          val row = bots.rows[index]
          HomeBotRow(
            row = row,
            onOpen = { onOpenBot(row) },
            onEdit = { onEditBot(row) },
            onArchive = { onArchiveBot(row) },
          )
        }
      }
      item(key = "new-bot") {
        HomeActionRow(text = "New bot", accent = true, onClick = onNewBot)
      }
      item(key = "sessions-label") {
        PiLabel(
          "EMBEDDED",
          color = PiSecondary,
          modifier = Modifier.padding(start = PiSpace.Screen, top = PiSpace.x4, bottom = PiSpace.x1),
        )
      }
      item(key = "sessions") {
        HomeActionRow(text = "Conversations", accent = false, onClick = onOpenSessions)
      }
      item(key = "sessions-note") {
        HomeNote("The app's own runtime: your bots run here until the Termux Pi takes them over.")
      }
    }
  }
}

/**
 * The Termux Pi card.
 *
 * Connected, it is the door to the relay chat and shows the model actually answering — the one fact
 * the old settings surface used to pretend to manage. Not connected, it says why in the words the
 * decision gave, and offers the sheet where Start and the install live.
 */
@Composable
private fun PiCard(state: PiBackendState, onOpenChat: () -> Unit, onOpenSheet: () -> Unit) {
  Column(
    Modifier
      .fillMaxWidth()
      .clickable { if (state.connected) onOpenChat() else onOpenSheet() }
      .background(PiSurface)
      .border(1.dp, PiHairline)
      .padding(horizontal = PiSpace.Screen, vertical = PiSpace.x3),
  ) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      // The live dot: the home answers "is the real Pi on" before anything else does.
      Box(
        Modifier.size(9.dp).background(
          when {
            state.connected -> PiAccent
            state.busy -> PiAccent
            else -> PiHairline
          },
          CircleShape,
        ),
      )
      Spacer(Modifier.width(PiSpace.x3))
      Column(Modifier.weight(1f)) {
        Text("Pi in Termux", style = PiType.Ui, color = PiForeground)
        Text(
          when {
            state.connected && state.chat.model.isNotBlank() ->
              "Connected · ${state.chat.model}"
            state.connected -> "Connected"
            else -> state.status
          },
          style = PiType.Meta,
          color = if (state.connected) PiSecondary else PiSecondary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      Text(
        if (state.connected) "open" else "set up",
        style = PiType.UiSmall,
        color = if (state.connected) PiAccent else PiSecondary,
      )
    }
    if (state.connected) {
      Text(
        "Model, sign-in and sessions live in Termux (pi login). The pickers in Settings drive the embedded runtime.",
        style = PiType.Micro,
        color = PiSecondary,
        modifier = Modifier.padding(top = PiSpace.x2),
      )
    }
  }
}

/** One bot on the home: avatar, name, job, live state — and the actions that manage it. */
@Composable
private fun HomeBotRow(row: BotRow, onOpen: () -> Unit, onEdit: () -> Unit, onArchive: () -> Unit) {
  Row(
    Modifier
      .fillMaxWidth()
      .heightIn(min = PiSpace.Row + PiSpace.x2)
      .clickable { onOpen() }
      .padding(horizontal = PiSpace.Screen),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(
      Modifier.size(34.dp).background(PiSurface, CircleShape).border(1.dp, PiHairline, CircleShape),
      contentAlignment = Alignment.Center,
    ) {
      Text(row.initials, style = PiType.BodySmall, color = PiSecondary)
    }
    Spacer(Modifier.width(PiSpace.x3))
    Column(Modifier.weight(1f)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        if (row.isWorking) Box(Modifier.size(7.dp).background(PiAccent, CircleShape))
        if (row.isWaiting) Box(Modifier.size(7.dp).background(PiError, CircleShape))
        if (row.isWorking || row.isWaiting) Spacer(Modifier.width(PiSpace.x2))
        Text(row.name, style = PiType.Ui, color = PiForeground, maxLines = 1, overflow = TextOverflow.Ellipsis)
      }
      val subtitle = BotListReducer.subtitle(row)
      if (subtitle.isNotEmpty()) {
        Text(
          subtitle,
          style = PiType.Meta,
          color = PiSecondary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
    Column(horizontalAlignment = Alignment.End) {
      Text("edit", style = PiType.Meta, color = PiSecondary, modifier = Modifier.clickable { onEdit() })
      Text("hide", style = PiType.Meta, color = PiSecondary, modifier = Modifier.clickable { onArchive() })
    }
  }
}

/** One row that does something, in the accent colour of the thing it makes. */
@Composable
private fun HomeActionRow(text: String, accent: Boolean, onClick: () -> Unit) {
  Row(
    Modifier
      .fillMaxWidth()
      .heightIn(min = PiSpace.TouchMin)
      .clickable { onClick() }
      .padding(horizontal = PiSpace.Screen),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(text, style = PiType.Ui, color = if (accent) PiAccent else PiForeground)
  }
}

@Composable
private fun HomeNote(text: String) {
  Text(
    text,
    style = PiType.Meta,
    color = PiSecondary,
    modifier = Modifier.padding(horizontal = PiSpace.Screen, vertical = PiSpace.x2),
  )
}

/**
 * The Termux Pi chat: prompts in, Pi's stream rendered as rows.
 *
 * Deliberately the simplest honest transcript — Pi keeps its own in Termux, and this is the window
 * onto the live turn. The model in the header is the one Pi itself reported over `get_state`, so the
 * answer to "what am I talking to" never comes from the app's own settings again.
 */
@Composable
internal fun PiChatScreen(
  state: PiBackendState,
  onDraft: (String) -> Unit,
  onSend: () -> Unit,
  onBack: () -> Unit,
) {
  Column(Modifier.fillMaxSize().background(PiBackground)) {
    Row(
      Modifier.fillMaxWidth().heightIn(min = PiSpace.Header).padding(horizontal = PiSpace.Screen),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text("back", style = PiType.UiSmall, color = PiAccent, modifier = Modifier.clickable { onBack() })
      Spacer(Modifier.weight(1f))
      Column(horizontalAlignment = Alignment.End) {
        Text("Pi in Termux", style = PiType.Ui, color = PiForeground)
        Text(
          if (state.chat.model.isNotBlank()) state.chat.model else state.status,
          style = PiType.Meta,
          color = PiSecondary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
    PiRule()
    LazyColumn(
      Modifier.weight(1f).fillMaxWidth().padding(horizontal = PiSpace.Screen),
      reverseLayout = false,
    ) {
      items(state.chat.rows.size, key = { state.chat.rows[it].id }) { index ->
        val row = state.chat.rows[index]
        when (row.kind) {
          "user" -> PiChatBubble(text = row.text, accent = true)
          "stream", "assistant" -> PiChatBubble(text = row.text.ifBlank { "…" }, accent = false)
          "tool" -> Column(Modifier.padding(vertical = PiSpace.x1)) {
            Text(
              (if (row.error) "✗ " else "· ") + row.tool,
              style = PiType.Meta,
              color = if (row.error) PiError else PiSecondary,
            )
            if (row.text.isNotBlank() && row.text != row.tool) {
              Text(row.text, style = PiType.Micro, color = PiSecondary, maxLines = 6, overflow = TextOverflow.Ellipsis)
            }
          }
          "error" -> PiChatBubble(text = row.text, accent = false, error = true)
        }
      }
    }
    PiRule()
    Row(
      Modifier.fillMaxWidth().padding(horizontal = PiSpace.Screen, vertical = PiSpace.x2),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      PiChatComposer(
        value = state.chat.draft,
        onValueChange = onDraft,
        enabled = !state.chat.busy,
        modifier = Modifier.weight(1f),
      )
      Spacer(Modifier.width(PiSpace.x2))
      Text(
        if (state.chat.busy) "…" else "send",
        style = PiType.Ui,
        color = if (state.chat.canSend) PiAccent else PiSecondary,
        modifier = Modifier.clickable(enabled = state.chat.canSend) { onSend() },
      )
    }
  }
}

/** One message: the person's, Pi's, or an error — flush left, distinguished by colour only. */
@Composable
private fun PiChatBubble(text: String, accent: Boolean, error: Boolean = false) {
  Text(
    text,
    style = PiType.BodySmall,
    color = when {
      error -> PiError
      accent -> PiAccent
      else -> PiForeground
    },
    modifier = Modifier.padding(vertical = PiSpace.x2),
  )
}

/** A plain monospace composer, no chips: this chat sends words to the real Pi. */
@Composable
private fun PiChatComposer(value: String, onValueChange: (String) -> Unit, enabled: Boolean, modifier: Modifier = Modifier) {
  androidx.compose.foundation.text.BasicTextField(
    value = value,
    onValueChange = onValueChange,
    enabled = enabled,
    singleLine = true,
    textStyle = androidx.compose.ui.text.TextStyle(color = PiForeground, fontSize = 15.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
    cursorBrush = androidx.compose.ui.graphics.SolidColor(PiAccent),
    modifier = modifier,
    decorationBox = { inner ->
      Box(Modifier.fillMaxWidth()) {
        inner()
        if (value.isEmpty()) {
          Text(if (enabled) "Message Pi…" else "Pi is working…", style = PiType.Meta, color = PiSecondary)
        }
      }
    },
  )
}

// Shapes referenced above that keep this file self-contained; RectangleShape is used by the sheet family.
internal val HomeShapes = RectangleShape
