package dev.pi.mobile.chat

import androidx.compose.animation.core.InfiniteTransition
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imeAnimationSource
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pi.mobile.FoldChevron
import dev.pi.mobile.PiIcons
import dev.pi.mobile.R
import dev.pi.mobile.theme.PiAccent
import dev.pi.mobile.theme.PiBubbleIncoming
import dev.pi.mobile.theme.PiCard
import dev.pi.mobile.theme.PiCodeSurface
import dev.pi.mobile.theme.PiDialogShape
import dev.pi.mobile.theme.PiError
import dev.pi.mobile.theme.PiForeground
import dev.pi.mobile.theme.PiGeometry
import dev.pi.mobile.theme.PiGlassButton
import dev.pi.mobile.theme.PiIconButton
import dev.pi.mobile.theme.PiLabel
import dev.pi.mobile.theme.PiMotion
import dev.pi.mobile.theme.PiMessageBlue
import dev.pi.mobile.theme.PiMessageText
import dev.pi.mobile.theme.PiMessageSecondary
import dev.pi.mobile.theme.PiMuted
import dev.pi.mobile.theme.PiSecondary
import dev.pi.mobile.theme.PiSpace
import dev.pi.mobile.theme.PiType
import dev.pi.mobile.theme.PiTypingDot
import dev.pi.mobile.theme.piPressable
import dev.pi.mobile.theme.rememberPiBubbleShape
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * The transcript canvas: an iMessage-style conversation. A person's turn is a blue bubble on the
 * right; the bot answers in the system grey on the left; consecutive turns from one speaker group
 * into a run, and only the run's last bubble carries a tail. Agent work folds into one quiet row,
 * and a typing bubble holds the place of a reply that has not produced its first token yet.
 *
 * Every decision here comes from a pure reducer — [TranscriptGrouping] for the fold, [ToolSummary]
 * for a row's one-line form, [UserMessagePresenter] for the user bubble, [TranscriptFoldReducer] for
 * which runs are open — so the drawing code carries no rules of its own.
 */

/** How close to the end the reader must be for a new row to scroll them along. */
private const val NEAR_BOTTOM_THRESHOLD_PX = 48

