package dev.pi.mobile.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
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
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.pi.mobile.PiAccent
import dev.pi.mobile.PiBackground
import dev.pi.mobile.PiForeground
import dev.pi.mobile.PiHairline
import dev.pi.mobile.PiIcons
import dev.pi.mobile.PiLogo
import dev.pi.mobile.PiMuted
import dev.pi.mobile.PiSecondary
import dev.pi.mobile.theme.PiGeometry
import dev.pi.mobile.theme.PiLabel
import dev.pi.mobile.theme.PiRule
import dev.pi.mobile.theme.PiSpace
import dev.pi.mobile.theme.PiType

// ---------------------------------------------------------------------------
// The chat surface's shared chrome
// ---------------------------------------------------------------------------

/**
 * The chat header: the genuine Pi mark at the left as the way home, the conversation's identity in
 * the middle, and the surface's own glyphs opposite it.
 *
 * The mark is drawn at the logo's own size, with no tile, button background or outline, but its hit
 * area is the full accessible touch target, so an 18 dp glyph is never an 18 dp target. An avatar
 * is optional: the session surface has none, a bot chat puts its initial beside the name.
 *
 * This is the header both the session surface and a bot chat render, so the two screens cannot
 * drift into two different chat designs again.
 */
@Composable
internal fun ChatHeader(
  title: String,
  modifier: Modifier = Modifier,
  /** Null on a screen that is already home — the bottom bar owns navigation there. */
  onHome: (() -> Unit)? = null,
  subtitle: String? = null,
  subtitleColor: Color = PiSecondary,
  avatar: (@Composable () -> Unit)? = null,
  trailing: @Composable RowScope.() -> Unit = {},
) {
  Row(
    modifier
      .fillMaxWidth()
      .heightIn(min = PiSpace.Header)
      .padding(
        top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + PiSpace.x1,
        start = PiSpace.x1,
        end = PiSpace.x1,
        bottom = PiSpace.x1,
      ),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    val home = onHome
    if (home != null) {
      Column(
        Modifier
          .widthIn(min = PiSpace.Touch)
          .height(PiSpace.Touch)
          .semantics(mergeDescendants = true) { contentDescription = "Home" }
          .clickable(onClick = home),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
      ) {
        PiLogo(Modifier.size(PiGeometry.IconLg))
        Text("HOME", style = PiType.Nano, color = PiSecondary, maxLines = 1, softWrap = false)
      }
      Spacer(Modifier.width(PiSpace.x2))
    } else {
      Spacer(Modifier.width(PiSpace.Screen - PiSpace.x1))
    }
    if (avatar != null) {
      avatar()
      Spacer(Modifier.width(PiSpace.x3))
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
    trailing()
  }
}

/** One header glyph with its 8 sp label; the hit area is the full accessible touch target. */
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

/**
 * The hairline under a header, with one difference: while work is in flight it becomes a thin
 * indeterminate accent line. A static rule says "the surface is here"; a moving one says "look here
 * now" — the same information in the same 2 dp, with no spinner or toast to dismiss.
 */
@Composable
internal fun LiveRule(live: Boolean, modifier: Modifier = Modifier) {
  if (live) {
    LinearProgressIndicator(
      modifier = modifier.fillMaxWidth().height(PiGeometry.Rule),
      color = PiAccent,
      trackColor = PiHairline,
    )
  } else {
    PiRule(modifier)
  }
}

/** The two places the bottom bar moves between. */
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
        .height(PiGeometry.Nav)
        .background(PiBackground),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      NavTab("TEAM", PiIcons.team, selected == PiNavTab.Team, onTeam, Modifier.weight(1f))
      NavTab("CHAT", PiIcons.history, selected == PiNavTab.Chat, onChat, Modifier.weight(1f))
      NavTab("MORE", PiIcons.more, false, onMore, Modifier.weight(1f))
    }
  }
}

@Composable
private fun NavTab(label: String, icon: Int, selected: Boolean, onClick: () -> Unit, modifier: Modifier) {
  val tint = if (selected) PiAccent else PiSecondary
  Column(
    modifier
      .height(PiGeometry.Nav)
      .clickable(onClick = onClick),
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
  detail: String = "",
  version: String = "0.1.0",
): String = listOf(headline, detail, state, workspace, version)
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
internal fun hiddenBotActions(
  hidden: BotList,
  onRestore: (BotRow) -> Unit,
  onClose: () -> Unit,
): List<ChatAction> = hidden.rows.map { row ->
  ChatAction("Restore ${row.name}", "Bring it back with its chat and folder", PiIcons.plus) {
    onRestore(row)
    onClose()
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
        .background(Color(0xB3000000))
        .clickable(onClick = onDismiss),
    )
    Column(
      Modifier
        .align(Alignment.BottomCenter)
        .fillMaxWidth()
        .background(PiBackground)
        .navigationBarsPadding()
        .verticalScroll(rememberScrollState())
        .padding(top = PiSpace.x2, bottom = PiSpace.x4),
    ) {
      Box(
        Modifier
          .width(PiGeometry.HandleW)
          .height(PiGeometry.Rule)
          .background(PiAccent)
          .align(Alignment.CenterHorizontally),
      )
      Spacer(Modifier.height(PiSpace.x2))
      PiLabel(title, color = PiSecondary, modifier = Modifier.padding(start = PiSpace.Screen))
      for (action in actions) {
        ChatActionRow(action, horizontalPadding = PiSpace.Screen)
      }
      if (hiddenActions.isNotEmpty()) {
        PiLabel(
          "HIDDEN",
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
      .heightIn(min = PiGeometry.Row)
      .clickable(onClick = action.onClick)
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
