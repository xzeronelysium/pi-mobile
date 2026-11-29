package dev.pi.mobile

import android.content.Context

/** The app's own version, read once from the package manager and reused by every chrome surface. */
internal object AppVersion {
  @Volatile private var cached: String? = null

  fun of(context: Context): String = cached ?: runCatching {
    context.packageManager.getPackageInfo(context.packageName, 0).versionName
  }.getOrNull().orEmpty().ifBlank { "dev" }.also { cached = it }
}
