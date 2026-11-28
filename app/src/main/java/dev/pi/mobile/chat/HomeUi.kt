package dev.pi.mobile.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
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
 * The front of the app: a list of contacts.
 *
 * dusk bot opens on the people you text. OpenBot opens on the same list, with anyone who needs you
 * at the top. A row is a bot — name, job, and whether it is working or waiting — and the tap opens
 * that bot's chat. The Termux Pi is the computer at the foot of the list, not a second product, and
 * the old session list is not a door on this screen.
 */
@Composable
internal fun BotsHome(
  bots: BotList,
  piBackend: PiBackendState,
  onOpenBot: (BotRow) -> Unit,
  onNewBot: () -> Unit,
  onOpenModels: () -> Unit,
  onOpenPiChat: () -> Unit,
  onOpenPiSheet: () -> Unit,
) {
  val rows = BotListReducer.attentionFirst(bots.rows)
  Column(
    Modifier
      .fillMaxSize()
      .background(PiBackground)
      .statusBarsPadding()
      .navigationBarsPadding(),
  ) {
    Row(
      Modifier.fillMaxWidth().heightIn(min = PiSpace.Header).padding(horizontal = PiSpace.Screen),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text("Pi", style = PiType.Title, color = PiForeground)
      Spacer(Modifier.weight(1f))
      Text(
        "models",
        style = PiType.UiSmall,
        color = PiAccent,
        modifier = Modifier.clickable(role = Role.Button, onClick = onOpenModels).padding(vertical = PiSpace.x2),
      )
    }
    PiRule()
    LazyColumn(Modifier.fillMaxSize()) {
      item(key = "team-label") {
        PiLabel(
          if (rows.isEmpty()) "TEAM" else "TEAM · ${rows.size}",
          color = PiSecondary,
          modifier = Modifier.padding(start = PiSpace.Screen, top = PiSpace.x3, bottom = PiSpace.x1),
        )
      }
      if (rows.isEmpty()) {
        item(key = "no-bots") {
          HomeNote("No bots yet. One bot is one job and one chat. It keeps its own notes and its own folder.")
        }
      } else {
        items(rows.size, key = { rows[it].id }) { index ->
          ContactRow(row = rows[index], onOpen = { onOpenBot(rows[index]) })
        }
      }
      item(key = "new-bot") {
        HomeActionRow(text = "New bot", accent = true, onClick = onNewBot)
      }
      item(key = "computer-label") {
        PiLabel(
          "COMPUTER",
          color = PiSecondary,
          modifier = Modifier.padding(start = PiSpace.Screen, top = PiSpace.x4, bottom = PiSpace.x1),
        )
      }
      item(key = "computer") {
        ComputerRow(state = piBackend, onOpenChat = onOpenPiChat, onOpenSheet = onOpenPiSheet)
      }
      item(key = "computer-note") {
        HomeNote("Pi in Termux, with its own model and sign-in. Your bots run in the app.")
      }
    }
  }
}

