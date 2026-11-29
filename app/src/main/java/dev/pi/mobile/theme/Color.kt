package dev.pi.mobile.theme

import androidx.compose.ui.graphics.Color

/**
 * Sumi Grid: one fixed dark palette, eight ink values, no elevation.
 *
 * Hierarchy comes from value and space, not from boxes: [PiForeground] for the thing being read,
 * [PiSecondary] for supporting text, [PiMuted] for de-emphasised but readable text, and
 * [PiHairline] only for rules. Every token here clears AA at its intended size.
 *
 * There is deliberately no light scheme and no raised-panel token, so these are the only colours
 * in the app: nothing outside this file declares one.
 */
val PiBackground = Color(0xFF0A0A0A)

/** A sheet or panel plane. Nearly the base colour: a change of surface, not a raised card. */
val PiSurface = Color(0xFF0E0E0E)

/** Code planes and inline-code chips: a hair above [PiSurface] so machine output has its own voice. */
val PiCodeSurface = Color(0xFF161616)

val PiForeground = Color(0xFFEDEDED)

/** Supporting text, metadata and unselected labels. 8.3:1 on [PiBackground]. */
val PiSecondary = Color(0xFFA8A8A8)

/** De-emphasised but readable text; the absolute floor for a sentence. 5.7:1. */
val PiMuted = Color(0xFF8A8A8A)

/** Rules and separators; a divider is a hairline, never a slab, and never text. */
val PiHairline = Color(0xFF262626)

/** The one low-saturation accent, for agent activity and the current/selected state. */
val PiAccent = Color(0xFFC8A96A)

/** Destructive and error only. A seal red, used sparingly. */
val PiError = Color(0xFFD0614C)

/** The dim behind a modal sheet or dialog: the surface stays visible, but not readable under it. */
val PiScrim = Color(0xB3000000)
