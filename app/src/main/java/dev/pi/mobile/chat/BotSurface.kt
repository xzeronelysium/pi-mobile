package dev.pi.mobile.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pi.mobile.PiAccent
import dev.pi.mobile.PiBackendState
import dev.pi.mobile.PiBackground
import dev.pi.mobile.PiForeground
import dev.pi.mobile.PiHairline
import dev.pi.mobile.PiSecondary
import dev.pi.mobile.PiSurface
import dev.pi.mobile.theme.PiLabel
import dev.pi.mobile.theme.PiRule
import dev.pi.mobile.theme.PiSpace
import dev.pi.mobile.theme.PiType

/**
 * The roster inside the history drawer.
 *
 * A bot is a teammate, so it is listed like one: an initial, a name, and what it does — not a
 * message count. The sessions below it stay exactly as they were: the history of the work, which is
 * a different question from who is doing it. Keeping the roster above the search field is what makes
 * the drawer answer "who do I talk to" before "what did we say".
 *
 * The section is deliberately quiet: rows are one line, the only emphasis is the current bot's rail,
 * and a bot's actions live behind its own row (long-press free: the edit action is a visible word),
 * because a phone list is read with a thumb and mistakes there are expensive.
 */
@Composable
internal fun BotSection(
  bots: BotList,
  busy: Boolean,
  onOpen: (BotRow) -> Unit,
  onNew: () -> Unit,
  onEdit: (BotRow) -> Unit,
  onArchive: (BotRow) -> Unit,
) {
  // The roster is bounded: a drawer with twenty bots must not push the session list off the screen,
  // so the section scrolls on its own instead of growing without limit.
  Column(
    Modifier
      .fillMaxWidth()
      .heightIn(max = 232.dp)
      .verticalScroll(rememberScrollState()),
  ) {
    PiLabel(
      if (bots.isEmpty) "TEAM" else "TEAM · ${bots.rows.size}",
      color = PiSecondary,
      modifier = Modifier.padding(start = PiSpace.Screen, top = PiSpace.x3, bottom = PiSpace.x1),
    )
    if (bots.isEmpty) {
      DrawerNote("No bots yet. A bot has a job, its own folder and its own model.")
    }
    for (row in bots.rows) {
      BotRowItem(row = row, busy = busy, onOpen = { onOpen(row) }, onEdit = { onEdit(row) }, onArchive = { onArchive(row) })
    }
    Row(
      Modifier
        .fillMaxWidth()
        .heightIn(min = PiSpace.TouchMin)
        .clickable(enabled = !busy) { onNew() }
        .padding(horizontal = PiSpace.Screen),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text("+", style = PiType.Ui, color = if (busy) PiSecondary else PiAccent)
      Spacer(Modifier.width(PiSpace.x3))
      Text("New bot", style = PiType.Ui, color = if (busy) PiSecondary else PiForeground)
    }
  }
}

