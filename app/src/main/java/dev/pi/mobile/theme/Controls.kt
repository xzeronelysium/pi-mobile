package dev.pi.mobile.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * A control, not a glyph. The visible mark is [glyphSize]; the target is [target].
 */
@Composable
fun PiIconButton(
  onClick: () -> Unit,
  contentDescription: String,
  glyph: Painter,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  tint: Color = PiAccent,
  target: Dp = PiSpace.Touch,
  glyphSize: Dp = PiGeometry.IconLg,
) {
  Box(
    modifier
      .size(target)
      .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
    contentAlignment = Alignment.Center,
  ) {
    Icon(
      painter = glyph,
      contentDescription = contentDescription,
      tint = if (enabled) tint else PiMuted,
      modifier = Modifier.size(glyphSize),
    )
  }
}

/** A 1 dp separator on a page; inside a card use [PiInsetDivider] instead. */
@Composable
fun PiRule(modifier: Modifier = Modifier) {
  Box(modifier.fillMaxWidth().height(PiSpace.Hairline).background(PiHairline))
}

/** One button in an iOS alert. */
data class PiAlertAction(
  val label: String,
  val onClick: () -> Unit,
  /** Red, and listed first in a stacked alert, as the platform does. */
  val destructive: Boolean = false,
  /** The default action, drawn semibold. */
  val preferred: Boolean = false,
  /** False greys the button and ignores taps (a save with nothing to save). */
  val enabled: Boolean = true,
)

/**
 * The app's one alert: an iOS alert, not a Material dialog.
 *
 * A narrow rounded card on the dim, a centred title, optional message or content (a text field, a
 * question's choices), and the platform's button rules: one button fills the width, two sit side by
 * side with Cancel on the left, and three or more stack with separators. [actions] are listed in
 * reading order, Cancel last; the layout decides where each lands.
 */
@Composable
fun PiDialog(
  onDismissRequest: () -> Unit,
  title: String,
  actions: List<PiAlertAction>,
  modifier: Modifier = Modifier,
  content: (@Composable () -> Unit)? = null,
) {
  Dialog(
    onDismissRequest = onDismissRequest,
    properties = DialogProperties(usePlatformDefaultWidth = false),
  ) {
    Column(
      modifier
        .widthIn(max = 300.dp)
        .clip(PiDialogShape)
        .background(PiGlass)
        .border(PiSpace.Hairline, PiGlassBorder, PiDialogShape),
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      Text(
        title,
        style = PiType.AlertTitle,
        color = PiForeground,
        textAlign = TextAlign.Center,
        modifier = Modifier.padding(start = PiSpace.x4, end = PiSpace.x4, top = PiSpace.x4),
      )
      if (content != null) {
        Column(
          Modifier
            .fillMaxWidth()
            .heightIn(max = 420.dp)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = PiSpace.x4, vertical = PiSpace.x3),
          verticalArrangement = Arrangement.spacedBy(PiSpace.x2),
        ) {
          content()
        }
      } else {
        Box(Modifier.height(PiSpace.x4))
      }
      AlertActions(actions)
    }
  }
}

@Composable
private fun AlertActions(actions: List<PiAlertAction>) {
  if (actions.isEmpty()) return
  if (actions.size == 1) {
    AlertActionCell(actions.first(), Modifier.fillMaxWidth())
    return
  }
  if (actions.size == 2) {
    // Cancel on the left, the default action on the right.
    Row(Modifier.fillMaxWidth()) {
      AlertActionCell(actions[1], Modifier.weight(1f))
      Box(Modifier.width(PiSpace.Hairline).height(PiSpace.Touch).background(PiHairline))
      AlertActionCell(actions[0], Modifier.weight(1f))
    }
    return
  }
  Column(Modifier.fillMaxWidth()) {
    for (action in actions) {
      Box(Modifier.fillMaxWidth().height(PiSpace.Hairline).background(PiHairline))
      AlertActionCell(action, Modifier.fillMaxWidth())
    }
  }
}

@Composable
private fun AlertActionCell(action: PiAlertAction, modifier: Modifier = Modifier) {
  Box(
    modifier
      .heightIn(min = PiSpace.Touch)
      .clickable(role = Role.Button, enabled = action.enabled, onClick = action.onClick),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      action.label,
      style = PiType.Ui,
      color = when {
        !action.enabled -> PiMuted
        action.destructive -> PiError
        else -> PiAccent
      },
      textAlign = TextAlign.Center,
      modifier = Modifier.padding(horizontal = PiSpace.x2, vertical = PiSpace.x3),
    )
  }
}

/**
 * The app's one text field: a label above a filled, rounded box. Every dialog field is this
 * control, so the bot editor and the job editor cannot drift into two input styles.
 */
@Composable
fun PiTextField(
  label: String,
  value: String,
  onValueChange: (String) -> Unit,
  modifier: Modifier = Modifier,
  singleLine: Boolean = true,
) {
  Column(modifier.fillMaxWidth()) {
    if (label.isNotBlank()) {
      Text(label, style = PiType.Meta, color = PiSecondary, modifier = Modifier.padding(bottom = PiSpace.x1))
    }
    BasicTextField(
      value = value,
      onValueChange = onValueChange,
      singleLine = singleLine,
      textStyle = PiType.Ui.copy(color = PiForeground),
      cursorBrush = SolidColor(PiAccent),
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(min = if (singleLine) PiSpace.Touch else 88.dp)
        .clip(PiCardShape)
        .background(PiCodeSurface)
        .padding(horizontal = PiSpace.x3, vertical = PiSpace.x2),
    )
  }
}

/** A grouped section header: uppercase, small, and never a sentence. */
@Composable
fun PiLabel(text: String, modifier: Modifier = Modifier, color: Color = PiSecondary) {
  Text(
    text = text.uppercase(),
    style = PiType.Label,
    color = color,
    modifier = modifier,
  )
}