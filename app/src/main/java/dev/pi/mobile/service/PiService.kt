package dev.pi.mobile.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.util.Log
import dev.pi.mobile.backend.RuntimeOwner
import dev.pi.mobile.backend.WorkspaceIdentity
import dev.pi.mobile.backend.workspaceBinding
import dev.pi.mobile.chat.DurableEvent
import dev.pi.mobile.chat.activeSessionStore
import dev.pi.mobile.jobs.AlwaysOn
import dev.pi.mobile.jobs.JobAlarms
import dev.pi.mobile.jobs.JobDaemon

/**
 * The always-on host: one foreground service that owns the runtime with the screen off.
 *
 * It does three things and nothing else. It keeps the process (and therefore the WebView runtime)
 * alive under a persistent notification; it owns the [JobDaemon] that runs scheduled turns; and it
 * is the place a notification's Allow/Deny or a clock alarm can land when no screen exists.
 *
 * The service never opens a second runtime. If the Activity already owns one, it joins that; if it
 * is the first thing to wake, it opens the runtime for the bound workspace and the Activity later
 * attaches to the same instance ([RuntimeOwner] is the single owner either way).
 *
 * `START_STICKY` is deliberate: a service that Android reclaims should come back and tick again.
 * The notification permission is not required for it to run, but it is required for the person to
 * see it; the Jobs screen asks for it when always-on is turned on.
 */
class PiService : Service() {
  private var daemon: JobDaemon? = null
  private var openedRuntime = false
  private var stopping = false

  private val listener: (DurableEvent) -> Unit = { event ->
    // The daemon drives the work; the service only needs the frame that says the runtime is usable
    // so the ongoing line moves off "starting" without waiting for the next tick.
    if (event is DurableEvent.Ready) daemon?.refresh()
  }

  override fun onCreate() {
    super.onCreate()
    RuntimeOwner.serviceHosted = true
    JobNotifications.ensureChannels(this)
    startForeground(JobNotifications.ONGOING_ID, JobNotifications.ongoing(this, "On · starting"))
    daemon = JobDaemon(
      context = this,
      onOngoing = { text -> JobNotifications.updateOngoing(this, text) },
      onIdle = { stopAfterManualRunIfDone() },
    ).also { it.start() }
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    when (val action = intent?.action) {
      ACTION_STOP -> {
        stopEverything()
        return START_NOT_STICKY
      }
      ACTION_APPROVAL -> {
        val requestId = intent.getStringExtra(EXTRA_REQUEST_ID)
        if (!requestId.isNullOrBlank()) {
          RuntimeOwner.current?.answerApproval(
            requestId,
            intent.getBooleanExtra(EXTRA_APPROVED, false),
          )
          JobNotifications.dismissApproval(this, requestId)
        }
        // Answering a card must not leave a service running only to have answered it.
        if (!AlwaysOn.isEnabled(this) && !RuntimeOwner.uiVisible && daemon?.isIdle != false) {
          stopSelf()
        }
        // Answering a card is not an idle command: the service stays as sticky as it was.
        return START_STICKY
      }
      ACTION_RUN_JOB -> {
        ensureRuntime()
        intent.getStringExtra(EXTRA_JOB_ID)?.let { daemon?.runNow(it) }
        daemon?.refresh()
      }
      ACTION_REFRESH -> {
        if (AlwaysOn.isEnabled(this)) ensureRuntime()
        daemon?.refresh()
      }
      else -> {
        if (!AlwaysOn.isEnabled(this) && RuntimeOwner.current == null) {
          // Started by a stale alarm or a system restart after always-on was turned off: nothing to do.
          stopSelf()
          return START_NOT_STICKY
        }
        ensureRuntime()
        daemon?.tick(action ?: "restart")
      }
    }
    return START_STICKY
  }

  override fun onDestroy() {
    stopping = true
    daemon?.stop("the service stopped")
    daemon = null
    RuntimeOwner.unobserve(listener)
    RuntimeOwner.serviceHosted = false
    // A runtime with no screen and no always-on is nobody's: close it. A screen that is still
    // attached owns it now, even when it is paused, and its own onDestroy decides.
    if (!AlwaysOn.isEnabled(this) && !RuntimeOwner.hasScreen && !RuntimeOwner.isTurnActive) {
      RuntimeOwner.close()
    }
    super.onDestroy()
  }

  override fun onBind(intent: Intent?): IBinder? = null

