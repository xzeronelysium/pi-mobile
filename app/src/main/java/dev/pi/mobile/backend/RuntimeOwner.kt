package dev.pi.mobile.backend

import android.content.Context
import android.os.Handler
import android.os.Looper
import dev.pi.mobile.chat.DurableEvent
import java.io.File

/**
 * The one durable runtime this process owns.
 *
 * Pi Durable is a single runtime: one WebView, one database connection, one active conversation. The
 * app used to own it from [dev.pi.mobile.MainActivity], which meant closing the screen closed the
 * agent. The always-on service owns it instead, and the Activity attaches to the same instance — so
 * a job can run while the app is closed, and opening the app resumes the conversation that runtime
 * is already reading instead of opening a second one.
 *
 * Fan-out is by explicit attachment, never a broadcast: a listener removed in `onDestroy` receives
 * nothing afterwards, which is what makes the Activity's epoch guard a backstop rather than the
 * only thing standing between a late frame and a dead screen. The state below (ready, busy, the open
 * conversation) is read live by the job daemon and replayed to a screen that attaches late, so both
 * surfaces always agree about what the runtime is doing.
 *
 * Owned on the main thread, like the WebView it wraps.
 */
object RuntimeOwner {
  private val main = Handler(Looper.getMainLooper())

  /** The Activity (or any screen) attached to this runtime, keyed by the object that owns it. */
  private val clients = LinkedHashMap<Any, (DurableEvent) -> Unit>()

  /** Process-wide listeners (the job daemon). They do not keep the runtime alive by themselves. */
  private val observers = LinkedHashSet<(DurableEvent) -> Unit>()

  private var runtime: DurableRuntime? = null
  private var workspace: File? = null

  /**
   * Bumped for every runtime instance. A frame from a runtime this process has replaced is dropped,
   * never applied to a screen that is already looking at the new one.
   */
  private var generation = 0L

  /** Dispatched to a screen that attaches after the runtime is already up. */
  private var readyEvent: DurableEvent.Ready? = null
  /**
   * The cards a run is blocked on, if any. A screen that attaches late — the app opened from an
   * approval notification, say — must see the card the runtime is already waiting on, or the run
   * looks stuck with nothing to answer.
   */
  private var pendingApproval: DurableEvent.ApprovalAsk? = null
  private var pendingHuman: DurableEvent.HumanAsk? = null

  @Volatile
  var isReady: Boolean = false
    private set

  /** True from `submitted` until `settled`/`failure`: the runtime refuses a second send. */
  @Volatile
  var turnActive: Boolean = false
    private set

  /** The conversation the runtime is reading; what a job restores after it borrows the runtime. */
  @Volatile
  var activeConversationId: Long? = null
    private set

  /** True while a screen is actually in front of the person (set by the Activity's onStart/onStop). */
  @Volatile
  var uiVisible: Boolean = false
    private set

  /** Set by the always-on service: it, not the last screen, decides when the runtime is released. */
  @Volatile
  var serviceHosted: Boolean = false

  val current: DurableRuntime?
    get() = runtime

  /** True when a screen is attached, whether or not it is visible. */
  val hasScreen: Boolean
    get() = clients.isNotEmpty()

  /** The state above, under the names the job daemon and the service read. */
  val isUiVisible: Boolean get() = uiVisible
  val isTurnActive: Boolean get() = turnActive
  val currentConversationId: Long? get() = activeConversationId

