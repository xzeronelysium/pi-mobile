package dev.pi.mobile.jobs

import java.util.TimeZone

/**
 * The one line the home and the ongoing notification show about scheduled work.
 *
 * Pure and clock-injected: the sentence a person reads ("On · 2 jobs · next 07:00") is a projection
 * of the records, not a second copy of the schedule, so it cannot drift from what will actually run.
 */
object JobsSummary {
  fun next(jobs: List<PiJob>, now: Long, zone: TimeZone = TimeZone.getDefault()): Long? =
    jobs.filter { it.enabled }
      .mapNotNull { it.nextDue(now, zone) }
      .minOrNull()

  fun line(
    jobs: List<PiJob>,
    alwaysOn: Boolean,
    now: Long = System.currentTimeMillis(),
    zone: TimeZone = TimeZone.getDefault(),
  ): String {
    val enabled = jobs.filter { it.enabled && it.isRunnable }
    if (!alwaysOn) {
      return if (enabled.isEmpty()) "" else "Off · ${count(enabled.size)}"
    }
    if (enabled.isEmpty()) return "On · no jobs scheduled"
    val next = next(enabled, now, zone)
    return "On · ${count(enabled.size)} · next ${JobSchedule.nextLabel(next, now, zone)}"
  }

  /** Jobs in the order they will run: due or soonest first, paused jobs last. */
  fun ordered(
    jobs: List<PiJob>,
    now: Long = System.currentTimeMillis(),
    zone: TimeZone = TimeZone.getDefault(),
  ): List<PiJob> = jobs.sortedWith(
    compareBy(
      { if (it.enabled) 0 else 1 },
      { it.nextDue(now, zone) ?: Long.MAX_VALUE },
    ),
  )

  private fun count(size: Int): String = if (size == 1) "1 job" else "$size jobs"
}
