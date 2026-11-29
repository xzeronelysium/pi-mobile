package dev.pi.mobile.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.style.TextOverflow
import dev.pi.mobile.ComposerAction
import dev.pi.mobile.theme.PiAccent
import dev.pi.mobile.theme.PiBackground
import dev.pi.mobile.theme.PiError
import dev.pi.mobile.theme.PiForeground
import dev.pi.mobile.theme.PiGeometry
import dev.pi.mobile.theme.PiDialog
import dev.pi.mobile.theme.PiMuted
import dev.pi.mobile.theme.PiRule
import dev.pi.mobile.theme.PiSecondary
import dev.pi.mobile.theme.PiSpace
import dev.pi.mobile.theme.PiType
import androidx.compose.ui.res.stringResource
import dev.pi.mobile.R

/**
 * The bottom composer dock and the dialogs MORE reaches: pending queue, context/compact and notices.
 * The dock is a single input row plus the caller's bottom bar; everything else is behind MORE.
 */

/**
 * The one bottom dock. It is deliberately small: a contextual status line (only when something
 * needs attention), staged files, the input row, and the shared bottom bar supplied by the caller.
 * Model, effort, usage, queue and settings all live behind MORE, so an ordinary chat is just a
 * transcript and one input.
 *
 * A blank draft while a reply streams turns the send control into stop; a non-blank draft queues
 * the message, which is what a message to a teammate does. The insets are consumed here so the
 * composer stays above the navigation bar and the keyboard.
 */
@Composable
internal fun ComposerDock(
  draft: String,
  busy: Boolean,
  ready: Boolean,
  placeholder: String,
  onDraft: (String) -> Unit,
  onSend: () -> Unit,
  onStop: () -> Unit,
  footer: @Composable () -> Unit,
  modifier: Modifier = Modifier,
  attachments: List<PendingAttachment> = emptyList(),
  onAttach: () -> Unit = {},
  onRemoveAttachment: (String) -> Unit = {},
  /** Contextual lines above the input; empty when nothing needs attention. */
  status: @Composable () -> Unit = {},
  /** Reports the measured height so the transcript reserves exactly that much room. */
  onSizeChanged: (Int) -> Unit = {},
) {
  val blank = draft.isBlank() && attachments.isEmpty()
  val showStop = busy && blank
  val sendEnabled = showStop || (ready && !blank)
  val sendLabel = when {
    showStop -> "stop"
    busy -> "queue"
    else -> "send"
  }
  Column(
    modifier
      .fillMaxWidth()
      .background(PiBackground)
      .onSizeChanged { onSizeChanged(it.height) }
      .imePadding()
      .padding(bottom = PiSpace.x2),
  ) {
    status()
    if (attachments.isNotEmpty()) {
      Row(
        Modifier
          .fillMaxWidth()
          .horizontalScroll(rememberScrollState())
          .padding(start = PiSpace.x4, end = PiSpace.x3, top = PiSpace.x1),
        horizontalArrangement = Arrangement.spacedBy(PiSpace.x2),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        attachments.forEach { attachment ->
          AttachmentChip(attachment, onRemove = { onRemoveAttachment(attachment.id) })
        }
      }
    }
    Column(Modifier.fillMaxWidth()) {
      PiRule()
      Row(
        Modifier.fillMaxWidth().heightIn(min = PiSpace.Row).padding(horizontal = PiSpace.x2),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        AttachControl(enabled = !busy, onAttach = onAttach)
        Box(Modifier.weight(1f).padding(vertical = PiSpace.x2)) {
          if (draft.isBlank()) {
            Text(
              if (attachments.isEmpty()) placeholder else stringResource(R.string.message_or_files),
              style = PiType.BodySmall,
              color = PiMuted,
            )
          }
          BasicTextField(
            value = draft,
            onValueChange = onDraft,
            textStyle = PiType.BodySmall.copy(color = PiForeground),
            cursorBrush = SolidColor(PiAccent),
            maxLines = 6,
            modifier = Modifier.fillMaxWidth(),
          )
        }
        ComposerAction(
          showStop = showStop,
          enabled = sendEnabled,
          label = sendLabel,
          onClick = { if (showStop) onStop() else onSend() },
        )
      }
      footer()
    }
  }
}

// ---------------------------------------------------------------------------
// Dialogs
// ---------------------------------------------------------------------------

