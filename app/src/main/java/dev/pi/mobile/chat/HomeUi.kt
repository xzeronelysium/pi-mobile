package dev.pi.mobile.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import dev.pi.mobile.AppVersion
import dev.pi.mobile.PiIcons
import dev.pi.mobile.R
import dev.pi.mobile.theme.PiAccent
import dev.pi.mobile.theme.PiAvatar
import dev.pi.mobile.theme.PiCard
import dev.pi.mobile.theme.PiEmptyState
import dev.pi.mobile.theme.PiForeground
import dev.pi.mobile.theme.PiGeometry
import dev.pi.mobile.theme.PiInsetDivider
import dev.pi.mobile.theme.PiLiveRule
import dev.pi.mobile.theme.PiMuted
import dev.pi.mobile.theme.PiOnAccent
import dev.pi.mobile.theme.PiScreenFrame
import dev.pi.mobile.theme.PiSecondary
import dev.pi.mobile.theme.PiSpace
import dev.pi.mobile.theme.PiSuccess
import dev.pi.mobile.theme.PiType
import dev.pi.mobile.theme.PiWarning
import dev.pi.mobile.theme.piPressable

/**
 * The front of the app: the team, as a grouped list under a large title.
 *
 * A row is a teammate — name, job, and whether it is working or waiting — and the tap opens that
 * teammate's chat. Anyone who needs a person comes first.
 */
