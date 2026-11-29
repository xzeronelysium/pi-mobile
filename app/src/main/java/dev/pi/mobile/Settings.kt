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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.pi.mobile.backend.WorkspaceBinding
import dev.pi.mobile.chat.DurableEvent
import dev.pi.mobile.theme.PiAccent
import dev.pi.mobile.theme.PiBackground
import dev.pi.mobile.theme.PiError
import dev.pi.mobile.theme.PiForeground
import dev.pi.mobile.theme.PiGeometry
import dev.pi.mobile.theme.PiHairline
import dev.pi.mobile.theme.PiLabel
import dev.pi.mobile.theme.PiMuted
import dev.pi.mobile.theme.PiRule
import dev.pi.mobile.theme.PiScrim
import dev.pi.mobile.theme.PiSecondary
import dev.pi.mobile.theme.PiSheetHandle
import dev.pi.mobile.theme.PiSpace
import dev.pi.mobile.theme.PiType
import dev.pi.mobile.theme.piPressable
import androidx.compose.ui.res.stringResource

// The chrome's colours are the tokens in `theme/Color.kt`, imported above; nothing here declares
// one. There is no raised panel token: the sheets and the dialogs are all [PiBackground] with a
// 1 dp [PiHairline] border, square corners and no elevation.

// ---------------------------------------------------------------------------
// Settings chrome: the sheet container, its rows and its fields
// ---------------------------------------------------------------------------

/** What the chrome calls the workspace when none is bound. */
private const val PRIVATE_WORKSPACE_LABEL = "app private"

/** The label the headers and sheets print for [workspace]. */
internal fun workspaceLabel(workspace: WorkspaceBinding.Resolved?): String =
  workspace?.label ?: PRIVATE_WORKSPACE_LABEL

/**
 * The one swipe-up sheet container.
 *
 * The height is bounded first and only the inner column scrolls: `ModalBottomSheet` measures its
 * content unbounded, so chaining `verticalScroll` onto the sheet content itself crashes on open.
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
    containerColor = PiBackground,
    contentColor = PiForeground,
    shape = RectangleShape,
    tonalElevation = 0.dp,
    scrimColor = PiScrim,
    dragHandle = { PiSheetHandle(Modifier.padding(vertical = PiSpace.x2)) },
  ) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
      Column(
        Modifier
          .fillMaxWidth()
          .widthIn(max = PiSpace.ContentMax)
          .height(LocalConfiguration.current.screenHeightDp.dp * heightFraction),
      ) {
        if (onBack != null) {
          SheetBackRow(onBack, label = if (backLabel != null) stringResource(backLabel) else stringResource(R.string.back))
        }
        Box(Modifier.weight(1f).fillMaxWidth()) { content() }
      }
    }
  }
}

/** The named back a sheet owes the one it was opened from. */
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
      tint = PiSecondary,
      modifier = Modifier.size(PiGeometry.IconMd),
    )
    Spacer(Modifier.width(PiSpace.x2))
    Text(label, style = PiType.Ui, color = PiSecondary)
  }
  PiRule()
}

/** A sheet body: the bounded outer box is already applied; this scrolls inside it. */
@Composable
internal fun SheetBody(modifier: Modifier = Modifier, scrollResetKey: Any? = Unit, content: @Composable () -> Unit) {
  val scroll = rememberScrollState()
  LaunchedEffect(scrollResetKey) { scroll.scrollTo(0) }
  Column(
    modifier = modifier.fillMaxSize().imePadding().verticalScroll(scroll).padding(horizontal = PiSpace.Screen),
  ) {
    content()
    Spacer(Modifier.height(PiSpace.x4))
  }
}

/** Centered monospace sheet title with a hairline rule. Tight and flat. */
@Composable
internal fun SheetTitle(text: String, trailing: (@Composable () -> Unit)? = null) {
  Row(
    Modifier.fillMaxWidth().padding(top = PiSpace.x2, bottom = PiSpace.x2),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    PiLabel(text, color = PiSecondary, modifier = Modifier.weight(1f))
    trailing?.invoke()
  }
  PiRule()
}

/** A section heading inside a sheet, spaced with the same rhythm as everything else. */
@Composable
internal fun SectionLabel(text: String, top: Dp = PiSpace.x2) {
  PiLabel(
    text = text,
    color = PiSecondary,
    modifier = Modifier.padding(top = top, bottom = PiSpace.x1),
  )
}