/**
 * The queued inputs, read-only: what is waiting and how to withdraw one. Sending happens in the
 * composer; this dialog only shows the queue.
 */
@Composable
internal fun QueueDialog(
  inbox: InboxState,
  onWithdraw: (String) -> Unit,
  onRefresh: () -> Unit,
  onDismiss: () -> Unit,
) {
  PiDialog(
    onDismissRequest = onDismiss,
    title = stringResource(R.string.pending_messages),
    text = {
      Column(Modifier.fillMaxWidth().heightIn(max = PiSpace.SheetMax).verticalScroll(rememberScrollState())) {
        val sections = SessionDialogsReducer.queueSections(inbox)
        if (sections.all { it.rows.isEmpty() }) {
          Text(stringResource(R.string.queue_empty), color = PiSecondary, style = PiType.Meta)
        }
        for (section in sections) {
          Text(
            section.title,
            color = PiSecondary,
            style = PiType.MicroStrong,
            modifier = Modifier.padding(top = PiSpace.x3, bottom = PiGeometry.Rule),
          )
          PiRule()
          if (section.rows.isEmpty()) {
            Text(stringResource(R.string.empty_cell), color = PiSecondary, style = PiType.Meta, modifier = Modifier.padding(vertical = PiSpace.x1))
          }
          for (item in section.rows) {
            Row(Modifier.fillMaxWidth().padding(top = PiSpace.x1), verticalAlignment = Alignment.CenterVertically) {
              Column(Modifier.weight(1f)) {
                Text(
                  InboxReducer.rowLabel(item),
                  color = PiForeground,
                  style = PiType.Meta,
                  maxLines = 2,
                  overflow = TextOverflow.Ellipsis,
                )
                Text(
                  item.status,
                  color = PiSecondary,
                  style = PiType.Micro,
                )
              }
              TextButton(onClick = { onWithdraw(item.id) }) { Text(stringResource(R.string.withdraw), color = PiError) }
            }
          }
        }
        Spacer(Modifier.height(PiSpace.x3))
      }
    },
    confirmButton = { TextButton(onClick = onRefresh) { Text(stringResource(R.string.refresh), color = PiSecondary) } },
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close), color = PiSecondary) } },
  )
}

/** Compact the context, or start a fresh one in the same conversation. */
@Composable
internal fun ContextDialog(
  instructions: String,
  onInstructions: (String) -> Unit,
  busy: Boolean,
  ready: Boolean,
  onCompact: () -> Unit,
  onReset: () -> Unit,
  onDismiss: () -> Unit,
) {
  val canCompact = SessionDialogsReducer.canCompact(busy, ready)
  PiDialog(
    onDismissRequest = onDismiss,
    title = stringResource(R.string.context),
    text = {
      Column {
        Text(
          if (canCompact) stringResource(R.string.compact_note)
          else stringResource(R.string.compact_blocked),
          color = PiSecondary,
          style = PiType.Meta,
        )
        Spacer(Modifier.height(PiSpace.x2))
        BasicTextField(
          value = instructions,
          onValueChange = onInstructions,
          textStyle = PiType.Meta.copy(color = PiForeground),
          cursorBrush = SolidColor(PiAccent),
          maxLines = 4,
          enabled = canCompact,
          modifier = Modifier.fillMaxWidth().padding(vertical = PiSpace.x1),
        )
        PiRule()
        Text(stringResource(R.string.optional_instructions), color = PiSecondary, style = PiType.Micro)
        Spacer(Modifier.height(PiSpace.x2))
        TextButton(enabled = !busy && ready, onClick = onReset) {
          Text(stringResource(R.string.new_context), color = PiSecondary)
        }
      }
    },
    confirmButton = {
      TextButton(enabled = canCompact, onClick = onCompact) { Text(stringResource(R.string.compact), color = PiForeground) }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel), color = PiSecondary) } },
  )
}

/** A plain notice: an export's path, or something the user must read before it is dismissed. */
@Composable
internal fun NoticeDialog(title: String, message: String, onClose: () -> Unit) {
  PiDialog(
    onDismissRequest = onClose,
    title = title,
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(PiSpace.x2)) {
        StatusTag(stringResource(R.string.notice_label), PiAccent)
        Text(message, color = PiForeground, style = PiType.BodySmall)
      }
    },
    confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.done), color = PiForeground) } },
  )
}

/** The transcript export the app offers: the runtime's own markdown writer. */
internal const val EXPORT_MARKDOWN = "markdown"