/** The composer's bottom reserve before it has been measured (its own height plus air). */
private val BOTTOM_PAD_FALLBACK = PiSpace.x16 + PiSpace.x8 + PiSpace.x6

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Transcript(
  entries: List<ChatEntry>,
  fold: TranscriptFoldState,
  /** Bumped whenever the host pushes new content, so growth re-triggers the follow. */
  followEpoch: Long,
  onToggleWork: (String) -> Unit,
  onToggleTool: (String) -> Unit,
  onOpenAttachment: (AttachedFileRef) -> Unit,
  modifier: Modifier = Modifier,
  /** The discovered skills, so a turn that invoked one shows the badge instead of the raw invocation. */
  skills: List<CommandRow> = emptyList(),
  /** The measured height of the composer/chrome overlay the list's bottom reserve tracks. */
  bottomOverlayHeightPx: Int = 0,
  /** The measured height of the navigation bar the list scrolls beneath. */
  topOverlayHeightPx: Int = 0,
  /** True while the conversation is working: the typing bubble shows until its first reply text. */
  busy: Boolean = false,
) {
  val rows = remember(entries) { TranscriptGrouping.visibleRows(entries) }
  val typing = TranscriptGrouping.showsTyping(rows, busy)
  val listState = rememberLazyListState()
  val density = LocalDensity.current
  // Sticky auto-follow: only while the reader is near the bottom; content growth re-triggers it.
  // Bottom-align tall last rows; ignore a transient not-near reading during auto-scroll / IME churn.
  var stickToBottom by remember { mutableStateOf(true) }
  var autoScrollInFlight by remember { mutableStateOf(false) }
  // Content follow deferred while the IME animates; drained when source == target (no lost follow).
  var pendingContentFollow by remember { mutableStateOf(false) }
  var lastContentFollowEpoch by remember { mutableLongStateOf(-1L) }
  var lastContentFollowSize by remember { mutableIntStateOf(-1) }
  val listBottomPadDp = with(density) {
    ComposerSendMotionPolicy.lazyListBottomPaddingPx(bottomOverlayHeightPx).toDp()
  }
  val listTopPadDp = with(density) { topOverlayHeightPx.toDp() }
  val imeVisible = WindowInsets.isImeVisible
  val imeSourceBottomPx = WindowInsets.imeAnimationSource.getBottom(density)
  val imeTargetBottomPx = WindowInsets.imeAnimationTarget.getBottom(density)
  val imeAnimating = ComposerSendMotionPolicy.isImeAnimating(imeSourceBottomPx, imeTargetBottomPx)
  // Reduced motion: a zero system animation scale means every follow is an instant jump, never a
  // glide.
  val animationsEnabled = PiMotion.rememberEnabled()
  LaunchedEffect(listState) {
    snapshotFlow {
      val info = listState.layoutInfo
      val last = info.visibleItemsInfo.lastOrNull()
      val near = TranscriptScrollMath.isNearBottom(
        totalItems = info.totalItemsCount,
        lastVisible = last?.let {
          TranscriptScrollMath.VisibleItem(index = it.index, offset = it.offset, size = it.size)
        },
        viewportEndOffset = info.viewportEndOffset,
        thresholdPx = NEAR_BOTTOM_THRESHOLD_PX,
      )
      Triple(near, autoScrollInFlight, imeAnimating)
    }.distinctUntilChanged().collect { (nearBottom, inFlight, imeMotion) ->
      stickToBottom = TranscriptScrollMath.nextStickToBottom(
        currentlyStuck = stickToBottom,
        nearBottom = nearBottom,
        autoScrollInFlight = inFlight,
        imeAnimating = imeMotion,
      )
    }
  }
  // One programmatic scroll owner: content growth + pending drain + the IME-settle edge.
  var prevImeAnimating by remember { mutableStateOf(false) }
  LaunchedEffect(followEpoch, rows.size, stickToBottom, imeAnimating) {
    val contentSignal =
      followEpoch != lastContentFollowEpoch || rows.size != lastContentFollowSize
    val imeJustSettled = prevImeAnimating && !imeAnimating
    prevImeAnimating = imeAnimating

    // nearBottom is only needed for settle; skip the layout read when content-follow will own it.
    val wantFollowProbe = contentSignal || pendingContentFollow
    val nearBottom = if (!wantFollowProbe && imeJustSettled && stickToBottom && rows.isNotEmpty()) {
      val info = listState.layoutInfo
      val last = info.visibleItemsInfo.lastOrNull()
      TranscriptScrollMath.isNearBottom(
        totalItems = info.totalItemsCount,
        lastVisible = last?.let {
          TranscriptScrollMath.VisibleItem(index = it.index, offset = it.offset, size = it.size)
        },
        viewportEndOffset = info.viewportEndOffset,
        thresholdPx = NEAR_BOTTOM_THRESHOLD_PX,
      )
    } else {
      true // irrelevant when not settling
    }

    val plan = ComposerSendMotionPolicy.planProgrammaticScroll(
      stickToBottom = stickToBottom,
      itemCount = rows.size,
      imeAnimating = imeAnimating,
      contentSignal = contentSignal,
      alreadyPending = pendingContentFollow,
      nearBottom = nearBottom,
      imeJustSettled = imeJustSettled,
    )
    pendingContentFollow = plan.pendingContentFollow
    if (plan.kind == ComposerSendMotionPolicy.ProgrammaticScrollKind.None) return@LaunchedEffect
    val lastIndex = rows.lastIndex
    if (lastIndex < 0) {
      pendingContentFollow = false
      return@LaunchedEffect
    }
    autoScrollInFlight = true
    try {
      var info = listState.layoutInfo
      var viewport = (info.viewportEndOffset - info.viewportStartOffset).coerceAtLeast(0)
      var laidOut = info.visibleItemsInfo.firstOrNull { it.index == lastIndex }?.size ?: 0
      // Off-screen last row → size 0; a measure-only scroll is needed before the final bottom-align.
      if (TranscriptScrollMath.needsItemMeasurePass(laidOut)) {
        listState.scrollToItem(lastIndex)
        info = listState.layoutInfo
        viewport = (info.viewportEndOffset - info.viewportStartOffset).coerceAtLeast(0)
        laidOut = info.visibleItemsInfo.firstOrNull { it.index == lastIndex }?.size ?: 0
      }
      val offset = TranscriptScrollMath.bottomAlignScrollOffset(itemSize = laidOut, viewportSize = viewport)
      val animate = animationsEnabled &&
        plan.kind == ComposerSendMotionPolicy.ProgrammaticScrollKind.ContentFollow &&
        ComposerSendMotionPolicy.contentFollowShouldAnimate(imeVisible = imeVisible, imeAnimating = imeAnimating)
      if (animate) {
        listState.animateScrollToItem(index = lastIndex, scrollOffset = offset)
      } else {
        listState.scrollToItem(index = lastIndex, scrollOffset = offset)
      }
      if (plan.kind == ComposerSendMotionPolicy.ProgrammaticScrollKind.ContentFollow) {
        lastContentFollowEpoch = followEpoch
        lastContentFollowSize = rows.size
      }
    } finally {
      if (plan.kind == ComposerSendMotionPolicy.ProgrammaticScrollKind.ContentFollow) {
        pendingContentFollow = false
      }
      autoScrollInFlight = false
    }
  }
  LazyColumn(
    state = listState,
    modifier = modifier,
    contentPadding = PaddingValues(
      start = PiSpace.Screen,
      end = PiSpace.Screen,
      top = listTopPadDp + PiSpace.x3,
      bottom = if (listBottomPadDp > 0.dp) listBottomPadDp else BOTTOM_PAD_FALLBACK,
    ),
  ) {
    itemsIndexed(rows, key = { _, row -> row.key }) { index, row ->
      // A run of turns from one speaker is one visual group: tight gaps inside it, air between
      // groups, and a bubble tail only on the group's last bubble.
      val sameAbove = sameSpeaker(rows.getOrNull(index - 1), row)
      val sameBelow = sameSpeaker(rows.getOrNull(index + 1), row)
      val gap = when {
        index == 0 -> 0.dp
        sameAbove -> PiSpace.x1
        else -> PiSpace.x3
      }
      Box(Modifier.padding(top = gap)) {
        when (row) {
          is TranscriptRow.Message -> TranscriptEntry(
            entry = row.entry,
            onToggleTool = onToggleTool,
            onOpenAttachment = onOpenAttachment,
            skills = skills,
            tail = !sameBelow,
          )
          is TranscriptRow.Work -> WorkGroup(
            entries = row.entries,
            expanded = fold.isWorkExpanded(row.key),
            onToggle = { onToggleWork(row.key) },
            onToggleTool = onToggleTool,
          )
        }
      }
    }
    if (typing) {
      item(key = "typing") { TypingBubble(Modifier.padding(top = PiSpace.x1)) }
    }
  }
}

