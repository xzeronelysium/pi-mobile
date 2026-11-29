package dev.pi.mobile.backend

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.http.SslError
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.Closeable
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONArray
import org.json.JSONObject

/**
 * The browser the agent drives: one headless `WebView` of its own, behind the bridge.
 *
 * The app also ships Lightpanda as a second engine (`NativeLightpanda`), which runs a whole
 * session in one process. The WebView is the one that keeps a page open between calls, needs no
 * extra binary, and renders real sites with real scripts, TLS and cookies. Which engine a bot uses
 * is a choice of tool family, not a difference in capability: `browser_*` here, `web_*` there.
 *
 * This WebView is deliberately NOT the runtime's:
 *  - no `AndroidNative` bridge is installed, so page JavaScript cannot call the app at all;
 *  - file and content access are off, so `file://` and `content://` URLs are not readable;
 *  - only http(s) navigations are followed, so a page cannot launch an intent, a dialer or a store;
 *  - one instance, one page, reused across calls, which is what makes open → read → click a session
 *    instead of three unrelated fetches.
 *
 * Every operation that touches the page blocks the caller (the host's io worker), marshals to the
 * main thread, and runs one at a time: the WebView is only ever touched there, and a model that
 * issues several tool calls in one round cannot have them interleave on the one page. A call that
 * outlives its deadline returns a timed-out result rather than hanging the tool round.
 */
