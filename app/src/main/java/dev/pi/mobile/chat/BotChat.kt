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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import dev.pi.mobile.PiAccent
import dev.pi.mobile.PiBackground
import dev.pi.mobile.PiError
import dev.pi.mobile.PiForeground
import dev.pi.mobile.PiHairline
import dev.pi.mobile.PiIcons
import dev.pi.mobile.PiSecondary
import dev.pi.mobile.PiSurface
import dev.pi.mobile.theme.PiGeometry
import dev.pi.mobile.theme.PiLabel
import dev.pi.mobile.theme.PiRule
import dev.pi.mobile.theme.PiSpace
import dev.pi.mobile.theme.PiType

/**
 * One bot's chat.
 *
 * A contact onto its own thread. The chrome is shared with the team home ([ChatChrome.kt]): a
 * quiet header, a transcript, one input row and the bottom bar. The bot's identity — initials,
 * name, job and live status — lives in the header; everything else is behind MORE. Messages go to
 * this bot through [onSend], and a message while it is working queues rather than steering.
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
  /** The whole roster, so the chat can switch teammates without a trip back to the home. */
  bots: BotList = BotList(),
  /** Archived teammates, restorable from MORE. */
  hidden: BotList = BotList(),
  compactInstructions: String,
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
  onHide: (BotRow) -> Unit,
  onNewBot: () -> Unit = {},
  onRestore: (BotRow) -> Unit = {},
  onSwitchBot: (BotRow) -> Unit = {},
  onModel: () -> Unit,
  onApproval: (BotRow, String) -> Unit,
  onApprove: (Boolean) -> Unit,
  onDeny: () -> Unit,
  onAnswerHuman: (String?) -> Unit,
  onHumanTyped: (String) -> Unit,
  onDeclineHuman: () -> Unit,
  onDismissNotice: () -> Unit,
  onChevron: () -> Unit,
  onWithdraw: (String) -> Unit,
  onRefreshQueue: () -> Unit,
  onCompactInstructions: (String) -> Unit,
  onCompact: () -> Unit,
  onResetContext: () -> Unit,
  onShare: (BotRow) -> Unit = {},
) {
  var panel by remember(bot?.id) { mutableStateOf(false) }
  var teamOpen by remember { mutableStateOf(false) }
  var moreOpen by remember { mutableStateOf(false) }
  BackHandler(enabled = panel || teamOpen || moreOpen) {
    when {
      moreOpen -> moreOpen = false
      teamOpen -> teamOpen = false
      else -> panel = false
    }
  }
  var queueOpen by remember { mutableStateOf(false) }
  var contextOpen by remember { mutableStateOf(false) }
  // The measured height of the dock: the transcript's bottom reserve tracks it instead of guessing.
  var bottomOverlayHeightPx by remember { mutableIntStateOf(0) }
  val name = bot?.name ?: "New bot"
  val status = bot?.let { BotListReducer.statusLine(it) }.orEmpty()
  val job = bot?.let { BotListReducer.subtitle(it) }.orEmpty()
  val subtitle = listOf(job, status).filter { it.isNotBlank() }.joinToString(" · ")
  Box(
    Modifier
      .fillMaxSize()
      .background(PiBackground)
      .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
  ) {
    Column(Modifier.fillMaxSize()) {
      ChatHeader(
        title = name,
        // The bottom bar owns navigation: this header is identity, not another way out.
        onHome = null,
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
      LiveRule(live = busy)
      if (transcript.isEmpty()) {
        QuietEmptyState(
          name = name,
          job = job,
          onHello = { onDraft("Hello, $name.") },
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
    // person or an answer; model, effort, usage and queue all live in MORE.
    if (!panel && !teamOpen) {
      ComposerDock(
        draft = draft,
        busy = busy,
        ready = ready,
        placeholder = "Message $name…",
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
            !ready -> MinimalLine("Starting the runtime…", PiAccent)
            dock.model.isBlank() -> MinimalAction("Choose a model to start", onModel)
            busy -> MinimalLine("Working · your message will queue", PiAccent)
          }
        },
        footer = {
          PiBottomNav(
            selected = PiNavTab.Chat,
            onTeam = onBack,
            onChat = {},
            onMore = { moreOpen = true },
          )
        },
      )
    }
    if (teamOpen) {
      BotSwitcherPanel(
        bots = bots,
        currentId = bot?.id,
        onClose = { teamOpen = false },
        onSwitch = { row ->
          onSwitchBot(row)
          teamOpen = false
        },
        onNewBot = {
          onNewBot()
          teamOpen = false
        },
      )
    }
    if (panel && bot != null) {
      BotPanel(
        bot = bot,
        onClose = { panel = false },
        onEdit = { onEdit(bot) },
        onHide = { onHide(bot) },
        onSwitch = {
          panel = false
          teamOpen = true
        },
        onModel = onModel,
        onApproval = { mode -> onApproval(bot, mode) },
      )
    }
  }
  if (queueOpen) {
    QueueDialog(
      inbox = dock.inbox,
      onWithdraw = onWithdraw,
      onRefresh = onRefreshQueue,
      onDismiss = { queueOpen = false },
    )
  }
  if (contextOpen) {
    ContextDialog(
      instructions = compactInstructions,
      onInstructions = onCompactInstructions,
      busy = busy,
      ready = ready,
      onCompact = {
        onCompact()
        contextOpen = false
      },
      onReset = {
        onResetContext()
        contextOpen = false
      },
      onDismiss = { contextOpen = false },
    )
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
  notice?.let { NoticeDialog("Notice", it, onDismissNotice) }
  if (moreOpen) {
    PiMoreSheet(
      title = name.uppercase(),
      actions = buildList {
        if (bot != null) {
          add(ChatAction("About this bot", "Model, permissions and job", PiIcons.settings) {
            panel = true
            moreOpen = false
          })
        }
        add(ChatAction("Switch teammate", "Jump to another bot's chat", PiIcons.team) {
          teamOpen = true
          moreOpen = false
        })
        add(ChatAction("Model", "What this bot answers with", PiIcons.settings) {
          onModel()
          moreOpen = false
        })
        add(ChatAction("Settings", "Providers, workspace and tools", PiIcons.more) {
          onChevron()
          moreOpen = false
        })
        add(ChatAction("Context & usage", "Compact or reset this conversation", PiIcons.history) {
          contextOpen = true
          moreOpen = false
        })
        add(ChatAction("Pending queue", "Messages waiting for their turn", PiIcons.plus) {
          queueOpen = true
          onRefreshQueue()
          moreOpen = false
        })
        add(ChatAction("New bot", "Add a teammate", PiIcons.plus) {
          onNewBot()
          moreOpen = false
        })
        if (bot != null) {
          add(ChatAction("Edit job", "Change its name, role and instructions", PiIcons.attach) {
            onEdit(bot)
            moreOpen = false
          })
          add(ChatAction("Share as template", "A file others can install", PiIcons.file) {
            onShare(bot)
            moreOpen = false
          })
          add(ChatAction("Hide from team", "Keeps the chat and its folder", PiIcons.close) {
            onHide(bot)
            moreOpen = false
          })
        }
      },
      footnote = piFootnote(
        headline = dock.model.takeIf { it.isNotBlank() } ?: "No model",
        detail = listOf(dock.effort, UsageReducer.compactFooter(dock.usage))
          .filter { it.isNotBlank() }
          .joinToString(" · "),
        state = when {
          busy -> "STREAMING"
          ready -> "READY"
          else -> "STARTING"
        },
        workspace = workspaceLabel,
      ),
      hiddenActions = hiddenBotActions(hidden, onRestore) { moreOpen = false },
      onDismiss = { moreOpen = false },
    )
  }
}

/** A contextual line above the input: only shown when something actually needs attention. */
@Composable
private fun MinimalLine(text: String, color: Color) {
  Row(
    Modifier.fillMaxWidth().padding(horizontal = PiSpace.Screen, vertical = PiSpace.x1),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    PiLabel("STATUS", color = color)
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
      .heightIn(min = PiGeometry.Row)
      .clickable(onClick = onClick)
      .padding(horizontal = PiSpace.Screen),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    PiLabel("SETUP", color = PiError)
    Text(
      text,
      style = PiType.Meta,
      color = PiError,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.padding(start = PiSpace.x2).weight(1f),
    )
    Text("open", style = PiType.UiSmall, color = PiAccent)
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
    Text("Say hello to $name", style = PiType.QuietDisplay, color = PiForeground)
    Spacer(Modifier.height(PiSpace.x2))
    Text(
      job.ifBlank { "Type below to start this chat." },
      style = PiType.BodySmall,
      color = PiSecondary,
    )
    Spacer(Modifier.height(PiSpace.x6))
    Text(
      "Say hello",
      style = PiType.Ui,
      color = PiAccent,
      modifier = Modifier
        .clickable(onClick = onHello)
        .padding(horizontal = PiSpace.x4, vertical = PiSpace.x2),
    )
  }
}

/**
 * Switch teammates without leaving the conversation. It is the home roster in the chat's own
 * voice — attention first, the same status LEDs, the open bot marked by the accent rail — because
 * hopping between bots is the thing a person does most once the team is more than one.
 */
@Composable
private fun BotSwitcherPanel(
  bots: BotList,
  currentId: String?,
  onClose: () -> Unit,
  onSwitch: (BotRow) -> Unit,
  onNewBot: () -> Unit,
) {
  val rows = BotListReducer.attentionFirst(bots.rows)
  Column(
    Modifier
      .fillMaxSize()
      .background(PiBackground)
      .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
      .statusBarsPadding()
      .navigationBarsPadding()
      .verticalScroll(rememberScrollState()),
  ) {
    Row(
      Modifier.fillMaxWidth().heightIn(min = PiSpace.Header).padding(horizontal = PiSpace.Screen),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        "chat",
        style = PiType.UiSmall,
        color = PiAccent,
        modifier = Modifier.clickable(onClick = onClose).padding(top = PiSpace.x2, bottom = PiSpace.x2, end = PiSpace.x3),
      )
      Text("Team", style = PiType.Ui, color = PiForeground)
    }
    PiRule()
    PiLabel(
      "SWITCH · ${rows.size}",
      color = PiSecondary,
      modifier = Modifier.padding(start = PiSpace.Screen, top = PiSpace.x4, bottom = PiSpace.x1),
    )
    for (row in rows) {
      SwitcherRow(
        row = row,
        current = row.id == currentId,
        onClick = { onSwitch(row) },
      )
    }
    ChatActionRow(
      action = ChatAction(
        title = "New bot",
        detail = "One job, its own folder and model",
        icon = PiIcons.plus,
        onClick = onNewBot,
      ),
      horizontalPadding = PiSpace.Screen,
    )
  }
}

@Composable
private fun SwitcherRow(row: BotRow, current: Boolean, onClick: () -> Unit) {
  Row(
    Modifier
      .fillMaxWidth()
      .heightIn(min = PiGeometry.Row)
      .clickable(onClick = onClick)
      .padding(horizontal = PiSpace.Screen),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    if (current) {
      Box(Modifier.width(PiSpace.Rail).height(PiGeometry.Rail).background(PiAccent))
      Spacer(Modifier.width(PiSpace.x2))
    }
    Box(
      Modifier.size(PiGeometry.AvatarSm).background(PiSurface, CircleShape).border(PiSpace.Hairline, PiHairline, CircleShape),
      contentAlignment = Alignment.Center,
    ) {
      Text(row.initials, style = PiType.Meta, color = if (current) PiAccent else PiSecondary)
    }
    Spacer(Modifier.width(PiSpace.x3))
    Column(Modifier.weight(1f)) {
      Text(
        row.name,
        style = PiType.Ui,
        color = if (current) PiAccent else PiForeground,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      val job = BotListReducer.subtitle(row)
      if (job.isNotEmpty()) {
        Text(job, style = PiType.Meta, color = PiSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
      }
    }
    when {
      row.isWaiting -> StatusTag("NEEDS YOU", PiError, Modifier.padding(start = PiSpace.x2))
      row.isWorking -> StatusTag("WORKING", PiAccent, Modifier.padding(start = PiSpace.x2))
      current -> StatusTag("HERE", PiAccent, Modifier.padding(start = PiSpace.x2))
    }
  }
  PiRule()
}

/** The bot's own page: job, model, how much it may do alone. Editing the job opens the same dialog the roster uses. */
@Composable
private fun BotPanel(
  bot: BotRow,
  onClose: () -> Unit,
  onEdit: () -> Unit,
  onHide: () -> Unit,
  onSwitch: () -> Unit,
  onModel: () -> Unit,
  onApproval: (String) -> Unit,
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
    Row(
      Modifier.fillMaxWidth().heightIn(min = PiSpace.Header).padding(horizontal = PiSpace.Screen),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        "chat",
        style = PiType.UiSmall,
        color = PiAccent,
        modifier = Modifier.clickable(onClick = onClose).padding(top = PiSpace.x2, bottom = PiSpace.x2, end = PiSpace.x3),
      )
      Text(bot.name, style = PiType.Ui, color = PiForeground, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    PiRule()
    Column(Modifier.padding(horizontal = PiSpace.Screen, vertical = PiSpace.x4)) {
      Text(bot.role.ifBlank { "No job yet." }, style = PiType.BodySmall, color = PiForeground)
      if (bot.instructions.isNotBlank()) {
        Spacer(Modifier.height(PiSpace.x3))
        Text(bot.instructions, style = PiType.Meta, color = PiSecondary)
      }
    }
    PiRule()
    PanelRow(title = "Switch teammate", trailing = "", onClick = onSwitch)
    PiRule()
    PiLabel("MODEL", color = PiSecondary, modifier = Modifier.padding(start = PiSpace.Screen, top = PiSpace.x4, bottom = PiSpace.x1))
    PanelRow(
      title = bot.modelLine.ifBlank { "App default" },
      trailing = "change",
      onClick = onModel,
    )
    PiLabel(
      "HOW MUCH IT MAY DO ALONE",
      color = PiSecondary,
      modifier = Modifier.padding(start = PiSpace.Screen, top = PiSpace.x4, bottom = PiSpace.x1),
    )
    for (mode in listOf("ask", "auto", "full")) {
      val selected = bot.approvalMode == mode
      PanelRow(
        title = BotListReducer.approvalLabel(mode),
        trailing = if (selected) "on" else "",
        accent = selected,
        onClick = { onApproval(mode) },
      )
    }
    Spacer(Modifier.height(PiSpace.x4))
    PiRule()
    PanelRow(title = "Edit job", trailing = "", onClick = onEdit)
    PanelRow(title = "Hide from the team", trailing = "", danger = true, onClick = onHide)
    Text(
      "Hiding keeps the chat and the folder. The bot leaves the team list.",
      style = PiType.Meta,
      color = PiSecondary,
      modifier = Modifier.padding(horizontal = PiSpace.Screen, vertical = PiSpace.x2),
    )
  }
}

@Composable
private fun PanelRow(
  title: String,
  trailing: String,
  accent: Boolean = false,
  danger: Boolean = false,
  onClick: () -> Unit,
) {
  Row(
    Modifier
      .fillMaxWidth()
      .heightIn(min = PiGeometry.Row)
      .clickable(onClick = onClick)
      .padding(horizontal = PiSpace.Screen),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      title,
      style = PiType.Ui,
      color = when {
        danger -> PiError
        accent -> PiAccent
        else -> PiForeground
      },
      modifier = Modifier.weight(1f),
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
    if (trailing.isNotBlank()) {
      Text(trailing, style = PiType.UiSmall, color = if (accent) PiAccent else PiSecondary)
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
