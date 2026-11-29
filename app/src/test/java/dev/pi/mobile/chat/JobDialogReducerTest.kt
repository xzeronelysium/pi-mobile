package dev.pi.mobile.chat

import dev.pi.mobile.jobs.JobSchedule
import dev.pi.mobile.jobs.PiJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The editor's rules: what is savable, what a typed interval or clock means, and what an edit keeps. */
class JobDialogReducerTest {
  private fun filled(kind: JobKind = JobKind.Daily): JobDialogState {
    var state = JobDialogReducer.create(botId = "bot-1")
    state = JobDialogReducer.setName(state, "Morning brief")
    state = JobDialogReducer.setPrompt(state, "Write the brief and save it.")
    state = JobDialogReducer.setKind(state, kind)
    return state
  }

  @Test
  fun aNewDraftCannotBeSavedUntilItSaysWhatToDo() {
    val empty = JobDialogReducer.create(botId = "bot-1", timeText = "07:30")
    assertFalse(JobDialogReducer.canSave(empty))
    assertTrue(JobDialogReducer.canSave(filled()))
  }

  @Test
  fun aDailyDraftKeepsTheClockItWasGiven() {
    val state = JobDialogReducer.setTime(filled(), "07:30")
    assertEquals(7 to 30, JobDialogReducer.timeParts(state))
    val job = JobDialogReducer.toJob(state, now = 1_000L)
    assertNotNull(job)
    assertEquals(7, job!!.atHour)
    assertEquals(30, job.atMinute)
    assertEquals(0, job.everyMinutes)
    assertEquals(1_000L, job.createdAt)
    assertNull(JobDialogReducer.scheduleError(state))
  }

  @Test
  fun anImpossibleTimeIsRefused() {
    val state = JobDialogReducer.setTime(filled(), "25:99")
    assertNotNull(JobDialogReducer.scheduleError(state))
    assertFalse(JobDialogReducer.canSave(state))
    assertNull(JobDialogReducer.toJob(state))
  }

  @Test
  fun anIntervalBelowTheFloorIsRefused() {
    val state = JobDialogReducer.setEvery(filled(JobKind.Every), "3")
    assertNotNull(JobDialogReducer.scheduleError(state))
    assertFalse(JobDialogReducer.canSave(state))

    val ok = JobDialogReducer.setEvery(filled(JobKind.Every), JobSchedule.MIN_INTERVAL_MINUTES.toString())
    assertNull(JobDialogReducer.scheduleError(ok))
    val job = JobDialogReducer.toJob(ok, now = 5_000L)
    assertEquals(JobSchedule.MIN_INTERVAL_MINUTES, job!!.everyMinutes)
    assertEquals(-1, job.atHour)
  }

  @Test
  fun anEditCarriesTheRecordItCameFrom() {
    val existing = PiJob(
      id = "job-1",
      name = "Old name",
      botId = "bot-1",
      prompt = "Old prompt",
      atHour = 6,
      atMinute = 15,
      createdAt = 100L,
      lastRunAt = 200L,
      lastStatus = "done",
    )
    var state = JobDialogReducer.edit(existing)
    assertEquals("Old name", state.draft?.name)
    assertEquals("06:15", state.draft?.timeText)

    state = JobDialogReducer.setName(state, "New name")
    val saved = JobDialogReducer.toJob(state, now = 999L)
    assertEquals("job-1", saved!!.id)
    assertEquals("New name", saved.name)
    assertEquals(100L, saved.createdAt)
    assertEquals(200L, saved.lastRunAt)
    assertEquals("done", saved.lastStatus)
  }

  @Test
  fun aDraftWithoutAWindowIsClosed() {
    assertFalse(JobDialogReducer.close().isOpen)
    assertTrue(JobDialogReducer.create("bot-1").isOpen)
  }
}
