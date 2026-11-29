package dev.pi.mobile.backend

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import dev.pi.mobile.chat.DurableRuntimeScripts
import dev.pi.mobile.jobs.AlwaysOn
import dev.pi.mobile.jobs.JobAlarms
import dev.pi.mobile.jobs.JobSchedule
import dev.pi.mobile.jobs.JobStatus
import dev.pi.mobile.jobs.JobStore
import dev.pi.mobile.jobs.PiJob
import java.io.Closeable
import java.io.File
import java.net.BindException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import org.json.JSONArray
import org.json.JSONObject

/** App-private store of the configured MCP servers (`mcp.servers` / `mcp.save`). */
private const val MCP_STORE_NAME = "mcp-servers.json"

/**
 * App-private store of the bot registry (`bots.read` / `bots.write`).
 *
 * Deliberately not a table in the durable database: that database is per workspace, and a bot must
 * survive the person binding a different project folder. The runtime owns the record shape; this
 * file only holds what the runtime last wrote, exactly like the MCP list beside it.
 */
private const val BOTS_STORE_NAME = "bots.json"

/** Packaged JS only. This WebView is a runtime, not the Compose UI. Own it on the main thread. */
@SuppressLint("SetJavaScriptEnabled")
class NativeRuntimeHost(
  private val context: Context,
  private val workspacePath: String? = null,
  private val resumeConversation: Long? = null,
  /**
   * The durable database this workspace owns. Derived from [workspacePath] so switching workspace
   * opens a different store — its own root conversation, history and session list — rather than
   * resuming a conversation from the workspace the reader just left.
   */
  private val databaseName: String = WorkspaceIdentity.databaseName(workspacePath),
  private val onEvent: (JSONObject) -> Unit,
) : Closeable {
  /**
   * The largest bridge message a provider request body may occupy, base64 and quoting included.
   * Derived from the transport's own request limit, so the refusal is a clean error reply rather
   * than a dropped message that would leave the JS call pending forever.
   */
  private val maxRequestBase64 = HttpTransport.MAX_REQUEST_BYTES / 3 * 4 + 8
  /** Hard ceiling on one bridge message; above [maxRequestBase64] with room for JSON escaping. */
  private val maxBridgeMessage = 16_000_000
  private val main = Handler(Looper.getMainLooper())
  private val sqlWorker = Executors.newSingleThreadExecutor()
  private val credentialWorker = Executors.newSingleThreadExecutor()
  private val ioWorker = Executors.newCachedThreadPool()
  private var storage: NativeStorage? = null
  /** The app-private workspace: the fallback root, for an app that has bound no project folder. */
  private val workspace = File(context.filesDir, "workspace").apply { mkdirs() }
  /**
   * One folder per bot, under the app's own storage rather than the bound workspace.
   *
   * A bot's computer is app-private by default and outlives any project folder the person binds;
   * a shared folder is an explicit grant ([NativeIoRouter]'s widened reach), never where a bot
   * starts. Passed to the router so `file.mkdir` and every tool call can reach it, and to the
   * runtime so a created bot records a path that is already allowed.
   */
  private val botsRoot = File(context.filesDir, "bots").apply { mkdirs() }
  /** The app-level scheduled jobs the agent creates and the Jobs screen edits (`jobs.*`). */
  private val jobStore = JobStore.forApp(context)
  /**
   * The one app-private temp dir: the router's file root for it, the `TMPDIR` every shell call is
   * given, and the directory [NativeFileSystem]'s `file.tempDir`/`file.tempFile` mint into.
   *
   * One value, so the directory the agent is told to write temp files into is the directory the file
   * ops are allowed to read back — the two used to be `cacheDir` and `cacheDir/native-tmp`, which
   * made a read-back of a path the app itself handed over a coded `permission_denied`. It is also the
   * root [pruneTempRoot] bounds.
   */
  private val tempRoot = File(context.cacheDir, TEMP_DIR_NAME).apply { mkdirs() }
  /**
   * Routes each call onto the cwd it asks for. The configured workspace and the app-private
   * fallback are the allowed roots; while All-files access is granted the shared storage that grant
   * actually covers (plus the app's own dirs) joins them, so the permission is used rather than
   * left as a grant the agent cannot reach — read live, so the grant takes effect on the next call
   * rather than at the next restart. A cwd or path outside them is a coded `permission_denied`
   * rather than a silent run in the wrong directory. One adapter pair is cached per root, and the
   * effective roots go to logcat as `io.roots` (once at construction, and again whenever the grant
   * changes the reach).
   */
  private val io = NativeIoRouter(
    fallbackRoot = workspace,
    workspacePath = workspacePath,
    tempRoot = tempRoot,
    isAllFilesAccess = { hasAllFilesAccess() },
    // What a granted All-files permission actually covers: the shared storage root (Download,
    // Documents, DCIM, the user's own project folders) plus the app's own external and private
    // dirs. Each is skipped by the router unless it is a readable directory.
    broadRoots = listOfNotNull(
      sharedStorageRootOrNull(),
      context.getExternalFilesDir(null),
      context.filesDir,
      context.cacheDir,
      context.noBackupFilesDir,
    ),
    // The bots' own root: structural, so every bot's folder is reachable without a permission and
    // without waiting for a folder to be bound.
    botsRoot = botsRoot,
    // One line on the shared console tag; grep with `logcat -s PiRuntimeConsole -F 'io.roots'`.
    log = { line -> Log.println(Log.INFO, ConsoleRedaction.TAG, line) },
  )
  private val commands = ConcurrentHashMap<String, NativeShell.Cancellation>()
  /** The isolated JS sandbox: no app bridge, only the narrow input/output/report interface. */
  private val sandbox = JsSandboxHost(context)
  /**
   * The agent's browser: one headless WebView of its own, no bridge, http(s) only. It shares the
   * host's path router so a screenshot is confined exactly like a file write, and it is closed with
   * the rest of the adapters.
   */
  private val browser = NativeBrowserHost(context, io) { line -> Log.println(Log.INFO, ConsoleRedaction.TAG, line) }
  /**
   * The bundled Lightpanda engine: a real headless browser in a child process, reached through the
   * seccomp shim and the loopback proxy. Browsing here costs no server and no MCP configuration.
   */
  private val lightpanda = NativeLightpanda(context)
  /**
   * pi-ai credentials, sealed with a non-exportable Android Keystore key. The durable conversation
   * database never holds a secret; only this vault does.
   */
  private val credentials = CredentialVault(File(context.filesDir, "native-credentials.json"), KeystoreCredentialKeyProvider())
  /** The TCP listener behind pi-ai's loopback OAuth callback servers. */
  private val loopback = LoopbackListener { serverId, request -> deliverOAuthRequest(serverId, request) }
  /**
   * Provider HTTP, owned here rather than by the WebView: pi-ai's provider calls cannot leave the
   * `https://pi.local` origin through the browser's own fetch, because no provider grants that
   * origin via CORS. `runtime/src/fetch.mjs` forwards them to this transport instead.
   */
  private val http = HttpTransport.network()
  /** Sign-in prompt id -> the bridge reply id the flow is waiting on. */
  private val pendingPrompts = ConcurrentHashMap<String, String>()
  /**
   * Approval cards the runtime is blocked on, keyed by the gate's own request id.
   *
   * The same hold as [pendingPrompts]: the JS call is not answered until a person taps, which is what
   * makes the tool round pause instead of polling. It is a separate map because a sign-in and a tool
   * approval can be outstanding at once, and answering one must never release the other.
   */
  private val pendingApprovals = ConcurrentHashMap<String, String>()
  /** Question cards the runtime is blocked on, keyed by the team surface's request id. */
  private val pendingHumanAsks = ConcurrentHashMap<String, String>()
  private val webView = WebView(context)
  /** True once the runtime has been released: no evaluation, no reply, no new call reaches the WebView. */
  @Volatile private var released = false
  /** No new event is emitted and no new work is accepted from the moment the teardown begins. */
  private val closing: Boolean get() = teardown.closing
  /**
   * The teardown: ask the runtime to close itself (`window.PiNative.close()`, which is where
   * `runtime/src/host.mjs` releases the MCP connections, the event stream and the harness), give it
   * a bounded drain window — its close is asynchronous and may still be calling back through the
   * bridge while it runs — then release the native side and destroy the WebView. Never evaluated
   * before, so the runtime's own teardown never ran and in-flight bridge calls were abandoned.
   */
  private val teardown = RuntimeTeardown(
    requestRuntimeClose = { evaluate(DurableRuntimeScripts.close()) },
    scheduleRelease = { delayMillis, release -> main.postDelayed(release, delayMillis) },
    release = ::releaseWebView,
  )
  /**
   * The bounded temp-root sweep: after the interval, for as long as this runtime lives.
   *
   * Declared before [init] because the init block arms it; the sweep itself runs off the main thread.
   */
  private val pruneTick = object : Runnable {
    override fun run() {
      if (released) return
      ioWorker.execute { pruneTempRoot("interval") }
      main.postDelayed(this, TEMP_PRUNE_INTERVAL_MILLIS)
    }
  }

  init {
    // The shell invocation trace (start / child exit / reply, with every phase timestamp) goes to
    // the same single console tag the JS console already uses, so one
    // `adb logcat -s PiRuntimeConsole | grep -F 'shell.trace'` answers "which phase is missing".
    NativeShellTrace.sink = { line -> Log.println(Log.INFO, NativeShellTrace.TAG, line) }
    // The temp/spill root is written by every command that outgrows the capture cap and never read
    // again after its turn, so it is swept at startup — before any call can be in flight — and then
    // on a bounded interval, so a long-lived runtime cannot accumulate spilled output without
    // limit. Both passes use the same age/size policy as the attachment staging root.
    ioWorker.execute { pruneTempRoot("startup") }
    main.postDelayed(pruneTick, TEMP_PRUNE_INTERVAL_MILLIS)
    webView.settings.javaScriptEnabled = true
    webView.settings.allowFileAccess = false
    webView.settings.allowContentAccess = false
    webView.settings.domStorageEnabled = false
    webView.addJavascriptInterface(Bridge(), "AndroidNative")
    // Console output is the only window into the runtime's JS: without this, a failure inside the
    // WebView (a refused provider request, an uncaught TypeError) is invisible to logcat and the app
    // just reports a dead turn. One grepable line, redacted, never a request header.
    webView.webChromeClient = object : WebChromeClient() {
      override fun onConsoleMessage(message: ConsoleMessage): Boolean {
        val level = when (message.messageLevel()) {
          ConsoleMessage.MessageLevel.ERROR -> "error"
          ConsoleMessage.MessageLevel.WARNING -> "warn"
          ConsoleMessage.MessageLevel.DEBUG -> "debug"
          else -> "log"
        }
        Log.println(
          if (level == "error") Log.ERROR else Log.INFO,
          ConsoleRedaction.TAG,
          ConsoleRedaction.format(level, message.sourceId() ?: "", message.lineNumber(), message.message() ?: ""),
        )
        return true
      }
    }
    webView.webViewClient = object : WebViewClient() {
      override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = true
      override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
        val uri = request.url
        if (uri.host != "pi.local") return null
        if (uri.path == "/index.html") {
          val html = "<!doctype html><meta charset=utf-8><meta http-equiv='Content-Security-Policy' content=\"default-src 'none'; script-src 'self' 'unsafe-eval'; connect-src https:; frame-src 'none'; object-src 'none'\"><script src='/runtime.js'></script>"
          return WebResourceResponse("text/html", "UTF-8", html.byteInputStream())
        }
        if (uri.path == "/runtime.js") return WebResourceResponse("application/javascript", "UTF-8", context.assets.open("native-runtime/runtime.js"))
        return WebResourceResponse("text/plain", "UTF-8", 404, "Not found", emptyMap(), "Not found".byteInputStream())
      }
      override fun onPageFinished(view: WebView, url: String) {
        // The environment's cwd is always a real, allowed root: file paths it builds are then
        // absolute inside that root, which is what the per-call routing expects.
        if (url == "https://pi.local/index.html") evaluate(
          DurableRuntimeScripts.init(
            workspace = io.defaultRoot.path,
            conversationId = resumeConversation,
            botsRoot = botsRoot.path,
          ),
        )
      }
    }
  }

  fun start() {
    check(!closing) { "The runtime host is closing" }
    webView.loadUrl("https://pi.local/index.html")
  }

  /** Evaluate JS on the WebView's thread. Still allowed during the drain window: that is how the runtime's own close reports back through the bridge. */
  fun evaluate(script: String) { main.post { if (!released) webView.evaluateJavascript(script, null) } }

  /**
   * The reach this host's own router grants the agent, in the capability report's shape.
   *
   * Read from the very [NativeIoRouter] every call here is routed through, so the report states the
   * roots that are really in use — the shared storage a granted All-files access adds once the
   * permission is held, and only the workspace pair while it is not — instead of a second derivation
   * that would drift the moment this host's inputs change. The same value renders the `io.roots`
   * line, so the log and the report cannot disagree.
   */
  fun reach(): CapabilityReport.Reach = io.reach()

  /** Values come back as `history`/`snapshot` events, so no reply correlation is needed. */
  fun requestHistory() { evaluate(DurableRuntimeScripts.history()) }
  fun requestSnapshot() { evaluate(DurableRuntimeScripts.snapshot()) }
  fun send(config: JSONObject) { evaluate(DurableRuntimeScripts.send(config)) }
  fun abort() { evaluate(DurableRuntimeScripts.abort()) }
  fun models(provider: String?, type: String) { evaluate(DurableRuntimeScripts.models(provider, type)) }
  fun available(provider: String?, type: String) { evaluate(DurableRuntimeScripts.available(provider, type)) }
  fun refresh(provider: String?, allowNetwork: Boolean) { evaluate(DurableRuntimeScripts.refresh(provider, allowNetwork)) }
  fun login(config: JSONObject) { evaluate(DurableRuntimeScripts.login(config)) }
  fun logout(provider: String) { evaluate(DurableRuntimeScripts.logout(provider)) }
  fun cancelLogin() { evaluate(DurableRuntimeScripts.cancelLogin()) }
  fun authState() { evaluate(DurableRuntimeScripts.authState()) }
  fun getAuth(provider: String) { evaluate(DurableRuntimeScripts.getAuth(provider)) }
  fun images(config: JSONObject) { evaluate(DurableRuntimeScripts.images(config)) }
  fun classify(config: JSONObject) { evaluate(DurableRuntimeScripts.classify(config)) }

  /**
   * Answer the sign-in prompt the flow is blocked on. [requestId] comes from the `auth.prompt`
   * event; the value is the entered text or the selected option id.
   */
  fun answerPrompt(requestId: String, value: String) {
    val replyId = pendingPrompts.remove(requestId) ?: return
    evaluate("window.nativeReply(${JSONObject().put("id", replyId).put("ok", true).put("value", value)})")
  }

  /**
   * Answer the card the gate is blocked on. [always] is the "always allow" a person asked for, which
   * the runtime writes onto the bot's record so the next call is not asked about again.
   */
  fun answerApproval(requestId: String, approved: Boolean, always: Boolean = false) {
    val replyId = pendingApprovals.remove(requestId) ?: return
    val value = JSONObject().put("approved", approved).put("always", approved && always)
    evaluate("window.nativeReply(${JSONObject().put("id", replyId).put("ok", true).put("value", value)})")
  }

  /**
   * Answer the question card the run is blocked on: the person's text, chosen or typed, or null to
   * decline it. A declined card is a real answer the model can read, never a dropped one.
   */
  fun answerHuman(requestId: String, text: String?) {
    val replyId = pendingHumanAsks.remove(requestId) ?: return
    val value = if (text == null) {
      JSONObject().put("declined", true)
    } else {
      JSONObject().put("text", text)
    }
    evaluate("window.nativeReply(${JSONObject().put("id", replyId).put("ok", true).put("value", value)})")
  }

  /** Refuse every card still waiting, with the reason a person would read. */
  private fun cancelApprovals(reason: String) {
    for (requestId in pendingApprovals.keys.toList()) {
      val replyId = pendingApprovals.remove(requestId) ?: continue
      evaluate("window.nativeReply(${JSONObject().put("id", replyId).put("ok", true).put("value", JSONObject().put("approved", false).put("reason", reason))})")
    }
  }

  /** Dismiss a prompt (the sign-in sheet closed or the flow raced past it). */
  fun cancelPrompt(requestId: String) {
    val replyId = pendingPrompts.remove(requestId) ?: return
    evaluate("window.nativeReply(${JSONObject().put("id", replyId).put("ok", false).put("error", JSONObject().put("code", "aborted").put("message", "Sign-in step cancelled"))})")
  }

  /**
   * Deliver one streamed shell chunk to the JS environment.
   *
   * Called from a drain thread; [evaluate] hops to the main thread. This is one JS evaluation
   * per chunk, which is deliberately simple — a later revision can batch chunks if a chatty
   * command makes it worth it.
   */
  private fun emitShellOutput(requestId: String, stream: String, bytes: ByteArray) {
    if (closing) return
    val event = JSONObject().put("event", "shell.output").put("requestId", requestId)
      .put("stream", stream).put("base64", BridgeBase64.encode(bytes))
    evaluate("window.nativeEvent?.($event)")
  }

  /**
   * Deliver one provider-HTTP event to the JS transport (`runtime/src/fetch.mjs`).
   *
   * Same channel and shape as [emitShellOutput]: a head event before the body, ordered base64 chunk
   * events, then one terminal event. Only the response is described here — the request's headers
   * never travel back, so a credential cannot leak through this path.
   */
  private fun emitHttpEvent(requestId: String, event: HttpTransport.Event) {
    if (closing) return
    val payload = JSONObject().put("requestId", requestId)
    when (event) {
      is HttpTransport.Event.Head -> payload.put("event", "http.head").put("status", event.status)
        .put("statusText", event.statusText)
        .put("headers", JSONObject().apply { event.headers.forEach { (name, value) -> put(name, value) } })
      is HttpTransport.Event.Chunk -> payload.put("event", "http.chunk").put("seq", event.seq)
        .put("base64", BridgeBase64.encode(event.bytes))
      is HttpTransport.Event.End -> payload.put("event", "http.end").put("seq", event.seq)
        .put("truncated", event.truncated).put("cancelled", event.cancelled)
      is HttpTransport.Event.Failure -> payload.put("event", "http.error").put("code", event.code)
        .put("message", event.message)
    }
    evaluate("window.nativeEvent?.($payload)")
  }

  /** Hand one browser callback from the loopback socket to the JS shim's http handler. */
  private fun deliverOAuthRequest(serverId: String, request: LoopbackListener.Request) {
    if (closing) return
    val headers = JSONObject()
    request.headers.forEach { (name, value) -> headers.put(name, value) }
    val event = JSONObject().put("event", "oauth.request").put("serverId", serverId)
      .put("requestId", request.id).put("method", request.method).put("target", request.target)
      .put("headers", headers)
    evaluate("window.nativeEvent?.($event)")
  }

  private inner class Bridge {
    @JavascriptInterface fun postMessage(message: String) {
      // A request body carries whole transcripts, attachments included, as base64 — an image in the
      // payload can be megabytes. The cap only exists to stop a runaway message, and must stay above
      // `maxRequestBase64` so a legitimate send is never dropped (a dropped message leaves the JS
      // call pending forever, since no reply is ever evaluated).
      //
      // Calls still arrive during the drain window — that is how the runtime's own close flushes
      // durable state — so the gate is the release, not the start of the teardown.
      if (released || message.length > maxBridgeMessage) return
      try {
        val request = JSONObject(message)
        if (request.has("event")) { main.post { if (!closing) onEvent(request) }; return }
        val id = request.getString("id")
        val operation = request.getString("op")
        val args = request.optJSONObject("args") ?: JSONObject()
        val worker = when {
          operation.startsWith("sql.") -> sqlWorker
          operation.startsWith("credential.") -> credentialWorker
          else -> ioWorker
        }
        val executeRequest = {
        worker.execute {
          val reply = JSONObject().put("id", id)
          try {
            val result = when {
              operation.startsWith("sql.") -> {
                // `sql.close` ends the connection for good: drop the handle too, so the next call
                // opens a fresh database instead of talking to a closed one.
                val store = storage ?: NativeStorage(context, databaseName).also { storage = it }
                val result = store.dispatch(operation, args)
                if (operation == "sql.close") storage = null
                result
              }
              operation.startsWith("credential.") -> dispatchCredential(operation, args)
              else -> dispatchIo(operation, args)
            }
            reply.put("ok", true).put("value", result ?: JSONObject.NULL)
          } catch (error: Exception) {
            // Carry the contract code through to JS (FileError/ExecutionError mapping).
            reply.put("ok", false).put("error", if (error is NativeFailure) {
              JSONObject().put("code", error.code).put("message", error.message ?: error.code)
            } else {
              error.message ?: error.javaClass.simpleName
            })
          }
          evaluate("window.nativeReply($reply)")
        }
        }
        if (operation == "human.ask" || operation == "approval.ask") {
          // Held, like a sign-in prompt: a card's tool is awaiting this reply, so the run is paused
          // on a real answer rather than a poll. The event announcing the card was already emitted
          // by the runtime, which is what the UI rendered. `human.ask` and `approval.ask` hold the
          // same way because they are the same interaction: a run, stopped, waiting on a person.
          val requestId = args.optString("requestId")
          if (requestId.isBlank()) {
            evaluate("window.nativeReply(${JSONObject().put("id", id).put("ok", false).put("error", "Card request id required")})")
          } else if (operation == "human.ask") {
            pendingHumanAsks[requestId] = id
          } else {
            pendingApprovals[requestId] = id
          }
        } else if (operation == "auth.prompt") {
          // The flow is blocked until the sign-in sheet answers; the prompt itself was already
          // announced by the `auth.prompt` event the interaction emitted before this request.
          val requestId = args.optString("requestId")
          if (requestId.isBlank()) {
            evaluate("window.nativeReply(${JSONObject().put("id", id).put("ok", false).put("error", "Sign-in prompt id required")})")
          } else {
            pendingPrompts[requestId] = id
          }
        } else executeRequest()
      } catch (error: Exception) { main.post { if (!closing) onEvent(JSONObject().put("event", "error").put("message", error.message ?: "Invalid native request")) } }
    }
  }

  private fun file(path: String): File {
    val routed = io.confine(path)
    return File(routed.root, routed.path)
  }

  /** Credential vault operations, serialized on their own thread. */
  private fun dispatchCredential(operation: String, args: JSONObject): Any? = when (operation) {
    "credential.list" -> {
      val rows = JSONArray()
      for ((provider, payload) in credentials.list()) rows.put(JSONObject().put("provider", provider).put("payload", payload))
      rows
    }
    "credential.put" -> { credentials.put(args.getString("provider"), args.getString("payload")); null }
    "credential.delete" -> { credentials.delete(args.getString("provider")); null }
    else -> error("Unsupported credential operation: $operation")
  }

  /**
   * The files a sandbox request declares under [key] (`inputs` or `outputs`), resolved through the
   * router so a path outside the workspace is refused before the sandbox ever sees it.
   */
  private fun declaredFiles(args: JSONObject, key: String): List<File> {
    val array = args.optJSONArray(key) ?: return emptyList()
    return (0 until array.length()).map { index ->
      val routed = io.confine(array.getString(index))
      File(routed.root, routed.path).absoluteFile
    }
  }

  private fun dispatchIo(operation: String, args: JSONObject): Any? = when (operation) {
    "shell.exec" -> {
      // The cwd and environment are resolved before the command is registered, so a denial or a
      // malformed command cannot leak an entry into `commands`.
      val shell = io.shell(args.optString("cwd"))
      val token = NativeShell.Cancellation()
      val commandId = args.optString("requestId").ifBlank { java.util.UUID.randomUUID().toString() }
      val command = when (val raw = args.opt("command")) {
        is JSONArray -> NativeShell.Command.Argv((0 until raw.length()).map { raw.getString(it) })
        is String -> NativeShell.Command.Script(raw)
        else -> throw NativeFailure("invalid", "Command required")
      }
      // The environment is replaced, never inherited: an app process environment would leak the
      // WebView's own variables. It is derived from the router's own roots, so HOME is the directory
      // the command really runs in and TMPDIR is the one directory a temp file can be written to and
      // read back through the file ops. Callers may add explicit pairs.
      val environment = io.shellEnvironment(args.optString("cwd"), args.optJSONObject("env"))
      val timeoutMillis = ShellLimits.timeoutMillis(args.optLong("timeoutMs", ShellLimits.DEFAULT_TIMEOUT_MILLIS))
      val stream = args.optBoolean("stream", false)
      var registered = false
      try {
        require(commands.putIfAbsent(commandId, token) == null) { "Duplicate shell command ID" }
        registered = true
        val result = shell.execute(
          command, environment,
          maxOutputBytes = ShellLimits.MAX_OUTPUT_BYTES,
          timeoutMillis = timeoutMillis,
          cancellation = token,
          // Only a caller that consumes `shell.output` pays for the per-chunk JS evaluation. The
          // script tool and flow steps await the reply, so they do not stream.
          onChunk = if (stream) {
            { streamName, bytes -> emitShellOutput(commandId, streamName, bytes) }
          } else {
            null
          },
          traceId = commandId,
          maxStreamBytes = ShellLimits.MAX_STREAM_BYTES,
        )
        shellExecReply(result, timeoutMillis)
      } finally { if (registered) commands.remove(commandId, token) }
    }
    "shell.cancel" -> { commands[args.getString("requestId")]?.cancel(); null }
    // The shell's limits, for the runtime: `run_script` reads the caps it runs under from here rather
    // than keeping its own copy of the numbers, so what it tells the model and what this host
    // enforces cannot drift. The host is the owner because the host is what enforces them.
    "shell.capabilities" -> ShellLimits.advertise()
    // One isolated JS run. The sandbox WebView has no Pi bridge; only declared inputs/outputs cross
    // this boundary, and the result is the sandbox's own report. Declared workspace modules are
    // read here — confined like an input — and served back to the sandbox under the run's own
    // token, so the run's code reuse comes from real workspace files instead of inlined strings.
    "js.run" -> {
      val requestId = args.optString("requestId").ifBlank { java.util.UUID.randomUUID().toString() }
      val code = args.optString("code")
      if (code.isBlank()) throw NativeFailure("invalid", "JS code required")
      val imports = args.optJSONObject("imports") ?: JSONObject()
      val timeoutMs = args.optLong("timeoutMs", 60_000L).coerceIn(1L, 180_000L)
      val modules = moduleSources(args.optJSONArray("modules"))
      val aliases = moduleAliases(args.optJSONArray("moduleAliases"), modules)
      val fallbacks = mutableMapOf<String, List<String>>()
      args.optJSONObject("importFallbacks")?.let { obj ->
        obj.keys().forEach { name ->
          val arr = obj.optJSONArray(name) ?: return@forEach
          fallbacks[name] = (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
        }
      }
      val report = sandbox.run(requestId, code, imports, declaredFiles(args, "inputs"), declaredFiles(args, "outputs"), timeoutMs, modules, aliases, importFallbacks = fallbacks)
      finalizeSandboxReport(report, modules)
      report
    }
    "py.run" -> {
      // The same sandbox Worker, running Python on Pyodide: no module layer, no aliases — the
      // interpreter is the module system. Everything else (declared inputs/outputs, caps, cancel,
      // the report shape) is the js.run contract, so the tool side reads both identically. The
      // pinned interpreter URL travels with the request: the tool owns the pin, this side only
      // fetches it; the sandbox CSP is what decides which hosts are even loadable.
      val requestId = args.optString("requestId").ifBlank { java.util.UUID.randomUUID().toString() }
      val code = args.optString("code")
      if (code.isBlank()) throw NativeFailure("invalid", "Python code required")
      val imports = args.optJSONArray("imports") ?: JSONArray()
      val pyodide = args.optJSONObject("pyodide")
      val timeoutMs = args.optLong("timeoutMs", 120_000L).coerceIn(1L, 180_000L)
      val prebuilt = (args.optJSONArray("prebuilt")?.let { arr -> (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } } } ?: emptyList())
      val pyFallbacks = (pyodide?.optJSONArray("fallbacks")?.let { arr ->
        (0 until arr.length()).mapNotNull { i ->
          val o = arr.optJSONObject(i) ?: return@mapNotNull null
          val url = o.optString("url")
          if (url.isBlank()) return@mapNotNull null
          mapOf("url" to url, "indexUrl" to o.optString("indexUrl"))
        }
      } ?: emptyList())
      val report = sandbox.run(
        requestId, code,
        imports, declaredFiles(args, "inputs"), declaredFiles(args, "outputs"), timeoutMs,
        kind = "py",
        pyodideUrl = pyodide?.optString("url") ?: "",
        pyodideIndexUrl = pyodide?.optString("indexUrl") ?: "",
        prebuilt = prebuilt,
        pyodideFallbacks = pyFallbacks,
      )
      finalizeSandboxReport(report)
      report
    }
    "py.cancel" -> { sandbox.cancel(args.getString("requestId")); null }
    "js.cancel" -> { sandbox.cancel(args.getString("requestId")); null }
    // The agent's own browser. One WebView, one page, driven by the tool family in
    // `runtime/src/browser-tool.mjs`; every call blocks this worker until the page answers or the
    // deadline passes, so the tool round cannot hang on a page that never finishes loading.
    "browser.open" -> browser.open(
      args.optString("url"),
      args.optLong("timeoutMs", 30_000L).coerceIn(1_000L, 120_000L),
    )
    "browser.read" -> browser.read(
      args.optString("selector").takeIf { it.isNotBlank() },
      args.optInt("maxBytes", NativeBrowserHost.MAX_TEXT_BYTES),
    )
    "browser.links" -> browser.links(args.optInt("limit", 50))
    "browser.act" -> browser.act(
      args.optString("action"),
      args.optString("selector").takeIf { it.isNotBlank() },
      args.opt("value")?.toString(),
      args.optString("key").takeIf { it.isNotBlank() },
      args.optLong("timeoutMs", 15_000L).coerceIn(1_000L, 60_000L),
    )
    "browser.history" -> browser.history(
      args.optString("direction", "back"),
      args.optLong("timeoutMs", 30_000L).coerceIn(1_000L, 120_000L),
    )
    "browser.screenshot" -> browser.screenshot(
      args.optString("path"),
      args.optLong("timeoutMs", 20_000L).coerceIn(1_000L, 60_000L),
    )
    "browser.state" -> browser.state()
    // One PandaScript, one process: a complete Lightpanda browsing session. The script runs in the
    // engine's V8, never in the app's WebView, and the reply is bounded by the host's output cap.
    "lightpanda.run" -> lightpanda.run(
      args.optString("script"),
      args.optLong("timeoutMs", 60_000L).coerceIn(1_000L, 180_000L),
    )
    "lightpanda.status" -> lightpanda.status()
    // Provider HTTP. Capabilities is how the JS transport decides it can route here at all; a build
    // without it falls back to the ambient fetch rather than failing every request.
    "http.capabilities" -> JSONObject().put("transport", true)
      .put("maxBytes", HttpTransport.DEFAULT_MAX_BYTES)
      .put("maxRequestBytes", HttpTransport.MAX_REQUEST_BYTES)
    "http.request" -> {
      val requestId = args.getString("requestId")
      val body = args.optString("body", "")
      require(body.length <= maxRequestBase64) { "Request body exceeds the transport limit" }
      val headers = mutableListOf<Pair<String, String>>()
      args.optJSONObject("headers")?.let { values ->
        values.keys().forEach { name -> headers += name to values.getString(name) }
      }
      val request = HttpTransport.Request(
        method = args.optString("method", "GET"),
        url = args.getString("url"),
        headers = headers,
        body = body.takeIf { it.isNotEmpty() }?.let(BridgeBase64::decode),
        connectTimeoutMillis = args.optInt("connectTimeoutMs", HttpTransport.DEFAULT_CONNECT_TIMEOUT_MILLIS)
          .coerceIn(1_000, HttpTransport.MAX_TIMEOUT_MILLIS),
        readTimeoutMillis = args.optInt("readTimeoutMs", HttpTransport.DEFAULT_READ_TIMEOUT_MILLIS)
          .coerceIn(1_000, HttpTransport.MAX_TIMEOUT_MILLIS),
        maxBytes = args.optLong("maxBytes", HttpTransport.DEFAULT_MAX_BYTES)
          .coerceIn(1_024L, HttpTransport.MAX_MAX_BYTES),
      )
      // The exchange runs on the transport's own threads: this call only registers it, so the reply
      // and the streamed body events can interleave in either order without losing a chunk.
      JSONObject().put("accepted", http.start(requestId, request) { event -> emitHttpEvent(requestId, event) })
    }
    "http.cancel" -> { http.cancel(args.getString("requestId")); null }
    // The loopback listener pi-ai's browser sign-in flows expect from node:http.
    "oauth.listen" -> try {
      JSONObject().put("port", loopback.open(args.getString("serverId"), args.optString("host", "127.0.0.1"), args.optInt("port", 0)))
    } catch (error: BindException) {
      throw NativeFailure("EADDRINUSE", error.message ?: "Address already in use")
    }
    "oauth.respond" -> {
      loopback.respond(args.getLong("requestId"), args.optInt("status", 200), args.optString("contentType", "text/html; charset=utf-8"), args.optString("body", ""))
      null
    }
    "oauth.close" -> { loopback.close(args.getString("serverId")); null }
    "oauth.closeAll" -> { loopback.dropConnections(args.getString("serverId")); null }
    // The interaction aborts a raced prompt (a manual-code prompt losing to the browser callback);
    // the flow is no longer listening, so the pending reply is released instead of left hanging.
    "auth.dismissPrompt" -> { cancelPrompt(args.getString("requestId")); null }
    // Legacy single-shot read kept for the hand-rolled durable tools; superseded by
    // file.readRange/openBinaryReader in the ExecutionEnv contract.
    "file.read" -> file(args.getString("path")).let {
      if (it.length() > MAX_READ_BYTES) {
        throw NativeFailure("too_large", "File exceeds the $MAX_READ_BYTES-byte read limit")
      }
      it.readText()
    }
    // The MCP server list, app-side: a JSON file beside the other app-private state, never a
    // workspace file the agent would see and never a table in the conversation database.
    "mcp.servers" -> JSONObject().put("servers", JSONArray(readMcpServers().toString()))
    "mcp.save" -> { writeMcpServers(args.optJSONArray("servers")); null }
    // The bot registry, app-side for the same reason the MCP list is: it must not live in a
    // per-workspace conversation database. The runtime validates and projects every record it
    // reads, so a corrupt file is a reported failure there rather than a parsed-here guess.
    "bots.read" -> JSONObject().put("bots", readBots())
    "bots.write" -> { writeBots(args.optJSONArray("bots")); null }
    else -> when {
      operation.startsWith("jobs.") -> dispatchJobs(operation, args)
      operation.startsWith("file.") -> dispatchFile(operation, args)
      else -> error("Unsupported native operation: $operation")
    }
  }

  /**
   * Scheduled jobs, app-side for the same reason as the roster: a job must survive a workspace
   * change, and the always-on service reads this same file. The agent's tools validate above the
   * bridge; this is the store's own contract, so a malformed record is refused here too.
   */
  private fun dispatchJobs(operation: String, args: JSONObject): Any? = when (operation) {
    "jobs.list" -> JSONObject()
      .put("alwaysOn", AlwaysOn.isEnabled(context))
      .put("jobs", JSONArray().apply {
        val now = System.currentTimeMillis()
        jobStore.list()
          .sortedBy { it.nextDue(now) ?: Long.MAX_VALUE }
          .forEach { put(jobRow(it)) }
      })
    "jobs.save" -> saveJob(args)
    "jobs.remove" -> {
      val id = args.optString("id").trim()
      if (id.isEmpty()) throw NativeFailure("invalid", "Job id required")
      jobStore.delete(id)
      refreshJobClock()
      JSONObject().put("removed", id)
    }
    else -> error("Unsupported job operation: $operation")
  }

  /**
   * Write one agent-created job and return the row the tool reports.
   *
   * The id is preserved on an update, and the run history with it: changing a schedule must not
   * look like a new job to the person or lose the only record of what already ran. Validation is
   * the same predicate the Jobs screen saves against, so the two paths cannot disagree.
   */
  private fun saveJob(args: JSONObject): JSONObject {
    val requestedId = args.optString("id").trim()
    val existing = requestedId.takeIf { it.isNotEmpty() }?.let { jobStore.find(it) }
    val now = System.currentTimeMillis()
    val job = PiJob(
      id = existing?.id ?: requestedId.takeIf { it.isNotEmpty() } ?: java.util.UUID.randomUUID().toString(),
      name = args.optString("name").trim(),
      botId = args.optString("botId").trim(),
      prompt = args.optString("prompt").trim(),
      everyMinutes = args.optInt("everyMinutes", 0),
      atHour = args.optInt("atHour", -1),
      atMinute = args.optInt("atMinute", 0),
      // An update without the field keeps what the person set; a new job starts enabled.
      enabled = if (args.has("enabled")) args.optBoolean("enabled", true) else existing?.enabled ?: true,
      createdAt = existing?.createdAt?.takeIf { it > 0 } ?: now,
      lastRunAt = existing?.lastRunAt ?: 0L,
      lastStatus = existing?.lastStatus.orEmpty(),
      lastNote = existing?.lastNote.orEmpty(),
      lastDurationMs = existing?.lastDurationMs ?: 0L,
      runs = existing?.runs.orEmpty(),
    )
    if (!job.isRunnable) {
      throw NativeFailure(
        "invalid",
        "A job needs a name, a prompt, a teammate and exactly one schedule (daily at a time, or every ${JobSchedule.MIN_INTERVAL_MINUTES}+ minutes).",
      )
    }
    if (!jobStore.upsert(job)) throw NativeFailure("write_failed", "Could not save the job.")
    refreshJobClock()
    return jobRow(job)
  }

  /** One job as the agent's tools read it: the schedule in words, and the next/last run. */
  private fun jobRow(job: PiJob): JSONObject {
    val now = System.currentTimeMillis()
    val next = job.nextDue(now)
    return JSONObject()
      .put("id", job.id)
      .put("name", job.name)
      .put("botId", job.botId)
      .put("schedule", JobSchedule.describe(job))
      .put("enabled", job.enabled)
      .put("nextRun", JobSchedule.nextLabel(next, now))
      .put("nextRunAt", next ?: JSONObject.NULL)
      .put("lastRun", if (job.lastRunAt > 0) JobSchedule.timeOf(job.lastRunAt) else "")
      .put("lastStatus", JobStatus.label(job.lastStatus))
      .put("alwaysOn", AlwaysOn.isEnabled(context))
  }

  /** Re-arm the service's clock after a job changes. Always-on off means no next run to wake for. */
  private fun refreshJobClock() {
    if (!AlwaysOn.isEnabled(context)) {
      JobAlarms.cancel(context)
      return
    }
    JobAlarms.schedule(context, JobAlarms.nextDue(context))
  }

  /** The persisted server list: `{id, name, url}` records only, exactly what the runtime sent. */
  private fun readMcpServers(): JSONArray {
    val stored = File(context.filesDir, MCP_STORE_NAME)
    if (!stored.isFile) return JSONArray()
    return try {
      JSONObject(stored.readText()).optJSONArray("servers") ?: JSONArray()
    } catch (error: Exception) {
      // A store that cannot be parsed is reported, not treated as "no servers configured": silently
      // discarding it would look like the servers were removed.
      throw NativeFailure("invalid", "Unreadable MCP server store: ${error.javaClass.simpleName}")
    }
  }

  private fun writeMcpServers(servers: JSONArray?) {
    val target = File(context.filesDir, MCP_STORE_NAME)
    target.writeText(JSONObject().put("servers", servers ?: JSONArray()).toString())
  }

  /**
   * The bot registry as last written: `{version, bots:[...]}`, nothing interpreted.
   *
   * A file that cannot be read is a logged, empty roster rather than a failed launch: the runtime
   * projects every record it is given and drops the ones it cannot read, and losing the roster for
   * one truncated write would be worse than showing none until the next create. Nothing is invented
   * for a missing field — the file holds exactly what the runtime wrote.
   */
  private fun readBots(): JSONArray {
    val stored = File(context.filesDir, BOTS_STORE_NAME)
    if (!stored.isFile) return JSONArray()
    return try {
      JSONObject(stored.readText()).optJSONArray("bots") ?: JSONArray()
    } catch (error: Exception) {
      Log.println(Log.WARN, ConsoleRedaction.TAG, "bots.store unreadable=${error.javaClass.simpleName}")
      JSONArray()
    }
  }

  /**
   * Persist the registry atomically: a write that is cut short must not leave a half-record set.
   * The runtime sends the complete list every time, so a rename is safe.
   */
  private fun writeBots(bots: JSONArray?) {
    val target = File(context.filesDir, BOTS_STORE_NAME)
    val scratch = File(context.filesDir, "$BOTS_STORE_NAME.tmp")
    scratch.writeText(JSONObject().put("version", 1).put("bots", bots ?: JSONArray()).toString())
    if (!scratch.renameTo(target)) {
      scratch.delete()
      throw NativeFailure("io", "Could not save the bot registry")
    }
  }

  /**
   * Route a file call onto the allowed root that owns its path, then dispatch there.
   *
   * The durable environment sends absolute paths (it resolves them against its own cwd), so the
   * path is rebased onto that root and [NativeFileSystem]'s own confinement and symlink resolution
   * decide whether the final target is legal. A path outside every allowed root is denied.
   */
  private fun dispatchFile(operation: String, args: JSONObject): Any? {
    val key = when {
      args.has("source") -> "source"
      args.has("path") -> "path"
      else -> return io.files(io.defaultRoot).dispatch(operation, args)
    }
    val routed = io.confine(args.optString(key, ""))
    val rewritten = JSONObject(args.toString()).put(key, routed.path)
    if (args.has("source") && args.has("destination")) {
      val destination = io.confine(args.optString("destination", ""))
      if (destination.root.path != routed.root.path) {
        throw NativeFailure("permission_denied", "Rename must stay inside one workspace root")
      }
      rewritten.put("destination", destination.path)
    }
    return io.files(routed.root).dispatch(operation, rewritten)
  }

  /**
   * Everything the two run ops do to a sandbox report after the worker has spoken, in one place so
   * the JS and Python contracts stay identical.
   *
   * On a successful run: the worker's output file names are verified against the file system and
   * become records — path, byte size, SHA-256 — so the reply carries what the disk actually holds
   * rather than what the run believes it wrote; module hashes join them for the lockfile. Any run:
   * the WebView version travels with the report so the lockfile can record the runtime beside the
   * dependency versions.
   */
  private fun finalizeSandboxReport(report: JSONObject, modules: Map<String, String> = emptyMap()) {
    webViewVersion()?.let { version -> report.put("webview", version) }
    if (report.optBoolean("ok")) {
      val reported = report.optJSONArray("outputs") ?: JSONArray()
      val verified = JSONArray()
      for (index in 0 until reported.length()) {
        val declared = reported.optString(index)
        val routed = io.confine(declared)
        val file = File(routed.root, routed.path)
        val entry = JSONObject()
          .put("path", file.absolutePath)
          .put("bytes", if (file.isFile) file.length() else JSONObject.NULL)
        if (file.isFile) {
          entry.put(
            "sha256",
            MessageDigest.getInstance("SHA-256")
              .digest(file.readBytes())
              .joinToString("") { "%02x".format(it) },
          )
        }
        verified.put(entry)
      }
      report.put("outputs", verified)
      // Only a successful run earns lockfile entries: a cancelled or timed-out run says nothing
      // about which module content was last good.
      if (modules.isNotEmpty()) report.put("modules", moduleMetadata(modules))
    }
  }

  /** The system WebView the sandbox actually runs on, for the lockfile's runtime record. */
  private fun webViewVersion(): String? = listOf("com.google.android.webview", "com.android.webview").firstNotNullOfOrNull { pkg ->
    runCatching {
      val info = context.packageManager.getPackageInfo(pkg, 0)
      info.versionName?.takeIf { it.isNotBlank() }
    }.getOrNull()
  }

  /**
   * Read the workspace module sources one `js.run` declared, keyed by absolute file path — the same
   * keying `piInputs` uses, which keeps the sandbox's `piModules` keys and the metadata the JS tool
   * reads unambiguous.
   *
   * Each declared path is confined exactly like an input, so a module can never point outside an
   * allowed root, and the sources are size-capped — one oversized module is a coded refusal, not a
   * truncated run whose imports silently disagree with the files — before any WebView starts.
   */
  private fun moduleSources(array: JSONArray?): Map<String, String> {
    if (array == null || array.length() == 0) return emptyMap()
    if (array.length() > MAX_MODULES) {
      throw NativeFailure("too_many", "A run may load at most $MAX_MODULES workspace modules")
    }
    val sources = LinkedHashMap<String, String>()
    var total = 0L
    for (index in 0 until array.length()) {
      val declared = array.getString(index)
      val routed = io.confine(declared)
      val file = File(routed.root, routed.path)
      val path = file.absolutePath
      if (!file.isFile) throw NativeFailure("not_found", "Workspace module is not readable: $declared")
      if (file.length() > MAX_MODULE_BYTES) {
        throw NativeFailure("too_large", "Workspace module exceeds $MAX_MODULE_BYTES bytes: $declared")
      }
      sources[path] = file.readText()
      total += file.length()
      if (total > MAX_MODULES_TOTAL_BYTES) {
        throw NativeFailure("too_large", "Workspace modules exceed the $MAX_MODULES_TOTAL_BYTES-byte run budget")
      }
    }
    return sources
  }

  /**
   * The declared-as-written aliases for one run's modules, each pointing at the module source the
   * alias shares. The tool resolves its declared paths onto absolute ones before they reach me (that
   * is the confinement), so without the round trip the body would have to re-derive the absolute key
   * the sandbox keys `piModules` with — a string rewrite the model can get wrong. With it, the body
   * reaches `piModules["lib/extract.mjs"]` exactly as the tool call declared. An alias without a
   * loaded module is a coded refusal rather than a KeyError deep in the sandbox.
   */
  private fun moduleAliases(array: JSONArray?, modules: Map<String, String>): Map<String, String> {
    if (array == null || array.length() == 0) return emptyMap()
    val aliases = LinkedHashMap<String, String>()
    for (index in 0 until array.length()) {
      val entry = array.optJSONObject(index) ?: continue
      val declared = entry.optString("declared")
      if (declared.isEmpty()) continue
      val path = entry.optString("path")
      if (!modules.containsKey(path)) {
        throw NativeFailure("invalid", "Module alias has no loaded module: $declared")
      }
      aliases[declared] = path
    }
    return aliases
  }

  /** The lockfile-facing metadata for the modules one run loaded: path, content hash and size. */
  private fun moduleMetadata(modules: Map<String, String>): JSONArray {
    val array = JSONArray()
    for ((path, source) in modules) {
      val digest = MessageDigest.getInstance("SHA-256")
        .digest(source.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
      array.put(
        JSONObject()
          .put("path", path)
          .put("sha256", digest)
          .put("bytes", source.toByteArray(Charsets.UTF_8).size),
      )
    }
    return array
  }

  /**
   * Start the teardown, in the order [RuntimeTeardown] fixes: the runtime is asked to close itself
   * (`window.PiNative.close()`), gets a bounded drain window to finish, and only then are the native
   * side and the WebView released.
   *
   * Cancelling the running commands and releasing the sign-in prompts comes first and is immediate —
   * they are this host's own state — so no command output or prompt reply can arrive during the
   * window. The native resources go last on purpose: the runtime's own close flushes durable state
   * through the bridge, so the WebView, the SQL worker and the HTTP transport have to outlive it.
   *
   * A second `close()` is a no-op. A process that dies inside the drain window never runs the JS
   * teardown at all; the app-level consequence of that is the same as before this change (nothing is
   * released on the JS side), and the app is already gone by then.
   */
  override fun close() {
    commands.values.forEach { it.cancel() }
    pendingPrompts.keys.forEach(::cancelPrompt)
    // A card nobody can answer any more must not leave the gate waiting for its timeout.
    cancelApprovals("the app was closed")
    for (requestId in pendingHumanAsks.keys.toList()) answerHuman(requestId, null)
    teardown.close()
  }

  /**
   * Release everything the WebView was using and destroy it.
   *
   * Runs once, from the teardown's drain window. [released] gates the WebView from here on, so a late
   * evaluation or an in-flight bridge call cannot touch a destroyed view.
   */
  private fun releaseWebView() {
    released = true
    main.removeCallbacks(pruneTick)
    // In-flight provider requests own sockets and a worker pool; both have to go with the WebView.
    http.close()
    loopback.close()
    credentials.close()
    sandbox.close()
    browser.close()
    lightpanda.close()
    webView.removeJavascriptInterface("AndroidNative")
    webView.destroy()
    credentialWorker.shutdownNow()
    io.close()
    ioWorker.shutdownNow()
    sqlWorker.execute { storage?.close(); storage = null }
    sqlWorker.shutdown()
  }

  /**
   * Bound the app-private temp/spill root.
   *
   * The durable shell spills output that outgrew the capture cap into this directory and reports the
   * absolute path as the full-output location (`runtime/src/env.mjs`), and `file.tempDir` /
   * `file.tempFile` mint into it per call — nothing ever removed any of it. The policy is the same
   * one the attachment staging root uses ([StoragePrune]): an entry younger than [TEMP_MAX_AGE_MS] is
   * kept, because a spill the current turn reported may still be read, and the directory is held
   * under [TEMP_MAX_TOTAL_BYTES] beyond that. There is no in-use set to pass: at startup nothing can
   * be in flight, and the interval sweep only ever reaches files older than the age floor.
   *
   * Never throws: a prune at a lifecycle point must not be able to fail a startup.
   */
  private fun pruneTempRoot(trigger: String) {
    val removed = runCatching {
      StoragePrune.sweep(
        tempRoot,
        nowMs = System.currentTimeMillis(),
        policy = StoragePrune.Policy(maxAgeMs = TEMP_MAX_AGE_MS, maxTotalBytes = TEMP_MAX_TOTAL_BYTES),
      )
    }.getOrElse { error ->
      Log.println(Log.WARN, ConsoleRedaction.TAG, "$TEMP_PRUNE_PREFIX failed trigger=$trigger ${error.javaClass.simpleName}")
      return
    }
    // One grepable line, on the shared console tag: `adb logcat -s PiRuntimeConsole | grep -F 'temp.prune'`.
    Log.println(Log.INFO, ConsoleRedaction.TAG, "$TEMP_PRUNE_PREFIX removed=$removed trigger=$trigger root=${tempRoot.path}")
  }

  private companion object {
    /** The app-private temp dir's name under `cacheDir`; the file root, and `TMPDIR`. */
    const val TEMP_DIR_NAME = "native-tmp"

    /** The log prefix one inspection greps for. */
    const val TEMP_PRUNE_PREFIX = "temp.prune"

    /**
     * Retention for the temp/spill root (12 h).
     *
     * Longer than the sweep interval, so a spill a live session reported is never removed underneath
     * that session, and short enough that a conversation's spilled output is not kept for days.
     */
    const val TEMP_MAX_AGE_MS: Long = 12L * 60L * 60L * 1000L

    /** Ceiling on the temp/spill root (32 MB), so a chatty command cannot fill the cache dir. */
    const val TEMP_MAX_TOTAL_BYTES: Long = 32L * 1024L * 1024L

    /** The whole-file read ceiling of the legacy `file.read` bridge call (1 MB). */
    const val MAX_READ_BYTES: Long = 1024L * 1024L

    /** How often a long-lived runtime re-applies the policy (6 h). */
    const val TEMP_PRUNE_INTERVAL_MILLIS: Long = 6L * 60L * 60L * 1000L

    /** Cap on how many workspace modules one `js.run` may declare. */
    const val MAX_MODULES = 12

    /** Cap on one workspace module's source size, in bytes. */
    const val MAX_MODULE_BYTES: Long = 256L * 1024L

    /** Cap on the total module source a single run loads, in bytes. */
    const val MAX_MODULES_TOTAL_BYTES: Long = 1024L * 1024L
  }
}

