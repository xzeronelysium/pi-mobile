package dev.pi.mobile.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import dev.pi.mobile.R
import dev.pi.mobile.theme.PiAccent
import dev.pi.mobile.theme.PiAlertAction
import dev.pi.mobile.theme.PiCardShape
import dev.pi.mobile.theme.PiCodeSurface
import dev.pi.mobile.theme.PiDialog
import dev.pi.mobile.theme.PiForeground
import dev.pi.mobile.theme.PiInlineError
import dev.pi.mobile.theme.PiMuted
import dev.pi.mobile.theme.PiOnAccent
import dev.pi.mobile.theme.PiSecondary
import dev.pi.mobile.theme.PiSpace
import dev.pi.mobile.theme.PiSwitch
import dev.pi.mobile.theme.PiTextField
import dev.pi.mobile.theme.PiType
import dev.pi.mobile.theme.piPressable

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
  onName: (String) -> Unit,
  onPrompt: (String) -> Unit,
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
  val actions = buildList {
    if (draft.isEditing) add(PiAlertAction(stringResource(R.string.delete), onDelete, destructive = true))
    if (draft.isEditing) add(PiAlertAction(stringResource(R.string.run_now), onRun))
    add(PiAlertAction(stringResource(R.string.save), onSave, preferred = true, enabled = JobDialogReducer.canSave(state)))
    add(PiAlertAction(stringResource(R.string.cancel), onDismiss))
  }
  PiDialog(
    onDismissRequest = onDismiss,
    title = JobDialogReducer.title(state),
    actions = actions,
  ) {
    PiTextField(label = stringResource(R.string.name), value = draft.name, onValueChange = onName)
    PiTextField(
      label = stringResource(R.string.job_prompt),
      value = draft.prompt,
      singleLine = false,
      onValueChange = onPrompt,
    )
    Text(stringResource(R.string.job_when), style = PiType.Meta, color = PiSecondary)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(PiSpace.x2)) {
      for (kind in JobKind.entries) {
        val selected = draft.kind == kind
        val label = if (kind == JobKind.Daily) stringResource(R.string.daily) else stringResource(R.string.every)
        Box(
          Modifier
            .weight(1f)
            .heightIn(min = PiSpace.Touch)
            .clip(PiCardShape)
            .background(if (selected) PiAccent else PiCodeSurface)
            .piPressable(onClick = { onKind(kind) }, role = Role.RadioButton),
          contentAlignment = Alignment.Center,
        ) {
          Text(
            label,
            style = PiType.UiSmall,
            color = if (selected) PiOnAccent else PiForeground,
          )
        }
      }
    }
    if (draft.kind == JobKind.Daily) {
      PiTextField(
        label = stringResource(R.string.time_hint),
        value = draft.timeText,
        onValueChange = onTime,
      )
    } else {
      PiTextField(
        label = stringResource(R.string.minutes_between),
        value = draft.everyText,
        onValueChange = onEvery,
      )
    }
    if (error != null) {
      PiInlineError(error)
    } else {
      Text(JobDialogReducer.preview(state), style = PiType.Meta, color = PiSecondary)
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
      Text(
        if (draft.enabled) stringResource(R.string.enabled_pause) else stringResource(R.string.paused_enable),
        style = PiType.UiSmall,
        color = if (draft.enabled) PiForeground else PiMuted,
        modifier = Modifier.weight(1f).piPressable(onClick = { onEnabled(!draft.enabled) }).padding(vertical = PiSpace.x2),
      )
      PiSwitch(checked = draft.enabled, onCheckedChange = { onEnabled(it) })
    }
  }
}
