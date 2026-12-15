package dev.pi.mobile.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val PiColorScheme = darkColorScheme(
  primary = PiAccent,
  onPrimary = PiOnAccent,
  secondary = PiSecondary,
  onSecondary = PiBackground,
  tertiary = PiSuccess,
  background = PiBackground,
  onBackground = PiForeground,
  surface = PiSurface,
  onSurface = PiForeground,
  surfaceVariant = PiCodeSurface,
  onSurfaceVariant = PiSecondary,
  error = PiError,
  onError = PiOnAccent,
  outline = PiHairline,
  outlineVariant = PiHairline,
)

private val PiShapes = Shapes(
  extraSmall = PiCardShape,
  small = PiCardShape,
  medium = PiDialogShape,
  large = PiDialogShape,
  extraLarge = PiDialogShape,
)

/**
 * The app's one theme: warm dark neutrals, ivory text and one champagne accent.
 *
 * Material widgets inherit the palette and the typography; content composables read [PiType] and
 * the colour tokens directly. There is no light variant or dynamic colour, so this takes no
 * arguments beyond its content.
 */
@Composable
fun PiAITheme(content: @Composable () -> Unit) {
  MaterialTheme(
    colorScheme = PiColorScheme,
    typography = Typography,
    shapes = PiShapes,
    content = content,
  )
}