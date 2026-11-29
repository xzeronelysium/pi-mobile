package dev.pi.mobile

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.lifecycle.lifecycleScope
import dev.pi.mobile.chat.JobDialogReducer
import dev.pi.mobile.jobs.AlwaysOn
import dev.pi.mobile.jobs.JobAlarms
import dev.pi.mobile.jobs.JobSchedule
import dev.pi.mobile.jobs.JobStore
import dev.pi.mobile.jobs.PiJob
import dev.pi.mobile.service.PiService
import java.util.Calendar
import java.util.TimeZone
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// ---------------------------------------------------------------------------
// Jobs: the app half of scheduled work
// ---------------------------------------------------------------------------

/**
 * Re-read the app-level records the Jobs screen and the home band render.
 *
 * The file is the truth; this screen holds a copy only so Compose can draw it. Re-reading when the
 * screen opens and when the app returns is what keeps "last run" honest after the service did work
 * with nobody watching.
 */
internal fun MainActivity.refreshJobs() {
  jobs = JobStore.forApp(this).list().sortedBy { it.nextDue(System.currentTimeMillis()) ?: Long.MAX_VALUE }
  alwaysOn = AlwaysOn.isEnabled(this)
  batteryExempt = AlwaysOn.isBatteryExempt(this)
}

/** The one line under the home masthead: how many jobs, and when the next one is. */
internal fun MainActivity.jobsLine(): String {
  val now = System.currentTimeMillis()
  val enabled = jobs.filter { it.enabled }
  val next = enabled.mapNotNull { it.nextDue(now) }.minOrNull()
  val count = if (enabled.size == 1) "1 job" else "${enabled.size} jobs"
  val schedule = if (enabled.isEmpty()) "no jobs scheduled" else "$count · next ${JobSchedule.nextLabel(next, now)}"
  return if (alwaysOn) "On · $schedule" else "Off · $schedule"
}

internal fun MainActivity.openJobs() {
  refreshJobs()
  screen = HomeScreen.Jobs
}

/**
 * Create mode opens on the teammate whose chat is open, else the first one. A job with no teammate
 * cannot exist, so the notice says what to do instead of opening a dialog whose save is disabled.
 */
internal fun MainActivity.newJob() {
  val current = bots.current ?: bots.rows.firstOrNull()
  if (current == null) {
    noticeDialog = "Create a teammate first: a job is one bot's message to itself."
    return
  }
  jobDialog = JobDialogReducer.create(current.id, timeText = nextRoundHour())
}

internal fun MainActivity.editJob(job: PiJob) {
  jobDialog = JobDialogReducer.edit(job)
}

internal fun MainActivity.closeJobDialog() {
  jobDialog = JobDialogReducer.close()
}

/** Write the draft and wake the service, so the clock and the notification agree with the file. */
internal fun MainActivity.saveJob() {
  val job = JobDialogReducer.toJob(jobDialog) ?: return
  JobStore.forApp(this).upsert(job)
  jobDialog = JobDialogReducer.close()
  refreshJobs()
  PiService.refresh(this)
}

internal fun MainActivity.deleteJob(job: PiJob) {
  JobStore.forApp(this).delete(job.id)
  jobDialog = JobDialogReducer.close()
  refreshJobs()
  PiService.refresh(this)
}

internal fun MainActivity.toggleJob(job: PiJob, enabled: Boolean) {
  JobStore.forApp(this).upsert(job.copy(enabled = enabled))
  refreshJobs()
  PiService.refresh(this)
}

/**
 * "Run now" is the one run allowed to take the runtime while the screen is on. It goes through the
 * same daemon as a scheduled run, so the outcome notification and the transcript row are the same;
 * the list refreshes in a moment, once the service has marked the job running.
 */
internal fun MainActivity.runJobNow(job: PiJob) {
  jobDialog = JobDialogReducer.close()
  PiService.runJob(this, job.id)
  lifecycleScope.launch {
    delay(1_500)
    refreshJobs()
  }
}

/**
 * The always-on switch.
 *
 * Turning it on starts the foreground service immediately — the runtime is kept, and the next alarm
 * exists before the person leaves the screen. Turning it off tells the service to stop (it records
 * an interrupted run rather than pretending it finished) and cancels the alarm.
 */
internal fun MainActivity.setAlwaysOn(enabled: Boolean) {
  alwaysOn = enabled
  AlwaysOn.setEnabled(this, enabled)
  if (enabled) {
    PiService.start(this)
    requestNotificationPermission()
  } else {
    PiService.stop(this)
    JobAlarms.cancel(this)
  }
  refreshJobs()
}

/** POST_NOTIFICATIONS on 13+, which the service's own notification needs. */
internal fun MainActivity.requestNotificationPermission() {
  if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
  if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
  notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
}

/**
 * The system's battery-optimization exemption. Without it Android may freeze the app between runs;
 * the Jobs screen offers this only when always-on is on and the app is not already exempt.
 */
internal fun MainActivity.requestBatteryExemption() {
  val uri = Uri.fromParts("package", packageName, null)
  val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, uri)
  } else {
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri)
  }
  try {
    startActivity(intent)
  } catch (error: ActivityNotFoundException) {
    noticeDialog = "This device has no battery-optimization page."
  } catch (error: Exception) {
    noticeDialog = "Could not open battery settings (${error.javaClass.simpleName})."
  }
}

/**
 * A daily job created now should not fire in the past: the editor starts at the next whole hour, so
 * "Daily" means the next one, not an immediate catch-up.
 */
private fun nextRoundHour(): String {
  val calendar = Calendar.getInstance(TimeZone.getDefault())
  calendar.add(Calendar.HOUR_OF_DAY, 1)
  calendar.set(Calendar.MINUTE, 0)
  return JobSchedule.clock(
    calendar.get(Calendar.HOUR_OF_DAY),
    calendar.get(Calendar.MINUTE),
  )
}
