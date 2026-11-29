package dev.pi.mobile.chat

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.pi.mobile.PiAccent
import dev.pi.mobile.PiBackground
import dev.pi.mobile.PiForeground
import dev.pi.mobile.PiHairline
import dev.pi.mobile.PiSecondary
import dev.pi.mobile.theme.PiLabel
import dev.pi.mobile.theme.PiRule
import dev.pi.mobile.theme.PiSpace
import dev.pi.mobile.theme.PiType

/** One bot: initial, name, what it does, and the two words that change it. */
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
  onApproval: (String) -> Unit,
  onChiefOfStaff: (Boolean) -> Unit = {},
  onSave: () -> Unit,
  onDismiss: () -> Unit,
) {
  val draft = state.draft ?: return
  AlertDialog(
    onDismissRequest = onDismiss,
    shape = RectangleShape,
    containerColor = PiBackground,
    tonalElevation = 0.dp,
    modifier = Modifier.border(PiSpace.Hairline, PiHairline),
    titleContentColor = PiForeground,
    textContentColor = PiSecondary,
    title = { Text(BotDialogReducer.title(state), fontWeight = FontWeight.Normal) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(PiSpace.x2)) {
        BotField("Name", draft.name, singleLine = true, onValueChange = onName)
        BotField("What it does", draft.role, singleLine = true, onValueChange = onRole)
        BotField("What it is told", draft.instructions, singleLine = false, onValueChange = onInstructions)
        PiRule()
        Text("What it may do alone", style = PiType.Meta, color = PiSecondary)
        Row(verticalAlignment = Alignment.CenterVertically) {
          // The runtime's ladder, in the words the card uses: ask about everything that is not a read,
          // hand over reads and edits, or let it run as it always has.
          for (mode in listOf("ask" to "Ask first", "auto" to "Edits, not shell", "full" to "Full access")) {
            Text(
              mode.second,
              style = PiType.UiSmall,
              color = if (draft.approvalMode == mode.first) PiAccent else PiSecondary,
              modifier = Modifier
                .clickable { onApproval(mode.first) }
                .padding(end = PiSpace.x4, top = PiSpace.x1, bottom = PiSpace.x1),
            )
          }
        }
        PiRule()
        // The orchestrator: splits goals, fans work out with delegate_parallel/broadcast, synthesizes.
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(
            if (draft.isChiefOfStaff) "★ Chief of Staff" else "Make Chief of Staff",
            style = PiType.UiSmall,
            color = if (draft.isChiefOfStaff) PiAccent else PiSecondary,
            modifier = Modifier
              .clickable { onChiefOfStaff(!draft.isChiefOfStaff) }
              .padding(end = PiSpace.x4, top = PiSpace.x1, bottom = PiSpace.x1),
          )
        }
        Text(
          "The Chief of Staff orchestrates: it splits goals, fans pieces out to teammates, and synthesizes their answers. Memory and skills stay on for every bot.",
          style = PiType.Meta,
          color = PiSecondary,
        )
      }
    },
    confirmButton = {
      TextButton(enabled = BotDialogReducer.canSave(state, busy), onClick = onSave) {
        Text("Save", color = PiForeground)
      }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = PiSecondary) } },
  )
}

/** One labelled field of the dialog; a rule instead of a box, like the rest of the app. */
@Composable
private fun BotField(
  label: String,
  value: String,
  singleLine: Boolean,
  onValueChange: (String) -> Unit,
) {
  Column(Modifier.fillMaxWidth()) {
    Text(label, style = PiType.Meta, color = PiSecondary)
    BasicTextField(
      value = value,
      onValueChange = onValueChange,
      singleLine = singleLine,
      textStyle = PiType.BodySmall.copy(color = PiForeground),
      cursorBrush = SolidColor(PiAccent),
      modifier = Modifier.fillMaxWidth().padding(vertical = PiSpace.x1),
    )
    PiRule()
  }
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
  AlertDialog(
    onDismissRequest = { /* A dismissal is not an answer: the gate times out into a refusal. */ },
    shape = RectangleShape,
    containerColor = PiBackground,
    tonalElevation = 0.dp,
    modifier = Modifier.border(PiSpace.Hairline, PiHairline),
    titleContentColor = PiForeground,
    textContentColor = PiSecondary,
    title = { Text(card.title, fontWeight = FontWeight.Normal) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(PiSpace.x2)) {
        StatusTag("PAUSED", dev.pi.mobile.PiError)
        PiLabel("APPROVAL", color = PiSecondary)
        Text(card.body, style = PiType.BodySmall, color = PiForeground)
        Text(
          "The bot is paused until you answer. Ignoring this card refuses it when it times out.",
          style = PiType.Meta,
          color = PiSecondary,
        )
      }
    },
    confirmButton = {
      TextButton(onClick = onApprove) { Text("Allow once", color = PiForeground) }
    },
    dismissButton = {
      Row {
        TextButton(onClick = onDeny) { Text("Deny", color = dev.pi.mobile.PiError) }
        TextButton(onClick = onAlways) { Text("Always allow", color = PiAccent) }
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
  AlertDialog(
    onDismissRequest = { /* A dismissal is a declined answer, not a dropped one; the button says so. */ },
    shape = RectangleShape,
    containerColor = PiBackground,
    tonalElevation = 0.dp,
    modifier = Modifier.border(PiSpace.Hairline, PiHairline),
    titleContentColor = PiForeground,
    textContentColor = PiSecondary,
    title = { Text(HumanAskReducer.title(state), fontWeight = FontWeight.Normal) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(PiSpace.x2)) {
        StatusTag("PAUSED", dev.pi.mobile.PiError)
        PiLabel(if (card.botName.isBlank()) "QUESTION" else "QUESTION FROM ${card.botName.uppercase()}", color = PiSecondary)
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
              .clickable { onAnswer(choice) }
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
          "The bot is paused until you answer. Ignoring this card declines it when it times out.",
          style = PiType.Meta,
          color = PiSecondary,
        )
      }
    },
    confirmButton = {
      TextButton(enabled = state.typed.isNotBlank(), onClick = { onAnswer(HumanAskReducer.answerText(state)) }) {
        Text("Send", color = PiForeground)
      }
    },
    dismissButton = {
      TextButton(onClick = onDecline) { Text("Dismiss", color = dev.pi.mobile.PiError) }
    },
  )
}
