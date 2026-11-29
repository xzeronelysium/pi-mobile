package dev.pi.mobile.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/**
 * The shared objects a screen is assembled from.
 *
 * A control that appears on more than one screen lives here, so a second variation cannot be
 * invented in a screen file. [PiScreenFrame] is the only screen root; [PiSheetHandle] is the only
 * bottom-sheet handle; [PiEmptyState], [PiInlineError] and [PiLiveRule] are the only empty, error
 * and loading voices; [piPressable] is the only press treatment.
 */

/**
 * The one screen root. Content is bounded to [PiSpace.ContentMax] and centred, so a phone sees no
 * change and a wide window keeps a phone-like measure instead of a stretched single column.
 */
@Composable
fun PiScreenFrame(content: @Composable () -> Unit) {
  Box(
    Modifier.fillMaxSize().background(PiBackground),
    contentAlignment = Alignment.TopCenter,
  ) {
    Box(Modifier.fillMaxWidth().widthIn(max = PiSpace.ContentMax).fillMaxHeight()) {
      content()
    }
  }
}

/**
 * The one bottom-sheet handle: a centred [PiGeometry.HandleW] accent bar. Used by both the MORE
 * sheets and the settings sheets, so a drag handle never reads as a row divider.
 */
@Composable
fun PiSheetHandle(modifier: Modifier = Modifier) {
  Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
    Box(
      Modifier
        .width(PiGeometry.HandleW)
        .height(PiGeometry.Rule)
        .background(PiAccent),
    )
  }
}

/**
 * The one loading voice. Live is a 2 dp indeterminate accent line; still is a hairline rule. No
 * spinner, no toast — the same 2 dp either way.
 */
@Composable
fun PiLiveRule(live: Boolean, modifier: Modifier = Modifier) {
  if (live) {
    LinearProgressIndicator(
      modifier = modifier.fillMaxWidth().height(PiGeometry.Rule),
      color = PiAccent,
      trackColor = PiHairline,
    )
  } else {
    PiRule(modifier)
  }
}

/**
 * The one empty state: a quiet headline, one line of guidance, and the first action on the surface.
 * Padding belongs to the caller, because a LazyColumn item and a centred chat room reserve
 * different amounts of air.
 */
@Composable
fun PiEmptyState(
  headline: String,
  detail: String,
  modifier: Modifier = Modifier,
  actionLabel: String? = null,
  onAction: (() -> Unit)? = null,
  /** A subordinate empty region inside a sheet that still has other controls. */
  compact: Boolean = false,
) {
  Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
    Text(
      headline,
      style = if (compact) PiType.Header else PiType.QuietDisplay,
      color = PiForeground,
      textAlign = TextAlign.Center,
    )
    Spacer(Modifier.height(PiSpace.x2))
    Text(
      detail,
      style = if (compact) PiType.Meta else PiType.BodySmall,
      color = PiSecondary,
      textAlign = TextAlign.Center,
    )
    if (actionLabel != null && onAction != null) {
      Spacer(Modifier.height(PiSpace.x6))
      Text(
        actionLabel,
        style = PiType.Ui,
        color = PiAccent,
        modifier = Modifier
          .heightIn(min = PiSpace.Touch)
          .piPressable(onClick = onAction)
          .padding(horizontal = PiSpace.x4, vertical = PiSpace.x2),
      )
    }
  }
}

/** The one inline error: a seal-red square and one line. Never technical, never a dialog. */
@Composable
fun PiInlineError(text: String, modifier: Modifier = Modifier) {
  Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.size(PiGeometry.DotSm).background(PiError))
    Spacer(Modifier.width(PiSpace.x1))
    Text(text, style = PiType.Meta, color = PiError)
  }
}

/**
 * The one press treatment: a brief [PiSurface] wash instead of a ripple halo. [role] makes the row
 * announce itself; the caller adds any `selected`/`stateDescription` semantics it needs.
 */
@Composable
fun Modifier.piPressable(
  onClick: () -> Unit,
  role: Role = Role.Button,
  enabled: Boolean = true,
): Modifier {
  val interaction = remember { MutableInteractionSource() }
  val pressed by interaction.collectIsPressedAsState()
  val focused by interaction.collectIsFocusedAsState()
  return this
    .border(
      width = if (focused) PiSpace.Hairline else 0.dp,
      color = if (focused) PiAccent else Color.Transparent,
    )
    .background(if (pressed) PiSurface else Color.Transparent)
    .clickable(
      interactionSource = interaction,
      indication = null,
      enabled = enabled,
      role = role,
      onClick = onClick,
    )
}
