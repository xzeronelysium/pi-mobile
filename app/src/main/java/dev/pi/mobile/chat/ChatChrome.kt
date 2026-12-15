package dev.pi.mobile.chat

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.pi.mobile.PiIcons
import dev.pi.mobile.PiLogo
import dev.pi.mobile.R
import dev.pi.mobile.theme.PiAccent
import dev.pi.mobile.theme.PiAvatar
import dev.pi.mobile.theme.PiBarShape
import dev.pi.mobile.theme.PiGlassSheen
import dev.pi.mobile.theme.PiCard
import dev.pi.mobile.theme.PiForeground
import dev.pi.mobile.theme.PiGlass
import dev.pi.mobile.theme.PiGlassBorder
import dev.pi.mobile.theme.PiGlassButton
import dev.pi.mobile.theme.PiGlassSurface
import dev.pi.mobile.theme.PiGlassEdge
import dev.pi.mobile.theme.PiGlassFill
import dev.pi.mobile.theme.PiCardShape
import dev.pi.mobile.theme.PiGeometry
import dev.pi.mobile.theme.PiIconButton
import dev.pi.mobile.theme.PiIconTile
import dev.pi.mobile.theme.PiInsetDivider
import dev.pi.mobile.theme.PiLabel
import dev.pi.mobile.theme.PiLiveRule
import dev.pi.mobile.theme.PiMotion
import dev.pi.mobile.theme.PiMuted
import dev.pi.mobile.theme.PiRule
import dev.pi.mobile.theme.PiScrim
import dev.pi.mobile.theme.PiSecondary
import dev.pi.mobile.theme.PiSheetHandle
import dev.pi.mobile.theme.PiSheetShape
import dev.pi.mobile.theme.PiSpace
import dev.pi.mobile.theme.PiType
import dev.pi.mobile.theme.piPressable
import kotlinx.coroutines.flow.first

// ---------------------------------------------------------------------------
// The chat surface's shared chrome
// ---------------------------------------------------------------------------

/**
 * A glass navigation bar: one circular back control, the conversation centred, one circular action.
 *
 * The bar is translucent and the transcript scrolls beneath it, which is what makes it read as a
 * layer rather than a block. There is no word beside the back control; the chevron is the way out.
 */
