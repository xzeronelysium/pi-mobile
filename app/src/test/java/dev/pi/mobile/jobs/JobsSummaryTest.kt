package dev.pi.mobile.jobs

import java.util.Calendar
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The home band's sentence and the order the list is drawn in. */
class JobsSummaryTest {
  private val zone: TimeZone = TimeZone.getTimeZone("Europe/Berlin")

  private fun at(day: Int, hour: Int, minute: Int): Long =
    Calendar.getInstance(zone).apply {
      clear()
      set(2026, Calendar.MARCH, day, hour, minute, 0)
    }.timeInMillis

  private fun job(id: String, enabled: Boolean = true, atHour: Int = 7): PiJob = PiJob(
    id = id,
    name = id,
    botId = "b",
    prompt = "p",
    atHour = atHour,
    atMinute = 0,
    enabled = enabled,
    createdAt = at(10, 8, 0),
  )

  @Test
  fun withNothingScheduledTheBandSaysSoOnlyWhenAlwaysOn() {
    val now = at(10, 9, 0)
    assertEquals("On · no jobs scheduled", JobsSummary.line(emptyList(), alwaysOn = true, now = now, zone = zone))
    assertEquals("", JobsSummary.line(emptyList(), alwaysOn = false, now = now, zone = zone))
  }

  @Test
  fun theBandNamesTheCountAndTheNextRun() {
    val now = at(10, 9, 0)
    val line = JobsSummary.line(listOf(job("a"), job("b")), alwaysOn = true, now = now, zone = zone)
    assertEquals("On · 2 jobs · next tomorrow 07:00", line)
  }

  @Test
  fun alwaysOnOffIsVisibleWithoutHidingTheJobs() {
    val now = at(10, 9, 0)
    assertEquals("Off · 1 job", JobsSummary.line(listOf(job("a")), alwaysOn = false, now = now, zone = zone))
  }

  @Test
  fun pausedJobsAreCountedOutOfTheScheduleButStillListedLast() {
    val now = at(10, 9, 0)
    val ordered = JobsSummary.ordered(listOf(job("paused", enabled = false), job("live")), now, zone)
    assertEquals(listOf("live", "paused"), ordered.map { it.id })
    assertEquals("On · 1 job · next tomorrow 07:00", JobsSummary.line(ordered, true, now, zone))
  }

  @Test
  fun nextIsTheSoonestEnabledJob() {
    val now = at(10, 9, 0)
    val next = JobsSummary.next(listOf(job("late", atHour = 20), job("soon", atHour = 10)), now, zone)
    assertTrue(next == at(10, 10, 0))
  }
}
