package dev.pi.mobile.jobs

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import dev.pi.mobile.backend.ConsoleRedaction
import dev.pi.mobile.backend.RuntimeOwner
import dev.pi.mobile.chat.BotRow
import dev.pi.mobile.chat.DurableEvent
import dev.pi.mobile.chat.settingsStore
import dev.pi.mobile.service.JobNotifications
import java.util.UUID
import org.json.JSONObject

/**
 * Drives scheduled jobs through the one shared runtime.
 *
 * A job run is three steps and each one is awaited on a real event rather than a timer guess:
 * open the bot's own conversation (`Switched`), hand the model the prompt (`Submitted`), and wait
 * for the durable turn to settle (`Settled`). The runtime allows one turn at a time, so the daemon is
 * a queue of one runner — it never races a person, and it never starts a job while the app is on
 * screen, because a job that yanks the conversation the person is reading is not "working
 * automatically".
 *
 * The two guarantees that keep a phone honest:
 *
 * - a job that needs a tool the bot may not run alone posts an Allow/Deny card instead of jumping
 *   the gate, and an unanswered card is the gate's own ten-minute refusal;
 * - a job always restores the conversation the reader was in, when no screen is attached, so work
 *   done in the background does not leave the app somewhere the person did not go.
 *
 * All state is main-thread. The runtime's frames arrive there, the service starts there, and ticks
 * are posted there.
 */