  /**
   * Open the runtime for the bound workspace, with the conversation the person last read.
   *
   * The service resolves the workspace from the same preference the Activity uses, so a folder
   * bound in the app is the folder scheduled jobs run in. The resume id is scoped to that
   * workspace's database by the runtime itself.
   */
  private fun ensureRuntime() {
    if (RuntimeOwner.current != null) {
      RuntimeOwner.observe(listener)
      return
    }
    val resolved = workspaceBinding(this).resolve()
    val resume = activeSessionStore(this).recorded(WorkspaceIdentity.key(resolved.root.path))
    openedRuntime = true
    RuntimeOwner.ensure(this, resolved.root, resume)
    // The service watches the runtime; it is not a screen. Registering it as a client would make
    // `hasScreen` true forever and a scheduled job would never hand the conversation back.
    RuntimeOwner.observe(listener)
  }

  /**
   * A manual "Run now" with always-on off starts this service only for the length of the run. When
   * the daemon reports it has nothing left, the service takes its notification away again.
   */
  private fun stopAfterManualRunIfDone() {
    if (stopping) return
    if (AlwaysOn.isEnabled(this)) return
    if (daemon?.isIdle == false) return
    stopForegroundLegacy()
    stopSelf()
  }

  private fun stopEverything() {
    stopping = true
    AlwaysOn.setEnabled(this, false)
    daemon?.stop("you turned it off")
    daemon = null
    JobAlarms.cancel(this)
    RuntimeOwner.unobserve(listener)
    RuntimeOwner.serviceHosted = false
    if (!RuntimeOwner.hasScreen) RuntimeOwner.close()
    stopForegroundLegacy()
    stopSelf()
  }

  @Suppress("DEPRECATION")
  private fun stopForegroundLegacy() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
      stopForeground(STOP_FOREGROUND_REMOVE)
    } else {
      stopForeground(true)
    }
  }

  companion object {

    const val ACTION_START = "dev.pi.mobile.jobs.START"
    const val ACTION_STOP = "dev.pi.mobile.jobs.STOP"
    const val ACTION_REFRESH = "dev.pi.mobile.jobs.REFRESH"
    const val ACTION_RUN_JOB = "dev.pi.mobile.jobs.RUN"
    const val ACTION_APPROVAL = "dev.pi.mobile.jobs.APPROVAL"

    const val EXTRA_JOB_ID = "jobId"
    const val EXTRA_JOB_NAME = "jobName"
    const val EXTRA_REQUEST_ID = "requestId"
    const val EXTRA_APPROVED = "approved"

    fun intent(context: Context, action: String): Intent =
      Intent(context, PiService::class.java).setAction(action)

    /** Start (or nudge) the foreground service. Safe from the Activity, a receiver or a tap. */
    fun start(context: Context) {
      val intent = intent(context, ACTION_START)
      try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
          context.startForegroundService(intent)
        } else {
          context.startService(intent)
        }
      } catch (error: Exception) {
        // Background starts are restricted on Android 12+. A boot receiver or an exact alarm is
        // exempt; a refused start is logged rather than crashing the caller's broadcast.
        Log.println(Log.WARN, "PiJobs", "service.start refused ${error.javaClass.simpleName}")
      }
    }

    fun refresh(context: Context) {
      if (!AlwaysOn.isEnabled(context)) return
      start(context)
    }

    fun runJob(context: Context, jobId: String) {
      try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
          context.startForegroundService(
            intent(context, ACTION_RUN_JOB).putExtra(EXTRA_JOB_ID, jobId),
          )
        } else {
          context.startService(intent(context, ACTION_RUN_JOB).putExtra(EXTRA_JOB_ID, jobId))
        }
      } catch (error: Exception) {
        Log.println(Log.WARN, "PiJobs", "service.run refused ${error.javaClass.simpleName}")
      }
    }

    /**
     * Turn always-on off, including the runtime's own release when no screen is attached. The
     * service is the one that writes the stopped run into the job's history, so this asks it rather
     * than only flipping the preference.
     */
    fun stop(context: Context) {
      AlwaysOn.setEnabled(context, false)
      JobAlarms.cancel(context)
      try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
          context.startForegroundService(intent(context, ACTION_STOP))
        } else {
          context.startService(intent(context, ACTION_STOP))
        }
      } catch (error: Exception) {
        Log.println(Log.WARN, "PiJobs", "service.stop refused ${error.javaClass.simpleName}")
      }
    }
  }
}