internal class NativeBrowserHost(
  private val context: Context,
  /** The host's path router: screenshot output is confined exactly like a file write. */
  private val io: NativeIoRouter,
  private val log: (String) -> Unit = {},
) : Closeable {
  private val main = Handler(Looper.getMainLooper())
  @Volatile private var webView: WebView? = null
  @Volatile private var closed = false

  /**
   * One navigation in flight: the latch that releases the caller, and what the page reported.
   *
   * [finished] is also the abandon flag — set when the call has already answered, so a main-thread
   * turn that starts late knows not to load anything.
   */
  private class Navigation {
    val latch = CountDownLatch(1)
    val finished = AtomicBoolean(false)
    @Volatile var url: String = ""
    @Volatile var title: String = ""
    @Volatile var status: Int = 0
    @Volatile var error: String? = null
  }

  private val navigation = AtomicReference<Navigation?>(null)
  /**
   * A load this host did not start — a click, a form submit, a redirect. A tool result that returned
   * before it landed would let a model read the page it just left and conclude nothing happened, so
   * `act` waits for one that starts, and gives up quickly when none does.
   */
  private val followed = AtomicReference<Navigation?>(null)
  @Volatile private var currentUrl: String = ""
  @Volatile private var currentTitle: String = ""
  /** The WebView's own load progress (0–100): the signal that a load is in flight right now. */
  @Volatile private var progress: Int = 100
  /**
   * The back/forward-list index a `back`/`forward` call is travelling to, or -1 when the call is
   * not a history navigation. A page being left can finish loading after the call started, and its
   * `onPageFinished` must not be reported as the page the reader landed on. Written on the main
   * thread together with the navigation it belongs to, before the history step runs.
   */
  @Volatile private var expectedIndex: Int = -1
  /**
   * One page, so one call at a time.
   *
   * The bridge dispatches every `browser.*` call on its own worker thread, and a model routinely
   * issues several tool calls in one round. They all share this one WebView and its navigation
   * tracker, so without this lock a read could evaluate while a click was navigating, and two
   * clicks could consume each other's `followed` navigation — one call reporting the page the other
   * landed on, or reporting "still on the page" because a sibling had already claimed the finish.
   * Serialising here gives the same guarantee a person has with a browser window: one interaction
   * completes before the next begins. Callers still time out individually.
   */
  private val pageLock = Any()
  /** Run one public operation with the page held, releasing it however the operation ends. */
  private fun <T> withPage(block: () -> T): T = synchronized(pageLock, block)

  // ---------------------------------------------------------------------------------------------
  // Operations. Each returns the JSON shape the runtime tool turns into model content.
  // ---------------------------------------------------------------------------------------------

  /** Navigate and wait for the main frame to finish. */
  fun open(url: String, timeoutMs: Long): JSONObject = withPage { openLocked(url, timeoutMs) }

  private fun openLocked(url: String, timeoutMs: Long): JSONObject {
    val target = url.trim()
    if (target.isEmpty()) return error("invalid", "url is required")
    // The tool already refuses a scheme other than http(s); this keeps the two checks agreeing on
    // case, so `HTTPS://…` is opened rather than refused by the host after the tool accepted it.
    val scheme = target.substringBefore(':').lowercase()
    if (scheme != "http" && scheme != "https") {
      return error("invalid_url", "Only http and https URLs can be opened, not ${target.substringBefore(':')}")
    }
    if (closed) return error("closed", "The browser is closed")
    val pending = Navigation()
    // The pending navigation is registered on the main thread, immediately before the load it
    // describes: `onPageFinished` can then never match a navigation this call has not asked for.
    main.post {
      if (pending.finished.get()) return@post
      val view = ensureView()
      if (view == null) {
        fail(pending, "The browser is closed")
        return@post
      }
      expectedIndex = -1
      navigation.set(pending)
      runCatching { view.loadUrl(target) }.onFailure { fail(pending, "Could not start the navigation: ${it.message}") }
    }
    if (!pending.latch.await(timeoutMs, TimeUnit.MILLISECONDS)) {
      // Answer before the page does, and make sure a late main-thread turn cannot start the load.
      pending.finished.set(true)
      navigation.compareAndSet(pending, null)
      return error("timeout", "The page did not finish loading within ${timeoutMs}ms").put("url", pending.url)
    }
    navigation.compareAndSet(pending, null)
    pending.error?.let { return error("navigation_failed", it).put("url", pending.url) }
    currentUrl = pending.url
    currentTitle = pending.title
    return JSONObject().put("ok", true).put("url", currentUrl).put("title", currentTitle)
      .putOpt("status", pending.status.takeIf { it > 0 })
  }

  /** The page as text, optionally scoped to one CSS selector. */
  fun read(selector: String?, maxBytes: Int): JSONObject = withPage {
    val result = evaluate(READ_SCRIPT, listOf(selector?.let { JSONObject.quote(it) } ?: "null"), READ_TIMEOUT_MS)
    if (result.optBoolean("ok")) clipText(result, maxBytes) else result
  }

  /** The page's links, in document order. */
  fun links(limit: Int): JSONObject = withPage {
    evaluate(LINKS_SCRIPT, listOf(limit.coerceIn(1, MAX_LINKS).toString()), READ_TIMEOUT_MS)
  }

  /** One page action: click, fill, press, scroll. */
  fun act(action: String, selector: String?, value: String?, key: String?, timeoutMs: Long): JSONObject =
    withPage { actLocked(action, selector, value, key, timeoutMs) }

  private fun actLocked(action: String, selector: String?, value: String?, key: String?, timeoutMs: Long): JSONObject {
    val quotedSelector = selector?.let { JSONObject.quote(it) } ?: "null"
    val started = System.currentTimeMillis()
    // A load left over from an earlier call is not this action's navigation.
    followed.set(null)
    // `currentUrl` is maintained on the main thread; reading the WebView itself from this worker
    // thread is not allowed and would throw before the action even ran.
    val before = currentUrl
    val result = when (action) {
      "click" -> click(quotedSelector, timeoutMs)
      "fill" -> evaluate(FILL_SCRIPT, listOf(quotedSelector, JSONObject.quote(value ?: "")), timeoutMs)
      "press" -> press(key, quotedSelector, timeoutMs)
      "scroll" -> evaluate(SCROLL_SCRIPT, listOf(value?.toIntOrNull()?.toString() ?: "0"), timeoutMs)
      else -> return error("invalid_action", "Unknown browser action: $action")
    }
    if (!result.optBoolean("ok")) return result
    // Only an action that can navigate waits: fill and scroll never replace the document.
    if (action != "click" && action != "press") return result
    // An action can navigate. Wait for a load it started so the caller reads the new page, not the
    // one it just left; a click that only toggled something costs at most the grace window.
    //
    // A link or a form submit is expected to navigate, and `onPageStarted` only fires once the
    // response has committed — a server that takes a second to answer would answer inside the
    // short window and be reported as "still on the page" while the POST had in fact gone through.
    // An expected navigation waits longer; an ambiguous one (a button that may only toggle a menu)
    // keeps the short window.
    val expected = result.optBoolean("navigates") || result.optBoolean("submitted")
    val grace = if (expected) {
      timeoutMs.coerceIn(ACT_NAVIGATION_GRACE_MS, EXPECTED_NAVIGATION_GRACE_MS)
    } else {
      ACT_NAVIGATION_GRACE_MS
    }
    val landed = followUp(started, grace, timeoutMs, before)
    if (landed != null) {
      return result.put("navigation", JSONObject().put("url", landed.url).put("title", landed.title))
    }
    return result
  }

  /**
   * Scroll an element into view and measure where a finger would land.
   *
   * `scrollIntoView` moves the visual viewport asynchronously, so the measurement is taken after it
   * settles: a rect read in the same task is one scroll behind, and a tap built from it lands on
   * whatever used to be at that point.
   */
  private fun locate(quotedSelector: String, timeoutMs: Long): JSONObject {
    val scrolled = evaluate(SCROLL_INTO_VIEW_SCRIPT, listOf(quotedSelector), timeoutMs)
    if (!scrolled.optBoolean("ok")) return scrolled
    Thread.sleep(SCROLL_SETTLE_MS)
    return evaluate(LOCATE_SCRIPT, listOf(quotedSelector), timeoutMs)
  }

  /**
   * Click one element as a person would: a real touch event at its centre.
   *
   * `element.click()` looks equivalent and is not. A script click carries no user activation, so
   * Chromium records the navigation it starts as a history entry the back button refuses to visit —
   * the entry is listed, yet `canGoBack()` and `goBack()` act as if it were not there. That is what
   * made `browser_click` navigate while `browser_back` skipped straight over the page the click came
   * from. A tap dispatched by the embedder is trusted input: the navigation gets a normal history
   * entry, `back` returns to it, and the page's own handlers see a genuine gesture as well.
   *
   * A target another element covers (a cookie wall, a modal) is refused with what stands in the
   * way rather than script-clicked behind it: a person could not reach it either, and the model can
   * dismiss the overlay and retry.
   */
  private fun click(quotedSelector: String, timeoutMs: Long): JSONObject {
    val located = locate(quotedSelector, timeoutMs)
    if (!located.optBoolean("ok")) return located
    if (!located.optBoolean("visible", true)) return error("not_visible", "The element has no visible box on the page")
    if (!located.optBoolean("reachable")) {
      return error("covered", "A ${located.optString("coveredBy").ifBlank { "page element" }} covers the target; dismiss it and retry")
        .put("url", located.optString("url"))
    }
    if (!tap(located)) return error("tap_failed", "The page did not accept the tap")
    return JSONObject()
      .put("ok", true)
      .put("tag", located.optString("tag"))
      .put("text", located.optString("text"))
      .put("url", located.optString("url"))
      .put("navigates", located.optBoolean("submits") || located.optString("href").startsWith("http"))
  }

  /**
   * Dispatch one down/up pair at the point [located] describes.
   *
   * The page reports its own scale (`devicePixelRatio`, magnified by the visual viewport's pinch
   * scale), which is the factor Chromium divides the touch's device pixels by. It is not the
   * view-width-to-layout-width ratio: with `useWideViewPort` a page without a viewport meta lays out
   * at ~980 CSS px while only ~411 of them are on screen, so that ratio is the zoom-out factor, not
   * the input mapping. A rect is in layout pixels while the touch is measured from the visual
   * viewport's origin, so a panned viewport's offset is subtracted before scaling.
   *
   * Runs on the main thread because a WebView is only ever touched there, and the caller waits so
   * the tap's effects are ordered before the navigation check that follows.
   */
  private fun tap(located: JSONObject): Boolean {
    val xCss = located.optDouble("x", Double.NaN) - located.optDouble("ox", 0.0)
    val yCss = located.optDouble("y", Double.NaN) - located.optDouble("oy", 0.0)
    val ratio = located.optDouble("dpr", 0.0) * located.optDouble("scale", 1.0)
    if (!xCss.isFinite() || !yCss.isFinite() || !ratio.isFinite() || ratio <= 0.0) return false
    val done = CountDownLatch(1)
    val dispatched = AtomicBoolean(false)
    main.post {
      val view = webView
      if (view == null || view.width <= 0 || view.height <= 0) {
        done.countDown()
        return@post
      }
      val x = (xCss * ratio).toFloat().coerceIn(1f, view.width - 1f)
      val y = (yCss * ratio).toFloat().coerceIn(1f, view.height - 1f)
      val downAt = SystemClock.uptimeMillis()
      val down = MotionEvent.obtain(downAt, downAt, MotionEvent.ACTION_DOWN, x, y, 0).apply {
        source = InputDevice.SOURCE_TOUCHSCREEN
      }
      val accepted = runCatching { view.dispatchTouchEvent(down) }.getOrDefault(false)
      down.recycle()
      if (!accepted) {
        done.countDown()
        return@post
      }
      dispatched.set(true)
      // Chromium's gesture recogniser issues the click on the up, so the pair has to be separated by
      // a real interval; an immediate up can be folded into the down and produce no tap at all.
      main.postDelayed({
        val upAt = SystemClock.uptimeMillis()
        val up = MotionEvent.obtain(downAt, upAt, MotionEvent.ACTION_UP, x, y, 0).apply {
          source = InputDevice.SOURCE_TOUCHSCREEN
        }
        runCatching { view.dispatchTouchEvent(up) }
        up.recycle()
        done.countDown()
      }, TAP_DURATION_MS)
    }
    return done.await(TAP_TIMEOUT_MS, TimeUnit.MILLISECONDS) && dispatched.get()
  }

  /**
   * Send one key, and submit a form the way a person does.
   *
   * A synthetic key event cannot perform Enter's default action, so the page script finds the form
   * control that means "submit" and marks it. The host then taps that control exactly like [click]
   * — the same trusted-gesture reason: a script submit's history entry is one `back` cannot return
   * to. A hidden control has no point to tap, so the script submits it directly.
   */
  private fun press(key: String?, quotedSelector: String, timeoutMs: Long): JSONObject {
    val quotedKey = key?.let { JSONObject.quote(it) } ?: "null"
    val pressed = evaluate(PRESS_SCRIPT, listOf(quotedKey, quotedSelector), timeoutMs)
    if (!pressed.optBoolean("ok") || !pressed.optBoolean("submitted")) return pressed
    try {
      click(JSONObject.quote(SUBMIT_MARKER_QUERY), timeoutMs)
    } finally {
      runCatching { evaluate(CLEAR_SUBMIT_MARKER_SCRIPT, emptyList(), timeoutMs) }
    }
    return pressed
  }

  /**
   * Await the load an action started, if one started.
   *
   * `onPageStarted` records it; a page that merely re-rendered never does, so a click that did not
   * navigate costs only the short start window. Once a navigation has begun, its own finish is
   * bounded by the caller's timeout, not by that window.
   */
  private fun followUp(startedAt: Long, graceMs: Long, finishBudgetMs: Long, urlBefore: String): Navigation? {
    var pending = followed.get()
    var started = false
    var waited = 0L
    while (pending == null) {
      val elapsed = System.currentTimeMillis() - startedAt
      // An action that showed a load in flight keeps waiting for it; one that showed nothing costs
      // only the grace window, so a click that merely toggles a menu stays fast.
      if (elapsed >= (if (started) finishBudgetMs else graceMs)) break
      // The progress drop is the earliest honest sign that a load began; it covers a POST to the
      // same URL, where nothing about the URL changes when the form is submitted.
      if (progress < 100 || (urlBefore.isNotEmpty() && currentUrl != urlBefore)) started = true
      Thread.sleep(40)
      waited += 40
      pending = followed.get()
    }
    if (pending == null) return null
    val wait = if (started) finishBudgetMs - waited else graceMs
    pending.latch.await(wait.coerceAtLeast(1), TimeUnit.MILLISECONDS)
    followed.compareAndSet(pending, null)
    return if (pending.error == null && pending.finished.get()) pending else null
  }

  /** Navigate back or forward in this WebView's own history. */
  fun history(direction: String, timeoutMs: Long): JSONObject = withPage { historyLocked(direction, timeoutMs) }

  private fun historyLocked(direction: String, timeoutMs: Long): JSONObject {
    if (direction != "back" && direction != "forward") return error("invalid_action", "direction must be back or forward")
    if (closed) return error("closed", "The browser is closed")
    val pending = Navigation()
    main.post {
      if (pending.finished.get()) return@post
      val view = ensureView()
      if (view == null) {
        fail(pending, "The browser is closed")
        return@post
      }
      // The back/forward list is the authority: WebView refuses `canGoBack()` for an entry a
      // script-initiated navigation created, even while the list plainly holds it, but it can still
      // say whether the step itself is walkable. Deciding from both means a real entry is attempted
      // and an unreachable one is refused immediately instead of waiting out the whole timeout.
      val step = if (direction == "back") -1 else 1
      val list = view.copyBackForwardList()
      val target = list.currentIndex + step
      if (target < 0 || target >= list.size || !view.canGoBackOrForward(step)) {
        fail(pending, if (direction == "back") "No page to go back to" else "No page to go forward to")
        return@post
      }
      // Registered only now that the entry is known: `onPageFinished` for a page being left cannot
      // be mistaken for the page this call lands on.
      expectedIndex = target
      navigation.set(pending)
      view.goBackOrForward(step)
    }
    if (!pending.latch.await(timeoutMs, TimeUnit.MILLISECONDS)) {
      pending.finished.set(true)
      navigation.compareAndSet(pending, null)
      return error("timeout", "The navigation did not finish within ${timeoutMs}ms")
    }
    navigation.compareAndSet(pending, null)
    pending.error?.let { return error("navigation_failed", it) }
    currentUrl = pending.url
    currentTitle = pending.title
    return JSONObject().put("ok", true).put("url", currentUrl).put("title", currentTitle)
  }

  /** The viewport as a PNG, written through the host's path rules. */
  fun screenshot(path: String, timeoutMs: Long): JSONObject = withPage { screenshotLocked(path, timeoutMs) }

  private fun screenshotLocked(path: String, timeoutMs: Long): JSONObject {
    if (path.isBlank()) return error("invalid", "path is required")
    if (webView == null) return error("no_page", "Open a page first")
    val routed = runCatching { io.confine(path) }
      .getOrElse { return error("permission_denied", it.message ?: "Path is outside the workspace") }
    val file = File(routed.root, routed.path)
    val rendered = AtomicReference<Bitmap?>()
    val latch = CountDownLatch(1)
    main.post {
      try {
        val view = webView
        if (view != null) {
          val width = view.width.takeIf { it > 0 } ?: SCREENSHOT_WIDTH_PX
          val height = view.height.takeIf { it > 0 } ?: SCREENSHOT_HEIGHT_PX
          val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
          val canvas = Canvas(bitmap)
          // A page that paints nothing would come back transparent; white is what a reader expects.
          canvas.drawColor(Color.WHITE)
          view.draw(canvas)
          rendered.set(bitmap)
        }
      } catch (error: Throwable) {
        log("browser.screenshot failed: ${error.message}")
      } finally {
        latch.countDown()
      }
    }
    if (!latch.await(timeoutMs, TimeUnit.MILLISECONDS)) return error("timeout", "The screenshot did not render within ${timeoutMs}ms")
    val bitmap = rendered.get() ?: return error("render_failed", "The page could not be rendered to a bitmap")
    return try {
      file.parentFile?.mkdirs()
      file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
      JSONObject().put("ok", true).put("path", file.absolutePath)
        .put("width", bitmap.width).put("height", bitmap.height).put("bytes", file.length())
    } catch (failure: Exception) {
      error("write_failed", failure.message ?: "The screenshot could not be written")
    } finally {
      bitmap.recycle()
    }
  }

  /** Where the browser is, without touching the page. */
  fun state(): JSONObject = JSONObject()
    .put("ok", true)
    .put("url", currentUrl)
    .put("title", currentTitle)
    .put("open", webView != null)

  override fun close() {
    closed = true
    // A call blocked waiting for a navigation must not wait out its whole deadline on shutdown.
    navigation.getAndSet(null)?.let { it.latch.countDown() }
    followed.getAndSet(null)?.let { it.latch.countDown() }
    main.post {
      val view = webView ?: return@post
      webView = null
      runCatching { view.stopLoading() }
      runCatching { view.destroy() }
    }
  }

  // ---------------------------------------------------------------------------------------------
  // Plumbing
  // ---------------------------------------------------------------------------------------------

  /**
   * Run one script and return its object result.
   *
   * `evaluateJavascript` hands back the value JSON-encoded, so a script that returns an object comes
   * back as that object's JSON text inside a JSON string — one decode, and the object is usable.
   * `null` (a thrown script) is reported as `no_result`, never as an empty success.
   */
  private fun evaluate(template: String, arguments: List<String>, timeoutMs: Long): JSONObject {
    val script = format(template, arguments)
    val result = AtomicReference<JSONObject?>()
    val latch = CountDownLatch(1)
    main.post {
      val view = webView
      if (view == null) {
        result.set(error("no_page", "Open a page first"))
        latch.countDown()
        return@post
      }
      runCatching {
        view.evaluateJavascript(script) { raw ->
          result.set(decode(raw))
          latch.countDown()
        }
      }.onFailure {
        result.set(error("script_failed", it.message ?: "The page script could not run"))
        latch.countDown()
      }
    }
    if (!latch.await(timeoutMs, TimeUnit.MILLISECONDS)) return error("timeout", "The page did not answer within ${timeoutMs}ms")
    return result.get() ?: error("no_result", "The page returned nothing")
  }

  private fun decode(raw: String?): JSONObject {
    if (raw == null || raw == "null" || raw == "undefined") return error("no_result", "The page returned nothing")
    val value = runCatching { JSONArray("[$raw]").get(0) }.getOrNull()
    return when (value) {
      is JSONObject -> value
      is String -> runCatching { JSONObject(value) }.getOrElse { JSONObject().put("ok", true).put("value", value) }
      else -> JSONObject().put("ok", true).put("value", value?.toString() ?: "")
    }
  }

  @SuppressLint("SetJavaScriptEnabled")
  private fun ensureView(): WebView? {
    if (closed) return null
    webView?.let { return it }
    val view = WebView(context)
    view.settings.apply {
      javaScriptEnabled = true
      domStorageEnabled = true
      // The agent reads and types; it never needs the device's own file URLs or content providers.
      allowFileAccess = false
      allowContentAccess = false
      javaScriptCanOpenWindowsAutomatically = false
      setSupportMultipleWindows(false)
      mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
      cacheMode = WebSettings.LOAD_DEFAULT
      loadWithOverviewMode = false
      useWideViewPort = true
      builtInZoomControls = false
      displayZoomControls = false
    }
    // Software drawing is what makes an unattached WebView renderable: there is no window to
    // composite into, so the page is painted straight onto the bitmap the view is drawn into.
    view.setLayerType(View.LAYER_TYPE_SOFTWARE, null)
    view.alpha = 0f
    view.isClickable = false
    view.isFocusable = false
    view.webViewClient = Client()
    // Load progress is how an action tells "a navigation began" from "the page just re-rendered".
    view.webChromeClient = object : WebChromeClient() {
      override fun onProgressChanged(view: WebView, newProgress: Int) {
        progress = newProgress
      }
    }
    // A fixed viewport in device pixels: the page a phone would show, at a size it can lay out in
    // without a window. Set before the first load, because a later re-layout would discard the
    // page's own layout work.
    val metrics = context.resources.displayMetrics
    val width = (SCREENSHOT_WIDTH_DP * metrics.density).toInt().coerceAtLeast(1)
    val height = (SCREENSHOT_HEIGHT_DP * metrics.density).toInt().coerceAtLeast(1)
    view.measure(
      View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
      View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
    )
    view.layout(0, 0, width, height)
    webView = view
    return view
  }

  private fun fail(pending: Navigation, message: String) {
    pending.error = message
    if (pending.finished.compareAndSet(false, true)) pending.latch.countDown()
  }

  private inner class Client : WebViewClient() {
    override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
      // Only a load nobody asked this host for: a click, a submit, a redirect. `open` and `history`
      // already own their own Navigation, and must not have it replaced under them.
      if (navigation.get() != null) return
      followed.set(Navigation().also { it.url = url })
    }

    override fun onPageFinished(view: WebView, url: String) {
      currentUrl = url
      currentTitle = view.title.orEmpty()
      followed.get()?.let { pending ->
        pending.url = url
        pending.title = view.title.orEmpty()
        if (pending.finished.compareAndSet(false, true)) pending.latch.countDown()
      }
      val pending = navigation.get() ?: return
      // A back/forward call resolves only when the entry it targeted is the current one: the page
      // being left can finish loading after the call began, and reporting that finish would claim
      // the reader landed where they started.
      val expected = expectedIndex
      if (expected >= 0 && view.copyBackForwardList().currentIndex != expected) return
      pending.url = url
      pending.title = view.title.orEmpty()
      if (pending.finished.compareAndSet(false, true)) pending.latch.countDown()
    }

    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
      // Subresources fail all the time and do not make the page a failure; only the main frame does.
      if (!request.isForMainFrame) return
      log("browser.navigation failed: ${error.errorCode} ${error.description} ${request.url}")
      followed.get()?.let { pending ->
        pending.url = request.url.toString()
        fail(pending, "${error.description} (${error.errorCode})")
      }
      val pending = navigation.get() ?: return
      pending.url = request.url.toString()
      fail(pending, "${error.description} (${error.errorCode})")
    }

    override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
      if (!request.isForMainFrame) return
      navigation.get()?.status = response.statusCode
    }

    override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
      // Never continue past a broken certificate on the agent's behalf.
      log("browser.tls refused: ${error.primaryError} ${error.url}")
      handler.cancel()
    }

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
      // Only the web. A page that wants `intent://`, `tel:`, a store or a file gets nothing: the
      // browser is the agent's window, not a way to reach the rest of the device.
      val scheme = request.url.scheme?.lowercase() ?: return true
      if (scheme != "http" && scheme != "https") {
        log("browser.navigation blocked: $scheme ${request.url}")
        return true
      }
      return false
    }
  }

  companion object {
    /** The same ceiling the platform's own text truncation uses. */
    const val MAX_TEXT_BYTES = 50 * 1024
    const val MAX_LINKS = 200

    private const val READ_TIMEOUT_MS = 15_000L
    /** How long an action waits for the browser to *start* a navigation before answering. */
    private const val ACT_NAVIGATION_GRACE_MS = 800L
    /**
     * How long an action that should navigate (a link, a form submit) may take to commit.
     *
     * `onPageStarted` fires when the response commits, not when the request leaves, so this covers
     * a server that takes a second or two to answer. An action with no expected navigation keeps
     * the short window so a click that only toggles a menu stays fast.
     */
    private const val EXPECTED_NAVIGATION_GRACE_MS = 6_000L
    /** How long a dispatched tap stays down, so Chromium reads it as a tap and not a cancelled one. */
    private const val TAP_DURATION_MS = 50L
    /** The main thread has to be free for a tap; anything longer means the view is not usable. */
    private const val TAP_TIMEOUT_MS = 5_000L
    /** How long `scrollIntoView` gets to move the visual viewport before the element is measured. */
    private const val SCROLL_SETTLE_MS = 180L
    private const val SCREENSHOT_WIDTH_DP = 411f
    private const val SCREENSHOT_HEIGHT_DP = 823f
    private const val SCREENSHOT_WIDTH_PX = 1080
    private const val SCREENSHOT_HEIGHT_PX = 2160

    private fun error(code: String, message: String) = JSONObject().put("ok", false).put("code", code).put("message", message)

    /** `%s` placeholders, in order. Kept explicit so a selector is never spliced unquoted. */
    private fun format(template: String, arguments: List<String>): String {
      val out = StringBuilder()
      var index = 0
      var cursor = 0
      while (true) {
        val at = template.indexOf("%s", cursor)
        if (at < 0) break
        out.append(template, cursor, at)
        out.append(arguments.getOrElse(index) { "null" })
        index++
        cursor = at + 2
      }
      out.append(template.substring(cursor))
      return out.toString()
    }

    /**
     * Byte-bounded clipping, done on the text the page produced rather than by trimming the JSON: a
     * model that receives a cut body is told it was cut, and never sees a body that looks whole.
     */
    private fun clipText(result: JSONObject, maxBytes: Int): JSONObject {
      val bound = if (maxBytes in 1..MAX_TEXT_BYTES) maxBytes else MAX_TEXT_BYTES
      val text = result.optString("text")
      if (text.isEmpty()) return result
      val bytes = text.toByteArray(Charsets.UTF_8)
      if (bytes.size <= bound) return result
      // Walk back to a character boundary so the cut is valid UTF-8.
      var end = bound
      while (end > 0 && (bytes[end].toInt() and 0xC0) == 0x80) end--
      val kept = String(bytes, 0, end, Charsets.UTF_8)
      return JSONObject(result.toString())
        .put("truncated", true)
        .put("totalBytes", bytes.size)
        .put("text", kept + "\n[truncated: " + end + " of " + bytes.size + " bytes]")
    }

    /** The page as text. `innerText` is what a reader sees (hidden nodes excluded), not the DOM. */
    private val READ_SCRIPT = """
      (() => {
        const selector = %s;
        const root = selector ? document.querySelector(selector) : document.body;
        if (!root) return { ok: false, code: 'not_found', message: 'No element matches ' + selector };
        const text = (root.innerText || root.textContent || '').replace(/\n{3,}/g, '\n\n').trim();
        return { ok: true, url: location.href, title: document.title, selector: selector, text: text };
      })()
    """.trimIndent()

    private val LINKS_SCRIPT = """
      (() => {
        const limit = %s;
        const links = Array.from(document.querySelectorAll('a[href]')).slice(0, limit).map(a => ({
          text: (a.innerText || a.getAttribute('aria-label') || '').replace(/\s+/g, ' ').trim().slice(0, 200),
          href: a.href
        })).filter(link => link.href.startsWith('http'));
        return { ok: true, url: location.href, title: document.title, links: links };
      })()
    """.trimIndent()

    /**
     * Bring an element to the middle of the visual viewport. Runs on its own, before measuring:
     * the scroll applies asynchronously, so a rect read in the same task is one scroll behind.
     */
    private val SCROLL_INTO_VIEW_SCRIPT = """
      (() => {
        const el = document.querySelector(%s);
        if (!el) return { ok: false, code: 'not_found', message: 'No element matches the selector' };
        el.scrollIntoView({ block: 'center', inline: 'center', behavior: 'instant' });
        return { ok: true };
      })()
    """.trimIndent()

    /**
     * Where an element's clickable centre is, and the page's own input scale.
     *
     * The rect is in client CSS pixels; the hit test says whether a person's finger would reach the
     * element or land on something drawn over it, which decides between a real tap and a script
     * click. `devicePixelRatio` times the visual viewport scale is the factor the embedder's touch
     * coordinates are divided by, so the caller can turn this point back into device pixels.
     */
    private val LOCATE_SCRIPT = """
      (() => {
        const el = document.querySelector(%s);
        if (!el) return { ok: false, code: 'not_found', message: 'No element matches the selector' };
        const rect = el.getBoundingClientRect();
        const x = rect.left + rect.width / 2;
        const y = rect.top + rect.height / 2;
        const hit = document.elementFromPoint(x, y);
        return {
          ok: true,
          tag: el.tagName.toLowerCase(),
          text: (el.innerText || el.value || '').trim().slice(0, 200),
          url: location.href,
          href: typeof el.href === 'string' ? el.href : null,
          submits: !!el.form && ((el.tagName === 'BUTTON' && (el.type === 'submit' || !el.type)) ||
                   (el.tagName === 'INPUT' && el.type === 'submit')),
          x: x,
          y: y,
          ox: (window.visualViewport && window.visualViewport.offsetLeft) || 0,
          oy: (window.visualViewport && window.visualViewport.offsetTop) || 0,
          dpr: window.devicePixelRatio || 1,
          scale: (window.visualViewport && window.visualViewport.scale) || 1,
          visible: rect.width > 0 && rect.height > 0,
          reachable: !!hit && (hit === el || el.contains(hit)),
          coveredBy: hit && !(hit === el || hit.contains(el)) ? hit.tagName.toLowerCase() : null
        };
      })()
    """.trimIndent()

    /**
     * Fill through the native value setter and then announce it: React and friends keep their own
     * copy of the value on the element, and a plain `el.value = x` never reaches it. The input and
     * change events are what an author's handler listens for.
     */
    private val FILL_SCRIPT = """
      (() => {
        const el = document.querySelector(%s);
        if (!el) return { ok: false, code: 'not_found', message: 'No element matches the selector' };
        const value = %s;
        el.focus();
        const proto = el.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype
          : el.tagName === 'SELECT' ? HTMLSelectElement.prototype : HTMLInputElement.prototype;
        const setter = Object.getOwnPropertyDescriptor(proto, 'value');
        if (setter && setter.set) setter.set.call(el, value); else el.value = value;
        el.dispatchEvent(new Event('input', { bubbles: true }));
        el.dispatchEvent(new Event('change', { bubbles: true }));
        return { ok: true, tag: el.tagName.toLowerCase(), value: el.value };
      })()
    """.trimIndent()

    private val PRESS_SCRIPT = """
      (() => {
        const key = %s;
        const selector = %s;
        const el = selector ? document.querySelector(selector) : (document.activeElement || document.body);
        if (!el) return { ok: false, code: 'not_found', message: 'No element matches the selector' };
        el.focus();
        // Enter on a form control is a submit, and a synthetic key event is not: the browser's own
        // default action (submit the form) only runs for trusted input. Do what the key means.
        if (key === 'Enter' && el.form) {
          const submit = el.form.querySelector('button[type="submit"], input[type="submit"], button:not([type])');
          if (submit) {
            // Marked so the host can tap it as a real gesture; that is what makes the POST's
            // history entry one `back` can return to.
            submit.setAttribute('data-pi-submit', '');
            return { ok: true, key: key, submitted: true, tag: el.tagName.toLowerCase() };
          }
          if (typeof el.form.requestSubmit === 'function') { el.form.requestSubmit(); return { ok: true, key: key, submitted: true, tag: el.tagName.toLowerCase() }; }
          el.form.submit();
          return { ok: true, key: key, submitted: true, tag: el.tagName.toLowerCase() };
        }
        for (const type of ['keydown', 'keypress', 'keyup']) {
          el.dispatchEvent(new KeyboardEvent(type, { key: key, bubbles: true, cancelable: true }));
        }
        return { ok: true, key: key, tag: el.tagName.toLowerCase() };
      })()
    """.trimIndent()

    /** The selector [press] marks a form's submit control with, so it can be tapped like a click. */
    private const val SUBMIT_MARKER_QUERY = "[data-pi-submit]"

    /** Remove the marker whether or not the tap ran, so the page is left as the author wrote it. */
    private val CLEAR_SUBMIT_MARKER_SCRIPT = """
      (() => {
        const marked = document.querySelectorAll('[data-pi-submit]');
        for (const el of marked) el.removeAttribute('data-pi-submit');
        return { ok: true };
      })()
    """.trimIndent()

    private val SCROLL_SCRIPT = """
      (() => {
        window.scrollTo(0, %s);
        return { ok: true, x: window.scrollX, y: window.scrollY, height: document.documentElement.scrollHeight };
      })()
    """.trimIndent()
  }
}
