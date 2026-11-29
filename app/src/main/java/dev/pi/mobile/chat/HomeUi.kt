package dev.pi.mobile.chat

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import dev.pi.mobile.AppVersion
import dev.pi.mobile.PiIcons
import dev.pi.mobile.theme.PiAccent
import dev.pi.mobile.theme.PiError
import dev.pi.mobile.theme.PiForeground
import dev.pi.mobile.theme.PiEmptyState
import dev.pi.mobile.theme.PiGeometry
import dev.pi.mobile.theme.PiHairline
import dev.pi.mobile.theme.PiMuted
import dev.pi.mobile.theme.PiRule
import dev.pi.mobile.theme.PiScreenFrame
import dev.pi.mobile.theme.PiLiveRule
import dev.pi.mobile.theme.PiSecondary
import dev.pi.mobile.theme.PiSpace
import dev.pi.mobile.theme.PiSurface
import dev.pi.mobile.theme.PiType
import dev.pi.mobile.theme.piPressable
import androidx.compose.ui.res.stringResource
import dev.pi.mobile.R

/**
 * The front of the app: the team, in the same language as the chat it opens.
 *
 * dusk bot opens on the people you text. OpenBot opens on the same list, with anyone who needs you
 * at the top. A row is a bot — name, job, and whether it is working or waiting — and the tap opens
 * that bot's chat. The old session list is not a door on this screen.
 *
 * The header, the action rows and the status footer are the chat surface's own pieces, so the home
 * and the conversation it leads to cannot drift into two different products.
 */
@Composable
internal fun BotsHome(
  bots: BotList,
  hidden: BotList = BotList(),
  ready: Boolean,
  workspaceLabel: String,
  /** The one line about scheduled work; null hides the band entirely. */
  jobsLine: String? = null,
  onOpenJobs: () -> Unit = {},
  onOpenBot: (BotRow) -> Unit,
  onNewBot: () -> Unit,
  onOpenModels: () -> Unit,
  /** The bottom bar's Chat tab: resume the open conversation without a second tap. */
  onOpenChat: () -> Unit,
  /** The bottom bar's Settings tab. */
  onOpenSettings: () -> Unit,
  /** Restore an archived teammate from MORE. */
  onRestore: (BotRow) -> Unit = {},
) {
  val rows = BotListReducer.attentionFirst(bots.rows)
  val summary = BotListReducer.teamSummary(rows)
  // The masthead carries the state as one dot; the words live only in MORE's footnote.
  val statusColor = when {
    rows.any { it.isWaiting } -> PiError
    rows.any { it.isWorking } -> PiAccent
    else -> null
  }
  var moreOpen by remember { mutableStateOf(false) }
  // The chat's MORE sheet already owns Back; the home sheet must behave the same way instead of
  // letting the system back gesture leave the app.
  BackHandler(enabled = moreOpen) { moreOpen = false }
  PiScreenFrame {
  Column(Modifier.fillMaxSize()) {
    HomeMasthead(status = statusColor)
    // One rule, one place: live while the runtime starts or any teammate is working.
    PiLiveRule(live = !ready || rows.any { it.isWorking })
    if (jobsLine != null) {
      JobsBand(line = jobsLine, onClick = onOpenJobs)
    }
    LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
      if (rows.isEmpty()) {
        item(key = "no-bots") {
          PiEmptyState(
            headline = stringResource(R.string.empty_roster_headline),
            detail = stringResource(R.string.empty_roster_detail),
            actionLabel = stringResource(R.string.new_bot),
            onAction = onNewBot,
            modifier = Modifier.padding(start = PiSpace.Screen, end = PiSpace.Screen, top = PiSpace.x16),
          )
        }
      } else {
        items(rows.size, key = { rows[it].id }) { index ->
          ContactRow(row = rows[index], onOpen = { onOpenBot(rows[index]) })
        }
      }
    }
    PiBottomNav(
      selected = PiNavTab.Team,
      onTeam = {},
      onChat = onOpenChat,
      onMore = { moreOpen = true },
    )
  }
  }
  if (moreOpen) {
    PiMoreSheet(
      title = stringResource(R.string.tab_team),
      actions = listOf(
        ChatAction(stringResource(R.string.new_bot), stringResource(R.string.new_bot_detail), PiIcons.plus) {
          onNewBot()
          moreOpen = false
        },
        ChatAction(stringResource(R.string.jobs), stringResource(R.string.jobs_detail), PiIcons.history) {
          onOpenJobs()
          moreOpen = false
        },
        ChatAction(stringResource(R.string.model), stringResource(R.string.model_home_detail), PiIcons.model) {
          onOpenModels()
          moreOpen = false
        },
        ChatAction(stringResource(R.string.settings), stringResource(R.string.settings_detail), PiIcons.settings) {
          onOpenSettings()
          moreOpen = false
        },
      ),
      footnote = piFootnote(
        headline = summary,
        state = if (ready) stringResource(R.string.state_ready) else stringResource(R.string.state_starting),
        workspace = workspaceLabel,
        version = AppVersion.of(LocalContext.current),
      ),
      hiddenActions = hiddenBotActions(hidden, onRestore) { moreOpen = false },
      onDismiss = { moreOpen = false },
    )
  }
}

