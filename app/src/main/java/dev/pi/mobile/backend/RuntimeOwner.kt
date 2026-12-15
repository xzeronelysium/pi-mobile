package dev.pi.mobile.backend

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import dev.pi.mobile.chat.DurableEvent
import dev.pi.mobile.chat.ActiveTurns
import java.io.File

/**
 * The one durable runtime this process owns.
 *
 * Pi Durable is a single runtime: one WebView, one database connection, one conversation being read. The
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
 * The host delivers every frame on the main thread, so every entry point here is main-thread only.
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

  /** Admitted or preparing requests, tracked independently for each conversation. */
  private val activeTurns = ActiveTurns()

  /**
   * The cards a run is blocked on. A screen that attaches late — the app opened from an approval
   * notification, say — must see the card the runtime is already waiting on, or the run looks stuck
   * with nothing to answer.
   */
  private val pendingApprovals = linkedMapOf<String, DurableEvent.ApprovalAsk>()
  private val pendingHumans = linkedMapOf<String, DurableEvent.HumanAsk>()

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

  /** True once the current runtime has opened its harness and can answer calls. */
  val isReady: Boolean
    get() = readyEvent != null

  /** True while a turn is in flight, whoever started it. */
  val turnActive: Boolean
    get() = activeTurns.any

  fun isConversationActive(id: Long?): Boolean = activeTurns.contains(id)

  /** Reserve immediately, before the asynchronous admission event arrives. */
  fun markTurnStarting(requestId: String, conversationId: Long?) = activeTurns.start(requestId, conversationId)

  fun cancelTurnStarting(requestId: String) = activeTurns.finish(requestId)

  /** True when a screen is attached, whether or not it is visible. */
  val hasScreen: Boolean
    get() = clients.isNotEmpty()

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
    advancedTools: Boolean,
  ): DurableRuntime {
    clients[client] = listener
    val current = runtime
    if (current != null && sameWorkspace(workspace, root)) {
      replay(client, listener)
      return current
    }
    val next = create(context, root, resume, advancedTools)
    // Closing after the new one starts keeps its database lock from overlapping the old one longer
    // than the teardown itself needs.
    current?.close()
    return next
  }

  /** Start the runtime for the background service, with no screen attached. */
  fun ensure(context: Context, root: File, resume: Long?, advancedTools: Boolean): DurableRuntime {
    runtime?.let { current -> if (sameWorkspace(workspace, root)) return current }
    val previous = runtime
    val next = create(context, root, resume, advancedTools)
    previous?.close()
    return next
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
    readyEvent?.let { event ->
      main.post { if (observers.contains(observer)) observer(event) }
    }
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
    reset()
    runtime?.close()
    runtime = null
    workspace = null
  }

  /** One runtime, one generation, one workspace: the only place a [DurableRuntime] is constructed. */
  private fun create(context: Context, root: File, resume: Long?, advancedTools: Boolean): DurableRuntime {
    val gen = ++generation
    reset()
    val app = context.applicationContext
    val next = DurableRuntime(app, root, resume, advancedTools = advancedTools) { event ->
      // The host's bridge posts every frame to the main thread already; the generation check is
      // what keeps a frame from a runtime this process has replaced out of the current surface.
      if (gen == generation) dispatch(event)
    }
    runtime = next
    workspace = root
    next.start()
    return next
  }

  /** Deliver the state a late listener missed: the ready frame, then any card still held. */
  private fun replay(client: Any, listener: (DurableEvent) -> Unit) {
    main.post {
      if (clients[client] !== listener) return@post
      readyEvent?.let { listener(it.copy(conversationId = activeConversationId ?: it.conversationId)) }
      pendingApprovals.values.forEach(listener)
      pendingHumans.values.forEach(listener)
    }
  }

  private fun reset() {
    readyEvent = null
    activeTurns.clear()
    pendingApprovals.clear()
    pendingHumans.clear()
    activeConversationId = null
  }

  private fun dispatch(event: DurableEvent) {
    when (event) {
      is DurableEvent.Ready -> {
        readyEvent = event
        event.conversationId?.let { activeConversationId = it }
      }
      is DurableEvent.Switched -> event.id.toLongOrNull()?.let { activeConversationId = it }
      is DurableEvent.Submitted -> activeTurns.start(event.requestId, event.conversationId ?: activeConversationId)
      is DurableEvent.Settled -> activeTurns.finish(event.requestId)
      // A failed send never settles; clearing here is what keeps the composer usable after the
      // provider refused the call. Other failures (catalog, MCP) leave a live turn alone.
      is DurableEvent.Failure ->
        if (event.operation == "send") activeTurns.finish(event.requestId)
      is DurableEvent.ApprovalAsk -> event.state.card?.requestId?.let { pendingApprovals[it] = event }
      is DurableEvent.ApprovalSettled -> pendingApprovals.remove(event.requestId)
      is DurableEvent.HumanAsk -> event.state.card?.requestId?.let { pendingHumans[it] = event }
      is DurableEvent.HumanSettled -> pendingHumans.remove(event.requestId)
      else -> Unit
    }
    for (listener in clients.values.toList()) {
      deliver(listener, event)
    }
    for (observer in observers.toList()) {
      deliver(observer, event)
    }
  }

  /** One bad reader must not starve the others, and it must not fail silently either. */
  private fun deliver(listener: (DurableEvent) -> Unit, event: DurableEvent) {
    try {
      listener(event)
    } catch (error: Exception) {
      Log.println(
        Log.WARN,
        ConsoleRedaction.TAG,
        "runtime.owner ${event.javaClass.simpleName} failed ${error.javaClass.simpleName}: ${error.message}",
      )
    }
  }

  private fun sameWorkspace(a: File?, b: File): Boolean =
    a != null && a.canonicalPath == b.canonicalPath
}
