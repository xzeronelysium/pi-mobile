package dev.pi.mobile.jobs

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The job file: written once, read back after a restart, never half-written.
 *
 * The store is the only thing that survives between the screen and the service, so these cases are
 * about the two failures that would hurt: a run result that does not persist, and a corrupt file
 * that takes the app down instead of being set aside.
 */
class JobStoreTest {
  private lateinit var directory: File
  private lateinit var file: File

  @Before
  fun setUp() {
    directory = Files.createTempDirectory("pi-jobs-test").toFile()
    file = File(directory, "jobs.json")
  }

  @After
  fun tearDown() {
    directory.deleteRecursively()
  }

  private fun job(id: String = "j1", name: String = "Morning brief") = PiJob(
    id = id,
    name = name,
    botId = "bot-1",
    prompt = "Write the brief.",
    atHour = 7,
    atMinute = 0,
    createdAt = 1_000L,
  )

  @Test
  fun aSavedJobIsReadBackByAFreshStore() {
    JobStore(file).upsert(job())
    val restored = JobStore(file).list()
    assertEquals(1, restored.size)
    assertEquals("Morning brief", restored.single().name)
    assertEquals(7, restored.single().atHour)
    assertEquals(0, restored.single().atMinute)
  }

  @Test
  fun anEditReplacesTheSameRecord() {
    val store = JobStore(file)
    store.upsert(job())
    store.upsert(job().copy(name = "Evening brief", atHour = 19))
    val restored = store.list()
    assertEquals(1, restored.size)
    assertEquals("Evening brief", restored.single().name)
    assertEquals(19, restored.single().atHour)
  }

  @Test
  fun aRunResultIsPersistedAndCapped() {
    val store = JobStore(file)
    store.upsert(job())
    store.markRunning("j1", 10_000L)
    var updated = store.recordRun("j1", JobStatus.DONE, "Finished.", 20_000L, 10_000L)
    assertNotNull(updated)
    assertEquals(JobStatus.DONE, updated!!.lastStatus)
    assertEquals(20_000L, updated.lastRunAt)
    assertEquals(1, updated.runs.size)

    repeat(PiJob.MAX_RUNS + 3) { index ->
      updated = store.recordRun("j1", JobStatus.DONE, "run $index", 30_000L + index, 1_000L)
    }
    assertEquals(PiJob.MAX_RUNS, updated!!.runs.size)
    assertEquals("run ${PiJob.MAX_RUNS + 2}", updated.runs.first().note)

    // The history survives a new store instance, because it is in the file and nowhere else.
    assertEquals(PiJob.MAX_RUNS, JobStore(file).list().single().runs.size)
  }

  @Test
  fun deletingRemovesOnlyThatJob() {
    val store = JobStore(file)
    store.upsert(job("a", "A"))
    store.upsert(job("b", "B"))
    store.delete("a")
    assertEquals(listOf("b"), store.list().map { it.id })
    assertTrue(JobStore(file).list().any { it.id == "b" })
  }

  @Test
  fun deletingAJobThatIsNotThereReportsIt() {
    assertFalse(JobStore(file).delete("missing"))
  }

  @Test
  fun aWriteThatCannotLandReportsFailureInsteadOfPretending() {
    val directoryAsFile = File(directory, "jobs-directory").apply { mkdirs() }
    assertFalse(JobStore(directoryAsFile).upsert(job()))
  }

  @Test
  fun aCorruptFileIsSetAsideAndTheAppKeepsWorking() {
    file.writeText("{ this is not json")
    val store = JobStore(file)
    assertTrue(store.list().isEmpty())
    // The next write is a clean file, so a corrupt one cannot poison the feature for good.
    store.upsert(job())
    assertEquals(1, JobStore(file).list().size)
    assertFalse(file.name.endsWith(".bad"))
    assertTrue(File(directory, "jobs.json.bad").exists())
  }
}
