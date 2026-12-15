package dev.pi.mobile.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import dev.pi.mobile.ComposerAction
import dev.pi.mobile.R
import dev.pi.mobile.theme.PiAccent
import dev.pi.mobile.theme.PiAlertAction
import dev.pi.mobile.theme.PiBarShape
import dev.pi.mobile.theme.PiGlassBorder
import dev.pi.mobile.theme.PiGlassEdge
import dev.pi.mobile.theme.PiGlassFill
import dev.pi.mobile.theme.PiGlassSheen
import dev.pi.mobile.theme.PiGlass
import dev.pi.mobile.theme.PiComposerShape
import dev.pi.mobile.theme.PiDialog
import dev.pi.mobile.theme.PiForeground
import dev.pi.mobile.theme.PiMuted
import dev.pi.mobile.theme.PiSecondary
import dev.pi.mobile.theme.PiSpace
import dev.pi.mobile.theme.PiType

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
      .onSizeChanged { onSizeChanged(it.height) }
      .imePadding()
      .navigationBarsPadding()
      .padding(start = PiSpace.Bar, end = PiSpace.Bar, bottom = PiSpace.x2)
      .clip(PiBarShape)
      .background(PiGlass)
      .drawBehind { drawRect(PiGlassSheen) }
      .border(PiSpace.Hairline, PiGlassEdge, PiBarShape)
      .padding(vertical = PiSpace.x1),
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
    Row(
      Modifier.fillMaxWidth().heightIn(min = PiSpace.Row).padding(horizontal = PiSpace.x2, vertical = PiSpace.x1),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      AttachControl(enabled = !busy, onAttach = onAttach)
      Row(
        Modifier
          .weight(1f)
          .clip(PiComposerShape)
          .background(PiGlassFill)
          .border(PiSpace.Hairline, PiGlassBorder, PiComposerShape)
          .padding(horizontal = PiSpace.x3, vertical = PiSpace.x2),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Box(Modifier.weight(1f)) {
          if (draft.isBlank()) {
            Text(
              if (attachments.isEmpty()) placeholder else stringResource(R.string.message_or_files),
              style = PiType.Ui,
              color = PiMuted,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
          BasicTextField(
            value = draft,
            onValueChange = onDraft,
            textStyle = PiType.Ui.copy(color = PiForeground),
            cursorBrush = SolidColor(PiAccent),
            maxLines = 6,
            modifier = Modifier.fillMaxWidth(),
          )
        }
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

// ---------------------------------------------------------------------------
// Dialogs
// ---------------------------------------------------------------------------

/** A notice the person should read: one line, one button, no stakes. */
@Composable
internal fun NoticeDialog(title: String, message: String, onClose: () -> Unit) {
  PiDialog(
    onDismissRequest = onClose,
    title = title,
    actions = listOf(PiAlertAction(stringResource(R.string.done), onClose)),
  ) {
    Text(message, color = PiSecondary, style = PiType.AlertMessage)
  }
}