  /**
   * Ensure a runtime exists for [root], creating it when there is none (or when the workspace
   * changed), and hand it to [client] for frames.
   *
   * A changed workspace is a different database and a different session store, so the old runtime is
   * closed rather than reused. The new one sends a fresh `ready`, and the caller has already cleared
   * the state that belonged to the workspace being left.
   */
  fun open(
    context: Context,
    root: File,
    resume: Long?,
    client: Any,
    listener: (DurableEvent) -> Unit,
  ): DurableRuntime {
    clients[client] = listener
    val current = runtime
    if (current != null && sameWorkspace(workspace, root)) {
      // The runtime already answered `ready` before this screen existed. Replay the frame that
      // makes it request history, catalogs and the roster, rather than leaving it blank.
      replay(client, listener)
      return current
    }
    val previous = current
    val gen = ++generation
    resetTransient()
    val next = DurableRuntime(context, root, resume) { event ->
      // Bridge frames arrive on the main thread already; posting keeps that contract local and
      // lets this function be called from anywhere.
      main.post { if (gen == generation) dispatch(event) }
    }
    runtime = next
    workspace = root
    next.start()
    // Closing after the new one starts keeps its database lock from overlapping the old one longer
    // than the teardown itself needs.
    previous?.close()
    return next
  }

  /** Start the runtime for the background service, with no screen attached. */
  fun ensure(context: Context, root: File, resume: Long?): DurableRuntime {
    runtime?.let { current -> if (sameWorkspace(workspace, root)) return current }
    val previous = runtime
    val gen = ++generation
    resetTransient()
    val next = DurableRuntime(context, root, resume) { event ->
      main.post { if (gen == generation) dispatch(event) }
    }
    runtime = next
    workspace = root
    next.start()
    previous?.close()
    return next
  }

  /** Deliver the state a late listener missed: the ready frame, then any card still held. */
  private fun replay(client: Any, listener: (DurableEvent) -> Unit) {
    main.post {
      if (clients[client] !== listener) return@post
      readyEvent?.let(listener)
      pendingApproval?.let(listener)
      pendingHuman?.let(listener)
    }
  }

  fun detach(client: Any) {
    clients.remove(client)
    // With no screen and no service holding it, the runtime would be an invisible WebView doing
    // nothing. The service sets [serviceHosted] before this can happen while always-on is on.
    if (clients.isEmpty() && !serviceHosted) close()
  }

  /** Attach a process-wide observer (the job daemon), replaying `ready` if the runtime is already up. */
  fun observe(observer: (DurableEvent) -> Unit) {
    observers.add(observer)
    readyEvent?.let { event -> main.post { if (observers.contains(observer)) observer(event) } }
  }

  fun unobserve(observer: (DurableEvent) -> Unit) {
    observers.remove(observer)
  }

  fun setUiVisible(visible: Boolean) {
    uiVisible = visible
  }

  /** Release the runtime and every attachment; the next `open`/`ensure` starts a fresh one. */
  fun close() {
    generation++
    clients.clear()
    resetTransient()
    runtime?.close()
    runtime = null
    workspace = null
  }

  private fun resetTransient() {
    isReady = false
    turnActive = false
    activeConversationId = null
    readyEvent = null
    pendingApproval = null
    pendingHuman = null
  }

  private fun dispatch(event: DurableEvent) {
    when (event) {
      is DurableEvent.Ready -> {
        isReady = true
        readyEvent = event
        event.conversationId?.let { activeConversationId = it }
      }
      is DurableEvent.Switched -> event.id.toLongOrNull()?.let { activeConversationId = it }
      is DurableEvent.Submitted -> turnActive = true
      is DurableEvent.Settled, is DurableEvent.Failure -> turnActive = false
      is DurableEvent.ApprovalAsk -> pendingApproval = event
      is DurableEvent.ApprovalSettled ->
        if (pendingApproval?.state?.card?.requestId == event.requestId) pendingApproval = null
      is DurableEvent.HumanAsk -> pendingHuman = event
      is DurableEvent.HumanSettled ->
        if (pendingHuman?.state?.card?.requestId == event.requestId) pendingHuman = null
      else -> Unit
    }
    for (listener in clients.values.toList()) {
      runCatching { listener(event) }
    }
    for (observer in observers.toList()) {
      runCatching { observer(event) }
    }
  }

  private fun sameWorkspace(a: File?, b: File): Boolean =
    a != null && a.canonicalPath == b.canonicalPath
}
