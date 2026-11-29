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
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import dev.pi.mobile.theme.PiAccent
import dev.pi.mobile.theme.PiDialog
import dev.pi.mobile.theme.PiError
import dev.pi.mobile.theme.PiForeground
import dev.pi.mobile.theme.PiInlineError
import dev.pi.mobile.theme.PiMuted
import dev.pi.mobile.theme.PiRule
import dev.pi.mobile.theme.PiSecondary
import dev.pi.mobile.theme.PiSpace
import dev.pi.mobile.theme.PiTextField
import dev.pi.mobile.theme.PiType
import dev.pi.mobile.theme.piPressable
import androidx.compose.ui.res.stringResource
import dev.pi.mobile.R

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
      val selectedState = stringResource(R.string.state_selected)
      val notSelectedState = stringResource(R.string.state_not_selected)
      Column(
        Modifier
          .heightIn(max = PiSpace.SheetMax)
          .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(PiSpace.x2),
      ) {
        PiTextField(label = stringResource(R.string.name), value = draft.name, onValueChange = onName)
        PiTextField(
          label = stringResource(R.string.job_prompt),
          value = draft.prompt,
          singleLine = false,
          onValueChange = onPrompt,
        )
        PiRule()
        Text(stringResource(R.string.job_who), style = PiType.Meta, color = PiSecondary)
        Row(
          Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        ) {
          for (bot in bots) {
            val selected = draft.botId == bot.id
            Text(
              if (selected) stringResource(R.string.bracketed, bot.name) else bot.name,
              style = PiType.UiSmall,
              color = if (selected) PiAccent else PiSecondary,
              modifier = Modifier
                .heightIn(min = PiSpace.Touch)
                .semantics {
                  this.selected = selected
                  stateDescription = if (selected) selectedState else notSelectedState
                }
                .piPressable(onClick = { onBot(bot.id) }, role = Role.RadioButton)
                .padding(end = PiSpace.x4, top = PiSpace.x1, bottom = PiSpace.x1),
            )
          }
          if (bots.isEmpty()) {
            Text(stringResource(R.string.create_bot_first), style = PiType.Meta, color = PiError)
          }
        }
        PiRule()
        Text(stringResource(R.string.job_when), style = PiType.Meta, color = PiSecondary)
        Row(verticalAlignment = Alignment.CenterVertically) {
          for (kind in JobKind.entries) {
            val selected = draft.kind == kind
            val label = if (kind == JobKind.Daily) stringResource(R.string.daily) else stringResource(R.string.every)
            Text(
              if (selected) stringResource(R.string.bracketed, label) else label,
              style = PiType.UiSmall,
              color = if (selected) PiAccent else PiSecondary,
              modifier = Modifier
                .heightIn(min = PiSpace.Touch)
                .semantics {
                  this.selected = selected
                  stateDescription = if (selected) selectedState else notSelectedState
                }
                .piPressable(onClick = { onKind(kind) }, role = Role.RadioButton)
                .padding(end = PiSpace.x4, top = PiSpace.x1, bottom = PiSpace.x1),
            )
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
        Text(
          if (draft.enabled) stringResource(R.string.enabled_pause) else stringResource(R.string.paused_enable),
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
          TextButton(onClick = onRun, modifier = Modifier.heightIn(min = PiSpace.Touch)) {
            Text(stringResource(R.string.run_now), color = PiAccent)
          }
        }
        TextButton(
          enabled = JobDialogReducer.canSave(state),
          onClick = onSave,
          modifier = Modifier.heightIn(min = PiSpace.Touch),
        ) {
          Text(stringResource(R.string.save), color = PiForeground)
        }
      }
    },
    dismissButton = {
      Row {
        if (draft.isEditing) {
          TextButton(onClick = onDelete, modifier = Modifier.heightIn(min = PiSpace.Touch)) {
            Text(stringResource(R.string.delete), color = PiError)
          }
        }
        TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = PiSpace.Touch)) {
          Text(stringResource(R.string.cancel), color = PiSecondary)
        }
      }
    },
  )
}
