package dev.pi.mobile.backend

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.http.SslError
import android.os.Handler
import android.os.Looper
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
 * Every public method blocks the caller (the host's io worker) and marshals to the main thread; the
 * WebView is only ever touched there. A call that outlives its deadline returns a timed-out result
 * rather than hanging the tool round.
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

  /** One navigation in flight: the latch that releases the caller, and what the page reported. */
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

  // ---------------------------------------------------------------------------------------------
  // Operations. Each returns the JSON shape the runtime tool turns into model content.
  // ---------------------------------------------------------------------------------------------

  /** Navigate and wait for the main frame to finish. */
  fun open(url: String, timeoutMs: Long): JSONObject {
    val target = url.trim()
    if (target.isEmpty()) return error("invalid", "url is required")
    if (!target.startsWith("http://") && !target.startsWith("https://")) {
      return error("invalid_url", "Only http and https URLs can be opened, not ${target.substringBefore(':')}")
    }
    if (closed) return error("closed", "The browser is closed")
    val pending = Navigation()
    navigation.set(pending)
    main.post {
      val view = ensureView()
      if (view == null) {
        fail(pending, "The browser is closed")
        return@post
      }
      runCatching { view.loadUrl(target) }.onFailure { fail(pending, "Could not start the navigation: ${it.message}") }
    }
    if (!pending.latch.await(timeoutMs, TimeUnit.MILLISECONDS)) {
      // A late load must not satisfy the next call: drop the pending navigation before answering.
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
  fun read(selector: String?, maxBytes: Int): JSONObject {
    val result = evaluate(READ_SCRIPT, listOf(selector?.let { JSONObject.quote(it) } ?: "null"), READ_TIMEOUT_MS)
    return if (result.optBoolean("ok")) clipText(result, maxBytes) else result
  }

  /** The page's links, in document order. */
  fun links(limit: Int): JSONObject = evaluate(LINKS_SCRIPT, listOf(limit.coerceIn(1, MAX_LINKS).toString()), READ_TIMEOUT_MS)

  /** One page action: click, fill, press, scroll. */
  fun act(action: String, selector: String?, value: String?, key: String?, timeoutMs: Long): JSONObject {
    val quotedSelector = selector?.let { JSONObject.quote(it) } ?: "null"
    val started = System.currentTimeMillis()
    // A load left over from an earlier call is not this action's navigation.
    followed.set(null)
    // `currentUrl` is maintained on the main thread; reading the WebView itself from this worker
    // thread is not allowed and would throw before the action even ran.
    val before = currentUrl
    val result = when (action) {
      "click" -> evaluate(CLICK_SCRIPT, listOf(quotedSelector), timeoutMs)
      "fill" -> evaluate(FILL_SCRIPT, listOf(quotedSelector, JSONObject.quote(value ?: "")), timeoutMs)
      "press" -> evaluate(PRESS_SCRIPT, listOf(key?.let { JSONObject.quote(it) } ?: "null", quotedSelector), timeoutMs)
      "scroll" -> evaluate(SCROLL_SCRIPT, listOf(value?.toIntOrNull()?.toString() ?: "0"), timeoutMs)
      else -> return error("invalid_action", "Unknown browser action: $action")
    }
    if (!result.optBoolean("ok")) return result
    // Only an action that can navigate waits: fill and scroll never replace the document.
    if (action != "click" && action != "press") return result
    // An action can navigate. Wait for a load it started so the caller reads the new page, not the
    // one it just left; a click that only toggled something costs at most the grace window.
    val landed = followUp(started, ACT_NAVIGATION_GRACE_MS, timeoutMs, before)
    if (landed != null) {
      return result.put("navigation", JSONObject().put("url", landed.url).put("title", landed.title))
    }
    return result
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
  fun history(direction: String, timeoutMs: Long): JSONObject {
    if (direction != "back" && direction != "forward") return error("invalid_action", "direction must be back or forward")
    if (closed) return error("closed", "The browser is closed")
    val pending = Navigation()
    navigation.set(pending)
    main.post {
      val view = ensureView()
      if (view == null) {
        fail(pending, "The browser is closed")
        return@post
      }
      if (direction == "back") {
        if (view.canGoBack()) view.goBack() else fail(pending, "No page to go back to")
      } else {
        if (view.canGoForward()) view.goForward() else fail(pending, "No page to go forward to")
      }
    }
    if (!pending.latch.await(timeoutMs, TimeUnit.MILLISECONDS)) {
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
  fun screenshot(path: String, timeoutMs: Long): JSONObject {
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

    private val CLICK_SCRIPT = """
      (() => {
        const el = document.querySelector(%s);
        if (!el) return { ok: false, code: 'not_found', message: 'No element matches the selector' };
        el.scrollIntoView({ block: 'center', inline: 'center' });
        el.click();
        return { ok: true, tag: el.tagName.toLowerCase(), text: (el.innerText || el.value || '').trim().slice(0, 200), url: location.href };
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
          if (submit) { submit.click(); return { ok: true, key: key, submitted: true, tag: el.tagName.toLowerCase() }; }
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

    private val SCROLL_SCRIPT = """
      (() => {
        window.scrollTo(0, %s);
        return { ok: true, x: window.scrollX, y: window.scrollY, height: document.documentElement.scrollHeight };
      })()
    """.trimIndent()
  }
}