@Composable
internal fun BotsHome(
  bots: BotList,
  hidden: BotList = BotList(),
  ready: Boolean,
  workspaceLabel: String,
  /** True once a provider is connected and a model is selected: the first step of onboarding. */
  hasModel: Boolean,
  onOpenBot: (BotRow) -> Unit,
  onNewBot: () -> Unit,
  onOpenModels: () -> Unit,
  onOpenSettings: () -> Unit,
  /** Restore an archived teammate from MORE. */
  onRestore: (BotRow) -> Unit = {},
) {
  val rows = BotListReducer.attentionFirst(bots.rows)
  val summary = BotListReducer.teamSummary(rows)
  // The title carries the state as one dot; the words live in MORE's footnote.
  val statusColor = when {
    rows.any { it.isWaiting } -> PiWarning
    rows.any { it.isWorking } -> PiSuccess
    else -> null
  }
  var moreOpen by remember { mutableStateOf(false) }
  PiScreenFrame {
    Column(Modifier.fillMaxSize()) {
      HomeMasthead(
        status = statusColor,
        summary = if (rows.isNotEmpty()) summary else null,
      )
      // A quiet screen draws no line at all; the bar appears only while something is live.
      if (!ready || rows.any { it.isWorking }) {
        PiLiveRule(live = true)
      } else {
        Spacer(Modifier.height(PiGeometry.Rule))
      }
      LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
        if (rows.isEmpty() && !ready) {
          item(key = "starting") {
            PiEmptyState(
              headline = stringResource(R.string.starting_runtime),
              detail = stringResource(R.string.loading_team),
              modifier = Modifier.padding(start = PiSpace.x8, end = PiSpace.x8, top = PiSpace.x16),
            )
          }
        } else if (rows.isEmpty()) {
          item(key = "no-bots") {
            // The front door is the first step, not an empty roster. A model is the app; without
            // one there is nothing a teammate could do, so that is the only action offered.
            HomeEmptyState(
              headline = stringResource(
                if (hasModel) R.string.empty_roster_headline else R.string.empty_setup_headline,
              ),
              detail = stringResource(
                if (hasModel) R.string.empty_roster_detail else R.string.empty_roster_setup_detail,
              ),
              actionLabel = stringResource(if (hasModel) R.string.new_bot else R.string.choose_model),
              onAction = if (hasModel) onNewBot else onOpenModels,
            )
          }
        } else {
          item(key = "roster") {
            PiCard(Modifier.padding(horizontal = PiSpace.Screen, vertical = PiSpace.x2)) {
              rows.forEachIndexed { index, row ->
                if (index > 0) {
                  // iOS aligns a list separator with the text, after the avatar.
                  PiInsetDivider(startInset = PiSpace.Screen + PiGeometry.Avatar + PiSpace.x3)
                }
                ContactRow(row = row, onOpen = { onOpenBot(row) })
              }
            }
          }
          item(key = "add") { AddContactRow(onNewBot) }
          item(key = "air") { Spacer(Modifier.padding(top = PiSpace.x6)) }
        }
      }
      PiBottomNav(
        teamSelected = true,
        onTeam = {},
        onMore = { moreOpen = true },
      )
    }
  }
  if (moreOpen) {
    PiMoreSheet(
      title = stringResource(R.string.tab_more),
      actions = listOf(
        ChatAction(stringResource(R.string.new_bot), stringResource(R.string.new_bot_detail), PiIcons.plus) {
          onNewBot()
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

/** The first action gets a clear place without filling an otherwise quiet screen. */
@Composable
private fun HomeEmptyState(headline: String, detail: String, actionLabel: String, onAction: () -> Unit) {
  Column(
    Modifier.fillMaxWidth().padding(start = PiSpace.x8, end = PiSpace.x8, top = PiSpace.x16),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Text(headline, style = PiType.EditorialTitle, color = PiForeground, textAlign = TextAlign.Center)
    Spacer(Modifier.height(PiSpace.x2))
    Text(detail, style = PiType.BodySmall, color = PiSecondary, textAlign = TextAlign.Center)
    Spacer(Modifier.height(PiSpace.x6))
    Box(
      Modifier.clip(CircleShape).background(PiAccent).heightIn(min = PiSpace.Touch)
        .piPressable(onClick = onAction).padding(horizontal = PiSpace.x6, vertical = PiSpace.x2),
      contentAlignment = Alignment.Center,
    ) {
      Text(actionLabel, style = PiType.BodyStrong, color = PiOnAccent)
    }
  }
}

/**
 * A centered mark and quiet summary keep the roster as the focus.
 */
@Composable
private fun HomeMasthead(status: Color?, summary: String?) {
  Column(
    Modifier
      .fillMaxWidth()
      .padding(
        top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + PiSpace.x6,
        bottom = PiSpace.x6,
      ),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    PiMark(size = PiGeometry.Mark, status = status)
    if (summary != null) {
      Spacer(Modifier.height(PiSpace.x2))
      Text(summary, style = PiType.Meta, color = PiSecondary)
    }
  }
}

@Composable
private fun AddContactRow(onClick: () -> Unit) {
  Row(
    Modifier.fillMaxWidth().heightIn(min = PiSpace.Touch).piPressable(onClick = onClick)
      .padding(horizontal = PiSpace.Screen, vertical = PiSpace.x2),
    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(painterResource(PiIcons.plus), contentDescription = null, tint = PiAccent,
      modifier = Modifier.size(PiGeometry.IconMd))
    Spacer(Modifier.width(PiSpace.x2))
    Text(stringResource(R.string.new_bot), style = PiType.BodyStrong, color = PiAccent)
  }
}

/**
 * One teammate: avatar, name, job, and the live state before the chevron. The avatar is the
 * name's initials — never a fetched image.
 */
@Composable
private fun ContactRow(row: BotRow, onOpen: () -> Unit) {
  Row(
    Modifier
      .fillMaxWidth()
      .heightIn(min = PiSpace.RowTall)
      .piPressable(onClick = onOpen)
      .padding(horizontal = PiSpace.Screen, vertical = PiSpace.x2),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    PiAvatar(initials = row.initials, identity = row.name, size = PiGeometry.Avatar)
    Spacer(Modifier.width(PiSpace.x3))
    Column(Modifier.weight(1f)) {
      Text(row.name, style = PiType.EditorialName, color = PiForeground, maxLines = 1, overflow = TextOverflow.Ellipsis)
      val job = BotListReducer.subtitle(row)
      if (job.isNotEmpty()) {
        Text(job, style = PiType.UiSmall, color = PiSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
      }
      when {
        row.isWaiting -> StatusTag(stringResource(R.string.status_needs_you), PiWarning)
        row.isWorking -> StatusTag(stringResource(R.string.status_working), PiSuccess)
      }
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
}
