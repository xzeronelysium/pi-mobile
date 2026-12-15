package dev.pi.mobile.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush

/**
 * Warm dark neutrals, ivory text and a restrained champagne accent. Conversation bubbles retain
 * their familiar blue, while surfaces and controls share the app's quieter editorial palette.
 */
val PiBackground = Color(0xFF100F0F)

/** The Material scheme's surface. Grouped lists draw [PiGlassSurface]; this is what Material widgets fall back to. */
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

/** The accent: selection, links, glyphs and a filled action. */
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

/**
 * A glass bar pinned to a screen edge, the chat header and the composer. It is flat and nearly
 * opaque, so the transcript scrolling beneath it never competes with its controls.
 */
val PiGlass = Color(0xFF1F1D1B)

/** The hairline that catches the light on a glass edge. */
val PiGlassBorder = Color(0x1FFFFFFF)

/** A light fill for a small glass control. */
val PiGlassFill = Color(0x1FFFFFFF)

/** An incoming bubble: a warm grey a step above the page. */
val PiBubbleIncoming = Color(0xFF2D2A27)
/** The outgoing bubble keeps the familiar message blue. */
val PiMessageBlue = Color(0xFF087BEE)
/** Text on the message blue is white, never the page's ivory. */
val PiMessageText = Color(0xFFFFFFFF)
val PiMessageSecondary = Color(0xD9FFFFFF)

/** The page behind everything: layering that suggests depth where the platform cannot blur. */
val PiBackdrop = Brush.verticalGradient(listOf(Color(0xFF211E1C), Color(0xFF171614), PiBackground))
/** A floating glass plane, a card or the bottom navigation: the same layering under a lighter wash. */
val PiGlassSurface = Brush.verticalGradient(listOf(Color(0xE337342F), Color(0xEB252320)))
/** The hairline that catches the light on a floating plane's edge. */
val PiGlassEdge = Brush.verticalGradient(listOf(Color(0x38F4E8D6), Color(0x0DF4E8D6)))

/**
 * The light a lens gathers along the top of a pane, drawn over a glass surface. The platform cannot
 * blur what sits behind a view before Android 12, so shape, edge and this wash carry the material;
 * without it a translucent block reads as a flat slab.
 */
val PiGlassSheen = Brush.verticalGradient(listOf(Color(0x1AFFFFFF), Color(0x00FFFFFF)))

private val avatarBrushes = listOf(
  Brush.linearGradient(listOf(Color(0xFF827568), Color(0xFF544A43))),
  Brush.linearGradient(listOf(Color(0xFF81736D), Color(0xFF514440))),
  Brush.linearGradient(listOf(Color(0xFF788075), Color(0xFF4A534B))),
  Brush.linearGradient(listOf(Color(0xFF88816F), Color(0xFF575041))),
)

/** Quiet, stable color for a teammate's initials; not a fabricated portrait. */
fun piAvatarBrush(identity: String): Brush = avatarBrushes[(identity.hashCode() and Int.MAX_VALUE) % avatarBrushes.size]