/** Two adjacent rows are one speaker's run when both are the same kind of open message. */
private fun sameSpeaker(a: TranscriptRow?, b: TranscriptRow): Boolean {
  if (a !is TranscriptRow.Message || b !is TranscriptRow.Message) return false
  return when {
    a.entry is ChatEntry.User && b.entry is ChatEntry.User -> true
    a.entry is ChatEntry.Assistant && b.entry is ChatEntry.Assistant -> true
    else -> false
  }
}

/**
 * One message row: the person's turn is a blue bubble on the right; the bot's answer is the grey
 * bubble on the left; machine work is a quiet row that opens on tap.
 */
@Composable
internal fun TranscriptEntry(
  entry: ChatEntry,
  onToggleTool: (String) -> Unit,
  onOpenAttachment: (AttachedFileRef) -> Unit,
  skills: List<CommandRow> = emptyList(),
  /** True for the last row of a speaker's run: its bubble carries the tail. */
  tail: Boolean = false,
) = when (entry) {
  is ChatEntry.User -> UserMessageBubble(entry, onOpenAttachment, skills, tail)
  is ChatEntry.Assistant -> AssistantBubble(entry, tail)
  is ChatEntry.Thinking -> ThinkingBlock(entry.text)
  is ChatEntry.Tool -> ToolCard(entry, onToggle = { onToggleTool(entry.toolCallId) })
  is ChatEntry.SystemNotice -> Text(
    entry.text,
    style = PiType.Meta,
    color = PiMuted,
    textAlign = TextAlign.Center,
    modifier = Modifier.fillMaxWidth().padding(vertical = PiSpace.x1),
  )
}