/** One bot: initial, name, what it does, and the two words that change it. */
@Composable
private fun BotRowItem(row: BotRow, busy: Boolean, onOpen: () -> Unit, onEdit: () -> Unit, onArchive: () -> Unit) {
  Row(
    Modifier
      .fillMaxWidth()
      .heightIn(min = PiSpace.Row)
      .background(if (row.current) PiSurface else PiBackground)
      .clickable(enabled = !busy) { onOpen() }
      .padding(horizontal = PiSpace.Screen),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    if (row.current) {
      Box(Modifier.width(PiSpace.Rail).heightIn(min = 24.dp).background(PiAccent))
      Spacer(Modifier.width(PiSpace.x2))
    }
    // The initial is drawn, not fetched: no avatar URL, no network, nothing to fail offline.
    Box(
      Modifier
        .size(28.dp)
        .background(PiSurface, CircleShape)
        .border(1.dp, PiHairline, CircleShape),
      contentAlignment = Alignment.Center,
    ) {
      Text(row.initials, style = PiType.Meta, color = if (row.current) PiAccent else PiSecondary)
    }
    Spacer(Modifier.width(PiSpace.x3))
    Column(Modifier.weight(1f).padding(vertical = PiSpace.x2)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        // The activity dot: dusk bot's notch, reduced to one pixel of truth. Accent while its turn
        // runs, the seal red while it waits on this person, absent while it has nothing going on.
        if (row.isWorking) Box(Modifier.size(7.dp).background(PiAccent, CircleShape))
        if (row.isWaiting) Box(Modifier.size(7.dp).background(dev.pi.mobile.PiError, CircleShape))
        if (row.isWorking || row.isWaiting) Spacer(Modifier.width(PiSpace.x2))
        Text(
          row.name,
          style = PiType.Ui,
          color = PiForeground,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      val subtitle = BotListReducer.subtitle(row)
      if (subtitle.isNotEmpty()) {
        Text(
          subtitle,
          style = PiType.Meta,
          color = PiSecondary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
    Spacer(Modifier.width(PiSpace.x2))
    Text(
      "edit",
      style = PiType.UiSmall,
      color = if (busy) PiSecondary else PiSecondary,
      modifier = Modifier
        .clickable(enabled = !busy) { onEdit() }
        .padding(horizontal = PiSpace.x2, vertical = PiSpace.x2),
    )
    Text(
      "hide",
      style = PiType.UiSmall,
      color = PiSecondary,
      modifier = Modifier
        .clickable(enabled = !busy) { onArchive() }
        .semantics { contentDescription = "Hide ${row.name}" }
        .padding(start = PiSpace.x1, end = PiSpace.x1, top = PiSpace.x2, bottom = PiSpace.x2),
    )
  }
}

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
  onSave: () -> Unit,
  onDismiss: () -> Unit,
) {
  val draft = state.draft ?: return
  AlertDialog(
    onDismissRequest = onDismiss,
    shape = RectangleShape,
    containerColor = PiBackground,
    tonalElevation = 0.dp,
    modifier = Modifier.border(1.dp, PiHairline),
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
      textStyle = TextStyle(color = PiForeground, fontSize = 14.sp, fontFamily = FontFamily.Monospace),
      cursorBrush = SolidColor(PiAccent),
      modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
    )
    Box(Modifier.fillMaxWidth().height(1.dp).background(PiHairline))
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
    modifier = Modifier.border(1.dp, PiHairline),
    titleContentColor = PiForeground,
    textContentColor = PiSecondary,
    title = { Text(card.title, fontWeight = FontWeight.Normal) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(PiSpace.x2)) {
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
 * The Pi backend sheet: the real agent, running under Termux, as the phone can actually report it.
 *
 * Every line here is a fact the app read — the package manager, the permission grant, the relay's own
 * handshake file, the last lines of the relay's log. Nothing is a guess, and a failed start says which
 * of the three setup steps is missing rather than "something went wrong".
 */
@Composable
internal fun PiBackendDialog(
  state: PiBackendState,
  onStart: () -> Unit,
  onInstall: () -> Unit,
  onStop: () -> Unit,
  onRefresh: () -> Unit,
  onDismiss: () -> Unit,
) {
  val availability = state.availability
  AlertDialog(
    onDismissRequest = onDismiss,
    shape = RectangleShape,
    containerColor = PiBackground,
    tonalElevation = 0.dp,
    modifier = Modifier.border(1.dp, PiHairline),
    titleContentColor = PiForeground,
    textContentColor = PiSecondary,
    title = { Text("Pi backend", fontWeight = FontWeight.Normal) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(PiSpace.x2)) {
        Text(state.status, style = PiType.BodySmall, color = PiForeground)
        PiRule()
        for ((label, ok) in listOf(
          "Termux installed" to (availability?.installed == true),
          "RUN_COMMAND granted" to (availability?.permitted == true),
          "Shared storage" to (availability?.sharedStorage == true),
        )) {
          Row {
            Text(if (ok) "· " else "× ", style = PiType.Meta, color = if (ok) PiAccent else dev.pi.mobile.PiError)
            Text(label, style = PiType.Meta, color = PiSecondary)
          }
        }
        if (state.log.isNotBlank()) {
          PiRule()
          Text(state.log, style = PiType.Micro, color = PiSecondary, maxLines = 8, overflow = TextOverflow.Ellipsis)
        }
        PiRule()
        Text(
          "The relay runs inside Termux and owns the agent process. Termux must allow external apps " +
            "(allow-external-apps=true in ~/.termux/termux.properties); no app can set that for you.",
          style = PiType.Micro,
          color = PiSecondary,
        )
      }
    },
    confirmButton = {
      Row {
        // Two verbs, in the order a person needs them: install Pi once inside Termux, then start it.
        TextButton(enabled = !state.busy && !state.connected, onClick = onInstall) {
          Text("Install Pi", color = PiAccent)
        }
        if (state.connected) {
          TextButton(onClick = onStop) { Text("Stop", color = dev.pi.mobile.PiError) }
        } else {
          TextButton(enabled = !state.busy, onClick = onStart) {
            Text(if (state.busy) "Starting…" else "Start", color = PiForeground)
          }
        }
      }
    },
    dismissButton = {
      Row {
        // Recheck is the dismiss-button's job here because the sheet re-reads availability on open;
        // this is only for someone who just changed a permission in Settings and came back.
        TextButton(onClick = onRefresh) { Text("Recheck", color = PiSecondary) }
        TextButton(onClick = onDismiss) { Text("Close", color = PiSecondary) }
      }
    },
  )
}

/**
 * A dialog the Termux Pi asked for.
 *
 * The four methods Pi blocks on each get the answer shape its protocol requires: `confirm` sends
 * `confirmed`, the others send `value`, and leaving the card sends `cancelled`. A dismissal is not
 * a yes.
 */
@Composable
internal fun PiExtensionDialog(
  dialog: PiDialog,
  onConfirm: (Boolean) -> Unit,
  onValue: (String) -> Unit,
  onCancel: () -> Unit,
) {
  var typed by remember(dialog.id) {
    mutableStateOf(if (dialog.method == "editor") dialog.prefill else "")
  }
  val title = dialog.title.ifBlank {
    when (dialog.method) {
      "confirm" -> "Confirm"
      "select" -> "Choose"
      "editor" -> "Edit"
      else -> "Pi asks"
    }
  }
  AlertDialog(
    onDismissRequest = onCancel,
    shape = RectangleShape,
    containerColor = PiBackground,
    tonalElevation = 0.dp,
    modifier = Modifier.border(1.dp, PiHairline),
    titleContentColor = PiForeground,
    textContentColor = PiSecondary,
    title = { Text(title, fontWeight = FontWeight.Normal) },
    text = {
      Column(
        Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(PiSpace.x2),
      ) {
        if (dialog.message.isNotBlank()) {
          Text(dialog.message, style = PiType.BodySmall, color = PiForeground)
        }
        when (dialog.method) {
          "select" -> {
            if (dialog.options.isEmpty()) {
              Text("Pi offered no choices.", style = PiType.Meta, color = PiSecondary)
            }
            for (option in dialog.options) {
              Text(
                option,
                style = PiType.Ui,
                color = PiAccent,
                modifier = Modifier
                  .fillMaxWidth()
                  .clickable { onValue(option) }
                  .padding(vertical = PiSpace.x2),
              )
            }
          }
          "input", "editor" -> {
            BasicTextField(
              value = typed,
              onValueChange = { typed = it },
              singleLine = dialog.method == "input",
              textStyle = TextStyle(color = PiForeground, fontSize = 14.sp, fontFamily = FontFamily.Monospace),
              cursorBrush = SolidColor(PiAccent),
              modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
              decorationBox = { inner ->
                Box(Modifier.fillMaxWidth()) {
                  if (typed.isEmpty() && dialog.placeholder.isNotBlank()) {
                    Text(dialog.placeholder, style = PiType.Meta, color = PiSecondary)
                  }
                  inner()
                }
              },
            )
            Box(Modifier.fillMaxWidth().height(1.dp).background(PiHairline))
          }
        }
        Text(
          "Pi is paused until you answer.",
          style = PiType.Meta,
          color = PiSecondary,
        )
      }
    },
    confirmButton = {
      when (dialog.method) {
        "confirm" -> TextButton(onClick = { onConfirm(true) }) { Text("Yes", color = PiForeground) }
        "input", "editor" -> TextButton(onClick = { onValue(typed) }) { Text("Send", color = PiForeground) }
        else -> Spacer(Modifier.width(0.dp))
      }
    },
    dismissButton = {
      Row {
        if (dialog.method == "confirm") {
          TextButton(onClick = { onConfirm(false) }) { Text("No", color = PiSecondary) }
        }
        TextButton(onClick = onCancel) { Text("Dismiss", color = dev.pi.mobile.PiError) }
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
    modifier = Modifier.border(1.dp, PiHairline),
    titleContentColor = PiForeground,
    textContentColor = PiSecondary,
    title = { Text(HumanAskReducer.title(state), fontWeight = FontWeight.Normal) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(PiSpace.x2)) {
        if (card.botName.isNotBlank() && card.question.isNotBlank()) {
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
          textStyle = TextStyle(color = PiForeground, fontSize = 14.sp, fontFamily = FontFamily.Monospace),
          cursorBrush = SolidColor(PiAccent),
          modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        )
        Box(Modifier.fillMaxWidth().height(1.dp).background(PiHairline))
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
