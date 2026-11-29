package dev.pi.mobile.theme

import androidx.compose.ui.unit.dp

/**
 * Layout rhythm: spacing, targets and the block sizes a screen is built from.
 *
 * Screens use [Screen] as their only horizontal margin and [Touch] as the default target. A value
 * outside this scale is a deliberate exception, not a local preference. Object sizes (glyphs,
 * avatars, dots) live in [PiGeometry]; these are the distances between them.
 */
object PiSpace {
  val Hairline = 1.dp
  val x1 = 6.dp
  val x2 = 12.dp
  val x3 = 16.dp
  val x4 = 20.dp
  val x6 = 28.dp
  val x8 = 40.dp
  val x16 = 72.dp

  val Screen = 24.dp
  /** The comfortable target: 56 dp clears accessibility without needing an invisible hit box. */
  val Touch = 56.dp
  /** A list or action row, and the composer's own row. */
  val Row = 64.dp
  /** A screen header. */
  val Header = 64.dp
  /** The bottom navigation bar. */
  val Nav = 64.dp
  /** The home masthead. */
  val Masthead = 112.dp
  /** The short accent rail that marks the current row, as a width. Its length is [PiGeometry.Rail]. */
  val RailWidth = 3.dp
  /** Bounded scroll area in a sheet or dialog body. */
  val SheetMax = 380.dp
  /** A two-line contact or job row: [Row] plus [x3] of air, named so it cannot drift. */
  val RowTall = 80.dp
  /** The one column a screen title starts on, whatever leading glyph precedes it. */
  val HeaderTitleInset = 80.dp
  /** The widest a staged-file chip may grow before it truncates. */
  val ChipMax = 180.dp
  /**
   * The widest a screen may stretch. The app is phone-only; this is a graceful floor, not an
   * adaptive layout: on a phone it is a no-op, and in a wide window it keeps a readable measure
   * and centred content instead of a 1000 dp line of prose.
   */
  val ContentMax = 560.dp
}
