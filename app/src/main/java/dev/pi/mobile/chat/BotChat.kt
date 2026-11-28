package dev.pi.mobile.chat

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
 * One bot's chat.
 *
 * dusk bot and OpenBot both open a contact onto its own thread: the name and the job in the header,
 * the transcript in the middle, a message field at the foot, and the bot's model and permissions on
 * a panel rather than in the composer. Files, sessions and the model dock belong to the old session
 * client and are not on this screen. Messages go to this bot through [onSend].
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
  onModel: () -> Unit,
  onApproval: (BotRow, String) -> Unit,
  onApprove: (Boolean) -> Unit,
  onDeny: () -> Unit,
  onAnswerHuman: (String?) -> Unit,
  onHumanTyped: (String) -> Unit,
  onDeclineHuman: () -> Unit,
  onDismissNotice: () -> Unit,
) {
  var panel by remember(bot?.id) { mutableStateOf(false) }
  BackHandler(enabled = panel) { panel = false }
  var composerHeight by remember { mutableIntStateOf(0) }
  val name = bot?.name ?: "New bot"
  val status = bot?.let { BotListReducer.statusLine(it) }.orEmpty()
  val job = bot?.let { BotListReducer.subtitle(it) }.orEmpty()
  val subtitle = listOf(job, status).filter { it.isNotBlank() }.joinToString(" · ")
  val canQueue = busy && draft.isNotBlank()
  val canSend = ready && (canQueue || (!busy && (draft.isNotBlank() || attachments.isNotEmpty())))
  Box(
    Modifier
      .fillMaxSize()
      .background(PiBackground)
      .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
  ) {
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
      Row(
        Modifier
          .fillMaxWidth()
          .heightIn(min = PiSpace.Header)
          .padding(horizontal = PiSpace.Screen),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          "home",
          style = PiType.UiSmall,
          color = PiAccent,
          modifier = Modifier
            .semantics { contentDescription = "Home" }
            .clickable(onClick = onBack)
            .padding(top = PiSpace.x2, bottom = PiSpace.x2, end = PiSpace.x3),
        )
        BotAvatar(bot?.initials ?: "•", working = bot?.isWorking == true, waiting = bot?.isWaiting == true)
        Spacer(Modifier.width(PiSpace.x3))
        Column(Modifier.weight(1f)) {
          Text(name, style = PiType.Ui, color = PiForeground, maxLines = 1, overflow = TextOverflow.Ellipsis)
          if (subtitle.isNotBlank()) {
            Text(
              subtitle,
              style = PiType.Meta,
              color = when {
                bot?.isWaiting == true -> PiError
                bot?.isWorking == true -> PiAccent
                else -> PiSecondary
              },
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
        if (bot != null) {
          Text(
            "about",
            style = PiType.UiSmall,
            color = PiAccent,
            modifier = Modifier
              .clickable { panel = true }
              .padding(start = PiSpace.x2, top = PiSpace.x2, bottom = PiSpace.x2),
          )
        }
      }
      PiRule()
      if (transcript.isEmpty()) {
        Box(Modifier.weight(1f).fillMaxWidth().padding(PiSpace.Screen), contentAlignment = Alignment.Center) {
          Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(name, style = PiType.Title, color = PiForeground)
            Spacer(Modifier.height(PiSpace.x2))
            Text(
              job.ifBlank { "Give it one job. It keeps this chat, its notes and its own folder." },
              style = PiType.Meta,
              color = PiSecondary,
            )
          }
        }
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
          bottomOverlayHeightPx = composerHeight,
        )
      }
    }
    if (!panel) Column(
      Modifier
        .align(Alignment.BottomCenter)
        .fillMaxWidth()
        .background(PiBackground)
        .onSizeChanged { composerHeight = it.height }
        .navigationBarsPadding()
        .imePadding(),
    ) {
      PiRule()
      if (attachments.isNotEmpty()) {
        Row(
          Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = PiSpace.Screen, vertical = PiSpace.x2),
          horizontalArrangement = Arrangement.spacedBy(PiSpace.x2),
        ) {
          attachments.forEach { attachment ->
            AttachmentChip(attachment, onRemove = { onRemoveAttachment(attachment.id) })
          }
        }
      }
      Row(
        Modifier.fillMaxWidth().padding(horizontal = PiSpace.x2, vertical = PiSpace.x2),
        verticalAlignment = Alignment.Bottom,
      ) {
        AttachControl(enabled = ready && !busy, onAttach = onAttach)
        BasicTextField(
          value = draft,
          onValueChange = onDraft,
          enabled = ready,
          singleLine = false,
          maxLines = 5,
          keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
          keyboardActions = KeyboardActions(onSend = { if (canSend) onSend() }),
          textStyle = TextStyle(color = PiForeground, fontSize = 15.sp, fontFamily = FontFamily.Monospace),
          cursorBrush = SolidColor(PiAccent),
          modifier = Modifier.weight(1f).padding(vertical = PiSpace.x2),
          decorationBox = { inner ->
            Box(Modifier.fillMaxWidth().heightIn(min = PiSpace.TouchMin), contentAlignment = Alignment.CenterStart) {
              if (draft.isEmpty()) {
                Text(
                  when {
                    !ready -> "The runtime is still starting"
                    busy -> "Queue a message for when it finishes…"
                    else -> "Message $name…"
                  },
                  style = PiType.Meta,
                  color = PiSecondary,
                )
              }
              inner()
            }
          },
        )
        Text(
          when {
            busy && draft.isBlank() -> "stop"
            canQueue -> "queue"
            else -> "send"
          },
          style = PiType.Ui,
          color = if ((busy && draft.isBlank()) || canSend) PiAccent else PiSecondary,
          modifier = Modifier
            .clickable(enabled = (busy && draft.isBlank()) || canSend) {
              if (busy && draft.isBlank()) onStop() else onSend()
            }
            .padding(start = PiSpace.x2, top = PiSpace.x2, bottom = PiSpace.x2, end = PiSpace.x2),
        )
      }
    }
    if (panel && bot != null) {
      BotPanel(
        bot = bot,
        onClose = { panel = false },
        onEdit = { onEdit(bot) },
        onHide = { onHide(bot) },
        onModel = onModel,
        onApproval = { mode -> onApproval(bot, mode) },
      )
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
  notice?.let { NoticeDialog("Notice", it, onDismissNotice) }
}

/** The bot's own page: job, model, how much it may do alone. Editing the job opens the same dialog the roster uses. */
@Composable
private fun BotPanel(
  bot: BotRow,
  onClose: () -> Unit,
  onEdit: () -> Unit,
  onHide: () -> Unit,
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
      .heightIn(min = PiSpace.Touch)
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
  Box(contentAlignment = Alignment.TopEnd) {
    Box(
      Modifier.size(34.dp).background(PiSurface, CircleShape).border(1.dp, PiHairline, CircleShape),
      contentAlignment = Alignment.Center,
    ) {
      Text(initials, style = PiType.BodySmall, color = PiSecondary)
    }
    val dot = when {
      waiting -> PiError
      working -> PiAccent
      else -> null
    }
    if (dot != null) {
      Box(Modifier.size(8.dp).background(dot, CircleShape))
    }
  }
}
