package dev.pi.mobile

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.pi.mobile.backend.WorkspaceBinding
import dev.pi.mobile.theme.PiAccent
import dev.pi.mobile.theme.PiBackground
import dev.pi.mobile.theme.PiCodeSurface
import dev.pi.mobile.theme.PiDialogShape
import dev.pi.mobile.theme.PiError
import dev.pi.mobile.theme.PiForeground
import dev.pi.mobile.theme.PiGlass
import dev.pi.mobile.theme.PiGeometry
import dev.pi.mobile.theme.PiHairline
import dev.pi.mobile.theme.PiLabel
import dev.pi.mobile.theme.PiMuted
import dev.pi.mobile.theme.PiOnAccent
import dev.pi.mobile.theme.PiPressed
import dev.pi.mobile.theme.PiRule
import dev.pi.mobile.theme.PiScrim
import dev.pi.mobile.theme.PiSecondary
import dev.pi.mobile.theme.PiSheetHandle
import dev.pi.mobile.theme.PiSheetShape
import dev.pi.mobile.theme.PiSpace
import dev.pi.mobile.theme.PiType
import dev.pi.mobile.theme.piPressable

// The chrome's colours are the tokens in `theme/Color.kt`, imported above; nothing here declares
// one. Sheets are [PiBackground] with a grabber; cards and fields are [PiCodeSurface] and
// [dev.pi.mobile.theme.PiSurface]; selection is the system blue.

// ---------------------------------------------------------------------------
// Settings chrome: the sheet container, its rows and its fields
// ---------------------------------------------------------------------------

/** What the chrome calls the workspace when none is bound. */
private const val PRIVATE_WORKSPACE_LABEL = "app private"

/** The label the headers and sheets print for [workspace]. */
internal fun workspaceLabel(workspace: WorkspaceBinding.Resolved?): String =
  workspace?.label ?: PRIVATE_WORKSPACE_LABEL

/**
 * The one swipe-up sheet container: a rounded top edge, a grabber, and a named back where the
 * sheet was opened from another one.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FlatSheet(
  onDismissRequest: () -> Unit,
  onBack: (() -> Unit)? = null,
  @StringRes backLabel: Int? = null,
  heightFraction: Float = 0.55f,
  content: @Composable () -> Unit,
) {
  ModalBottomSheet(
    onDismissRequest = onDismissRequest,
    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    containerColor = PiGlass,
    contentColor = PiForeground,
    shape = PiSheetShape,
    tonalElevation = 0.dp,
    scrimColor = PiScrim,
    dragHandle = { PiSheetHandle(Modifier.padding(vertical = PiSpace.x2)) },
  ) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
      Column(
        Modifier
          .fillMaxWidth()
          .widthIn(max = PiSpace.ContentMax)
          // A sheet hugs its content, up to the height its surface is allowed to take.
          .heightIn(max = LocalConfiguration.current.screenHeightDp.dp * heightFraction),
      ) {
        if (onBack != null) {
          SheetBackRow(onBack, label = if (backLabel != null) stringResource(backLabel) else stringResource(R.string.back))
        }
        Box(Modifier.weight(1f).fillMaxWidth()) { content() }
      }
    }
  }
}

/** The named back a sheet owes the one it was opened from: a chevron and a blue label. */
@Composable
internal fun SheetBackRow(onBack: () -> Unit, label: String = stringResource(R.string.back)) {
  Row(
    Modifier
      .fillMaxWidth()
      .heightIn(min = PiSpace.Touch)
      .clickable(onClick = onBack)
      .padding(horizontal = PiSpace.Screen),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(
      painter = painterResource(PiIcons.back),
      contentDescription = null,
      tint = PiAccent,
      modifier = Modifier.size(PiGeometry.IconMd),
    )
    Spacer(Modifier.width(PiSpace.x1))
    Text(label, style = PiType.Ui, color = PiAccent)
  }
  PiRule()
}

/** A sheet body: the bounded outer box is already applied; this scrolls inside it. */
@Composable
internal fun SheetBody(modifier: Modifier = Modifier, scrollResetKey: Any? = Unit, content: @Composable () -> Unit) {
  val scroll = rememberScrollState()
  LaunchedEffect(scrollResetKey) { scroll.scrollTo(0) }
  Column(
    modifier = modifier.fillMaxWidth().imePadding().verticalScroll(scroll).padding(horizontal = PiSpace.Screen),
  ) {
    content()
    Spacer(Modifier.height(PiSpace.x4))
  }
}

/** A sheet's title row: a 17 pt semibold line and the one control that closes it. */
@Composable
internal fun SheetTitle(text: String, trailing: (@Composable () -> Unit)? = null) {
  Row(
    Modifier.fillMaxWidth().heightIn(min = PiSpace.Header).padding(vertical = PiSpace.x1),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(text, style = PiType.Header, color = PiForeground, modifier = Modifier.weight(1f))
    trailing?.invoke()
  }
  PiRule()
}