/** The bot's answer: the grey bubble, on the leading edge, tailed when it ends a run. */
@Composable
internal fun AssistantBubble(entry: ChatEntry.Assistant, tail: Boolean) {
  if (entry.markdown.isBlank()) return
  val shape = rememberPiBubbleShape(tail = tail, outgoing = false)
  Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
    Column(
      Modifier
        .widthIn(max = PiSpace.BubbleMax)
        .clip(shape)
        .background(PiBubbleIncoming)
        .padding(horizontal = PiSpace.x3, vertical = PiSpace.x2),
    ) {
      MarkdownContent(entry.markdown)
    }
  }
}

/** Three dots in a grey bubble while the first token of a reply is still on its way. */
@Composable
internal fun TypingBubble(modifier: Modifier = Modifier) {
  val motion = PiMotion.rememberEnabled()
  val shape = rememberPiBubbleShape(tail = true, outgoing = false)
  val transition = if (motion) rememberInfiniteTransition(label = "typing") else null
  Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
    Row(
      Modifier
        .clip(shape)
        .background(PiBubbleIncoming)
        .padding(horizontal = PiSpace.x3, vertical = PiSpace.x3),
      horizontalArrangement = Arrangement.spacedBy(PiSpace.x1),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      PiTypingDot(typingAlpha(transition, 0))
      PiTypingDot(typingAlpha(transition, 1))
      PiTypingDot(typingAlpha(transition, 2))
    }
  }
}

/** One dot's pulse, offset per dot; a still dot when the system asks for reduced motion. */
@Composable
private fun typingAlpha(transition: InfiniteTransition?, index: Int): Float {
  if (transition == null) return 1f
  val alpha by transition.animateFloat(
    initialValue = 0.25f,
    targetValue = 1f,
    animationSpec = infiniteRepeatable(
      animation = tween(durationMillis = 600, delayMillis = index * 180),
      repeatMode = RepeatMode.Reverse,
    ),
    label = "typing dot $index",
  )
  return alpha
}

/**
 * One folded run of thinking/tool rows. Collapsed, it is a single quiet row; expanded, it is the
 * full machinery. This is what keeps the transcript readable on a phone.
 */
@Composable
internal fun WorkGroup(
  entries: List<ChatEntry>,
  expanded: Boolean,
  onToggle: () -> Unit,
  onToggleTool: (String) -> Unit,
) {
  Column(Modifier.fillMaxWidth()) {
    Row(
      Modifier
        .fillMaxWidth()
        .heightIn(min = PiSpace.Touch)
        .piPressable(onClick = onToggle),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      FoldChevron(expanded, PiMuted)
      Text(
        stringResource(R.string.activity_needs_attention),
        style = PiType.UiSmall,
        color = PiError,
      )
    }
    if (expanded) {
      Column(
        Modifier.fillMaxWidth().padding(start = PiSpace.x4, top = PiSpace.x1, bottom = PiSpace.x2),
        verticalArrangement = Arrangement.spacedBy(PiSpace.x1),
      ) {
        entries.forEach { entry ->
          TranscriptEntry(entry = entry, onToggleTool = onToggleTool, onOpenAttachment = {})
        }
      }
    }
  }
}

/**
 * A user turn: a blue bubble on the right, carrying the person's own words, the skill it invoked
 * and a card per file. The raw prompt stays in [ChatEntry.User.text] and is what the model receives.
 */
