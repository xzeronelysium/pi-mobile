package dev.pi.mobile.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import dev.pi.mobile.theme.PiAccent
import dev.pi.mobile.theme.PiError
import dev.pi.mobile.theme.PiForeground
import dev.pi.mobile.theme.PiDialog
import dev.pi.mobile.theme.PiRule
import dev.pi.mobile.theme.PiSecondary
import dev.pi.mobile.theme.PiSpace
import dev.pi.mobile.theme.PiTextField
import dev.pi.mobile.theme.PiType
import dev.pi.mobile.theme.piPressable
import androidx.compose.ui.res.stringResource
import dev.pi.mobile.R

/**
 * Create or edit one bot.
 *
 * Three fields and one choice, in the order a person answers them: who it is, what it does, what it
 * is told. The folder is not a field — a bot's computer is created for it and named after its id, so
 * renaming a bot cannot move its files. The model is not a field either: a new bot takes the model
 * the app is on, and an existing one is opened with its own.
 */
@Composable
internal fun BotDialog(
  state: BotDialogState,
  busy: Boolean,
  onName: (String) -> Unit,
  onRole: (String) -> Unit,
  onInstructions: (String) -> Unit,
  onApproval: (ApprovalMode) -> Unit,
  onChiefOfStaff: (Boolean) -> Unit = {},
  onSave: () -> Unit,
  onDismiss: () -> Unit,
) {
  val draft = state.draft ?: return
  PiDialog(
    onDismissRequest = onDismiss,
    title = BotDialogReducer.title(state),
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(PiSpace.x2)) {
        PiTextField(label = stringResource(R.string.name), value = draft.name, onValueChange = onName)
        PiTextField(label = stringResource(R.string.what_it_does), value = draft.role, onValueChange = onRole)
        PiTextField(label = stringResource(R.string.what_it_is_told), value = draft.instructions, singleLine = false, onValueChange = onInstructions)
        PiRule()
        Text(stringResource(R.string.approval_question), style = PiType.Meta, color = PiSecondary)
        Row(verticalAlignment = Alignment.CenterVertically) {
          // The runtime's ladder, in the words the card uses: ask about everything that is not a read,
          // hand over reads and edits, or let it run as it always has.
          val selectedState = stringResource(R.string.state_selected)
          val notSelectedState = stringResource(R.string.state_not_selected)
          for (mode in ApprovalMode.entries) {
            val selected = draft.approvalMode == mode
            val modeLabel = stringResource(mode.labelRes)
            Text(
              if (selected) stringResource(R.string.bracketed, modeLabel) else modeLabel,
              style = PiType.UiSmall,
              color = if (selected) PiAccent else PiSecondary,
              modifier = Modifier
                .heightIn(min = PiSpace.Touch)
                .semantics {
                  this.selected = selected
                  stateDescription = if (selected) selectedState else notSelectedState
                }
                .piPressable(onClick = { onApproval(mode) }, role = Role.RadioButton)
                .padding(end = PiSpace.x4, top = PiSpace.x1, bottom = PiSpace.x1),
            )
          }
        }
        PiRule()
        // The orchestrator: splits goals, fans work out with delegate_parallel/broadcast, synthesizes.
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(
            if (draft.isChiefOfStaff) stringResource(R.string.cos_on) else stringResource(R.string.make_cos),
            style = PiType.UiSmall,
            color = if (draft.isChiefOfStaff) PiAccent else PiSecondary,
            modifier = Modifier
              .heightIn(min = PiSpace.Touch)
              .piPressable(onClick = { onChiefOfStaff(!draft.isChiefOfStaff) }, role = Role.Switch)
              .padding(end = PiSpace.x4, top = PiSpace.x1, bottom = PiSpace.x1),
          )
        }
        Text(
          stringResource(R.string.cos_detail),
          style = PiType.Meta,
          color = PiSecondary,
        )
      }
    },
    confirmButton = {
      TextButton(
        enabled = BotDialogReducer.canSave(state, busy),
        onClick = onSave,
        modifier = Modifier.heightIn(min = PiSpace.Touch),
      ) {
        Text(stringResource(R.string.save), color = PiForeground)
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = PiSpace.Touch)) {
        Text(stringResource(R.string.cancel), color = PiSecondary)
      }
    },
  )
}

