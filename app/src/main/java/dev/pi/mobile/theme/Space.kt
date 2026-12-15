package dev.pi.mobile.theme

import androidx.compose.ui.unit.dp

/**
 * Layout rhythm: spacing, targets and the block sizes a screen is built from.
 *
 * The values are the ones an iOS screen actually uses: a 16 dp page inset, a 44 dp minimum
 * target, a 52 dp list row, a 44 dp navigation bar and a 49 dp tab bar. Screens use [Screen] as
 * their only horizontal margin and [Touch] as the default target. A value outside this scale is a
 * deliberate exception, not a local preference. Object sizes live in [PiGeometry].
 */
object PiSpace {
  val Hairline = 1.dp
  val x1 = 4.dp
  val x2 = 8.dp
  val x3 = 12.dp
  val x4 = 16.dp
  val x6 = 24.dp
  val x8 = 32.dp
  val x16 = 64.dp

  /** The page margin, and the inset a grouped card's content aligns to. */
  val Screen = 16.dp

  /** How far a floating bar stands off the screen edge. */
  val Bar = 10.dp

  /** A roster row is taller than a settings row: it carries a name, a job and a state. */
  val RegisterRow = 76.dp
  /** The minimum comfortable target. */
  val Touch = 44.dp
  /** A list row: two lines of text and air. */
  val Row = 52.dp
  /** A navigation bar. */
  val Header = 44.dp
  /** The bottom tab bar. */
  val Nav = 49.dp
  /** A compact floating navigation control on wide and narrow screens. */
  val NavMax = 280.dp
  /** The large-title block on the team screen. */
  val Masthead = 96.dp
  /** The short accent rail that marks the current row, as a width. Its length is [PiGeometry.Rail]. */
  val RailWidth = 3.dp
  /** Bounded scroll area in a sheet or alert body. */
  val SheetMax = 380.dp
  /** A two-line contact or job row: [Row] plus [x3] of air, named so it cannot drift. */
  val RowTall = 64.dp
  /** The widest a staged-file chip may grow before it truncates. */
  val ChipMax = 180.dp
  /** The widest a chat bubble grows before it wraps. */
  val BubbleMax = 300.dp
  /**
   * The widest a screen may stretch. The app is phone-first; in a wide window this keeps a
   * readable measure and centred content instead of a stretched line of prose.
   */
  val ContentMax = 560.dp
}
