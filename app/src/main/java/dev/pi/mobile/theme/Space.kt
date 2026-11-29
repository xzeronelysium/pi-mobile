package dev.pi.mobile.theme

import androidx.compose.ui.unit.dp

/**
 * The 4 dp baseline, in one place.
 *
 * Screens use [Screen] as their only horizontal margin, [Touch] as the default target and [Row] for
 * a list row. A value outside this scale is a deliberate exception, not a local preference.
 */
object PiSpace {
  val Hairline = 1.dp
  val x1 = 6.dp
  val x2 = 12.dp
  val x3 = 16.dp
  val x4 = 20.dp
  val x6 = 28.dp
  val x8 = 40.dp
  val x12 = 56.dp
  val x16 = 72.dp

  val Screen = 24.dp
  /** The comfortable target: 56 dp clears accessibility without needing an invisible hit box. */
  val Touch = 56.dp
  val TouchMin = 56.dp
  val Row = 64.dp
  val Header = 64.dp
  val Rail = 3.dp
}