/**
 * The quiet masthead: one centered mark, generous air above and below, and a single dot for the
 * team's state. No title and no count — the bottom bar says where you are, MORE says how many.
 */
@Composable
private fun HomeMasthead(status: Color?) {
  Box(
    Modifier
      .fillMaxWidth()
      .heightIn(min = PiSpace.Masthead)
      .padding(
        top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + PiSpace.x6,
        bottom = PiSpace.x4,
      ),
    contentAlignment = Alignment.Center,
  ) {
    PiMark(size = PiGeometry.Mark, status = status)
  }
}

/**
 * One contact. The avatar is the name's initials — never a fetched image — and the live state is a
 * dot before the name, the same sentence the chat's switcher speaks. The job stays the quiet line.
 */
@Composable
private fun ContactRow(row: BotRow, onOpen: () -> Unit) {
  val outline = when {
    row.isWaiting -> PiError
    row.isWorking -> PiAccent
    else -> PiHairline
  }
  Row(
    Modifier
      .fillMaxWidth()
      .heightIn(min = PiSpace.RowTall)
      .piPressable(onClick = onOpen)
      .padding(horizontal = PiSpace.Screen),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(
      Modifier.size(PiGeometry.Avatar).background(PiSurface, CircleShape).border(PiSpace.Hairline, outline, CircleShape),
      contentAlignment = Alignment.Center,
    ) {
      Text(row.initials, style = PiType.BodySmall, color = if (row.isWaiting) PiError else PiSecondary)
    }
    Spacer(Modifier.width(PiSpace.x3))
    Column(Modifier.weight(1f)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        if (row.isWorking) Box(Modifier.size(PiGeometry.Dot).background(PiAccent, CircleShape))
        if (row.isWaiting) Box(Modifier.size(PiGeometry.Dot).background(PiError, CircleShape))
        if (row.isWorking || row.isWaiting) Spacer(Modifier.width(PiSpace.x2))
        Text(row.name, style = PiType.Ui, color = PiForeground, maxLines = 1, overflow = TextOverflow.Ellipsis)
      }
      val job = BotListReducer.subtitle(row)
      if (job.isNotEmpty()) {
        Text(
          job,
          style = PiType.Meta,
          color = PiSecondary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
    when {
      row.isWaiting -> StatusTag(stringResource(R.string.status_needs_you), PiError, Modifier.padding(start = PiSpace.x2))
      row.isWorking -> StatusTag(stringResource(R.string.status_working), PiAccent, Modifier.padding(start = PiSpace.x2))
    }
    Icon(
      painter = painterResource(PiIcons.chevron),
      contentDescription = null,
      tint = PiMuted,
      modifier = Modifier
        .padding(start = PiSpace.x2)
        .size(PiGeometry.IconSm)
        .rotate(90f),
    )
  }
  PiRule()
}
