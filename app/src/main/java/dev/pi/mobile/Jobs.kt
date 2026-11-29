package dev.pi.mobile

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import dev.pi.mobile.chat.JobDialogReducer
import dev.pi.mobile.jobs.AlwaysOn
import dev.pi.mobile.jobs.JobSchedule
import dev.pi.mobile.jobs.JobStore
import dev.pi.mobile.jobs.JobsSummary
import dev.pi.mobile.jobs.PiJob
import dev.pi.mobile.service.PiService
import java.util.Calendar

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
  jobs = JobsSummary.ordered(JobStore.forApp(this).list())
  alwaysOn = AlwaysOn.isEnabled(this)
  batteryExempt = AlwaysOn.isBatteryExempt(this)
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
  if (!JobStore.forApp(this).upsert(job)) {
    noticeDialog = "Could not save this job."
    return
  }
  jobDialog = JobDialogReducer.close()
  refreshJobs()
  PiService.refresh(this)
}

internal fun MainActivity.deleteJob(job: PiJob) {
  if (!JobStore.forApp(this).delete(job.id)) {
    noticeDialog = "Could not delete this job."
    return
  }
  jobDialog = JobDialogReducer.close()
  refreshJobs()
  PiService.refresh(this)
}

/** Pause or resume a job without opening the editor. */
internal fun MainActivity.toggleJob(job: PiJob, enabled: Boolean) {
  if (!JobStore.forApp(this).upsert(job.copy(enabled = enabled))) {
    noticeDialog = "Could not change this job."
    return
  }
  refreshJobs()
  PiService.refresh(this)
}

/**
 * "Run now" is the one run allowed to take the runtime while the screen is on. It goes through the
 * same daemon as a scheduled run, so the transcript row and the outcome are the same; the Jobs
 * screen re-reads the record when the run is submitted, not on a guessed delay.
 */
internal fun MainActivity.runJobNow(job: PiJob) {
  jobDialog = JobDialogReducer.close()
  PiService.runJob(this, job.id)
}

/**
 * The always-on switch.
 *
 * Turning it on starts the foreground service immediately — the runtime is kept, and the next alarm
 * exists before the person leaves the screen. Turning it off tells the service to stop; it records
 * an interrupted run rather than pretending it finished, and the service cancels the alarm.
 */
internal fun MainActivity.setAlwaysOn(enabled: Boolean) {
  alwaysOn = enabled
  AlwaysOn.setEnabled(this, enabled)
  if (enabled) {
    PiService.start(this)
    requestNotificationPermission()
  } else {
    PiService.stop(this)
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
  val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, uri)
  try {
    startActivity(intent)
  } catch (error: Exception) {
    noticeDialog = "Could not open battery settings (${error.javaClass.simpleName})."
  }
}

/**
 * A daily job created now should not fire in the past: the editor starts at the next whole hour, so
 * "Daily" means the next one, not an immediate catch-up.
 */
private fun nextRoundHour(): String {
  val calendar = Calendar.getInstance().apply {
    add(Calendar.HOUR_OF_DAY, 1)
    set(Calendar.MINUTE, 0)
  }
  return JobSchedule.clock(
    calendar.get(Calendar.HOUR_OF_DAY),
    calendar.get(Calendar.MINUTE),
  )
}
