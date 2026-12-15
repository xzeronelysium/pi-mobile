package dev.pi.mobile.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * One family and one exception.
 *
 * The chrome, prose and labels are all the system sans face, at the weights and sizes iOS uses:
 * a 34 pt large title, a 17 pt body, 13 pt footnotes and 12 pt section labels. Monospace survives
 * only where it carries meaning — source code and machine output — because there it is content,
 * not styling.
 */
val Sans = FontFamily.SansSerif
val Mono = FontFamily.Monospace

private fun sans(
  size: Int,
  weight: FontWeight = FontWeight.Normal,
  line: Int = (size * 1.3f).toInt(),
  tracking: Float = 0f,
) = TextStyle(
  fontFamily = Sans,
  fontWeight = weight,
  fontSize = size.sp,
  lineHeight = line.sp,
  letterSpacing = tracking.sp,
)

private fun mono(
  size: Int,
  weight: FontWeight = FontWeight.Normal,
  line: Int = (size * 1.45f).toInt(),
  tracking: Float = 0f,
) = TextStyle(
  fontFamily = Mono,
  fontWeight = weight,
  fontSize = size.sp,
  lineHeight = line.sp,
  letterSpacing = tracking.sp,
)

/** Material widgets inherit the same scale; content composables use [PiType] explicitly. */
val Typography = Typography(
  displayLarge = sans(34, FontWeight.Bold, 41, -0.4f),
  displayMedium = sans(28, FontWeight.Bold, 34, -0.3f),
  displaySmall = sans(22, FontWeight.Bold, 28, -0.2f),
  headlineLarge = sans(22, FontWeight.SemiBold, 28, -0.2f),
  headlineMedium = sans(20, FontWeight.SemiBold, 25),
  headlineSmall = sans(17, FontWeight.SemiBold, 22),
  titleLarge = sans(22, FontWeight.SemiBold, 28, -0.2f),
  titleMedium = sans(17, FontWeight.SemiBold, 22),
  titleSmall = sans(15, FontWeight.SemiBold, 20),
  bodyLarge = sans(17, FontWeight.Normal, 22),
  bodyMedium = sans(15, FontWeight.Normal, 20),
  bodySmall = sans(13, FontWeight.Normal, 18),
  labelLarge = sans(17, FontWeight.Medium, 22),
  labelMedium = sans(13, FontWeight.Medium, 18),
  labelSmall = sans(11, FontWeight.Medium, 13, 0.3f),
)

/**
 * The roles the screens actually use. [LargeTitle] opens the team; [Header] is a navigation-bar
 * title; [Prose] is a paragraph a person reads; [Meta] is the line under a title; [Label] is a
 * grouped section header; [Nano] is a tab label.
 */
object PiType {
  val EditorialTitle = TextStyle(
    fontFamily = FontFamily.Serif,
    fontWeight = FontWeight.Normal,
    fontSize = 25.sp,
    lineHeight = 32.sp,
    letterSpacing = (-0.2).sp,
  )
  /** A quiet serif used sparingly for names, alongside the app's sans-serif interface. */
  val EditorialName = TextStyle(
    fontFamily = FontFamily.Serif,
    fontWeight = FontWeight.Normal,
    fontSize = 19.sp,
    lineHeight = 24.sp,
    letterSpacing = 0.sp,
  )
  /** A navigation screen's large title. */
  val LargeTitle = sans(34, FontWeight.Bold, 41, -0.4f)
  /** The grid's masthead: one word, set as large as a phone column allows. */
  val Masthead = sans(46, FontWeight.Bold, 46, -1.6f)
  /** The quiet voice of an empty screen. */
  val QuietDisplay = sans(20, FontWeight.SemiBold, 25, -0.2f)
  /** A navigation-bar title. */
  val Header = sans(17, FontWeight.SemiBold, 22, -0.1f)
  /** An alert's title. */
  val AlertTitle = sans(17, FontWeight.SemiBold, 22)
  /** An alert's message. */
  val AlertMessage = sans(13, FontWeight.Normal, 18)
  /** A row's main line. */
  val Ui = sans(17, FontWeight.Normal, 22)
  /** A row's supporting action. */
  val UiSmall = sans(15, FontWeight.Normal, 20)
  val Body = sans(17, FontWeight.Normal, 24)
  val BodySmall = sans(15, FontWeight.Normal, 20)
  /** A short machine value that must stand out (a device code, an id). */
  val BodyStrong = sans(15, FontWeight.SemiBold, 20)
  /** A paragraph a person reads: transcript prose, user turns, assistant answers. */
  val Prose = sans(17, FontWeight.Normal, 24)
  /** A footnote: the line under a title, a caption, a count. */
  val Meta = sans(13, FontWeight.Normal, 18)
  val Micro = sans(12, FontWeight.Normal, 16)
  val MicroStrong = sans(12, FontWeight.SemiBold, 16)
  /** A grouped section header. */
  val Label = sans(12, FontWeight.SemiBold, 16, 0.4f)
  /** Source and machine output, the one monospace role. */
  val Code = mono(13, FontWeight.Normal, 19)
  /** A tab-bar label. */
  val Nano = sans(10, FontWeight.Medium, 12, 0.1f)
}
