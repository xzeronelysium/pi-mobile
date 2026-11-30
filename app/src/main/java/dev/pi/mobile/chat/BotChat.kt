package dev.pi.mobile.chat

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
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
import dev.pi.mobile.theme.PiEmptyState
import dev.pi.mobile.theme.PiError
import dev.pi.mobile.theme.PiForeground
import dev.pi.mobile.theme.PiGeometry
import dev.pi.mobile.theme.PiHairline
import dev.pi.mobile.theme.PiLabel
import dev.pi.mobile.theme.PiLiveRule
import dev.pi.mobile.theme.PiMuted
import dev.pi.mobile.theme.PiRule
import dev.pi.mobile.theme.PiScreenFrame
import dev.pi.mobile.theme.PiSecondary
import dev.pi.mobile.theme.PiSpace
import dev.pi.mobile.theme.PiSurface
import dev.pi.mobile.theme.PiType
import dev.pi.mobile.theme.piPressable

/**
 * One teammate's timeline.
 *
 * A contact onto its own thread. The chrome is shared with the team home ([ChatChrome.kt]): a
 * quiet header, the schedule line, a transcript, one input row and the bottom bar. The bot's
 * identity — initials, name, job and live status — lives in the header; its settings live behind
 * MORE. Scheduled runs are not a second screen: they are this same conversation, with the next
 * run named above it.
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
) {
  var panel by remember(bot?.id) { mutableStateOf(false) }
  var moreOpen by remember { mutableStateOf(false) }
  var scheduleOpen by remember { mutableStateOf(false) }
  BackHandler(enabled = panel || moreOpen || scheduleOpen) {
    when {
      scheduleOpen -> scheduleOpen = false
      moreOpen -> moreOpen = false
      else -> panel = false
    }
  }
  // The measured height of the dock: the transcript's bottom reserve tracks it instead of guessing.
  var bottomOverlayHeightPx by remember { mutableIntStateOf(0) }
  val name = bot?.name ?: stringResource(R.string.new_bot)
  val status = bot?.let { BotListReducer.statusLine(it) }.orEmpty()
  val job = bot?.let { BotListReducer.subtitle(it) }.orEmpty()
  val subtitle = listOf(job, status).filter { it.isNotBlank() }.joinToString(" · ")
  PiScreenFrame {
  Box(
    Modifier
      .fillMaxSize()
      .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
  ) {
    Column(Modifier.fillMaxSize()) {
      ChatHeader(
        title = name,
        subtitle = subtitle.takeIf { it.isNotBlank() },
        subtitleColor = when {
          bot?.isWaiting == true -> PiError
          bot?.isWorking == true -> PiAccent
          else -> PiSecondary
        },
        avatar = {
          BotAvatar(bot?.initials ?: "•", working = bot?.isWorking == true, waiting = bot?.isWaiting == true)
        },
      )
      PiLiveRule(live = busy)
      if (scheduleLine != null) {
        ScheduleBand(line = scheduleLine, onClick = { scheduleOpen = true })
      }
      if (transcript.isEmpty()) {
        val hello = stringResource(R.string.hello_name, name)
        QuietEmptyState(
          name = name,
          job = job,
          onHello = { onDraft(hello) },
          bottomReservePx = bottomOverlayHeightPx,
          modifier = Modifier.weight(1f).fillMaxWidth(),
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
          modifier = Modifier.weight(1f).fillMaxWidth(),
          bottomOverlayHeightPx = bottomOverlayHeightPx,
        )
      }
    }
    // The one dock: nothing permanent above the input. A line appears only when something needs a
    // person or an answer; model, effort and the schedule all live in MORE.
    if (!panel) {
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
        modifier = Modifier.align(Alignment.BottomCenter),
        onSizeChanged = { bottomOverlayHeightPx = it },
        status = {
          when {
            !ready -> MinimalLine(stringResource(R.string.starting_runtime), PiAccent)
            dock.model.isBlank() -> MinimalAction(stringResource(R.string.choose_model), onModel)
            busy -> MinimalLine(stringResource(R.string.working_queue), PiAccent)
          }
        },
        footer = {
          PiBottomNav(
            teamSelected = false,
            onTeam = onBack,
            onMore = { moreOpen = true },
          )
        },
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
      title = stringResource(R.string.jobs).uppercase(),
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

/** The next run on this teammate's clock: one line, tappable, and never a separate screen. */
@Composable
private fun ScheduleBand(line: String, onClick: () -> Unit) {
  Column {
    Row(
      Modifier
        .fillMaxWidth()
        .heightIn(min = PiSpace.Touch)
        .piPressable(onClick = onClick)
        .padding(horizontal = PiSpace.Screen),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      PiLabel(stringResource(R.string.jobs_label), color = PiMuted)
      Spacer(Modifier.width(PiSpace.x2))
      Text(line, style = PiType.Meta, color = PiSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
      Spacer(Modifier.weight(1f))
      androidx.compose.material3.Icon(
        painter = painterResource(PiIcons.chevron),
        contentDescription = null,
        tint = PiMuted,
        modifier = Modifier.size(PiGeometry.IconSm),
      )
    }
    PiRule()
  }
}

/** A contextual line above the input: only shown when something actually needs attention. */
@Composable
private fun MinimalLine(text: String, color: Color) {
  Row(
    Modifier.fillMaxWidth().padding(horizontal = PiSpace.Screen, vertical = PiSpace.x1),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    PiLabel(stringResource(R.string.status_label), color = color)
    Text(
      text,
      style = PiType.Meta,
      color = color,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.padding(start = PiSpace.x2).weight(1f),
    )
  }
}

/** The one dead end worth surfacing: no model means no send, so offer the fix right there. */
@Composable
private fun MinimalAction(text: String, onClick: () -> Unit) {
  Row(
    Modifier
      .fillMaxWidth()
      .heightIn(min = PiSpace.Row)
      .piPressable(onClick = onClick)
      .padding(horizontal = PiSpace.Screen),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    PiLabel(stringResource(R.string.setup_label), color = PiError)
    Text(
      text,
      style = PiType.Meta,
      color = PiError,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.padding(start = PiSpace.x2).weight(1f),
    )
    Text(stringResource(R.string.open), style = PiType.UiSmall, color = PiAccent)
  }
}

/**
 * An empty conversation is a quiet room, not a menu. One mark, one light sentence, one invitation;
 * the input is already right there. Attach and About remain one tap away in MORE.
 */
@Composable
private fun QuietEmptyState(
  name: String,
  job: String,
  onHello: () -> Unit,
  bottomReservePx: Int,
  modifier: Modifier = Modifier,
) {
  val bottomReserve = with(LocalDensity.current) { bottomReservePx.toDp() }
  Column(
    modifier.padding(
      start = PiSpace.Screen,
      end = PiSpace.Screen,
      bottom = bottomReserve + PiSpace.x8,
    ),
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

/** The back row both full-screen panels share: the word "chat" returns to the conversation. */
@Composable
private fun PanelHeader(title: String, onClose: () -> Unit) {
  Row(
    Modifier.fillMaxWidth().heightIn(min = PiSpace.Header).padding(horizontal = PiSpace.Screen),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      stringResource(R.string.panel_back),
      style = PiType.UiSmall,
      color = PiAccent,
      modifier = Modifier
        .piPressable(onClick = onClose)
        .padding(top = PiSpace.x2, bottom = PiSpace.x2, end = PiSpace.x3),
    )
    Text(title, style = PiType.Ui, color = PiForeground, maxLines = 1, overflow = TextOverflow.Ellipsis)
  }
  PiRule()
}

/**
 * The teammate's own page: job, model, how much it may do alone, and its clock. Editing the job
 * opens the same dialog the agent's schedule uses.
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
    PanelHeader(title = bot.name, onClose = onClose)
    Column(Modifier.padding(horizontal = PiSpace.Screen, vertical = PiSpace.x4)) {
      Text(bot.role.ifBlank { stringResource(R.string.no_job_yet) }, style = PiType.BodySmall, color = PiForeground)
      if (bot.instructions.isNotBlank()) {
        Spacer(Modifier.height(PiSpace.x3))
        Text(bot.instructions, style = PiType.Meta, color = PiSecondary)
      }
    }
    PiRule()
    PanelRow(title = stringResource(R.string.about_bot), trailing = stringResource(R.string.edit), onClick = onEdit)
    PanelRow(
      title = stringResource(R.string.jobs),
      trailing = scheduleLine
        ?: if (scheduleCount > 0) stringResource(R.string.paused) else stringResource(R.string.new_job),
      onClick = onSchedule,
    )
    PiRule()
    PiLabel(stringResource(R.string.model_label), color = PiSecondary, modifier = Modifier.padding(start = PiSpace.Screen, top = PiSpace.x4, bottom = PiSpace.x1))
    PanelRow(
      title = bot.modelLine.ifBlank { stringResource(R.string.app_default) },
      trailing = stringResource(R.string.change),
      onClick = onModel,
    )
    PiLabel(
      stringResource(R.string.approval_label),
      color = PiSecondary,
      modifier = Modifier.padding(start = PiSpace.Screen, top = PiSpace.x4, bottom = PiSpace.x1),
    )
    for (mode in ApprovalMode.entries) {
      val selected = bot.approvalMode == mode
      PanelRow(
        title = stringResource(mode.labelRes),
        trailing = if (selected) stringResource(R.string.on) else "",
        accent = selected,
        onClick = { onApproval(mode) },
      )
    }
  }
}

@Composable
private fun PanelRow(
  title: String,
  trailing: String,
  accent: Boolean = false,
  onClick: () -> Unit,
) {
  Row(
    Modifier
      .fillMaxWidth()
      .heightIn(min = PiSpace.Row)
      .piPressable(onClick = onClick)
      .padding(horizontal = PiSpace.Screen),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      title,
      style = PiType.Ui,
      color = if (accent) PiAccent else PiForeground,
      modifier = Modifier.weight(1f),
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
    if (trailing.isNotBlank()) {
      Text(
        trailing,
        style = PiType.UiSmall,
        color = if (accent) PiAccent else PiSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

@Composable
private fun BotAvatar(initials: String, working: Boolean, waiting: Boolean) {
  val outline = when {
    waiting -> PiError
    working -> PiAccent
    else -> PiHairline
  }
  Box(contentAlignment = Alignment.TopEnd) {
    Box(
      Modifier.size(PiGeometry.Avatar).background(PiSurface, CircleShape).border(PiSpace.Hairline, outline, CircleShape),
      contentAlignment = Alignment.Center,
    ) {
      Text(
        initials,
        style = PiType.BodySmall,
        color = if (waiting) PiError else if (working) PiAccent else PiSecondary,
      )
    }
    val dot = when {
      waiting -> PiError
      working -> PiAccent
      else -> null
    }
    if (dot != null) {
      Box(Modifier.size(PiGeometry.Dot).background(dot, CircleShape))
    }
  }
}
