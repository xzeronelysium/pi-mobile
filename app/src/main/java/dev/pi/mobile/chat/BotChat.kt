package dev.pi.mobile.chat

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import dev.pi.mobile.AppVersion
import dev.pi.mobile.PiIcons
import dev.pi.mobile.R
import dev.pi.mobile.jobs.JobSchedule
import dev.pi.mobile.jobs.PiJob
import dev.pi.mobile.theme.PiAccent
import dev.pi.mobile.theme.PiBackground
import dev.pi.mobile.theme.PiCard
import dev.pi.mobile.theme.PiEmptyState
import dev.pi.mobile.theme.PiError
import dev.pi.mobile.theme.PiForeground
import dev.pi.mobile.theme.PiGeometry
import dev.pi.mobile.theme.PiIconTile
import dev.pi.mobile.theme.PiInsetDivider
import dev.pi.mobile.theme.PiLabel
import dev.pi.mobile.theme.PiLiveRule
import dev.pi.mobile.theme.PiMuted
import dev.pi.mobile.theme.PiRule
import dev.pi.mobile.theme.PiScreenFrame
import dev.pi.mobile.theme.PiSectionHeader
import dev.pi.mobile.theme.PiSecondary
import dev.pi.mobile.theme.PiSpace
import dev.pi.mobile.theme.PiSuccess
import dev.pi.mobile.theme.PiSurface
import dev.pi.mobile.theme.PiType
import dev.pi.mobile.theme.PiWarning
import dev.pi.mobile.theme.piPressable

/**
 * One teammate's timeline: a navigation bar, its schedule, the transcript and one input.
 *
 * The bar carries the way back, the name and the one action that is not on the surface (About,
 * model, settings). Scheduled runs are not a second screen: they are this same conversation, with
 * the next run named above it.
 */
