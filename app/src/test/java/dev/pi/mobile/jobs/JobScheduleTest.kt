package dev.pi.mobile.jobs

import java.util.Calendar
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The clock rules, proven off-device.
 *
 * Every case names the real question a phone asks: does a job created after its time wait for
 * tomorrow, does a missed morning still run once, does an interval count from the last run, and does
 * a paused job disappear from the clock entirely.
 */
class JobScheduleTest {
  private val zone: TimeZone = TimeZone.getTimeZone("Europe/Berlin")

  private fun at(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
    Calendar.getInstance(zone).apply {
      clear()
      set(year, month - 1, day, hour, minute, 0)
    }.timeInMillis

  private fun job(
    everyMinutes: Int = 0,
    atHour: Int = 7,
    atMinute: Int = 0,
    createdAt: Long = 0L,
    lastRunAt: Long = 0L,
    enabled: Boolean = true,
  ) = PiJob(
    id = "j",
    name = "Morning brief",
    botId = "b",
    prompt = "Write the brief.",
    everyMinutes = everyMinutes,
    atHour = if (everyMinutes > 0) -1 else atHour,
    atMinute = atMinute,
    enabled = enabled,
    createdAt = createdAt,
    lastRunAt = lastRunAt,
  )

  @Test
  fun dailyCreatedAfterItsTimeWaitsForTomorrow() {
    val created = at(2026, 3, 10, 10, 0)
    val due = JobSchedule.nextDue(job(createdAt = created), created, zone)
    assertEquals(at(2026, 3, 11, 7, 0), due)
  }

  @Test
  fun dailyCreatedBeforeItsTimeRunsToday() {
    val created = at(2026, 3, 10, 5, 0)
    val due = JobSchedule.nextDue(job(createdAt = created), created, zone)
    assertEquals(at(2026, 3, 10, 7, 0), due)
  }

  @Test
  fun aMissedMorningIsStillDue() {
    val created = at(2026, 3, 9, 8, 0)
    val now = at(2026, 3, 10, 9, 30)
    val job = job(createdAt = created)
    assertEquals(at(2026, 3, 10, 7, 0), JobSchedule.nextDue(job, now, zone))
    assertTrue(JobSchedule.isDue(job, now, zone))
  }

  @Test
  fun aJobThatRanTodayWaitsForTomorrow() {
    val created = at(2026, 3, 9, 8, 0)
    val lastRun = at(2026, 3, 10, 7, 5)
    val now = at(2026, 3, 10, 9, 0)
    val due = JobSchedule.nextDue(job(createdAt = created, lastRunAt = lastRun), now, zone)
    assertEquals(at(2026, 3, 11, 7, 0), due)
    assertFalse(JobSchedule.isDue(job(createdAt = created, lastRunAt = lastRun), now, zone))
  }

  @Test
  fun intervalCountsFromCreationForANewJob() {
    val created = at(2026, 3, 10, 8, 0)
    val due = JobSchedule.nextDue(job(everyMinutes = 60, createdAt = created), created, zone)
    assertEquals(created + 60 * 60_000L, due)
  }

  @Test
  fun anOverdueIntervalIsDueOnceNotOncePerMissedTurn() {
    val now = at(2026, 3, 10, 12, 0)
    val lastRun = now - 3 * 60 * 60_000L
    val job = job(everyMinutes = 60, createdAt = lastRun, lastRunAt = lastRun)
    // Three hours are missing; the next due is still the single one after the last run, and it is due.
    assertEquals(lastRun + 60 * 60_000L, JobSchedule.nextDue(job, now, zone))
    assertTrue(JobSchedule.isDue(job, now, zone))
  }

  @Test
  fun aPausedJobIsNeverDue() {
    val now = at(2026, 3, 10, 9, 0)
    assertNull(JobSchedule.nextDue(job(createdAt = now, enabled = false), now, zone))
    assertFalse(JobSchedule.isDue(job(createdAt = now, enabled = false), now, zone))
  }

  @Test
  fun anIntervalBelowTheFloorIsNotSchedulable() {
    assertFalse(job(everyMinutes = 1).isRunnable)
    assertTrue(job(everyMinutes = JobSchedule.MIN_INTERVAL_MINUTES).isRunnable)
    assertTrue(job().isRunnable)
  }

  @Test
  fun describeAndNextLabelSayTheTimeInWords() {
    val created = at(2026, 3, 10, 10, 0)
    val daily = job(createdAt = created, atHour = 7, atMinute = 30)
    assertEquals("Daily · 07:30", JobSchedule.describe(daily))
    assertEquals("Every 2h", JobSchedule.describe(job(everyMinutes = 120, createdAt = created)))
    assertEquals("Every 1h 30m", JobSchedule.describe(job(everyMinutes = 90, createdAt = created)))
    assertEquals("tomorrow 07:30", JobSchedule.nextLabel(at(2026, 3, 11, 7, 30), created, zone))
    // Interval jobs can be days away: the label names the day instead of saying "tomorrow".
    assertEquals("Fri 10:00", JobSchedule.nextLabel(at(2026, 3, 13, 10, 0), created, zone))
    assertEquals("17 Mar 10:00", JobSchedule.nextLabel(at(2026, 3, 17, 10, 0), created, zone))
    assertEquals("no next run", JobSchedule.nextLabel(null, created, zone))
  }

  @Test
  fun aDurationIsWholeUnitsOnlyWhenTheyAreExact() {
    assertEquals("12s", JobSchedule.duration(12_000L))
    assertEquals("", JobSchedule.duration(0L))
    assertEquals("4m", JobSchedule.duration(4 * 60_000L))
    assertEquals("1h", JobSchedule.duration(60 * 60_000L))
    assertEquals("1h 30m", JobSchedule.duration(90 * 60_000L))
  }
}