/** Underline field. No outline box, no radius. */
@Composable
internal fun FlatField(value: String, onValueChange: (String) -> Unit, modifier: Modifier = Modifier, placeholder: String = "", secret: Boolean = false) {
  BasicTextField(
    value = value,
    onValueChange = onValueChange,
    modifier = modifier.fillMaxWidth(),
    singleLine = true,
    visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
    textStyle = PiType.BodySmall.copy(color = PiForeground),
    cursorBrush = SolidColor(PiAccent),
    decorationBox = { inner ->
      Column(Modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().padding(vertical = PiSpace.x1)) {
          if (value.isEmpty() && placeholder.isNotEmpty()) {
            Text(placeholder, style = PiType.Meta, color = PiMuted)
          }
          inner()
        }
        PiRule()
      }
    },
  )
}

/** A full-row choice; the whole band is the touch target. An unselected label is [PiMuted]. */
@Composable
internal fun PopupChoice(label: String, selected: Boolean, color: Color = PiMuted, enabled: Boolean = true, onClick: () -> Unit) {
  Row(
    Modifier
      .fillMaxWidth()
      .heightIn(min = PiSpace.Touch)
      .piPressable(onClick = onClick, role = Role.RadioButton, enabled = enabled)
      .padding(end = PiSpace.Screen),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(
      Modifier
        .width(PiSpace.RailWidth)
        .height(PiGeometry.Rail)
        .background(if (selected) PiAccent else Color.Transparent),
    )
    Spacer(Modifier.width(PiSpace.x3))
    Text(
      label,
      style = PiType.Ui,
      color = if (!enabled) PiMuted else if (selected) PiForeground else color,
      modifier = Modifier.weight(1f),
    )
  }
}

/** One tappable line of monospace action text. A disabled row is muted and not a target. */
@Composable
internal fun ActionRow(
  label: String,
  modifier: Modifier = Modifier,
  color: Color = PiForeground,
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
  // The pi-bot mark is monochrome by construction; the masthead tints it with the UI's own ink so
  // it cannot introduce colours outside theme/Color.kt. The launcher renders it in accent gold.
  Icon(
    painter = painterResource(PiIcons.logo),
    contentDescription = "pi-bot",
    tint = PiForeground,
    modifier = modifier,
  )
}

/**
 * The composer action: the send glyph while idle, the stop glyph only while a reply streams on a
 * blank draft. [label] is the mode the tap will run — `send`, `queue` or `stop` — so the control
 * announces what it will actually do.
 */
@Composable
internal fun ComposerAction(
  showStop: Boolean,
  enabled: Boolean,
  label: String,
  onClick: () -> Unit,
) {
  val fill = when {
    !enabled -> Color.Transparent
    showStop -> PiError
    else -> PiForeground
  }
  Box(
    Modifier
      .size(PiSpace.Touch)
      .background(fill)
      .clickable(enabled = enabled, onClick = onClick),
    contentAlignment = Alignment.Center,
  ) {
    Icon(
      painter = painterResource(if (showStop) PiIcons.stop else PiIcons.send),
      contentDescription = label,
      tint = if (enabled) PiBackground else PiSecondary,
      modifier = Modifier.size(PiGeometry.Icon),
    )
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

/**
 * Plain-language summary of what this build can actually attempt for [provider]: the sign-in
 * transports pi-ai's own flow needs, and why a transport is missing. Shown instead of implying a
 * subscription button works because the provider merely advertises OAuth.
 */
internal fun capabilityNote(provider: DurableEvent.CatalogProvider?): String {
  val target = provider ?: return "provider not loaded yet"
  val signIn = buildList {
    if (target.apiKey) add("API key")
    if (target.oauth) {
      val mechanisms = buildList {
        if (target.oauthDeviceCode) add("device code")
        if (target.oauthLoopback) add("browser loopback" + if (target.oauthLoopbackRequired) " (required)" else "")
        if (target.oauthManualCode) add("pasted code")
      }
      add(
        if (!target.oauthMechanismKnown) "subscription (flow not source-reviewed)"
        else "subscription: ${mechanisms.joinToString(" / ").ifEmpty { "no usable transport" }}",
      )
    }
  }.ifEmpty { listOf("no sign-in method") }
  val operations = buildList {
    if (target.chatCount > 0) add("${target.chatCount} chat")
    if (target.imageCount > 0) add("${target.imageCount} image")
    if (target.classifierCount > 0) add("${target.classifierCount} classifier")
  }
  return buildString {
    append("sign-in: ${signIn.joinToString(", ")}")
    if (operations.isNotEmpty()) append("\nmodels: ${operations.joinToString(", ")}")
    if (target.deferred) append("\ndeferred responses: advertised by this provider")
  }
}
