package dev.pi.mobile.jobs

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.os.PowerManager

/**
 * Whether Pi stays on with the phone.
 *
 * On by default: the point of this build is an assistant that keeps working when the screen is off,
 * and a setting nobody finds is the same as a feature nobody has. Turning it off is one tap in the
 * Jobs screen or the "Stop" action on the ongoing notification, and it stops the service, the clock
 * alarms and every scheduled run with it.
 *
 * The record is one boolean in app-private preferences. A job list is not a permission, and nothing
 * here is security-sensitive.
 */
object AlwaysOn {
  private const val PREFS = "always-on"
  private const val KEY_ENABLED = "enabled"

  fun isEnabled(context: Context): Boolean = preferences(context).getBoolean(KEY_ENABLED, true)

  fun setEnabled(context: Context, enabled: Boolean) {
    preferences(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
  }

  /** True when Android is free to put this app to sleep; the Jobs screen offers the exemption. */
  fun isBatteryExempt(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true
    val power = context.getSystemService(PowerManager::class.java) ?: return true
    return power.isIgnoringBatteryOptimizations(context.packageName)
  }

  private fun preferences(context: Context): SharedPreferences =
    context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
