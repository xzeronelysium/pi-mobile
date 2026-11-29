package dev.pi.mobile.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.pi.mobile.PiIcons
import dev.pi.mobile.PiLogo
import dev.pi.mobile.theme.PiAccent
import dev.pi.mobile.theme.PiBackground
import dev.pi.mobile.theme.PiForeground
import dev.pi.mobile.theme.PiGeometry
import dev.pi.mobile.theme.PiLabel
import dev.pi.mobile.theme.PiMuted
import dev.pi.mobile.theme.PiRule
import dev.pi.mobile.theme.PiScrim
import dev.pi.mobile.theme.PiSecondary
import dev.pi.mobile.theme.PiSheetHandle
import dev.pi.mobile.theme.PiSpace
import dev.pi.mobile.theme.PiType
import dev.pi.mobile.theme.piPressable
import androidx.compose.ui.res.stringResource
import dev.pi.mobile.R

// ---------------------------------------------------------------------------
// The chat surface's shared chrome
// ---------------------------------------------------------------------------

/**
 * The chat header: the conversation's identity, and the surface's own glyphs opposite it.
 *
 * An avatar is optional: a bot chat puts its initials beside the name. The bottom bar owns
 * navigation, so the header is identity only — it never draws a way out.
 */
@Composable
internal fun ChatHeader(
  title: String,
  modifier: Modifier = Modifier,
  subtitle: String? = null,
  subtitleColor: Color = PiSecondary,
  avatar: (@Composable () -> Unit)? = null,
) {
  Row(
    modifier
      .fillMaxWidth()
      .heightIn(min = PiSpace.Header)
      .padding(
        top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + PiSpace.x1,
        start = PiSpace.Screen,
        end = PiSpace.Screen,
        bottom = PiSpace.x1,
      ),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    if (avatar != null) {
      avatar()
      // One title column: the leading avatar plus this gap always lands on HeaderTitleInset.
      Spacer(Modifier.width(PiSpace.HeaderTitleInset - PiSpace.Screen - PiGeometry.Avatar))
    }
    Column(Modifier.weight(1f)) {
      Text(
        title,
        style = PiType.Header,
        color = PiForeground,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      if (!subtitle.isNullOrBlank()) {
        Text(
          subtitle,
          style = PiType.Meta,
          color = subtitleColor,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
  }
}

/**
 * The mark as a masthead: one quiet Pi glyph at the size the screen asks for, with an optional
 * status dot at its corner. No wordmark, no count, no sentence — the dot is the whole state of the
 * team, and the bottom bar already says where you are.
 */
@Composable
internal fun PiMark(size: Dp, modifier: Modifier = Modifier, status: Color? = null) {
  Box(modifier.size(size), contentAlignment = Alignment.Center) {
    PiLogo(Modifier.size(size))
    if (status != null) {
      Box(
        Modifier
          .size(PiGeometry.Dot)
          .align(Alignment.TopEnd)
          .background(status, CircleShape),
      )
    }
  }
}

/**
 * A state, not a badge: one square of accent or seal red and an uppercase mono label. It reads as a
 * status LED, which is the terminal's own way of saying "this is live" without a coloured bubble.
 */
@Composable
internal fun StatusTag(label: String, color: Color, modifier: Modifier = Modifier) {
  Row(modifier, verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.size(PiGeometry.DotSm).background(color))
    Spacer(Modifier.width(PiSpace.x1))
    Text(
      label,
      style = PiType.Label,
      color = color,
      maxLines = 1,
      softWrap = false,
    )
  }
}

/** The two places the bottom bar can say you are; MORE is a door, not a place. */
internal enum class PiNavTab { Team, Chat }

/**
 * Three equal targets, nothing else. Team and Chat say where you are; MORE is the one door to
 * everything the surface is not showing right now. No status text, no badge, no extra glyph — the
 * bar is a place, not a dashboard.
 */
@Composable
internal fun PiBottomNav(
  selected: PiNavTab,
  onTeam: () -> Unit,
  onChat: () -> Unit,
  onMore: () -> Unit,
) {
  Column(Modifier.navigationBarsPadding()) {
    PiRule()
    Row(
      Modifier
        .fillMaxWidth()
        .height(PiSpace.Nav)
        .background(PiBackground),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      NavTab(stringResource(R.string.tab_team), PiIcons.team, selected == PiNavTab.Team, onTeam, Modifier.weight(1f))
      NavTab(stringResource(R.string.tab_chat), PiIcons.chat, selected == PiNavTab.Chat, onChat, Modifier.weight(1f))
      NavTab(stringResource(R.string.tab_more), PiIcons.more, false, onMore, Modifier.weight(1f))
    }
  }
}

@Composable
private fun NavTab(label: String, icon: Int, selected: Boolean, onClick: () -> Unit, modifier: Modifier) {
  val tint = if (selected) PiAccent else PiSecondary
  val currentTab = stringResource(R.string.current_tab)
  val otherTab = stringResource(R.string.other_tab)
  Column(
    modifier
      .height(PiSpace.Nav)
      .semantics {
        this.selected = selected
        stateDescription = if (selected) currentTab else otherTab
      }
      .piPressable(onClick = onClick, role = Role.Tab),
  ) {
    // One 2 dp accent line marks the current place; the other two tabs keep a clean edge.
    Box(
      Modifier
        .fillMaxWidth()
        .height(PiGeometry.Rule)
        .background(if (selected) PiAccent else Color.Transparent),
    )
    Column(
      Modifier.weight(1f).fillMaxWidth(),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.Center,
    ) {
      Icon(
        painter = painterResource(icon),
        contentDescription = label,
        tint = tint,
        modifier = Modifier.size(PiGeometry.IconLg),
      )
      Text(label, style = PiType.Nano, color = tint, maxLines = 1, softWrap = false)
    }
  }
}

/**
 * The one footnote both MORE sheets carry.
 *
 * Home and chat used to build this string differently, so one wrapped to two lines and the other
 * stayed on one — the same text role looked like two different sizes. One builder fixes the content
 * order (headline · detail · state · workspace · version) and one renderer fixes the geometry.
 */
internal fun piFootnote(
  headline: String,
  state: String,
  workspace: String,
  version: String,
  detail: String = "",
): String = listOf(headline, version, detail, state, workspace)
  .filter { it.isNotBlank() }
  .joinToString(" · ")

/**
 * The footnote is a fixed two-line slot, not a line that grows with its text.
 *
 * Home's four fields fit on one line and chat's model/effort/usage need two. Without [minLines] the
 * same style and padding still produced two different heights. Reserving the two lines makes both
 * MORE sheets end at exactly the same place; [maxLines] caps anything longer with an ellipsis so
 * the height can never grow back.
 */
@Composable
internal fun PiFootnoteLine(text: String, modifier: Modifier = Modifier) {
  Text(
    text,
    style = PiType.Meta,
    color = PiMuted,
    minLines = 2,
    maxLines = 2,
    overflow = TextOverflow.Ellipsis,
    modifier = modifier.padding(horizontal = PiSpace.Screen, vertical = PiSpace.x2),
  )
}

/**
 * The restore rows both MORE sheets show. One shape, one label, one tap: keeping this here stops the
 * home and chat sheets from drifting into two different wordings for the same action.
 */
@Composable
internal fun hiddenBotActions(
  hidden: BotList,
  onRestore: (BotRow) -> Unit,
  onClose: () -> Unit,
): List<ChatAction> {
  val detail = stringResource(R.string.restore_bot_detail)
  return hidden.rows.map { row ->
    ChatAction(stringResource(R.string.restore_bot, row.name), detail, PiIcons.plus) {
      onRestore(row)
      onClose()
    }
  }
}

/**
 * The one sheet behind MORE: every feature that is not on the surface right now, in big rows.
 *
 * It is deliberately contextual — the team home offers its own commands, a chat offers that bot's —
 * so a person never sees a control that cannot apply. A tap on the dim closes it; nothing is lost,
 * everything is one tap away. The footnote carries the state that used to clutter the composer.
 */
@Composable
internal fun PiMoreSheet(
  title: String,
  actions: List<ChatAction>,
  footnote: String,
  onDismiss: () -> Unit,
  /** Archived bots, each with a one-tap restore. Empty when nothing is hidden, so the sheet stays clean. */
  hiddenActions: List<ChatAction> = emptyList(),
) {
  Box(Modifier.fillMaxSize()) {
    Box(
      Modifier
        .fillMaxSize()
        .background(PiScrim)
        .clickable(onClick = onDismiss),
    )
    Column(
      Modifier
        .align(Alignment.BottomCenter)
        .fillMaxWidth()
        .widthIn(max = PiSpace.ContentMax)
        .background(PiBackground)
        .navigationBarsPadding()
        .verticalScroll(rememberScrollState())
        .padding(top = PiSpace.x2, bottom = PiSpace.x4),
    ) {
      PiSheetHandle()
      Spacer(Modifier.height(PiSpace.x2))
      PiLabel(title, color = PiSecondary, modifier = Modifier.padding(start = PiSpace.Screen))
      for (action in actions) {
        ChatActionRow(action, horizontalPadding = PiSpace.Screen)
      }
      if (hiddenActions.isNotEmpty()) {
        PiLabel(
          stringResource(R.string.hidden_label),
          color = PiMuted,
          modifier = Modifier.padding(start = PiSpace.Screen, top = PiSpace.x2, bottom = PiSpace.x1),
        )
        for (action in hiddenActions) {
          ChatActionRow(action, horizontalPadding = PiSpace.Screen)
        }
      }
      if (footnote.isNotBlank()) {
        PiFootnoteLine(footnote)
      }
    }
  }
}

/** One route in a MORE sheet: a title, one line of detail, and what it opens. */
internal class ChatAction(
  val title: String,
  val detail: String,
  val icon: Int,
  val onClick: () -> Unit,
)

/**
 * One action row: glyph, title, one line of detail, and the chevron into the route.
 *
 * [horizontalPadding] is the caller's own inset: an empty state already pads its column, while a
 * list row stands on the screen's edge and must pad itself to meet the rows around it.
 */
@Composable
internal fun ChatActionRow(action: ChatAction, horizontalPadding: Dp = 0.dp) {
  Row(
    Modifier
      .fillMaxWidth()
      .heightIn(min = PiSpace.Row)
      .piPressable(onClick = action.onClick)
      .padding(horizontal = horizontalPadding, vertical = PiSpace.x2),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(
      painter = painterResource(action.icon),
      contentDescription = null,
      tint = PiAccent,
      modifier = Modifier.size(PiGeometry.Icon),
    )
    Spacer(Modifier.width(PiSpace.x3))
    Column(Modifier.weight(1f)) {
      Text(action.title, style = PiType.Ui, color = PiForeground)
      Text(action.detail, style = PiType.Meta, color = PiSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
    Icon(
      painter = painterResource(PiIcons.chevron),
      contentDescription = null,
      tint = PiMuted,
      // The base glyph points up; +90° makes it point into the route, matching the index rows.
      modifier = Modifier.size(PiGeometry.IconSm).rotate(90f),
    )
  }
  PiRule()
}
