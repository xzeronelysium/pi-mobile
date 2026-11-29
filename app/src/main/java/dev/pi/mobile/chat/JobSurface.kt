package dev.pi.mobile.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import dev.pi.mobile.theme.PiAccent
import dev.pi.mobile.theme.PiDialog
import dev.pi.mobile.theme.PiError
import dev.pi.mobile.theme.PiForeground
import dev.pi.mobile.theme.PiMuted
import dev.pi.mobile.theme.PiRule
import dev.pi.mobile.theme.PiSecondary
import dev.pi.mobile.theme.PiSpace
import dev.pi.mobile.theme.PiTextField
import dev.pi.mobile.theme.PiType

/**
 * The job editor. Same chrome as the bot dialog, because it is the same kind of decision: a
 * teammate, the words it will be sent, and when.
 *
 * One dialog creates and edits — the record being edited travels in the draft, so a save can never
 * mistake an edit for a copy. The schedule's two modes are a choice, not two fields: exactly one of
 * a daily time or an interval is given, and [JobDialogReducer.scheduleError] says what is missing
 * before the save is enabled.
 */
@Composable
internal fun JobDialog(
  state: JobDialogState,
  bots: List<BotRow>,
  onName: (String) -> Unit,
  onPrompt: (String) -> Unit,
  onBot: (String) -> Unit,
  onKind: (JobKind) -> Unit,
  onEvery: (String) -> Unit,
  onTime: (String) -> Unit,
  onEnabled: (Boolean) -> Unit,
  onSave: () -> Unit,
  onRun: () -> Unit,
  onDelete: () -> Unit,
  onDismiss: () -> Unit,
) {
  val draft = state.draft ?: return
  val error = JobDialogReducer.scheduleError(state)
  PiDialog(
    onDismissRequest = onDismiss,
    title = JobDialogReducer.title(state),
    text = {
      Column(
        Modifier
          .heightIn(max = PiSpace.SheetMax)
          .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(PiSpace.x2),
      ) {
        PiTextField(label = "Name", value = draft.name, onValueChange = onName)
        PiTextField(
          label = "What to say to the bot",
          value = draft.prompt,
          singleLine = false,
          onValueChange = onPrompt,
        )
        PiRule()
        Text("Who runs it", style = PiType.Meta, color = PiSecondary)
        Row(
          Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        ) {
          for (bot in bots) {
            Text(
              bot.name,
              style = PiType.UiSmall,
              color = if (draft.botId == bot.id) PiAccent else PiSecondary,
              modifier = Modifier
                .clickable { onBot(bot.id) }
                .padding(end = PiSpace.x4, top = PiSpace.x1, bottom = PiSpace.x1),
            )
          }
          if (bots.isEmpty()) {
            Text("Create a bot first.", style = PiType.Meta, color = PiError)
          }
        }
        PiRule()
        Text("When", style = PiType.Meta, color = PiSecondary)
        Row(verticalAlignment = Alignment.CenterVertically) {
          for (kind in JobKind.entries) {
            Text(
              if (kind == JobKind.Daily) "Daily" else "Every",
              style = PiType.UiSmall,
              color = if (draft.kind == kind) PiAccent else PiSecondary,
              modifier = Modifier
                .clickable { onKind(kind) }
                .padding(end = PiSpace.x4, top = PiSpace.x1, bottom = PiSpace.x1),
            )
          }
        }
        if (draft.kind == JobKind.Daily) {
          PiTextField(
            label = "Time · 24-hour HH:mm",
            value = draft.timeText,
            onValueChange = onTime,
          )
        } else {
          PiTextField(
            label = "Minutes between runs",
            value = draft.everyText,
            onValueChange = onEvery,
          )
        }
        if (error != null) {
          Text(error, style = PiType.Meta, color = PiError)
        } else {
          Text(JobDialogReducer.preview(state), style = PiType.Meta, color = PiSecondary)
        }
        Text(
          if (draft.enabled) "Enabled · tap to pause" else "Paused · tap to enable",
          style = PiType.UiSmall,
          color = if (draft.enabled) PiAccent else PiMuted,
          modifier = Modifier
            .clickable(role = Role.Switch) { onEnabled(!draft.enabled) }
            .padding(vertical = PiSpace.x2),
        )
      }
    },
    confirmButton = {
      Row {
        if (draft.isEditing) {
          TextButton(onClick = onRun) { Text("Run now", color = PiAccent) }
        }
        TextButton(enabled = JobDialogReducer.canSave(state), onClick = onSave) {
          Text("Save", color = PiForeground)
        }
      }
    },
    dismissButton = {
      Row {
        if (draft.isEditing) {
          TextButton(onClick = onDelete) { Text("Delete", color = PiError) }
        }
        TextButton(onClick = onDismiss) { Text("Cancel", color = PiSecondary) }
      }
    },
  )
}
