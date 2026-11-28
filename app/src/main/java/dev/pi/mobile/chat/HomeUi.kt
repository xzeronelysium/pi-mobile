package dev.pi.mobile.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pi.mobile.PiAccent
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
 * that bot's chat. The old session list is not a door on this screen.
 */
@Composable
internal fun BotsHome(
  bots: BotList,
  onOpenBot: (BotRow) -> Unit,
  onNewBot: () -> Unit,
  onOpenModels: () -> Unit,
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
