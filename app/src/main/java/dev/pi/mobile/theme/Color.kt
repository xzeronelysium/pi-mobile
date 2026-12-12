package dev.pi.mobile.theme

import androidx.compose.ui.graphics.Color

/**
 * The app's palette: iOS system colours in dark mode.
 *
 * One background, one card plane, one fill, and the system accents. Hierarchy comes from the
 * system's own label ladder (foreground / secondary / muted) and from grouping rows into cards,
 * not from elevation or borders around every edge.
 */
val PiBackground = Color(0xFF000000)

/** A grouped-list card: the one raised plane, a step above the page. */
val PiSurface = Color(0xFF1C1C1E)

/** A field, a search box and a code plane. */
val PiCodeSurface = Color(0xFF2C2C2E)

/** A control under the finger. */
val PiPressed = Color(0xFF3A3A3C)

val PiForeground = Color(0xFFFFFFFF)

/** secondaryLabel: the line under a title. */
val PiSecondary = Color(0xFFA1A1A6)

/** tertiaryLabel: metadata that must still be readable. */
val PiMuted = Color(0xFF8E8E93)

/** Separators between rows, inside a card. */
val PiHairline = Color(0xFF38383A)

/** systemBlue: selection, links, buttons, the send control. */
val PiAccent = Color(0xFF0A84FF)

/** systemGreen: active work and an on switch. */
val PiSuccess = Color(0xFF30D158)

/** systemOrange: something needs a person. */
val PiWarning = Color(0xFFFF9F0A)

/** systemRed: destructive and refused. */
val PiError = Color(0xFFFF453A)

/** Text and glyphs on an accent-filled surface. */
val PiOnAccent = Color(0xFFFFFFFF)

/** Supporting text on an accent-filled surface. */
val PiOnAccentSecondary = Color(0xCCFFFFFF)

/** A sheet's grabber. */
val PiGrabber = Color(0xFF5A5A5E)

/** The dim behind a sheet or alert. */
val PiScrim = Color(0xB3000000)

/** A glass bar, sheet or button: its plane is translucent over what it covers. */
val PiGlass = Color(0xE61C1C1E)

/** The hairline that catches the light on a glass edge. */
val PiGlassBorder = Color(0x26FFFFFF)

/** A light fill for a small glass control. */
val PiGlassFill = Color(0x1FFFFFFF)

/** An incoming iMessage bubble: the system's grey. */
val PiBubbleIncoming = Color(0xFF26262A)