/** A section heading inside a sheet. */
@Composable
internal fun SectionLabel(text: String, top: Dp = PiSpace.x4) {
  PiLabel(
    text = text,
    color = PiSecondary,
    modifier = Modifier.padding(top = top, bottom = PiSpace.x2),
  )
}

/** A filled, rounded field: the search box and every one-line entry in a sheet. */
@Composable
internal fun FlatField(
  value: String,
  onValueChange: (String) -> Unit,
  modifier: Modifier = Modifier,
  placeholder: String = "",
  secret: Boolean = false,
) {
  BasicTextField(
    value = value,
    onValueChange = onValueChange,
    modifier = modifier
      .fillMaxWidth()
      .heightIn(min = PiSpace.Touch)
      .clip(PiDialogShape)
      .background(PiCodeSurface),
    singleLine = true,
    visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
    textStyle = PiType.Ui.copy(color = PiForeground),
    cursorBrush = SolidColor(PiAccent),
    decorationBox = { inner ->
      Box(Modifier.fillMaxWidth().padding(horizontal = PiSpace.x3, vertical = PiSpace.x3)) {
        if (value.isEmpty() && placeholder.isNotEmpty()) {
          Text(placeholder, style = PiType.Ui, color = PiMuted)
        }
        inner()
      }
    },
  )
}

/**
 * A full-row choice inside a card: the platform's row with a checkmark on the chosen one. The whole
 * band is the touch target.
 */
@Composable
internal fun PopupChoice(
  label: String,
  selected: Boolean,
  color: Color = PiForeground,
  enabled: Boolean = true,
  onClick: () -> Unit,
) {
  Row(
    Modifier
      .fillMaxWidth()
      .heightIn(min = PiSpace.Touch)
      .piPressable(onClick = onClick, role = Role.RadioButton, enabled = enabled)
      .padding(horizontal = PiSpace.x4, vertical = PiSpace.x2),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      label,
      style = PiType.Ui,
      color = if (!enabled) PiMuted else color,
      modifier = Modifier.weight(1f),
    )
    if (selected) {
      Icon(
        painter = painterResource(PiIcons.check),
        contentDescription = null,
        tint = PiAccent,
        modifier = Modifier.size(PiGeometry.Icon),
      )
    }
  }
}

/** One tappable line of action text: blue by default, red when it destroys. */
@Composable
internal fun ActionRow(
  label: String,
  modifier: Modifier = Modifier,
  color: Color = PiAccent,
  enabled: Boolean = true,
  onClick: () -> Unit,
) {
  Box(
    modifier
      .fillMaxWidth()
      .heightIn(min = PiSpace.Touch)
      .piPressable(onClick = onClick, enabled = enabled),
    contentAlignment = Alignment.CenterStart,
  ) {
    Text(label, style = PiType.Ui, color = if (enabled) color else PiMuted)
  }
}

// ---------------------------------------------------------------------------
// Workspace sheet
// ---------------------------------------------------------------------------

/**
 * The genuine Pi mark. The size belongs to the caller — a masthead draws it large, a header small —
 * so the glyph never carries a size of its own.
 */
@Composable
internal fun PiLogo(modifier: Modifier = Modifier) {
  // The mark carries its own gradient, so it is drawn untinted.
  Icon(
    painter = painterResource(PiIcons.logo),
    contentDescription = "pi-bot",
    tint = Color.Unspecified,
    modifier = modifier,
  )
}

/**
 * The composer's send control: a filled blue circle with a white arrow; while a reply streams on a
 * blank draft the same circle is the stop. [label] is the mode the tap will run.
 */
@Composable
internal fun ComposerAction(
  showStop: Boolean,
  enabled: Boolean,
  label: String,
  onClick: () -> Unit,
) {
  val fill = when {
    !enabled -> PiPressed
    showStop -> PiError
    else -> PiAccent
  }
  Box(
    Modifier.size(PiSpace.Touch).clickable(enabled = enabled, onClick = onClick),
    contentAlignment = Alignment.Center,
  ) {
    Box(
      Modifier.size(PiGeometry.SendCircle).clip(CircleShape).background(fill),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        painter = painterResource(if (showStop) PiIcons.stopSquare else PiIcons.sendArrow),
        contentDescription = label,
        tint = if (enabled) PiOnAccent else PiMuted,
        modifier = Modifier.size(PiGeometry.IconMd),
      )
    }
  }
}

/** A folding chevron; rotates to point up when its section is open. */
@Composable
internal fun FoldChevron(expanded: Boolean, tint: Color) {
  Icon(
    painter = painterResource(PiIcons.chevron),
    contentDescription = null,
    tint = tint,
    modifier = Modifier.padding(end = PiSpace.x1).size(PiGeometry.IconSm).rotate(if (expanded) 0f else 180f),
  )
}