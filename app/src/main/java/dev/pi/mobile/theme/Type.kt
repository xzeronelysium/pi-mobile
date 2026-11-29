package dev.pi.mobile.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Two families with two jobs.
 *
 * Sans is the chrome: titles, rows, buttons, sheet labels — and now prose, via [PiType.Prose].
 * Mono is the machine's voice: composer text, code, model ids, counts, metadata. A long sentence
 * in a monospace face measures ~22 characters on a phone; prose earns a proportional face so the
 * transcript can be read, not just decoded. System families only — no downloaded fonts, so the APK
 * and the offline story stay intact.
 */
val Sans = FontFamily.SansSerif
val Mono = FontFamily.Monospace

private fun sans(
  size: Int,
  weight: FontWeight = FontWeight.Normal,
  line: Int = (size * 1.4f).toInt(),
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

/** Material widgets inherit the UI voice; content composables use [PiType] explicitly. */
val Typography = Typography(
  displayLarge = sans(28, FontWeight.SemiBold, 36, -0.6f),
  displayMedium = sans(24, FontWeight.SemiBold, 32, -0.4f),
  displaySmall = sans(20, FontWeight.SemiBold, 28, -0.3f),
  headlineLarge = sans(20, FontWeight.SemiBold, 28, -0.3f),
  headlineMedium = sans(18, FontWeight.SemiBold, 26, -0.2f),
  headlineSmall = sans(16, FontWeight.Medium, 24),
  titleLarge = sans(20, FontWeight.SemiBold, 28, -0.3f),
  titleMedium = sans(16, FontWeight.Medium, 22),
  titleSmall = sans(14, FontWeight.Medium, 20),
  bodyLarge = sans(16, FontWeight.Normal, 24),
  bodyMedium = sans(14, FontWeight.Normal, 20),
  bodySmall = sans(13, FontWeight.Normal, 18),
  labelLarge = sans(15, FontWeight.Medium, 20),
  labelMedium = sans(13, FontWeight.Medium, 18),
  labelSmall = sans(12, FontWeight.Medium, 16, 1.2f),
)

/**
 * The roles the screens actually use. Sizes are a small fixed set; a new size is a design change,
 * not a local decision. [Label] is the uppercase micro-label and the smallest size in the app.
 */
object PiType {
  /** The quiet voice of an empty screen: large, light, unhurried. */
  val QuietDisplay = sans(28, FontWeight.Light, 38, -0.2f)
  val Header = sans(18, FontWeight.Medium, 24, -0.1f)
  val Ui = sans(15, FontWeight.Medium, 21)
  val UiSmall = sans(14, FontWeight.Normal, 20)
  val Body = mono(16, FontWeight.Normal, 26)
  val BodySmall = mono(15, FontWeight.Normal, 24)
  /** Mono emphasis for a short machine value that must stand out (a device code, an id). */
  val BodyStrong = mono(15, FontWeight.SemiBold, 24)
  /** Proportional prose: transcript sentences, user turns, assistant paragraphs. */
  val Prose = sans(16, FontWeight.Normal, 23)
  val Meta = mono(13, FontWeight.Normal, 19)
  val Micro = mono(12, FontWeight.Normal, 17)
  /** A micro-label that must outrank its neighbours, without an ad-hoc weight override. */
  val MicroStrong = mono(12, FontWeight.SemiBold, 17)
  val Label = mono(12, FontWeight.Medium, 17, 1.4f)
  val Code = mono(13, FontWeight.Normal, 19)
  /** The line under a header/nav glyph; never used for a sentence. */
  val Nano = mono(11, FontWeight.Medium, 14, 0.4f)
}
