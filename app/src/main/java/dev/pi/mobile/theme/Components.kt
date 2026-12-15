package dev.pi.mobile.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The shared objects a screen is assembled from.
 *
 * A control that appears on more than one screen lives here, so a second variation cannot be
 * invented in a screen file. [PiScreenFrame] is the only screen root; [PiCard] is the only grouped
 * list plane; [PiSheetHandle] the only sheet grabber; [PiEmptyState], [PiInlineError] and
 * [PiLiveRule] the only empty, error and loading voices; [piPressable] the only press treatment.
 */

/** The one screen root. Content is bounded to [PiSpace.ContentMax] and centred. */
@Composable
fun PiScreenFrame(content: @Composable () -> Unit) {
  Box(
    Modifier.fillMaxSize().background(PiBackdrop),
    contentAlignment = Alignment.TopCenter,
  ) {
    Box(Modifier.fillMaxWidth().widthIn(max = PiSpace.ContentMax).fillMaxHeight()) {
      content()
    }
  }
}

/**
 * A grouped list: rows stacked inside one rounded plane, separated by insets. This is the app's
 * only list shape, so a roster, an action sheet and a settings page all read as the same object.
 *
 * The sheen is what makes the plane read as glass rather than paint: the surface gradient is the
 * material, the sheen is the light falling on it.
 */
@Composable
fun PiCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
  Column(
    modifier.fillMaxWidth().clip(PiCardShape).background(PiGlassSurface)
      .drawBehind { drawRect(PiGlassSheen) }
      .border(PiSpace.Hairline, PiGlassEdge, PiCardShape),
    content = content,
  )
}

/** A teammate is represented consistently by its own initials, never an invented photograph. */
@Composable
fun PiAvatar(initials: String, identity: String, size: Dp, modifier: Modifier = Modifier) {
  Box(
    modifier.size(size).clip(CircleShape).background(piAvatarBrush(identity))
      .border(PiSpace.Hairline, PiGlassBorder, CircleShape),
    contentAlignment = Alignment.Center,
  ) {
    Text(initials, style = if (size <= PiGeometry.AvatarSm) PiType.MicroStrong else PiType.Header, color = PiForeground)
  }
}

/** A separator between two rows, inset to the row's text, never a full-bleed slab. */
@Composable
fun PiInsetDivider(startInset: Dp = PiSpace.Screen) {
  Box(
    Modifier
      .fillMaxWidth()
      .padding(start = startInset)
      .height(PiSpace.Hairline)
      .background(PiHairline),
  )
}

/** A grouped section header above a card. */
@Composable
fun PiSectionHeader(text: String, modifier: Modifier = Modifier) {
  PiLabel(
    text,
    color = PiSecondary,
    modifier = modifier.padding(start = PiSpace.x4, top = PiSpace.x6, bottom = PiSpace.x2),
  )
}

/** A glyph on its tinted rounded square, for a settings or action row. */
@Composable
fun PiIconTile(glyph: Painter, tint: Color, modifier: Modifier = Modifier) {
  Box(
    modifier.size(PiGeometry.IconTile).clip(PiTileShape).background(tint),
    contentAlignment = Alignment.Center,
  ) {
    Icon(glyph, contentDescription = null, tint = PiOnAccent, modifier = Modifier.size(PiGeometry.IconMd))
  }
}

/** The system switch: green when on, grey when off, with the iOS thumb. */
@Composable
fun PiSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
  Switch(
    checked = checked,
    onCheckedChange = onCheckedChange,
    modifier = modifier,
    colors = SwitchDefaults.colors(
      checkedThumbColor = PiForeground,
      checkedTrackColor = PiSuccess,
      checkedBorderColor = Color.Transparent,
      uncheckedThumbColor = PiForeground,
      uncheckedTrackColor = PiPressed,
      uncheckedBorderColor = Color.Transparent,
    ),
  )
}

/** The one bottom-sheet grabber: a small grey capsule, as the platform draws it. */
@Composable
fun PiSheetHandle(modifier: Modifier = Modifier) {
  Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
    Box(
      Modifier
        .width(PiGeometry.HandleW)
        .height(PiGeometry.HandleH)
        .clip(CircleShape)
        .background(PiGrabber),
    )
  }
}

/** The one loading voice: a 2 dp indeterminate accent line. No spinner, no toast. */
@Composable
fun PiLiveRule(live: Boolean, modifier: Modifier = Modifier) {
  if (live) {
    LinearProgressIndicator(
      modifier = modifier.fillMaxWidth().height(PiGeometry.Rule),
      color = PiAccent,
      trackColor = Color.Transparent,
    )
  } else {
    PiRule(modifier)
  }
}

