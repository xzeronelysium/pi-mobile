package dev.pi.mobile.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush

/**
 * Warm dark neutrals, ivory text and a restrained champagne accent. Conversation bubbles retain
 * their familiar blue, while surfaces and controls share the app's quieter editorial palette.
 */
val PiBackground = Color(0xFF100F0F)

/** A grouped-list card: the one raised plane, a step above the page. */
val PiSurface = Color(0xFF252320)

/** A field, a search box and a code plane. */
val PiCodeSurface = Color(0xFF34312E)

/** A control under the finger. */
val PiPressed = Color(0xFF423D38)

val PiForeground = Color(0xFFF5F1E9)

/** secondaryLabel: the line under a title. */
val PiSecondary = Color(0xFFBEB8AF)

/** tertiaryLabel: metadata that must still be readable. */
val PiMuted = Color(0xFFA39B91)

/** Separators between rows, inside a card. */
val PiHairline = Color(0xFF3D3934)

/** systemBlue: selection, links, buttons, the send control. */
val PiAccent = Color(0xFFE2CBA7)

/** systemGreen: active work and an on switch. */
val PiSuccess = Color(0xFF30D158)

/** systemOrange: something needs a person. */
val PiWarning = Color(0xFFFF9F0A)

/** systemRed: destructive and refused. */
val PiError = Color(0xFFFF453A)

/** Text and glyphs on an accent-filled surface. */
val PiOnAccent = Color(0xFF241B13)

/** A sheet's grabber. */
val PiGrabber = Color(0xFF5A5A5E)

/** The dim behind a sheet or alert. */
val PiScrim = Color(0xB3000000)

/** A glass bar, sheet or button: its plane is translucent over what it covers. */
val PiGlass = Color(0xFA1F1D1B)

/** The hairline that catches the light on a glass edge. */
val PiGlassBorder = Color(0x1FFFFFFF)

/** A light fill for a small glass control. */
val PiGlassFill = Color(0x1FFFFFFF)

/** An incoming iMessage bubble: the system's grey. */
val PiBubbleIncoming = Color(0xFF2D2A27)
val PiMessageBlue = Color(0xFF087BEE)
val PiMessageText = Color(0xFFFFFFFF)
val PiMessageSecondary = Color(0xD9FFFFFF)

/** Layered color and highlights suggest depth even when the platform cannot blur behind a view. */
val PiBackdrop = Brush.verticalGradient(listOf(Color(0xFF211E1C), Color(0xFF171614), PiBackground))
val PiGlassSurface = Brush.verticalGradient(listOf(Color(0xE337342F), Color(0xEB252320)))
val PiGlassEdge = Brush.verticalGradient(listOf(Color(0x38F4E8D6), Color(0x0DF4E8D6)))

private val avatarBrushes = listOf(
  Brush.linearGradient(listOf(Color(0xFF827568), Color(0xFF544A43))),
  Brush.linearGradient(listOf(Color(0xFF81736D), Color(0xFF514440))),
  Brush.linearGradient(listOf(Color(0xFF788075), Color(0xFF4A534B))),
  Brush.linearGradient(listOf(Color(0xFF88816F), Color(0xFF575041))),
)

/** Quiet, stable color for a teammate's initials; not a fabricated portrait. */
fun piAvatarBrush(identity: String): Brush = avatarBrushes[(identity.hashCode() and Int.MAX_VALUE) % avatarBrushes.size]
