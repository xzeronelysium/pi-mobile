package dev.pi.mobile.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.pi.mobile.R
import dev.pi.mobile.theme.PiAccent
import dev.pi.mobile.theme.PiAlertAction
import dev.pi.mobile.theme.PiDialog
import dev.pi.mobile.theme.PiError
import dev.pi.mobile.theme.PiForeground
import dev.pi.mobile.theme.PiSecondary
import dev.pi.mobile.theme.PiSpace
import dev.pi.mobile.theme.PiTextField
import dev.pi.mobile.theme.PiType
import dev.pi.mobile.theme.piPressable

/**
 * Create or edit one bot.
 *
 * Three fields and one choice, in the order a person answers them: who it is, what it does, what it
 * is told. The folder is not a field — a bot's computer is created for it and named after its id.
 * The model is not a field either: a new bot takes the model the app is on.
 */
@Composable
internal fun BotDialog(
  state: BotDialogState,
  busy: Boolean,
  onName: (String) -> Unit,
  onRole: (String) -> Unit,
  onInstructions: (String) -> Unit,
  onApproval: (ApprovalMode) -> Unit,
  onSave: () -> Unit,
  onDismiss: () -> Unit,
) {
  val draft = state.draft ?: return
  PiDialog(
    onDismissRequest = onDismiss,
    title = BotDialogReducer.title(state),
    actions = listOf(
      PiAlertAction(stringResource(R.string.save), onSave, preferred = true, enabled = BotDialogReducer.canSave(state, busy)),
      PiAlertAction(stringResource(R.string.cancel), onDismiss),
    ),
  ) {
    PiTextField(label = stringResource(R.string.name), value = draft.name, onValueChange = onName)
    PiTextField(label = stringResource(R.string.what_it_does), value = draft.role, onValueChange = onRole)
    // A new teammate needs a name and a job. The long instructions and the approval level are
    // depth: they live on the teammate's About page once it exists.
    if (state.isEditing) {
      PiTextField(
        label = stringResource(R.string.what_it_is_told),
        value = draft.instructions,
        singleLine = false,
        onValueChange = onInstructions,
      )
      Text(stringResource(R.string.approval_question), style = PiType.Meta, color = PiSecondary)
      Column(verticalArrangement = Arrangement.spacedBy(PiSpace.x1)) {
        for (mode in ApprovalMode.entries) {
          val selected = draft.approvalMode == mode
          Text(
            stringResource(mode.labelRes),
            style = PiType.UiSmall,
            color = if (selected) PiAccent else PiForeground,
            modifier = Modifier
              .fillMaxWidth()
              .heightIn(min = PiSpace.Touch)
              .piPressable(onClick = { onApproval(mode) })
              .padding(vertical = PiSpace.x2),
          )
        }
      }
    }
  }
}

/**
 * The approval card. It is a blocking alert, because the run is stopped on it. The three answers are
 * the only three a person means — no, yes once, yes always — and "always" is written to the bot's
 * record rather than kept in memory. The arguments are deliberately not rendered: the gate sent one
 * summary line, and a whole command blob is how a token ends up in a screenshot.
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
    actions = listOf(
      PiAlertAction(stringResource(R.string.deny), onDeny, destructive = true),
      PiAlertAction(stringResource(R.string.allow_once), onApprove, preferred = true),
      PiAlertAction(stringResource(R.string.always_allow), onAlways),
    ),
  ) {
    Text(card.body, style = PiType.AlertMessage, color = PiForeground)
    Text(stringResource(R.string.approval_note), style = PiType.AlertMessage, color = PiSecondary)
  }
}

/**
 * The question card: a bot stopped mid-run and is waiting for one answer. The choices are rows; the
 * field answers anything the choices did not predict; dismissing declines, which the model reads as
 * "continue without", never as an implicit yes.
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
    onDismissRequest = { /* A dismissal is a declined answer, not a dropped one. */ },
    title = HumanAskReducer.title(state),
    actions = listOf(
      PiAlertAction(
        stringResource(R.string.send),
        { onAnswer(HumanAskReducer.answerText(state)) },
        preferred = true,
        enabled = state.typed.isNotBlank(),
      ),
      PiAlertAction(stringResource(R.string.dismiss), onDecline),
    ),
  ) {
    if (card.question.isNotBlank()) {
      Text(card.question, style = PiType.AlertMessage, color = PiForeground)
    }
    for (choice in card.choices) {
      Text(
        choice,
        style = PiType.UiSmall,
        color = PiAccent,
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(min = PiSpace.Touch)
          .piPressable(onClick = { onAnswer(choice) })
          .padding(vertical = PiSpace.x2),
      )
    }
    PiTextField(label = "", value = state.typed, onValueChange = onTyped)
    Text(stringResource(R.string.human_ask_note), style = PiType.AlertMessage, color = PiSecondary)
  }
}