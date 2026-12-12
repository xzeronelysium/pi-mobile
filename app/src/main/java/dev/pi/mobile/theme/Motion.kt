package dev.pi.mobile.theme

import android.provider.Settings
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/**
 * The app's one motion vocabulary.
 *
 * Movement belongs to layers, not to content: a floating layer arrives by rising a short
 * distance while it fades, and leaves the same way. Everything else — rows, text, rules — holds
 * still, which is what keeps a timeline readable while it streams.
 */
object PiMotion {
  /** How long a layer takes to arrive or leave. */
  const val LayerMillis = 220

  /**
   * True unless the person asked the system for reduced motion. Compose animations do not follow
   * that setting on their own, so every layer animation reads it here: off means a layer is simply
   * there, with no movement at all.
   */
  @Composable
  fun rememberEnabled(): Boolean {
    val context = LocalContext.current
    return remember(context) {
      Settings.Global.getFloat(
        context.contentResolver,
        Settings.Global.ANIMATOR_DURATION_SCALE,
        1f,
      ) > 0f
    }
  }

  private fun <T> duration(enabled: Boolean): TweenSpec<T> = tween(if (enabled) LayerMillis else 0)

  /** A layer rising into place from just below where it comes to rest. */
  fun enter(enabled: Boolean, distance: (fullHeight: Int) -> Int = { it }): EnterTransition =
    fadeIn(duration(enabled)) + slideInVertically(duration(enabled)) { fullHeight -> distance(fullHeight) }

  /** The same layer sinking back out. */
  fun exit(enabled: Boolean, distance: (fullHeight: Int) -> Int = { it }): ExitTransition =
    fadeOut(duration(enabled)) + slideOutVertically(duration(enabled)) { fullHeight -> distance(fullHeight) }
}
