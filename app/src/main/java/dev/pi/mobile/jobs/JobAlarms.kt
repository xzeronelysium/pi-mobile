package dev.pi.mobile.jobs

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import dev.pi.mobile.service.JobAlarmReceiver

/**
 * The wake-up for the next scheduled job.
 *
 * The service ticks while it is alive, so this alarm is the belt to that braces: it is what gets the
 * phone out of doze — and what starts the service again after the system has reclaimed the process —
 * when a job comes due. Only one alarm exists at a time, for the soonest job; it is replaced whenever
 * the job list or the next due time changes.
 *
 * Exact alarms need a user-granted permission on Android 12+ for most apps. This one is allowed to be
 * inexact: a job due at 07:00 running at 07:04 is still the job. The inexact `setAndAllowWhileIdle`
 * is the honest default, and an exact alarm is used only when the system already permits it.
 */
object JobAlarms {
  private const val REQUEST_CODE = 4201

  fun schedule(context: Context, at: Long?) {
    val app = context.applicationContext
    val manager = app.getSystemService(AlarmManager::class.java) ?: return
    val pending = pendingIntent(app) ?: return
    if (at == null || at <= System.currentTimeMillis()) {
      // Nothing in the future: a due job is the running service's next tick. Scheduling a past
      // instant would fire an alarm every few seconds while the app is on screen.
      manager.cancel(pending)
      return
    }
    val triggerAt = at
    val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || manager.canScheduleExactAlarms()
    try {
      if (exact) {
        manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
      } else {
        manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
      }
    } catch (error: SecurityException) {
      // A permission revoked between the check and the call: the inexact wake-up still fires.
      manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
    }
  }

  fun cancel(context: Context) {
    val app = context.applicationContext
    app.getSystemService(AlarmManager::class.java)?.cancel(pendingIntent(app) ?: return)
  }

  /** The soonest due time among enabled jobs, or null when nothing is on a clock. */
  fun nextDue(context: Context, now: Long = System.currentTimeMillis()): Long? =
    JobStore.forApp(context).list()
      .filter { it.enabled }
      .mapNotNull { it.nextDue(now) }
      .minOrNull()

  private fun pendingIntent(context: Context): PendingIntent? {
    val intent = Intent(context, JobAlarmReceiver::class.java)
    return PendingIntent.getBroadcast(
      context,
      REQUEST_CODE,
      intent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
  }
}