@Composable
internal fun ChatHeader(
  title: String,
  modifier: Modifier = Modifier,
  subtitle: String? = null,
  subtitleColor: Color = PiSecondary,
  avatarInitials: String? = null,
  onBack: (() -> Unit)? = null,
  backLabel: String? = null,
  actionLabel: String? = null,
  actionGlyph: Int? = null,
  onAction: (() -> Unit)? = null,
  /** An accent progress line under the bar while a turn runs. */
  live: Boolean = false,
) {
  Column(
    modifier
      .fillMaxWidth()
      .padding(
        top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + PiSpace.x2,
        start = PiSpace.Bar,
        end = PiSpace.Bar,
        bottom = PiSpace.x2,
      )
      .clip(PiBarShape)
      .background(PiGlass)
      .drawBehind { drawRect(PiGlassSheen) }
      .border(PiSpace.Hairline, PiGlassEdge, PiBarShape),
  ) {
    Box(
      Modifier
        .fillMaxWidth()
        .heightIn(min = PiSpace.Header)
        .padding(horizontal = PiSpace.x2),
    ) {
      if (onBack != null) {
        PiGlassButton(
          onClick = onBack,
          contentDescription = backLabel ?: stringResource(R.string.back),
          glyph = painterResource(PiIcons.back),
          modifier = Modifier.align(Alignment.CenterStart),
        )
      }
      Column(
        Modifier
          .align(Alignment.Center)
          .padding(horizontal = PiSpace.x16, vertical = PiSpace.x2),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        if (!avatarInitials.isNullOrBlank()) {
          PiAvatar(initials = avatarInitials, identity = title, size = PiGeometry.AvatarSm)
          Spacer(Modifier.height(PiSpace.x1))
        }
        Text(
          title,
          style = if (avatarInitials != null) PiType.EditorialName else PiType.Header,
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
      if (onAction != null && actionGlyph != null) {
        PiGlassButton(
          onClick = onAction,
          contentDescription = actionLabel.orEmpty(),
          glyph = painterResource(actionGlyph),
          modifier = Modifier.align(Alignment.CenterEnd),
        )
      }
    }
    if (live) {
      GlassHairline()
      PiLiveRule(live = true)
    }
  }
}

/** The hairline a glass edge catches: lighter than a page separator, and never a slab. */
@Composable
internal fun GlassHairline(modifier: Modifier = Modifier) {
  Box(modifier.fillMaxWidth().height(PiSpace.Hairline).background(PiGlassBorder))
}

/**
 * The mark as a masthead: one quiet Pi glyph, with an optional status dot at its corner.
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
 * A state, not a badge: a coloured dot and a small semibold label, the way a list row shows
 * whether something is live.
 */
@Composable
internal fun StatusTag(label: String, color: Color, modifier: Modifier = Modifier) {
  Row(modifier, verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.size(PiGeometry.DotSm).background(color, CircleShape))
    Spacer(Modifier.width(PiSpace.x1))
    Text(
      label.uppercase(),
      style = PiType.Label,
      color = color,
      maxLines = 1,
      softWrap = false,
    )
  }
}

/**
 * The bottom tab bar: two places, a tinted glyph over a small label, and the one accent for the
 * place you are.
 */
@Composable
internal fun PiBottomNav(
  teamSelected: Boolean,
  onTeam: () -> Unit,
  onMore: () -> Unit,
) {
  Column(
    Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = PiSpace.Screen, vertical = PiSpace.x2),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Row(
      Modifier
        .widthIn(max = PiSpace.NavMax)
        .fillMaxWidth()
        .height(PiSpace.Nav)
        .clip(PiCardShape)
        .background(PiGlassSurface)
        .border(PiSpace.Hairline, PiGlassEdge, PiCardShape),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      NavTab(stringResource(R.string.tab_team), PiIcons.team, teamSelected, onTeam, Modifier.weight(1f))
      NavTab(stringResource(R.string.tab_more), PiIcons.more, false, onMore, Modifier.weight(1f))
    }
  }
}

