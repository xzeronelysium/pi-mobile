package dev.pi.mobile.jobs

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import org.json.JSONArray
import org.json.JSONObject

/**
 * One scheduled job: a message a bot sends itself, on a clock.
 *
 * A job is deliberately small. It names a bot, the words to hand that bot, and when — nothing else.
 * What the bot may do without asking is the bot's own approval level, enforced by the same tool gate
 * as a turn typed by hand, so a job cannot quietly widen a teammate's permissions.
 */
data class PiJob(
  val id: String,
  val name: String,
  val botId: String,
  val prompt: String,
  /** Minutes between runs. Zero means this is a daily job. */
  val everyMinutes: Int = 0,
  /** Local hour of a daily job; negative means this is an interval job. */
  val atHour: Int = -1,
  /** Local minute of a daily job. */
  val atMinute: Int = 0,
  val enabled: Boolean = true,
  val createdAt: Long = 0L,
  val lastRunAt: Long = 0L,
  /** `running` | `done` | `failed` | `stopped`; empty before the first run. */
  val lastStatus: String = "",
  val lastNote: String = "",
  val lastDurationMs: Long = 0L,
  /** The newest runs first, capped by [MAX_RUNS]. */
  val runs: List<JobRun> = emptyList(),
) {
  val isDaily: Boolean get() = atHour in 0..23
  val isInterval: Boolean get() = everyMinutes > 0

  /** Exactly one schedule, a real owner of the work, and words to say. */
  val isRunnable: Boolean
    get() = name.isNotBlank() &&
      botId.isNotBlank() &&
      prompt.isNotBlank() &&
      (isDaily != isInterval) &&
      (!isInterval || everyMinutes >= JobSchedule.MIN_INTERVAL_MINUTES)

  /** The next moment this job is due, or null while nothing is on a clock. */
  fun nextDue(now: Long, zone: TimeZone = TimeZone.getDefault()): Long? =
    JobSchedule.nextDue(this, now, zone)

  fun withRun(status: String, note: String, at: Long, durationMs: Long): PiJob = copy(
    lastRunAt = at,
    lastStatus = status,
    lastNote = note,
    lastDurationMs = durationMs,
    runs = (listOf(JobRun(at, status, note, durationMs)) + runs).take(MAX_RUNS),
  )

  companion object {
    /** Kept with the job so the screen can show its recent history without another store. */
    const val MAX_RUNS = 10
  }
}

/** One finished attempt. [status] is one of [JobStatus]. */
data class JobRun(
  val at: Long,
  val status: String,
  val note: String = "",
  val durationMs: Long = 0L,
)

/** The one vocabulary a run's outcome is stored with. */
object JobStatus {
  const val RUNNING = "running"
  const val DONE = "done"
  const val FAILED = "failed"
  const val STOPPED = "stopped"

  fun label(status: String): String = when (status) {
    RUNNING -> "Running"
    DONE -> "Done"
    FAILED -> "Failed"
    STOPPED -> "Stopped"
    else -> "Never run"
  }
}

/**
 * The clock arithmetic, in one pure place.
 *
 * `Calendar`, not `java.time`: `minSdk` is 24 and the build does not desugar the newer API. The time
 * zone is a parameter so every rule here is tested against a fixed zone instead of whatever machine
 * the tests happen to run on.
 */
object JobSchedule {
  /** The floor that keeps a mistyped interval from becoming a battery fire. */
  const val MIN_INTERVAL_MINUTES = 15

  /**
   * The next instant this job should run.
   *
   * An **interval** job counts from the later of its creation and its last run, so a new job waits
   * one interval before its first turn, and a phone that was off overnight runs an overdue job once,
   * not once per missed interval.
   *
   * A **daily** job is anchored to today's target time. A job created after its target waits for
   * tomorrow; a job that already ran today waits for tomorrow; anything older is due now, which is
   * how a missed morning runs on the next start rather than being skipped.
   */
  fun nextDue(job: PiJob, now: Long, zone: TimeZone = TimeZone.getDefault()): Long? {
    if (!job.enabled || !job.isRunnable) return null
    if (job.isInterval) {
      val base = maxOf(job.lastRunAt, job.createdAt).takeIf { it > 0L } ?: now
      return base + job.everyMinutes * 60_000L
    }
    val today = dailyAt(job.atHour, job.atMinute, now, zone)
    val anchor = maxOf(job.lastRunAt, job.createdAt)
    return if (anchor >= today) {
      Calendar.getInstance(zone).apply {
        timeInMillis = today
        add(Calendar.DAY_OF_MONTH, 1)
      }.timeInMillis
    } else {
      today
    }
  }

  /** True when the job's own clock says it is due at [now]. */
  fun isDue(job: PiJob, now: Long, zone: TimeZone = TimeZone.getDefault()): Boolean {
    val due = nextDue(job, now, zone) ?: return false
    return due <= now && job.lastRunAt < due
  }

  /** The local instant of today at [hour]:[minute]; Calendar handles the DST edges. */
  fun dailyAt(hour: Int, minute: Int, now: Long, zone: TimeZone = TimeZone.getDefault()): Long =
    Calendar.getInstance(zone).apply {
      timeInMillis = now
      set(Calendar.HOUR_OF_DAY, hour)
      set(Calendar.MINUTE, minute)
      set(Calendar.SECOND, 0)
      set(Calendar.MILLISECOND, 0)
    }.timeInMillis