@Composable
internal fun UserMessageBubble(
  entry: ChatEntry.User,
  onOpenAttachment: (AttachedFileRef) -> Unit,
  skills: List<CommandRow> = emptyList(),
  tail: Boolean = false,
) {
  val automated = remember(entry.text) { AutomatedInputPresenter.parse(entry.text) }
  if (automated != null) {
    AutomatedInputCard(automated)
    return
  }
  val presentation = remember(entry.text) { UserMessagePresenter.present(entry.text) }
  val badge = remember(entry.text, skills) {
    if (presentation.skills.isEmpty()) ComposerSkillUiPolicy.skillBadge(entry.text, skills) else null
  }
  val shape = rememberPiBubbleShape(tail = tail, outgoing = true)
  var expanded by remember(entry.text) { mutableStateOf(false) }
  var truncated by remember(entry.text) { mutableStateOf(false) }
  Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
    Column(
      Modifier
        .widthIn(max = PiSpace.BubbleMax)
        .clip(shape)
        .background(PiMessageBlue)
        .padding(horizontal = PiSpace.x3, vertical = PiSpace.x2),
      verticalArrangement = Arrangement.spacedBy(PiSpace.x1),
    ) {
      badge?.let { SkillBadgeLine(it.invocation, color = PiMessageSecondary) }
      presentation.skills.forEach { skill ->
        Text(
          stringResource(R.string.skill_badge, skill.name),
          style = PiType.Meta,
          color = PiMessageSecondary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      presentation.files.forEach { file ->
        TranscriptFileCard(file, onOpen = { onOpenAttachment(file) }, onAccent = true)
      }
      val body = if (badge != null) badge.arguments else presentation.body
      if (body.isNotBlank()) {
        Text(
          body,
          style = PiType.Prose,
          color = PiMessageText,
          maxLines = if (expanded) Int.MAX_VALUE else 8,
          overflow = TextOverflow.Ellipsis,
          onTextLayout = { if (!expanded) truncated = it.hasVisualOverflow },
        )
        if (truncated || expanded) {
          Text(
            stringResource(if (expanded) R.string.show_less else R.string.show_more),
            style = PiType.MicroStrong,
            color = PiMessageText,
            modifier = Modifier.piPressable(onClick = { expanded = !expanded })
              .padding(vertical = PiSpace.x2),
          )
        }
      }
    }
  }
}

/** An automated turn is a timeline event, not a message from the person. */
@Composable
private fun AutomatedInputCard(input: AutomatedInput) {
  var expanded by remember(input) { mutableStateOf(false) }
  val label = when (input.kind) {
    "job" -> stringResource(R.string.timeline_job, input.label)
    "delegate" -> stringResource(R.string.timeline_handoff, input.label)
    "broadcast" -> stringResource(R.string.timeline_broadcast, input.label)
    else -> stringResource(R.string.timeline_message, input.label)
  }
  Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
    PiCard(Modifier.widthIn(max = PiSpace.BubbleMax)) {
      Row(
        Modifier.fillMaxWidth().piPressable(onClick = { expanded = !expanded })
          .padding(horizontal = PiSpace.x3, vertical = PiSpace.x3),
        verticalAlignment = Alignment.Top,
      ) {
        Icon(
          painterResource(if (input.kind == "job") PiIcons.history else PiIcons.team),
          contentDescription = null,
          tint = PiAccent,
          modifier = Modifier.size(PiGeometry.Icon),
        )
        Spacer(Modifier.width(PiSpace.x2))
        Column(Modifier.weight(1f)) {
          Text(label, style = PiType.MicroStrong, color = PiForeground)
          if (input.body.isNotBlank()) {
            Text(input.body, style = PiType.Meta, color = PiSecondary,
              maxLines = if (expanded) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
          }
        }
      }
    }
  }
}

/**
 * A real card for a file the turn carried: its type, mime and (when the staged file is still on
 * disk) its size. A path-only reference says so rather than pretending the content was inlined.
 */
@Composable
internal fun TranscriptFileCard(file: AttachedFileRef, onOpen: () -> Unit, onAccent: Boolean = false) {
  Row(
    Modifier
      .fillMaxWidth()
      .heightIn(min = PiSpace.Touch)
      .then(if (file.path != null) Modifier.clickable(onClick = onOpen) else Modifier),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      stringResource(R.string.file_card, file.name),
      style = PiType.BodySmall,
      color = if (onAccent) PiMessageText else PiForeground,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f),
    )
    Text(
      fileMetaLine(file, stringResource(R.string.path_only)),
      style = PiType.Meta,
      color = if (onAccent) PiMessageSecondary else PiSecondary,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.padding(start = PiSpace.x2),
    )
  }
}

