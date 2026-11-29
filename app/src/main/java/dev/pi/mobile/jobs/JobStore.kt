package dev.pi.mobile.jobs

import android.content.Context
import android.util.Log
import java.io.File
import java.util.concurrent.ConcurrentHashMap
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
 * Every read-modify-write is serialized here, because writers arrive from more than one thread: the
 * screen saves on the main thread, the job daemon records runs on the main thread, and the runtime's
 * bridge saves an agent-created job on its IO worker. The store is the only writer of the file.
 */
class JobStore(
  private val file: File,
  /** A line for logcat; the JVM tests pass nothing, because `android.util.Log` is not mocked there. */
  private val log: (String) -> Unit = {},
) {
  private val lock = Any()

  fun list(): List<PiJob> = synchronized(lock) { read() }

  fun find(id: String): PiJob? = list().firstOrNull { it.id == id }

  /** Insert or replace one job by id. False when the file could not be written. */
  fun upsert(job: PiJob): Boolean = synchronized(lock) {
    val current = read().toMutableList()
    val index = current.indexOfFirst { it.id == job.id }
    if (index >= 0) current[index] = job else current.add(job)
    write(current)
  }

  /** Remove one job. False when it did not exist or the file could not be written. */
  fun delete(id: String): Boolean = synchronized(lock) {
    val current = read()
    if (current.none { it.id == id }) return false
    write(current.filterNot { it.id == id })
  }

  /**
   * Record one finished attempt. The run is what moves an interval forward, so this is also what
   * keeps a failed job from retrying in a tight loop.
   */
  fun recordRun(
    id: String,
    status: String,
    note: String,
    at: Long,
    durationMs: Long,
  ): PiJob? = update(id) { job -> job.withRun(status, note, at, durationMs) }

  /** Mark a job as running before its turn is sent, so a crash cannot re-run it immediately. */
  fun markRunning(id: String, at: Long): PiJob? = update(id) { job ->
    job.copy(lastRunAt = at, lastStatus = JobStatus.RUNNING, lastNote = "")
  }

  private fun update(id: String, transform: (PiJob) -> PiJob): PiJob? = synchronized(lock) {
    val current = read().toMutableList()
    val index = current.indexOfFirst { it.id == id }
    if (index < 0) return null
    val updated = transform(current[index])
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
      val array = JSONObject(text).optJSONArray(KEY_JOBS) ?: JSONArray()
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
    val root = JSONObject().put(KEY_JOBS, JSONArray().apply { jobs.forEach { put(it.toJson()) } })
    val temp = File(file.parentFile, file.name + ".tmp")
    temp.writeText(root.toString())
    // Rename is the commit: readers never see a partial document. A device that cannot rename in
    // place (some emulated storage) gets the same bytes written directly.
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
    private const val KEY_JOBS = "jobs"

    /**
     * The one store for this app's job file.
     *
     * It is shared rather than rebuilt per call because [lock] is what serializes writers: the
     * screen, the daemon and the runtime's bridge can otherwise hold separate instances and race
     * each other's read-modify-write.
     */
    private val appStores = ConcurrentHashMap<String, JobStore>()

    fun forApp(context: Context): JobStore {
      val file = File(context.applicationContext.filesDir, FILE_NAME)
      return appStores.computeIfAbsent(file.absolutePath) {
        JobStore(file) { line -> Log.println(Log.WARN, TAG, line) }
      }
    }
  }
}