  /** The schedule in the words a row uses: `Daily · 07:00` or `Every 2h`. */
  fun describe(job: PiJob): String = when {
    job.isDaily -> "Daily · ${clock(job.atHour, job.atMinute)}"
    job.isInterval -> "Every ${interval(job.everyMinutes)}"
    else -> "No schedule"
  }

  /** `30 min`, `2h`, `1h 30m`: the shortest honest form of an interval. */
  fun interval(minutes: Int): String {
    if (minutes < 60) return "$minutes min"
    val hours = minutes / 60
    val rest = minutes % 60
    return if (rest == 0) "${hours}h" else "${hours}h ${rest}m"
  }

  fun clock(hour: Int, minute: Int): String = String.format(Locale.US, "%02d:%02d", hour, minute)

  /**
   * The next run in the shortest honest form: `07:00` today, `tomorrow 07:00`, `Mon 07:00` within
   * the week, or `12 Mar 07:00` further out. Interval jobs can be days away, so "tomorrow" must not
   * be assumed.
   */
  fun nextLabel(next: Long?, now: Long, zone: TimeZone = TimeZone.getDefault()): String {
    next ?: return "no next run"
    val days = dayGap(now, next, zone)
    val pattern = when {
      days == 0L -> "HH:mm"
      days == 1L -> "'tomorrow' HH:mm"
      days < 7L -> "EEE HH:mm"
      else -> "d MMM HH:mm"
    }
    return SimpleDateFormat(pattern, Locale.US).apply { timeZone = zone }.format(Date(next))
  }

  /** Whole calendar days from [from] to [to], DST-safe: a 23-hour day still counts as one. */
  private fun dayGap(from: Long, to: Long, zone: TimeZone): Long {
    if (to <= from) return 0L
    val day = Calendar.getInstance(zone).apply {
      timeInMillis = from
      set(Calendar.HOUR_OF_DAY, 0)
      set(Calendar.MINUTE, 0)
      set(Calendar.SECOND, 0)
      set(Calendar.MILLISECOND, 0)
    }
    val target = Calendar.getInstance(zone).apply {
      timeInMillis = to
      set(Calendar.HOUR_OF_DAY, 0)
      set(Calendar.MINUTE, 0)
      set(Calendar.SECOND, 0)
      set(Calendar.MILLISECOND, 0)
    }
    var days = 0L
    while (day.before(target)) {
      day.add(Calendar.DAY_OF_MONTH, 1)
      days++
    }
    return days
  }

  /** `07:00` for a finished run, `—` when there is none. */
  fun timeOf(at: Long, zone: TimeZone = TimeZone.getDefault()): String {
    if (at <= 0) return "—"
    return SimpleDateFormat("HH:mm", Locale.US).apply { timeZone = zone }.format(Date(at))
  }

  /** `12s`, `4m`, `1h`, `1h 10m`: how long the last attempt took. */
  fun duration(ms: Long): String = when {
    ms <= 0 -> ""
    ms < 60_000 -> "${(ms / 1000).coerceAtLeast(1)}s"
    ms < 3_600_000 -> "${ms / 60_000}m"
    else -> {
      val hours = ms / 3_600_000
      val minutes = (ms % 3_600_000) / 60_000
      if (minutes == 0L) "${hours}h" else "${hours}h ${minutes}m"
    }
  }
}

// ---------------------------------------------------------------------------
// JSON: the store's only format
// ---------------------------------------------------------------------------

fun PiJob.toJson(): JSONObject = JSONObject()
  .put("id", id)
  .put("name", name)
  .put("botId", botId)
  .put("prompt", prompt)
  .put("everyMinutes", everyMinutes)
  .put("atHour", atHour)
  .put("atMinute", atMinute)
  .put("enabled", enabled)
  .put("createdAt", createdAt)
  .put("lastRunAt", lastRunAt)
  .put("lastStatus", lastStatus)
  .put("lastNote", lastNote)
  .put("lastDurationMs", lastDurationMs)
  .put("runs", JSONArray().apply {
    for (run in runs) {
      put(
        JSONObject()
          .put("at", run.at)
          .put("status", run.status)
          .put("note", run.note)
          .put("durationMs", run.durationMs),
      )
    }
  })

fun jobFromJson(json: JSONObject): PiJob? {
  val id = json.optString("id").trim()
  val name = json.optString("name").trim()
  val botId = json.optString("botId").trim()
  if (id.isEmpty() || name.isEmpty() || botId.isEmpty()) return null
  val runs = ArrayList<JobRun>()
  val array = json.optJSONArray("runs") ?: JSONArray()
  for (index in 0 until array.length()) {
    val row = array.optJSONObject(index) ?: continue
    val at = row.optLong("at")
    val status = row.optString("status")
    if (at <= 0 || status.isBlank()) continue
    runs.add(JobRun(at, status, row.optString("note"), row.optLong("durationMs")))
  }
  return PiJob(
    id = id,
    name = name,
    botId = botId,
    prompt = json.optString("prompt"),
    everyMinutes = json.optInt("everyMinutes"),
    atHour = json.optInt("atHour", -1),
    atMinute = json.optInt("atMinute"),
    enabled = json.optBoolean("enabled", true),
    createdAt = json.optLong("createdAt"),
    lastRunAt = json.optLong("lastRunAt"),
    lastStatus = json.optString("lastStatus"),
    lastNote = json.optString("lastNote"),
    lastDurationMs = json.optLong("lastDurationMs"),
    runs = runs.take(PiJob.MAX_RUNS),
  )
}