/** Pure data formatting; the localised suffix is resolved by the composable caller. */
internal fun fileMetaLine(file: AttachedFileRef, pathOnly: String): String = buildString {
  append(
    when (file.kind) {
      "image" -> "image"
      "text" -> "text"
      "binary" -> "file"
      else -> file.kind
    },
  )
  file.mimeType?.let { append(" · ").append(it) }
  if (!file.inlined) append(pathOnly)
}

@Composable
internal fun ToolCard(tool: ChatEntry.Tool, onToggle: () -> Unit) {
  val summary = ToolSummary.summary(tool.name, tool.arguments, ToolSummary.statusLabel(tool.status))
  Column(Modifier.fillMaxWidth()) {
    Row(
      Modifier
        .fillMaxWidth()
        .heightIn(min = PiSpace.Touch)
        .piPressable(onClick = onToggle),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      FoldChevron(tool.expanded, PiMuted)
      Text(
        summary,
        style = PiType.Meta,
        color = PiSecondary,
        maxLines = if (tool.expanded) Int.MAX_VALUE else 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f),
      )
    }
    if (tool.expanded) {
      SelectionContainer {
        Column(
          Modifier.fillMaxWidth().padding(start = PiSpace.x6, bottom = PiSpace.x2),
          verticalArrangement = Arrangement.spacedBy(PiSpace.x1),
        ) {
          PiLabel(stringResource(R.string.arguments), color = PiSecondary)
          Text(
            tool.arguments.ifBlank { stringResource(R.string.none_value) },
            style = PiType.BodySmall,
            color = PiForeground,
          )
          if (tool.output.isNotEmpty() || tool.status == ChatEntry.ToolStatus.Ok || tool.status == ChatEntry.ToolStatus.Error) {
            PiLabel(stringResource(R.string.output), color = PiSecondary, modifier = Modifier.padding(top = PiSpace.x2))
            Text(
              tool.output.ifBlank { stringResource(R.string.empty_value) },
              style = PiType.BodySmall,
              color = if (tool.status == ChatEntry.ToolStatus.Error) PiError else PiForeground,
            )
          }
        }
      }
    }
  }
}

/** A staged attachment above the composer: a small glass pill and a tap to drop it. */
@Composable
internal fun AttachmentChip(att: PendingAttachment, onRemove: () -> Unit) {
  val kindLabel = when (att.kind) {
    AttachmentKind.IMAGE -> "img"
    AttachmentKind.TEXT -> "txt"
    AttachmentKind.BINARY -> "bin"
  }
  Row(
    Modifier
      .heightIn(min = PiSpace.Touch)
      .clip(PiDialogShape)
      .background(PiCodeSurface),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      stringResource(R.string.attachment_chip, kindLabel, att.displayName),
      style = PiType.Meta,
      color = PiForeground,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.widthIn(max = PiSpace.ChipMax).padding(start = PiSpace.x3),
    )
    PiIconButton(
      onClick = onRemove,
      contentDescription = stringResource(R.string.remove_attachment, att.displayName),
      glyph = painterResource(PiIcons.close),
      tint = PiSecondary,
      target = PiSpace.Touch,
      glyphSize = PiGeometry.IconSm,
    )
  }
}

/** The composer's attach control: a circular glass plus. */
@Composable
internal fun AttachControl(enabled: Boolean, onAttach: () -> Unit) {
  Box(Modifier.size(PiSpace.Touch), contentAlignment = Alignment.Center) {
    if (enabled) {
      PiGlassButton(
        onClick = onAttach,
        contentDescription = stringResource(R.string.attach_file),
        glyph = painterResource(PiIcons.plus),
      )
    } else {
      Icon(
        painterResource(PiIcons.plus),
        contentDescription = stringResource(R.string.attach_file),
        tint = PiMuted,
        modifier = Modifier.size(PiGeometry.Icon),
      )
    }
  }
}