@Composable
internal fun BotChatScreen(
  bot: BotRow?,
  transcript: List<ChatEntry>,
  fold: TranscriptFoldState,
  followEpoch: Long,
  skills: List<CommandRow>,
  draft: String,
  busy: Boolean,
  ready: Boolean,
  attachments: List<PendingAttachment>,
  approval: ApprovalState,
  humanAsk: HumanAskState,
  notice: String?,
  /** The composer's one metadata line, the same projection the session surface uses. */
  dock: ComposerDockState,
  /** The next run for this teammate, or null when nothing is scheduled. */
  scheduleLine: String?,
  /** Every schedule this teammate owns; the sheet edits one and can add another. */
  schedules: List<PiJob>,
  workspaceLabel: String,
  onDraft: (String) -> Unit,
  onSend: () -> Unit,
  onStop: () -> Unit,
  onAttach: () -> Unit,
  onRemoveAttachment: (String) -> Unit,
  onToggleWork: (String) -> Unit,
  onToggleTool: (String) -> Unit,
  onOpenAttachment: (AttachedFileRef) -> Unit,
  onBack: () -> Unit,
  onEdit: (BotRow) -> Unit,
  onModel: () -> Unit,
  onApproval: (BotRow, ApprovalMode) -> Unit,
  onApprove: (Boolean) -> Unit,
  onDeny: () -> Unit,
  onAnswerHuman: (String?) -> Unit,
  onHumanTyped: (String) -> Unit,
  onDeclineHuman: () -> Unit,
  onDismissNotice: () -> Unit,
  onChevron: () -> Unit,
  onNewSchedule: () -> Unit,
  onEditSchedule: (PiJob) -> Unit,
  onArchive: (BotRow) -> Unit,
) {
  var panel by remember(bot?.id) { mutableStateOf(false) }
  var moreOpen by remember { mutableStateOf(false) }
  var scheduleOpen by remember { mutableStateOf(false) }
  // The measured heights of the two glass bars: the transcript scrolls beneath both.
  var bottomOverlayHeightPx by remember { mutableIntStateOf(0) }
  var topOverlayHeightPx by remember { mutableIntStateOf(0) }
  // Keep a quiet indication while the bot works between visible messages.
  val typing = busy
  val name = bot?.name ?: stringResource(R.string.new_bot)
  val status = bot?.let { BotListReducer.statusLine(it) }.orEmpty()
  val job = bot?.let { BotListReducer.subtitle(it) }.orEmpty()
  val subtitle = listOf(job, status).filter { it.isNotBlank() }.joinToString(" · ")
  val onNewScheduleOrEdit: () -> Unit = {
    if (schedules.isEmpty()) onNewSchedule() else scheduleOpen = true
  }
  val subtitleColor = when {
    bot?.isWaiting == true -> PiWarning
    bot?.isWorking == true -> PiSuccess
    else -> PiSecondary
  }
  PiScreenFrame {
    Box(
      Modifier
        .fillMaxSize()
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
    ) {
      if (transcript.isEmpty()) {
        val top = with(androidx.compose.ui.platform.LocalDensity.current) { topOverlayHeightPx.toDp() }
        val bottom = with(androidx.compose.ui.platform.LocalDensity.current) { bottomOverlayHeightPx.toDp() }
        QuietEmptyState(
          name = name,
          job = job,
          onHello = {
            val hello = "Hello, $name."
            onDraft(hello)
          },
          modifier = Modifier
            .fillMaxSize()
            .padding(top = top, bottom = bottom),
        )
      } else {
        Transcript(
          entries = transcript,
          fold = fold,
          followEpoch = followEpoch,
          skills = skills,
          onToggleWork = onToggleWork,
          onToggleTool = onToggleTool,
          onOpenAttachment = onOpenAttachment,
          modifier = Modifier.fillMaxSize(),
          bottomOverlayHeightPx = bottomOverlayHeightPx,
          topOverlayHeightPx = topOverlayHeightPx,
          typing = typing,
          busy = busy,
        )
      }
      if (!panel) {
        ChatHeader(
          title = name,
          avatarInitials = bot?.initials,
          subtitle = subtitle.takeIf { it.isNotBlank() },
          subtitleColor = subtitleColor,
          backLabel = stringResource(R.string.tab_team),
          onBack = onBack,
          actionLabel = stringResource(R.string.tab_more),
          actionGlyph = PiIcons.more,
          onAction = { moreOpen = true },
          live = busy,
          modifier = Modifier
            .align(Alignment.TopCenter)
            .onSizeChanged { topOverlayHeightPx = it.height },
        )
        ComposerDock(
          draft = draft,
          busy = busy,
          ready = ready,
          placeholder = stringResource(R.string.composer_placeholder, name),
          onDraft = onDraft,
          onSend = onSend,
          onStop = onStop,
          attachments = attachments,
          onAttach = onAttach,
          onRemoveAttachment = onRemoveAttachment,
          modifier = Modifier
            .align(Alignment.BottomCenter)
            .onSizeChanged { bottomOverlayHeightPx = it.height },
          status = {
            if (!ready) {
              WorkingLine(text = stringResource(R.string.starting_runtime), onStop = null)
            } else if (dock.model.isBlank()) {
              SetupLine(text = stringResource(R.string.choose_model), onOpen = onModel)
            } else if (busy) {
              WorkingLine(text = stringResource(R.string.working_queue), onStop = onStop)
            }
          },
          footer = {},
        )
      }
      if (panel && bot != null) {
        BotPanel(
          bot = bot,
          scheduleLine = scheduleLine,
          scheduleCount = schedules.size,
          onClose = { panel = false },
          onEdit = { onEdit(bot) },
          onModel = onModel,
          onApproval = { mode -> onApproval(bot, mode) },
          onSchedule = {
            panel = false
            scheduleOpen = true
          },
          onArchive = {
            panel = false
            onArchive(bot)
          },
        )
      }
    }
  }
  humanAsk.card?.let {
    HumanAskDialog(
      state = humanAsk,
      onAnswer = onAnswerHuman,
      onTyped = onHumanTyped,
      onDecline = onDeclineHuman,
    )
  }
  approval.card?.let { card ->
    ApprovalDialog(
      card = card,
      onApprove = { onApprove(false) },
      onAlways = { onApprove(true) },
      onDeny = onDeny,
    )
  }
  notice?.let { NoticeDialog(stringResource(R.string.notice), it, onDismissNotice) }
  if (moreOpen) {
    PiMoreSheet(
      title = name.uppercase(),
      actions = buildList {
        if (bot != null) {
          add(ChatAction(stringResource(R.string.about_bot), stringResource(R.string.about_bot_detail), PiIcons.edit) {
            panel = true
            moreOpen = false
          })
        }
        add(ChatAction(
          title = stringResource(R.string.jobs),
          detail = scheduleLine ?: stringResource(R.string.schedule_this_bot),
          icon = PiIcons.history,
        ) {
          onNewScheduleOrEdit()
          moreOpen = false
        })
        add(ChatAction(stringResource(R.string.model), stringResource(R.string.model_bot_detail), PiIcons.model) {
          onModel()
          moreOpen = false
        })
        add(ChatAction(stringResource(R.string.settings), stringResource(R.string.settings_detail), PiIcons.settings) {
          onChevron()
          moreOpen = false
        })
      },
      footnote = piFootnote(
        headline = dock.model.takeIf { it.isNotBlank() } ?: stringResource(R.string.no_model),
        detail = dock.effort.takeIf { it.isNotBlank() }.orEmpty(),
        state = when {
          busy -> stringResource(R.string.state_streaming)
          ready -> stringResource(R.string.state_ready)
          else -> stringResource(R.string.state_starting)
        },
        workspace = workspaceLabel,
        version = AppVersion.of(LocalContext.current),
      ),
      onDismiss = { moreOpen = false },
    )
  }
  if (scheduleOpen) {
    PiMoreSheet(
      title = stringResource(R.string.jobs),
      actions = buildList {
        for (job in schedules) {
          add(ChatAction(
            title = job.name,
            detail = listOf(
              JobSchedule.describe(job),
              if (job.enabled) "" else stringResource(R.string.paused),
            ).filter { it.isNotBlank() }.joinToString(" · "),
            icon = PiIcons.history,
          ) {
            onEditSchedule(job)
            scheduleOpen = false
          })
        }
        add(ChatAction(
          title = stringResource(R.string.new_job),
          detail = stringResource(R.string.new_job_detail),
          icon = PiIcons.plus,
        ) {
          onNewSchedule()
          scheduleOpen = false
        })
      },
      footnote = stringResource(R.string.schedule_sheet_detail),
      onDismiss = { scheduleOpen = false },
    )
  }
}

