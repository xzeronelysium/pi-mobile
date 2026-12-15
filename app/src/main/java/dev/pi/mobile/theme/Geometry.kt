package dev.pi.mobile.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp

/**
 * The fixed physical sizes of objects. [PiSpace] owns the distances between them; this owns the
 * things themselves — glyphs, avatars, dots, handles, bars, corner radii.
 *
 * Every surface takes its sizes from here, so a 40 dp avatar on the team and in a header is the
 * same 40 dp, and every card has the same corner.
 */
object PiGeometry {
  /** Chevron and other small marks. */
  val IconSm = 13.dp
  /** Compact glyphs inside a row. */
  val IconMd = 15.dp
  /** The standard row glyph. */
  val Icon = 17.dp
  /** Navigation, tab-bar and alert glyphs. */
  val IconLg = 24.dp
  /** Small avatar. */
  val AvatarSm = 28.dp
  /** The one avatar size for the team and a header. */
  val Avatar = 40.dp
  /** The masthead / empty-room Pi mark. */
  val Mark = 40.dp
  /** The mark at a masthead's corner, beside the wordmark. */
  val MarkSm = 28.dp
  /** Activity dot on an avatar or list row. */
  val Dot = 8.dp
  /** Status tag square. */
  val DotSm = 6.dp
  /** A settings glyph's tinted tile. */
  val IconTile = 29.dp
  /** Sheet handle width. */
  val HandleW = 36.dp
  /** Sheet handle thickness. */
  val HandleH = 5.dp
  /** Live rule thickness. */
  val Rule = 2.dp
  /** The accent rail's length; its width is [PiSpace.RailWidth]. */
  val Rail = 24.dp
  /** A grouped card's corner. */
  val CardRadius = 26.dp
  /** A settings glyph's tinted tile: a rounded square, whatever a card's corner is. */
  val TileRadius = 12.dp
  /** A floating layer's corner: an alert, a sheet, a field. */
  val FloatingRadius = 20.dp
  /** The filled send circle. */
  val SendCircle = 32.dp
  /** A circular glass control on a bar. */
  val GlassButton = 44.dp
  /** A chat bubble's corner. */
  val BubbleRadius = 20.dp
  /** The composer field's pill. */
  val ComposerRadius = 31.dp
  /** A bar or dock that floats clear of the screen edge. */
  val BarRadius = 26.dp
}

/** A grouped card: rows stacked inside one rounded plane. */
val PiCardShape = RoundedCornerShape(PiGeometry.CardRadius)

/** A settings glyph's tinted tile. */
val PiTileShape = RoundedCornerShape(PiGeometry.TileRadius)

/** A sheet rising from the bottom edge: soft on top, flush with the screen below. */
val PiSheetShape = RoundedCornerShape(topStart = PiGeometry.CardRadius, topEnd = PiGeometry.CardRadius)

/** A floating control: an alert, a field. */
val PiDialogShape = RoundedCornerShape(PiGeometry.FloatingRadius)

/** The composer's input pill. */
val PiComposerShape = RoundedCornerShape(PiGeometry.ComposerRadius)

/** A bar or dock that floats clear of the screen edge. */
val PiBarShape = RoundedCornerShape(PiGeometry.BarRadius)

/** A chat bubble. */
val PiBubbleShape = RoundedCornerShape(PiGeometry.BubbleRadius)