/**
 * The `shell.exec` reply the durable environment and the script tool read.
 *
 * The shell itself is the only thing that knows whether its per-stream byte cap actually cut a
 * stream — [NativeShell] sets `stdoutTruncated`/`stderrTruncated` only when it did — so the reply
 * carries both flags rather than leaving the consumer to infer truncation from the cap's documented
 * size. `streamTruncated` is separate again: the shared live-delivery budget was exhausted, even
 * though the per-stream reply may still hold more (up to its own cap). Everything the consumer
 * already reads keeps its name and meaning: this is additive, and the flags describe the streams the
 * reply is carrying, never the process outcome ([NativeShell.Result] keeps
 * `timedOut`/`cancelled`/`drainIncomplete` separate for that). `timeoutMs`, when present, is the
 * deadline the host actually applied, not the one the caller asked for.
 */
internal fun shellExecReply(result: NativeShell.Result, timeoutMillis: Long? = null): JSONObject = JSONObject()
  .put("stdout", result.stdout).put("stderr", result.stderr)
  .put("exitCode", result.exitCode ?: JSONObject.NULL).put("timedOut", result.timedOut)
  .put("cancelled", result.cancelled).put("drainIncomplete", result.drainIncomplete)
  .put("stdoutTruncated", result.stdoutTruncated).put("stderrTruncated", result.stderrTruncated)
  .put("streamTruncated", result.streamTruncated)
  .apply { if (timeoutMillis != null) put("timeoutMs", timeoutMillis) }
