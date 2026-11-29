package dev.pi.mobile.jobs

import android.content.Context
import android.util.Log
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/**
 * The job list, in one app-private file.
 *
 * Jobs outlive a workspace on purpose: like the roster, a job names a bot, and a bot is app-level.
 * Binding a different project folder must not silently drop the thing that was supposed to run this
 * morning. The file is tiny, so the whole list is read and replaced; writes go through a temp file
 * and a rename, so a process killed mid-write leaves the previous list rather than half of one.
 *
 * The store is the single writer's contract, not a database: the service is the only writer while it
 * runs, the screen writes only when the person saves a job, and both do it on the main thread.
 */
class JobStore(
  private val file: File,
  /** A line for logcat; the JVM tests pass nothing, because `android.util.Log` is not mocked there. */
  private val log: (String) -> Unit = {},
) {
  private val lock = Any()

  fun list(): List<PiJob> = synchronized(lock) { read() }

  fun find(id: String): PiJob? = list().firstOrNull { it.id == id }

  fun save(jobs: List<PiJob>): Boolean = synchronized(lock) { write(jobs) }

  /** Insert or replace one job by id. Returns the stored list. */
  fun upsert(job: PiJob): List<PiJob> = synchronized(lock) {
    val current = read().toMutableList()
    val index = current.indexOfFirst { it.id == job.id }
    if (index >= 0) current[index] = job else current.add(job)
    val sorted = current.sortedWith(compareBy({ it.name.lowercase() }, { it.createdAt }))
    write(sorted)
    sorted
  }

  fun delete(id: String): List<PiJob> = synchronized(lock) {
    val next = read().filterNot { it.id == id }
    write(next)
    next
  }

  /**
   * Record one finished attempt. `nextRunAt` is not stored here — it is derived from the schedule —
   * but the run is what moves an interval forward, so this is also what keeps a failed job from
   * retrying in a tight loop.
   */
  fun recordRun(
    id: String,
    status: String,
    note: String,
    at: Long,
    durationMs: Long,
  ): PiJob? = synchronized(lock) {
    val current = read().toMutableList()
    val index = current.indexOfFirst { it.id == id }
    if (index < 0) return null
    val updated = current[index].withRun(status, note, at, durationMs)
    current[index] = updated
    write(current)
    updated
  }

  /** Mark a job as running before its turn is sent, so a crash cannot re-run it immediately. */
  fun markRunning(id: String, at: Long): PiJob? = synchronized(lock) {
    val current = read().toMutableList()
    val index = current.indexOfFirst { it.id == id }
    if (index < 0) return null
    val updated = current[index].copy(lastRunAt = at, lastStatus = JobStatus.RUNNING, lastNote = "")
    current[index] = updated
    write(current)
    updated
  }

  private fun read(): List<PiJob> {
    if (!file.isFile) return emptyList()
    val text = runCatching { file.readText() }.getOrElse { error ->
      log("jobs.read failed ${error.javaClass.simpleName}")
      return emptyList()
    }
    if (text.isBlank()) return emptyList()
    return runCatching {
      val root = JSONObject(text)
      val array = root.optJSONArray("jobs") ?: JSONArray()
      buildList {
        for (index in 0 until array.length()) {
          array.optJSONObject(index)?.let { row -> jobFromJson(row)?.let(::add) }
        }
      }
    }.getOrElse { error ->
      // A corrupt file must not take the app down; it is kept beside the new one for inspection.
      log("jobs.parse failed ${error.javaClass.simpleName}")
      runCatching { file.renameTo(File(file.parentFile, file.name + ".bad")) }
      emptyList()
    }
  }

  private fun write(jobs: List<PiJob>): Boolean = runCatching {
    file.parentFile?.mkdirs()
    val root = JSONObject().put("jobs", JSONArray().apply { jobs.forEach { put(it.toJson()) } })
    val temp = File(file.parentFile, file.name + ".tmp")
    temp.writeText(root.toString())
    // Rename is the commit: readers never see a partial document.
    if (!temp.renameTo(file)) {
      file.writeText(root.toString())
      temp.delete()
    }
    true
  }.getOrElse { error ->
    log("jobs.write failed ${error.javaClass.simpleName}")
    false
  }

  companion object {
    private const val TAG = "PiJobs"
    private const val FILE_NAME = "jobs.json"

    /** The one store for this app. */
    fun forApp(context: Context): JobStore =
      JobStore(File(context.applicationContext.filesDir, FILE_NAME)) { line ->
        Log.println(Log.WARN, TAG, line)
      }
  }
}
