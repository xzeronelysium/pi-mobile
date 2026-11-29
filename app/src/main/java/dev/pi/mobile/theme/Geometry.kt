package dev.pi.mobile.theme

import androidx.compose.ui.unit.dp

/**
 * The fixed physical sizes of objects. [PiSpace] owns the distances between them; this owns the
 * things themselves — glyphs, avatars, dots, handles, bars.
 *
 * Every surface takes its sizes from here, so a 40 dp mark on the home, in a chat and in an empty
 * state is the same 40 dp, and an 18 dp glyph is the same 18 dp everywhere.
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
  /** Small avatar in the roster and switcher. */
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
  /** The accent rail's length; its width is [PiSpace.RailWidth]. */
  val Rail = 24.dp
}