/**
 * The approval card.
 *
 * A blocking dialog, because that is what the run is doing: the tool call cannot proceed until this is
 * answered, so a card that could be swiped away would look like a notification while the agent stands
 * still. The three answers are the only three a person means — no, yes once, yes always — and "always"
 * is written to the bot's record rather than kept in memory.
 *
 * The arguments are deliberately not rendered: the gate sent one summary line, and showing a whole
 * command blob is how a token ends up on screen in a screenshot.
 */
@Composable
internal fun ApprovalDialog(
  card: ApprovalRow,
  onApprove: () -> Unit,
  onAlways: () -> Unit,
  onDeny: () -> Unit,
) {
  PiDialog(
    onDismissRequest = { /* A dismissal is not an answer: the gate times out into a refusal. */ },
    title = card.title,
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(PiSpace.x2)) {
        StatusTag(stringResource(R.string.paused), PiError)
        Text(card.body, style = PiType.BodySmall, color = PiForeground)
        Text(
          stringResource(R.string.approval_note),
          style = PiType.Meta,
          color = PiSecondary,
        )
      }
    },
    confirmButton = {
      TextButton(onClick = onApprove, modifier = Modifier.heightIn(min = PiSpace.Touch)) {
        Text(stringResource(R.string.allow_once), color = PiForeground)
      }
    },
    dismissButton = {
      Row {
        TextButton(onClick = onDeny, modifier = Modifier.heightIn(min = PiSpace.Touch)) {
          Text(stringResource(R.string.deny), color = PiError)
        }
        TextButton(onClick = onAlways, modifier = Modifier.heightIn(min = PiSpace.Touch)) {
          Text(stringResource(R.string.always_allow), color = PiSecondary)
        }
      }
    },
  )
}

/**
 * The question card: a bot stopped mid-run and is waiting for one answer.
 *
 * It is a blocking dialog for the same reason the approval card is — the run is genuinely stopped —
 * and the choices are rendered as buttons because they are the honest answers a phone can tap. The
 * text field answers anything the choices did not predict; dismissing declines, which the model
 * reads as "continue without", never as an implicit yes.
 */
@Composable
internal fun HumanAskDialog(
  state: HumanAskState,
  onAnswer: (String?) -> Unit,
  onTyped: (String) -> Unit,
  onDecline: () -> Unit,
) {
  val card = state.card ?: return
  PiDialog(
    onDismissRequest = { /* A dismissal is a declined answer, not a dropped one; the button says so. */ },
    title = HumanAskReducer.title(state),
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(PiSpace.x2)) {
        StatusTag(stringResource(R.string.paused), PiError)
        if (card.question.isNotBlank()) {
          Text(card.question, style = PiType.BodySmall, color = PiForeground)
        }
        for (choice in card.choices) {
          Text(
            choice,
            style = PiType.Ui,
            color = PiAccent,
            modifier = Modifier
              .fillMaxWidth()
              .heightIn(min = PiSpace.Touch)
              .piPressable(onClick = { onAnswer(choice) })
              .padding(vertical = PiSpace.x2),
          )
        }
        PiRule()
        BasicTextField(
          value = state.typed,
          onValueChange = onTyped,
          singleLine = true,
          textStyle = PiType.BodySmall.copy(color = PiForeground),
          cursorBrush = SolidColor(PiAccent),
          modifier = Modifier.fillMaxWidth().padding(vertical = PiSpace.x1),
        )
        PiRule()
        Text(
          stringResource(R.string.human_ask_note),
          style = PiType.Meta,
          color = PiSecondary,
        )
      }
    },
    confirmButton = {
      TextButton(
        enabled = state.typed.isNotBlank(),
        onClick = { onAnswer(HumanAskReducer.answerText(state)) },
        modifier = Modifier.heightIn(min = PiSpace.Touch),
      ) {
        Text(stringResource(R.string.send), color = PiForeground)
      }
    },
    dismissButton = {
      TextButton(onClick = onDecline, modifier = Modifier.heightIn(min = PiSpace.Touch)) {
        Text(stringResource(R.string.dismiss), color = PiError)
      }
    },
  )
}