@Composable
private fun NavTab(label: String, icon: Int, selected: Boolean, onClick: () -> Unit, modifier: Modifier) {
  val tint = if (selected) PiAccent else PiMuted
  val currentTab = stringResource(R.string.current_tab)
  val otherTab = stringResource(R.string.other_tab)
  Column(
    modifier
      .height(PiSpace.Nav)
      .padding(horizontal = PiSpace.x1)
      .clip(PiCardShape)
      .background(if (selected) PiGlassFill else Color.Transparent)
      .semantics {
        this.selected = selected
        stateDescription = if (selected) currentTab else otherTab
      }
      .piPressable(onClick = onClick, role = Role.Tab),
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

/**
 * The one footnote both sheets carry: a quiet line of state, one builder and one renderer so the
 * team's sheet and a chat's sheet cannot end at different heights.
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

@Composable
internal fun PiFootnoteLine(text: String, modifier: Modifier = Modifier) {
  Text(
    text,
    style = PiType.Meta,
    color = PiMuted,
    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
    modifier = modifier.fillMaxWidth().padding(horizontal = PiSpace.x4, vertical = PiSpace.x2),
  )
}

/**
 * The restore rows both sheets show. One shape, one label, one tap.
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
 * The one sheet behind MORE: the sheet rises from the bottom edge, groups its routes in a card,
 * and keeps a Cancel row apart from them, as the platform does. The sheet owns its own exit; only
 * when the slide has finished does it report [onDismiss].
 */
@Composable
internal fun PiMoreSheet(
  title: String,
  actions: List<ChatAction>,
  footnote: String,
  onDismiss: () -> Unit,
  /** Archived bots, each with a one-tap restore. Empty when nothing is hidden. */
  hiddenActions: List<ChatAction> = emptyList(),
) {
  val motion = PiMotion.rememberEnabled()
  val visibility = remember { MutableTransitionState(true) }
  val close = { visibility.targetState = false }
  // The innermost Back handler wins, so Back closes this sheet before anything behind it.
  BackHandler { close() }
  LaunchedEffect(visibility) {
    snapshotFlow { visibility.isIdle && !visibility.currentState }.first { it }
    onDismiss()
  }
  AnimatedVisibility(
    visibleState = visibility,
    enter = EnterTransition.None,
    exit = ExitTransition.None,
    modifier = Modifier.fillMaxSize(),
  ) {
    Box(Modifier.fillMaxSize()) {
      Box(
        Modifier
          .fillMaxSize()
          .background(PiScrim)
          .animateEnterExit(
            enter = fadeIn(if (motion) tween(PiMotion.LayerMillis) else tween(0)),
            exit = fadeOut(if (motion) tween(PiMotion.LayerMillis) else tween(0)),
          )
          .clickable { close() },
      )
      Column(
        Modifier
          .align(Alignment.BottomCenter)
          .fillMaxWidth()
          .widthIn(max = PiSpace.ContentMax)
          .background(PiGlass, PiSheetShape)
          .animateEnterExit(enter = PiMotion.enter(motion), exit = PiMotion.exit(motion))
          .navigationBarsPadding()
          .verticalScroll(rememberScrollState())
          .padding(top = PiSpace.x2, bottom = PiSpace.x2),
      ) {
        PiSheetHandle()
        if (title.isNotBlank()) {
          PiLabel(
            title,
            color = PiSecondary,
            modifier = Modifier.padding(start = PiSpace.x4, top = PiSpace.x4, bottom = PiSpace.x2),
          )
        }
        PiCard(Modifier.padding(horizontal = PiSpace.x2)) {
          actions.forEachIndexed { index, action ->
            if (index > 0) PiInsetDivider()
            ChatActionRow(action, horizontalPadding = PiSpace.x4)
          }
          if (hiddenActions.isNotEmpty()) {
            PiInsetDivider()
            PiLabel(
              stringResource(R.string.hidden_label),
              color = PiSecondary,
              modifier = Modifier.padding(start = PiSpace.x4, top = PiSpace.x3, bottom = PiSpace.x1),
            )
            hiddenActions.forEachIndexed { index, action ->
              if (index > 0) PiInsetDivider()
              ChatActionRow(action, horizontalPadding = PiSpace.x4)
            }
          }
        }
        Spacer(Modifier.height(PiSpace.x2))
        PiCard(Modifier.padding(horizontal = PiSpace.x2)) {
          Box(
            Modifier
              .fillMaxWidth()
              .heightIn(min = PiSpace.Row)
              .piPressable(onClick = close),
            contentAlignment = Alignment.Center,
          ) {
            Text(stringResource(R.string.cancel), style = PiType.Ui, color = PiAccent)
          }
        }
        if (footnote.isNotBlank()) {
          Spacer(Modifier.height(PiSpace.x1))
          PiFootnoteLine(footnote)
        }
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
 * One action row: a tinted glyph tile, the title, one line of detail, and a chevron.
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
    PiIconTile(painterResource(action.icon), PiAccent)
    Spacer(Modifier.width(PiSpace.x3))
    Column(Modifier.weight(1f)) {
      Text(action.title, style = PiType.Ui, color = PiForeground)
      Text(action.detail, style = PiType.Meta, color = PiSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
    Icon(
      painter = painterResource(PiIcons.chevron),
      contentDescription = null,
      tint = PiMuted,
      modifier = Modifier.size(PiGeometry.IconSm).rotate(90f),
    )
  }
}
