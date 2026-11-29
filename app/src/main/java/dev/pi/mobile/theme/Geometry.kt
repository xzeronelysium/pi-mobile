package dev.pi.mobile.theme

import androidx.compose.ui.unit.dp

/**
 * The fixed physical sizes of the chrome. [PiSpace] owns rhythm; this owns objects — glyphs, avatars,
 * dots, handles, bars. Every surface takes its sizes from here, so a 40 dp mark on the home, in a
 * chat and in an empty state is the same 40 dp, and an 18 dp glyph is the same 18 dp everywhere.
 */
object PiGeometry {
  /** Chevron and other small marks. */
  val IconSm = 14.dp
  /** Compact glyphs (legacy sheets, metadata). */
  val IconMd = 16.dp
  /** The standard header/row glyph. */
  val Icon = 18.dp
  /** Navigation and header glyphs. */
  val IconLg = 20.dp
  /** Small avatar in the drawer and switcher. */
  val AvatarSm = 28.dp
  /** The one avatar size for home, chat and panels. */
  val Avatar = 40.dp
  /** The masthead / empty-room Pi mark. */
  val Mark = 40.dp
  /** Activity LED on an avatar or list row. */
  val Dot = 8.dp
  /** Status tag square. */
  val DotSm = 6.dp
  /** Sheet handle width. */
  val HandleW = 36.dp
  /** Live rule, selected-tab rule, sheet handle thickness. */
  val Rule = 2.dp
  /** Bottom bar height. */
  val Nav = 64.dp
  /** Action / list / composer row minimum. */
  val Row = 64.dp
  /** Home masthead minimum height. */
  val Masthead = 112.dp
  /** The short accent rail that marks the current row. */
  val Rail = 24.dp
  /** Bounded scroll area in dialogs. */
  val SheetMax = 380.dp
  /** Bounded scroll area in the drawer roster. */
  val RosterMax = 232.dp
}