class JobDaemon(
  context: Context,
  private val onOngoing: (String) -> Unit,
  private val onIdle: () -> Unit,
) {
  private val context = context.applicationContext
  private val main = Handler(Looper.getMainLooper())
  private val store = JobStore.forApp(context)

  private val botsById = LinkedHashMap<String, BotRow>()
  /** True once a roster frame has arrived; before that, "no bot" only means "not asked yet". */
  private var rosterLoaded = false
  private val queue = ArrayDeque<Pending>()
  private var switching: Switching? = null
  private var running: Running? = null
  private var watchdog: Runnable? = null
  private var wakeLock: PowerManager.WakeLock? = null
  private var lastOngoingText = ""
  private var idleNotified = false

  private val ticker = object : Runnable {
    override fun run() {
      tick("tick")
      main.postDelayed(this, TICK_MILLIS)
    }
  }

  private val observer: (DurableEvent) -> Unit = { event -> onEvent(event) }

  val isIdle: Boolean get() = running == null && switching == null && queue.isEmpty()

  fun start() {
    RuntimeOwner.observe(observer)
    markInterruptedRunsStopped()
    main.post(ticker)
    // A runtime that was already up answered `ready` before this daemon existed; ask for the roster
    // so a due job can resolve its bot instead of waiting for the next roster frame.
    RuntimeOwner.current?.bots()
    refresh()
  }

  /**
   * A job left at `running` was interrupted by the process dying. It is recorded as stopped — not
   * silently re-run, and not left looking alive on the Jobs screen.
   */
  private fun markInterruptedRunsStopped() {
    val now = System.currentTimeMillis()
    for (job in store.list()) {
      if (job.lastStatus != JobStatus.RUNNING) continue
      store.recordRun(
        job.id,
        JobStatus.STOPPED,
        "The service restarted while this job was running.",
        now,
        0L,
      )
    }
  }

  fun stop(reason: String) {
    main.removeCallbacks(ticker)
    RuntimeOwner.unobserve(observer)
    cancelWatchdog()
    val interrupted = running
    running = null
    switching = null
    queue.clear()
    if (interrupted != null) {
      val now = System.currentTimeMillis()
      store.recordRun(
        interrupted.job.id,
        JobStatus.STOPPED,
        reason,
        now,
        now - interrupted.startedAt,
      )
    }
    releaseWakeLock()
  }

  /** Re-read the clock after a job was saved, deleted or toggled. */
  fun refresh() {
    refreshOngoing()
    refreshAlarm()
  }

  /** The person asked for this job now; it may run even while the app is on screen. */
  fun runNow(jobId: String) {
    val job = store.find(jobId) ?: return
    // A manual run resets the "nothing left" latch, or a service started only for this run would
    // stop the moment the run finished without waiting for the queue.
    idleNotified = false
    queue.addFirst(Pending(job, manual = true))
    pump()
  }

  /**
   * One clock tick: queue what is due, then start the next thing.
   *
   * The app being visible is the one condition that defers a due job. It waits, still due, and runs
   * the moment the person leaves — instead of switching the conversation under their finger.
   */
  fun tick(trigger: String) {
    refreshOngoing()
    if (!AlwaysOn.isEnabled(context)) {
      JobAlarms.cancel(context)
      return
    }
    if (running != null || switching != null) return
    if (!RuntimeOwner.isReady) return
    if (queue.isEmpty()) {
      if (RuntimeOwner.uiVisible) {
        refreshAlarm()
        return
      }
      val now = System.currentTimeMillis()
      val due = store.list()
        .filter { it.enabled && JobSchedule.isDue(it, now) }
        .sortedBy { it.nextDue(now) ?: Long.MAX_VALUE }
      for (job in due) queue.addLast(Pending(job, manual = false))
    }
    pump()
    refreshAlarm()
  }

  private fun pump() {
    if (running != null || switching != null) return
    if (queue.isEmpty()) {
      notifyIdle()
      return
    }
    if (!RuntimeOwner.isReady) return
    val next = queue.first()
    if (!next.manual && RuntimeOwner.uiVisible) return
    if (RuntimeOwner.turnActive) {
      // The runtime refuses a second send; retry after the current turn has had a moment to settle.
      main.postDelayed({ pump() }, TURN_BUSY_RETRY_MILLIS)
      return
    }
    val runtime = RuntimeOwner.current ?: return
    // The roster arrives as a frame; an empty one means "ask", not "this bot is gone".
    if (botsById.isEmpty()) {
      runtime.bots()
      return
    }
    queue.removeFirst()
    val bot = botsById[next.job.botId]
    if (bot == null) {
      fail(next.job, "The bot this job belongs to is no longer on the team.")
      pump()
      return
    }
    // The bot's conversation may not exist in this workspace yet: `openBot` creates it and reports
    // the switch, which is the one signal that the next send cannot land in the wrong chat.
    switching = Switching(next, bot, RuntimeOwner.activeConversationId, System.currentTimeMillis())
    runtime.openBot(bot.id)
    scheduleWatchdog(SWITCH_TIMEOUT_MILLIS) {
      val wait = switching ?: return@scheduleWatchdog
      switching = null
      fail(wait.pending.job, "The bot's conversation did not open in time.")
      pump()
    }
    notifyIdleReset()
  }

  private fun beginTurn(wait: Switching) {
    val runtime = RuntimeOwner.current
    if (runtime == null) {
      fail(wait.pending.job, "The runtime stopped before the job could start.")
      pump()
      return
    }
    val settings = settingsStore(context).restore()
    val provider = wait.bot.provider?.takeIf { it.isNotBlank() } ?: settings.selectedProvider
    val modelId = wait.bot.modelId?.takeIf { it.isNotBlank() } ?: settings.selectedModel
    if (provider.isBlank() || modelId.isBlank()) {
      fail(wait.pending.job, "No model is set for ${wait.bot.name}.")
      pump()
      return
    }
    val requestId = UUID.randomUUID().toString()
    val now = System.currentTimeMillis()
    store.markRunning(wait.pending.job.id, now)
    running = Running(
      job = wait.pending.job,
      bot = wait.bot,
      requestId = requestId,
      startedAt = now,
      manual = wait.pending.manual,
      previousConversation = wait.previousConversation,
    )
    acquireWakeLock()
    runtime.send(
      JSONObject()
        .put("provider", provider)
        .put("prompt", wait.pending.job.prompt)
        .put("requestId", requestId)
        .put("modelId", modelId)
        .put("thinkingLevel", settings.effort.ifBlank { DEFAULT_EFFORT }),
    )
    scheduleWatchdog(RUN_TIMEOUT_MILLIS) {
      finish(JobStatus.FAILED, "The run did not settle in time.")
    }
    refreshOngoing()
  }

  private fun finish(status: String, note: String) {
    val run = running ?: return
    running = null
    cancelWatchdog()
    releaseWakeLock()
    val now = System.currentTimeMillis()
    val updated = store.recordRun(run.job.id, status, note, now, now - run.startedAt)
    JobNotifications.result(context, updated ?: run.job, status, note)
    // The job borrowed the runtime's single conversation. With nobody watching, hand it back so the
    // next launch resumes where the person actually was.
    val previous = run.previousConversation
    if (!run.manual && !RuntimeOwner.hasScreen && previous != null && previous != RuntimeOwner.activeConversationId) {
      RuntimeOwner.current?.openSession(previous.toString())
    }
    refreshOngoing()
    refreshAlarm()
    pump()
  }

  private fun fail(job: PiJob, note: String) {
    val now = System.currentTimeMillis()
    val updated = store.recordRun(job.id, JobStatus.FAILED, note, now, 0L)
    JobNotifications.result(context, updated ?: job, JobStatus.FAILED, note)
    Log.println(Log.WARN, ConsoleRedaction.TAG, "jobs.fail id=${job.id} ${note.take(160)}")
    refreshOngoing()
    refreshAlarm()
  }

  private fun onEvent(event: DurableEvent) {
    when (event) {
      is DurableEvent.Ready -> {
        RuntimeOwner.current?.bots()
        pump()
      }
      is DurableEvent.Bots -> {
        botsById.clear()
        for (row in event.list.rows) botsById[row.id] = row
        rosterLoaded = true
        pump()
      }
      is DurableEvent.Switched -> {
        val wait = switching ?: return
        switching = null
        cancelWatchdog()
        beginTurn(wait)
      }
      is DurableEvent.Submitted -> {
        val run = running ?: return
        if (run.requestId != event.requestId) return
        run.submitted = true
        refreshOngoing()
      }
      is DurableEvent.Settled -> {
        val run = running ?: return
        if (run.requestId == event.requestId) finish(JobStatus.DONE, "")
      }
      is DurableEvent.Failure -> {
        val run = running ?: return
        // A rejected send surfaces as a bridge `error` with no operation. Errors from other layers
        // (catalog, MCP) during a live turn are not this run's outcome.
        if (!run.submitted && (event.operation == null || event.operation == "send")) {
          finish(JobStatus.FAILED, event.message.ifBlank { "The send failed." })
        }
      }
      is DurableEvent.ApprovalAsk -> {
        val card = event.state.card ?: return
        if (RuntimeOwner.uiVisible) return
        JobNotifications.approval(context, card, running?.job?.name.orEmpty())
      }
      is DurableEvent.ApprovalSettled -> JobNotifications.dismissApproval(context, event.requestId)
      is DurableEvent.HumanAsk -> {
        val card = event.state.card ?: return
        if (RuntimeOwner.uiVisible) return
        JobNotifications.needsYou(context, card, running?.job?.name.orEmpty())
      }
      is DurableEvent.HumanSettled -> JobNotifications.dismissNeedsYou(context, event.requestId)
      else -> Unit
    }
  }

  private fun refreshAlarm() {
    if (!AlwaysOn.isEnabled(context)) {
      JobAlarms.cancel(context)
      return
    }
    JobAlarms.schedule(context, JobAlarms.nextDue(context))
  }

  private fun refreshOngoing() {
    val text = summary()
    if (text == lastOngoingText) return
    lastOngoingText = text
    onOngoing(text)
  }

  /** The one line under the ongoing notification's title. */
  private fun summary(): String {
    running?.let { return "Running · ${it.job.name}" }
    switching?.let { return "Starting · ${it.pending.job.name}" }
    val jobs = store.list().filter { it.enabled && it.isRunnable }
    if (jobs.isEmpty()) return "On · no jobs scheduled"
    val now = System.currentTimeMillis()
    val next = jobs.mapNotNull { it.nextDue(now) }.minOrNull()
    val suffix = if (next == null) "no next run" else "next ${JobSchedule.nextLabel(next, now)}"
    return "On · ${jobs.size} job${if (jobs.size == 1) "" else "s"} · $suffix"
  }

  private fun notifyIdle() {
    if (idleNotified) return
    idleNotified = true
    onIdle()
  }

  private fun notifyIdleReset() {
    idleNotified = false
  }

  private fun scheduleWatchdog(timeoutMs: Long, action: () -> Unit) {
    cancelWatchdog()
    val runnable = Runnable {
      watchdog = null
      action()
    }
    watchdog = runnable
    main.postDelayed(runnable, timeoutMs)
  }

  private fun cancelWatchdog() {
    watchdog?.let { main.removeCallbacks(it) }
    watchdog = null
  }

  private fun acquireWakeLock() {
    if (wakeLock?.isHeld == true) return
    val power = context.getSystemService(PowerManager::class.java) ?: return
    wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "pi:job").apply {
      setReferenceCounted(false)
      runCatching { acquire(RUN_TIMEOUT_MILLIS) }
    }
  }

  private fun releaseWakeLock() {
    wakeLock?.let { lock -> if (lock.isHeld) runCatching { lock.release() } }
    wakeLock = null
  }

  private data class Pending(val job: PiJob, val manual: Boolean)

  private data class Switching(
    val pending: Pending,
    val bot: BotRow,
    val previousConversation: Long?,
    val startedAt: Long,
  )

  private class Running(
    val job: PiJob,
    val bot: BotRow,
    val requestId: String,
    val startedAt: Long,
    val manual: Boolean,
    val previousConversation: Long?,
  ) {
    /** The runtime admitted the submission; before this a failure is the send, after it is the run. */
    var submitted: Boolean = false
  }

  companion object {
    private const val OWNER = "jobs"
    private const val TICK_MILLIS = 30_000L
    private const val TURN_BUSY_RETRY_MILLIS = 5_000L
    private const val SWITCH_TIMEOUT_MILLIS = 30_000L
    private const val RUN_TIMEOUT_MILLIS = 45 * 60_000L
    private const val DEFAULT_EFFORT = "Medium"
  }
}