/** One contact. The job is the line under the name, and a live status replaces the quiet when there is one. */
@Composable
private fun ContactRow(row: BotRow, onOpen: () -> Unit) {
  val line = BotListReducer.listLine(row)
  Row(
    Modifier
      .fillMaxWidth()
      .heightIn(min = PiSpace.Row + PiSpace.x2)
      .clickable(role = Role.Button) { onOpen() }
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
      Text(row.name, style = PiType.Ui, color = PiForeground, maxLines = 1, overflow = TextOverflow.Ellipsis)
      if (line.isNotEmpty()) {
        Text(
          line,
          style = PiType.Meta,
          color = when {
            row.isWaiting -> PiError
            row.isWorking -> PiAccent
            else -> PiSecondary
          },
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
  }
  PiRule()
}

/**
 * The shared computer. Connected, it opens Pi's own chat. Otherwise it opens the setup sheet.
 * The model on this row is the one Pi reported, which is not the model a bot runs on.
 */
@Composable
private fun ComputerRow(state: PiBackendState, onOpenChat: () -> Unit, onOpenSheet: () -> Unit) {
  Row(
    Modifier
      .fillMaxWidth()
      .heightIn(min = PiSpace.Row)
      .clickable(role = Role.Button) { if (state.connected) onOpenChat() else onOpenSheet() }
      .padding(horizontal = PiSpace.Screen),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(
      Modifier.size(9.dp).background(
        when {
          state.connected || state.busy -> PiAccent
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
          state.connected && state.chat.model.isNotBlank() -> "Connected · ${state.chat.model}"
          state.connected -> "Connected"
          else -> state.status
        },
        style = PiType.Meta,
        color = PiSecondary,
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
}

/** One row that does something, in the accent colour of the thing it makes. */
@Composable
private fun HomeActionRow(text: String, accent: Boolean, onClick: () -> Unit) {
  Row(
    Modifier
      .fillMaxWidth()
      .heightIn(min = PiSpace.TouchMin)
      .clickable(role = Role.Button) { onClick() }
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
  val rows = state.chat.rows
  val listState = rememberLazyListState()
  val tail = rows.lastOrNull()
  LaunchedEffect(rows.size, tail?.id, tail?.text) {
    val last = rows.lastIndex
    if (last >= 0) listState.scrollToItem(last)
  }
  val canSend = state.connected && state.chat.canSend
  // The home sits under this screen. The box catches taps the transcript does not take, so a press
  // on empty space cannot open a bot underneath. The list itself is the child, so it keeps the scroll.
  Box(
    Modifier
      .fillMaxSize()
      .background(PiBackground)
      .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
      .statusBarsPadding()
      .navigationBarsPadding()
      .imePadding(),
  ) {
  Column(Modifier.fillMaxSize()) {
    Row(
      Modifier.fillMaxWidth().heightIn(min = PiSpace.Header).padding(horizontal = PiSpace.Screen),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        "home",
        style = PiType.UiSmall,
        color = PiAccent,
        modifier = Modifier
          .clickable { onBack() }
          .padding(top = PiSpace.x2, bottom = PiSpace.x2, end = PiSpace.x2),
      )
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
    if (rows.isEmpty()) {
      Box(Modifier.weight(1f).fillMaxWidth().padding(PiSpace.Screen), contentAlignment = Alignment.Center) {
        Text(
          if (state.connected) "Messages here go to Pi in Termux." else state.status,
          style = PiType.Meta,
          color = PiSecondary,
        )
      }
    } else {
      LazyColumn(
        state = listState,
        modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = PiSpace.Screen),
      ) {
        items(rows.size, key = { rows[it].id }) { index ->
          val row = rows[index]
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
            "notice" -> Text(
              row.text,
              style = PiType.Meta,
              color = if (row.error) PiError else PiSecondary,
              modifier = Modifier.padding(vertical = PiSpace.x1),
            )
            "error" -> PiChatBubble(text = row.text, accent = false, error = true)
          }
        }
      }
    }
    PiRule()
    Row(
      Modifier.fillMaxWidth().padding(horizontal = PiSpace.Screen, vertical = PiSpace.x2),
      verticalAlignment = Alignment.Bottom,
    ) {
      PiChatComposer(
        value = state.chat.draft,
        onValueChange = onDraft,
        enabled = state.connected && !state.chat.busy && state.chat.dialog == null,
        placeholder = when {
          !state.connected -> "Pi is not connected"
          state.chat.busy || state.chat.dialog != null -> "Pi is working…"
          else -> "Message Pi…"
        },
        onSend = { if (canSend) onSend() },
        modifier = Modifier.weight(1f),
      )
      Spacer(Modifier.width(PiSpace.x2))
      Text(
        if (state.chat.busy) "…" else "send",
        style = PiType.Ui,
        color = if (canSend) PiAccent else PiSecondary,
        modifier = Modifier
          .clickable(enabled = canSend) { onSend() }
          .padding(vertical = PiSpace.x2),
      )
    }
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
private fun PiChatComposer(
  value: String,
  onValueChange: (String) -> Unit,
  enabled: Boolean,
  placeholder: String,
  onSend: () -> Unit,
  modifier: Modifier = Modifier,
) {
  androidx.compose.foundation.text.BasicTextField(
    value = value,
    onValueChange = onValueChange,
    enabled = enabled,
    singleLine = false,
    maxLines = 5,
    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
    keyboardActions = KeyboardActions(onSend = { onSend() }),
    textStyle = androidx.compose.ui.text.TextStyle(color = PiForeground, fontSize = 15.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
    cursorBrush = androidx.compose.ui.graphics.SolidColor(PiAccent),
    modifier = modifier,
    decorationBox = { inner ->
      Box(Modifier.fillMaxWidth().heightIn(min = PiSpace.TouchMin), contentAlignment = Alignment.CenterStart) {
        inner()
        if (value.isEmpty()) {
          Text(placeholder, style = PiType.Meta, color = PiSecondary)
        }
      }
    },
  )
}

// Shapes referenced above that keep this file self-contained; RectangleShape is used by the sheet family.
internal val HomeShapes = RectangleShape
