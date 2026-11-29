package dev.pi.mobile.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val TerminalColorScheme = darkColorScheme(
  primary = PiForeground,
  onPrimary = PiBackground,
  secondary = PiSecondary,
  onSecondary = PiBackground,
  tertiary = PiSecondary,
  background = PiBackground,
  onBackground = PiForeground,
  surface = PiBackground,
  onSurface = PiForeground,
  surfaceVariant = PiBackground,
  onSurfaceVariant = PiSecondary,
  outline = PiHairline,
  outlineVariant = PiHairline,
)

/** Zero radius so sheets, dialogs and fields stay square. */
private val FlatCorner = RoundedCornerShape(0.dp)
private val FlatShapes = Shapes(
  extraSmall = FlatCorner,
  small = FlatCorner,
  medium = FlatCorner,
  large = FlatCorner,
  extraLarge = FlatCorner,
)

/**
 * The app's one theme: the terminal scheme, always dark.
 *
 * Material widgets inherit the palette and the UI typography; content composables read [PiType]
 * and the colour tokens directly. There is no light or dynamic variant to select, so this takes
 * no arguments beyond its content.
 */
@Composable
fun PiAITheme(content: @Composable () -> Unit) {
  MaterialTheme(
    colorScheme = TerminalColorScheme,
    typography = Typography,
    shapes = FlatShapes,
    content = content,
  )
}