/**
 * A reply is running: what that means for the next message, and a stop that stays reachable even
 * with text already typed.
 */
@Composable
private fun WorkingLine(text: String, onStop: (() -> Unit)?) {
  Row(
    Modifier.fillMaxWidth().padding(horizontal = PiSpace.x4, vertical = PiSpace.x1),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(text, style = PiType.Meta, color = PiSecondary, modifier = Modifier.weight(1f))
    if (onStop != null) {
      Text(
        stringResource(R.string.stop),
        style = PiType.UiSmall,
        color = PiError,
        modifier = Modifier
          .heightIn(min = PiSpace.Touch)
          .piPressable(onClick = onStop)
          .padding(horizontal = PiSpace.x3, vertical = PiSpace.x2),
      )
    }
  }
}

/** The one dead end worth surfacing: no model means no send, so offer the fix right there. */
@Composable
private fun SetupLine(text: String, onOpen: () -> Unit) {
  Row(
    Modifier
      .fillMaxWidth()
      .heightIn(min = PiSpace.Touch)
      .piPressable(onClick = onOpen)
      .padding(horizontal = PiSpace.x4),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(text, style = PiType.Meta, color = PiWarning, modifier = Modifier.weight(1f))
    Text(stringResource(R.string.open), style = PiType.UiSmall, color = PiAccent)
  }
}

/**
 * An empty conversation is a quiet room, not a menu. One mark, one light sentence, one invitation.
 */
@Composable
private fun QuietEmptyState(
  name: String,
  job: String,
  onHello: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier.padding(start = PiSpace.x8, end = PiSpace.x8),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
  ) {
    PiMark(size = PiGeometry.Mark)
    Spacer(Modifier.height(PiSpace.x6))
    PiEmptyState(
      headline = stringResource(R.string.chat_empty_headline, name),
      detail = job.ifBlank { stringResource(R.string.chat_empty_detail) },
      actionLabel = stringResource(R.string.say_hello),
      onAction = onHello,
    )
  }
}

/**
 * The teammate's own page: a navigation bar, then grouped cards for identity, model, permissions,
 * the clock and the one reversible removal.
 */