/**
 * The one empty state: a quiet headline, one line of guidance, and the first action on the surface.
 * Padding belongs to the caller.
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
  /** The front door, where the first action is the point of the screen: a display title and a filled action. */
  featured: Boolean = false,
) {
  Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
    Text(
      headline,
      style = when {
        compact -> PiType.Header
        featured -> PiType.EditorialTitle
        else -> PiType.QuietDisplay
      },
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
      if (featured) {
        Box(
          Modifier
            .clip(CircleShape)
            .background(PiAccent)
            .heightIn(min = PiSpace.Touch)
            .piPressable(onClick = onAction)
            .padding(horizontal = PiSpace.x6, vertical = PiSpace.x2),
          contentAlignment = Alignment.Center,
        ) {
          Text(actionLabel, style = PiType.BodyStrong, color = PiOnAccent)
        }
      } else {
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
}

/** The one inline error: a seal-red square and one line. Never technical, never a dialog. */
@Composable
fun PiInlineError(text: String, modifier: Modifier = Modifier) {
  Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.size(PiGeometry.DotSm).clip(CircleShape).background(PiError))
    Spacer(Modifier.width(PiSpace.x2))
    Text(text, style = PiType.Meta, color = PiError)
  }
}

/**
 * A circular glass control: the back and overflow buttons on a bar. A light translucent fill, a
 * hairline that catches the edge, and one glyph.
 */
@Composable
fun PiGlassButton(
  onClick: () -> Unit,
  contentDescription: String,
  glyph: Painter,
  modifier: Modifier = Modifier,
) {
  Box(
    modifier
      .size(PiGeometry.GlassButton)
      .clip(CircleShape)
      .background(PiGlassFill)
      .border(PiSpace.Hairline, PiGlassBorder, CircleShape)
      .clickable(role = Role.Button, onClick = onClick),
    contentAlignment = Alignment.Center,
  ) {
    Icon(glyph, contentDescription = contentDescription, tint = PiForeground, modifier = Modifier.size(PiGeometry.Icon))
  }
}

/** One dot of the typing indicator, at [alpha] between dim and full. */
@Composable
fun PiTypingDot(alpha: Float) {
  Box(Modifier.size(PiGeometry.Dot).background(PiSecondary.copy(alpha = alpha), CircleShape))
}

/**
 * An iMessage bubble: a rounded box whose outer bottom corner carries the small tail, and whose
 * grouped siblings use the same corner without one. The shape is built from the outside edge
 * ([outgoing]) so the tail always points at the sender.
 */
@Composable
fun rememberPiBubbleShape(tail: Boolean, outgoing: Boolean): Shape {
  val density = LocalDensity.current
  return remember(tail, outgoing, density) {
    val r = with(density) { 18.dp.toPx() }
    val tailW = with(density) { 9.dp.toPx() }
    val tailH = with(density) { 7.dp.toPx() }
    GenericShape { size, _ ->
      val w = size.width
      val h = size.height
      val body = if (tail) h - tailH else h
      moveTo(r, 0f)
      lineTo(w - r, 0f)
      quadraticBezierTo(w, 0f, w, r)
      if (outgoing) {
        if (tail) {
          // Down the right edge, out into the tail, then along the bottom.
          lineTo(w, body)
          quadraticBezierTo(w, h, w - tailW, h)
          lineTo(w - tailW, body)
        } else {
          lineTo(w, body - r)
          quadraticBezierTo(w, body, w - r, body)
        }
        lineTo(r, body)
        quadraticBezierTo(0f, body, 0f, body - r)
      } else {
        lineTo(w, body - r)
        quadraticBezierTo(w, body, w - r, body)
        if (tail) {
          // Along the bottom, out into the tail, then up the left edge.
          lineTo(tailW, body)
          quadraticBezierTo(0f, body, 0f, h)
        } else {
          lineTo(r, body)
          quadraticBezierTo(0f, body, 0f, body - r)
        }
      }
      lineTo(0f, r)
      quadraticBezierTo(0f, 0f, r, 0f)
      close()
    }
  }
}

/**
 * The one press treatment: the system's brief grey wash instead of a ripple halo. [role] makes the
 * row announce itself; the caller adds any `selected`/`stateDescription` semantics it needs.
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
      width = if (focused) PiGeometry.Rule else 0.dp,
      color = if (focused) PiAccent else Color.Transparent,
    )
    .background(if (pressed) PiPressed else Color.Transparent)
    .clickable(
      interactionSource = interaction,
      indication = null,
      enabled = enabled,
      role = role,
      onClick = onClick,
    )
}
