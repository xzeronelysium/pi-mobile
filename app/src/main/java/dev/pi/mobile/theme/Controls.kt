package dev.pi.mobile.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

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
  tint: Color = PiSecondary,
  target: Dp = PiSpace.Touch,
  glyphSize: Dp = PiGeometry.Icon,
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

/** A 1 dp rule; the only boundary a surface draws. */
@Composable
fun PiRule(modifier: Modifier = Modifier) {
  Box(modifier.fillMaxWidth().height(PiSpace.Hairline).background(PiHairline))
}

/**
 * The app's one dialog: square, flat, hairline-bordered, no elevation.
 *
 * Callers supply the title, the body and the buttons; the chrome — the shape, the plane, the
 * title's weight, the border — is decided here so five dialogs cannot drift into five designs.
 */
@Composable
fun PiDialog(
  onDismissRequest: () -> Unit,
  title: String,
  modifier: Modifier = Modifier,
  confirmButton: @Composable () -> Unit = {},
  dismissButton: (@Composable () -> Unit)? = null,
  text: @Composable () -> Unit,
) {
  AlertDialog(
    onDismissRequest = onDismissRequest,
    shape = RectangleShape,
    containerColor = PiBackground,
    tonalElevation = 0.dp,
    modifier = modifier.border(PiSpace.Hairline, PiHairline),
    titleContentColor = PiForeground,
    textContentColor = PiSecondary,
    title = { Text(title, fontWeight = FontWeight.Normal) },
    text = text,
    confirmButton = confirmButton,
    dismissButton = dismissButton,
  )
}

/**
 * The app's one text field: a label, a line of text and a rule.
 *
 * Every dialog field is this control, so the bot editor and the job editor cannot drift into two
 * different input styles. `singleLine` decides whether the field is a sentence (with room to grow)
 * or one line.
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
    Text(label, style = PiType.Meta, color = PiSecondary)
    BasicTextField(
      value = value,
      onValueChange = onValueChange,
      singleLine = singleLine,
      textStyle = PiType.BodySmall.copy(color = PiForeground),
      cursorBrush = SolidColor(PiAccent),
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(min = if (singleLine) 0.dp else 64.dp)
        .padding(vertical = PiSpace.x1),
    )
    PiRule()
  }
}

/** An uppercase micro-label: the smallest text in the chrome, and never a sentence. */
@Composable
fun PiLabel(text: String, modifier: Modifier = Modifier, color: Color = PiMuted) {
  Text(
    text = text.uppercase(),
    style = PiType.Label,
    color = color,
    modifier = modifier,
  )
}