@Composable
private fun BotPanel(
  bot: BotRow,
  scheduleLine: String?,
  scheduleCount: Int,
  onClose: () -> Unit,
  onEdit: () -> Unit,
  onModel: () -> Unit,
  onApproval: (ApprovalMode) -> Unit,
  onSchedule: () -> Unit,
  onArchive: () -> Unit,
) {
  Column(
    Modifier
      .fillMaxSize()
      .background(PiBackground)
      .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
      .statusBarsPadding()
      .navigationBarsPadding()
      .verticalScroll(rememberScrollState()),
  ) {
    ChatHeader(
      title = bot.name,
      subtitle = stringResource(R.string.about_bot),
      backLabel = stringResource(R.string.tab_team),
      onBack = onClose,
    )
    PiSectionHeader(stringResource(R.string.about_bot))
    PiCard(Modifier.padding(horizontal = PiSpace.Screen)) {
      Column(Modifier.padding(horizontal = PiSpace.x4, vertical = PiSpace.x3)) {
        Text(
          bot.role.ifBlank { stringResource(R.string.no_job_yet) },
          style = PiType.BodySmall,
          color = PiForeground,
        )
        if (bot.instructions.isNotBlank()) {
          Spacer(Modifier.height(PiSpace.x2))
          Text(bot.instructions, style = PiType.Meta, color = PiSecondary, maxLines = 4, overflow = TextOverflow.Ellipsis)
        }
      }
      PiInsetDivider()
      PanelRow(title = stringResource(R.string.edit), trailing = "", onClick = onEdit)
    }
    PiSectionHeader(stringResource(R.string.model_label))
    PiCard(Modifier.padding(horizontal = PiSpace.Screen)) {
      PanelRow(
        title = bot.modelLine.ifBlank { stringResource(R.string.app_default) },
        trailing = stringResource(R.string.change),
        onClick = onModel,
      )
    }
    PiSectionHeader(stringResource(R.string.approval_label))
    PiCard(Modifier.padding(horizontal = PiSpace.Screen)) {
      ApprovalMode.entries.forEachIndexed { index, mode ->
        if (index > 0) PiInsetDivider()
        val selected = bot.approvalMode == mode
        PanelRow(
          title = stringResource(mode.labelRes),
          trailing = "",
          selected = selected,
          onClick = { onApproval(mode) },
        )
      }
    }
    PiSectionHeader(stringResource(R.string.jobs_label))
    PiCard(Modifier.padding(horizontal = PiSpace.Screen)) {
      PanelRow(
        title = scheduleLine
          ?: if (scheduleCount > 0) stringResource(R.string.paused) else stringResource(R.string.new_job),
        trailing = "",
        onClick = onSchedule,
      )
    }
    Spacer(Modifier.height(PiSpace.x6))
    // Taking a bot off the roster is reversible: MORE lists it with a one-tap restore, and its
    // conversation and folder are kept.
    PiCard(Modifier.padding(horizontal = PiSpace.Screen)) {
      Box(
        Modifier
          .fillMaxWidth()
          .heightIn(min = PiSpace.Touch)
          .piPressable(onClick = onArchive),
        contentAlignment = Alignment.Center,
      ) {
        Text(stringResource(R.string.archive_bot), style = PiType.Ui, color = PiError)
      }
    }
    Spacer(Modifier.height(PiSpace.x8))
  }
}

@Composable
private fun PanelRow(
  title: String,
  trailing: String,
  selected: Boolean = false,
  onClick: () -> Unit,
) {
  Row(
    Modifier
      .fillMaxWidth()
      .heightIn(min = PiSpace.Touch)
      .piPressable(onClick = onClick)
      .padding(horizontal = PiSpace.x4, vertical = PiSpace.x2),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      title,
      style = PiType.Ui,
      color = PiForeground,
      modifier = Modifier.weight(1f),
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
    if (trailing.isNotBlank()) {
      Text(
        trailing,
        style = PiType.UiSmall,
        color = PiSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
    if (selected) {
      Icon(
        painter = painterResource(PiIcons.check),
        contentDescription = null,
        tint = PiAccent,
        modifier = Modifier.padding(start = PiSpace.x2).size(PiGeometry.Icon),
      )
    }
  }
}
