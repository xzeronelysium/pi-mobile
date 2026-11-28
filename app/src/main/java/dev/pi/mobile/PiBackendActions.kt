package dev.pi.mobile

import android.util.Log
import dev.pi.mobile.chat.PiChatReducer
import dev.pi.mobile.chat.PiChatState
import dev.pi.mobile.backend.ConsoleRedaction
import dev.pi.mobile.backend.PiRelayClient
import dev.pi.mobile.backend.hasAllFilesAccess
import dev.pi.mobile.backend.TermuxBridge
import org.json.JSONObject
import java.security.SecureRandom

// ---------------------------------------------------------------------------
// The Pi backend: the real agent, running under Termux
// ---------------------------------------------------------------------------

/**
 * What the app can say about the Termux-hosted Pi without guessing.
 *
 * [status] is one line the sheet shows verbatim — "Termux is not installed", "waiting for the
 * relay", "connected, session …". Nothing in here is inferred from a timeout: the only success is a
 * handshake the relay actually wrote and the app actually read.
 */
internal data class PiBackendState(
  val availability: TermuxBridge.Availability? = null,
  val status: String = "Not started",
  val busy: Boolean = false,
  val connected: Boolean = false,
  /** The last lines of the relay's own log, so a failure on the phone side is visible here. */
  val log: String = "",
  /** The Termux Pi chat: rows, the streaming tail, the model that is actually answering. */
  val chat: PiChatState = PiChatState(),
)

/**
 * The steps of a backend start, on the app's own logcat tag.
 *
 * This is the surface a person (or `adb logcat -s PiRuntimeConsole`) uses when the phone says "the
 * relay did not appear": which of the four steps reached the device is the whole diagnosis, and the
 * sheet only has room for one line of it.
 */
private fun step(line: String) = Log.println(Log.INFO, ConsoleRedaction.TAG, "pi.relay $line")

/** How long the relay gets to boot node, Pi and its extensions before the app stops waiting. */
private const val HANDSHAKE_TIMEOUT_MS = 45_000L

/** A token the relay will accept: 32 bytes of entropy, hex, never reused across launches. */
private fun newRelayToken(): String {
  val bytes = ByteArray(32)
  SecureRandom().nextBytes(bytes)
  return bytes.joinToString("") { "%02x".format(it) }
}

/** Re-read what the phone can do. Cheap: a package lookup and a permission check. */
internal fun MainActivity.refreshPiBackend() {
  piBackend = piBackend.copy(availability = TermuxBridge.availability(this, hasAllFilesAccess()))
}

/**
 * Start the relay and connect to it.
 *
 * The work is off the main thread because it is all blocking: writing files into shared storage,
 * firing the RUN_COMMAND intent, then waiting for the relay to appear and handshake. Two waits are
 * real here — Termux takes a moment to boot `node`, and Pi itself boots its extensions — so the
 * timeout is generous and its expiry is reported as itself, never as success.
 */
internal fun MainActivity.startPiBackend() {
  if (piBackend.busy) return
  // Start is the person asking for the relay again. A previous Stop must not keep blocking it,
  // and a later resume may reconnect if this one drops.
  piManualStop = false
  val availability = piBackend.availability ?: TermuxBridge.availability(this, hasAllFilesAccess())
  val blocker = TermuxBridge.blocker(availability)
  if (blocker != null) {
    piBackend = piBackend.copy(availability = availability, status = blocker)
    return
  }
  // The relay runs as Termux's user, so Pi has to work where Termux can reach: shared storage, one
  // folder per bot. The bot's app-private folder is invisible to another uid, by design.
  val bot = bots.rows.firstOrNull()
  val folder = TermuxBridge.workDir(bot?.id.orEmpty())
  step("workdir=$folder bot=${bot?.id ?: "none"}")
  piBackend = piBackend.copy(busy = true, availability = availability, status = "Placing the relay…", log = "")
  val token = newRelayToken()
  Thread({
    val staged = TermuxBridge.stageRelay(this, token)
    if (staged.isFailure) {
      report { it.copy(busy = false, status = "Could not stage the relay: ${staged.exceptionOrNull()?.message}") }
      return@Thread
    }
    val started = TermuxBridge.startRelay(this, folder)
    step("started=${started.isSuccess} folder=$folder relay=${TermuxBridge.RELAY_SCRIPT}")
    if (started.isFailure) {
      report { it.copy(busy = false, status = "Termux refused to start the relay: ${started.exceptionOrNull()?.message}") }
      return@Thread
    }
    report { it.copy(status = "Waiting for the relay…") }
    step("waiting for ${TermuxBridge.STATE_FILE}")
    // Twelve seconds is long enough for node and Pi to have said something; if the relay has not
    // appeared by then, the most likely cause is the one setting only a person can change, and the
    // sheet should say so while it keeps waiting rather than after a minute of silence.
    val hint = Thread {
      // The interrupt is this thread's own stop signal — the start resolved before the hint was
      // needed. An uncaught InterruptedException here killed the whole app on every successful
      // start: the process dies with the thread, and the reader watched the app vanish the moment
      // the relay answered. Catching it is not polish; it is the difference between "Connected" and
      // a crash report.
      try {
        Thread.sleep(12_000)
      } catch (_: InterruptedException) {
        return@Thread
      }
      if (piBackend.busy && !piBackend.connected) {
        report {
          it.copy(
            status = "Still waiting. If this never connects, Termux is refusing external apps: set " +
              "allow-external-apps=true in ~/.termux/termux.properties, then run termux-reload-settings.",
          )
        }
      }
    }.apply { isDaemon = true; start() }
    val handshake = awaitHandshake(token)
    hint.interrupt()
    step("handshake=${handshake?.optInt("port")} log=${TermuxBridge.tailLog(2).replace('\n', ' ')}")
    if (handshake == null) {
      val log = TermuxBridge.tailLog()
      report {
        it.copy(
          busy = false,
          status = "The relay did not appear within ${HANDSHAKE_TIMEOUT_MS / 1000}s.",
          log = log.ifBlank { "No relay log. Termux may be refusing external apps: check allow-external-apps=true in ~/.termux/termux.properties." },
        )
      }
      return@Thread
    }
    val port = handshake.optInt("port")
    val client = newRelayClient()
    val connected = client.connect(port, token)
    connected.fold(
      onSuccess = { auth ->
        val piPid = auth.optJSONObject("relay")?.optInt("pi")?.takeIf { it > 0 }
        if (auth.optJSONObject("relay")?.has("pi") == false || piPid == null) {
          // The relay is up but Pi itself never started: the usual cause is that the npm package is
          // not installed in Termux yet. Say that, instead of reporting a connection to nothing.
          client.close()
          piRelay = null
          report {
            it.copy(
              busy = false,
              connected = false,
              status = "The relay is running, but Pi is not installed in Termux. Use \"Install Pi\" first.",
              log = TermuxBridge.tailLog(),
            )
          }
          return@Thread
        }
        piRelay = client
        report {
          it.copy(
            busy = false,
            connected = true,
            status = "Connected · pi pid $piPid in ${auth.optJSONObject("relay")?.optString("cwd").orEmpty()}",
          )
        }
        // One read-only command: proof that the channel carries Pi's own records, not just ours.
        step("connected pid=${auth.optJSONObject("relay")?.optInt("pid")} port=$port")
        client.send(JSONObject().put("id", "probe").put("type", "get_state"))
      },
      onFailure = { error ->
        step("handshake failed: ${error.message}")
        client.close()
        report { it.copy(busy = false, connected = false, status = "Handshake failed: ${error.message}", log = TermuxBridge.tailLog()) }
      },
    )
  }, "pi-relay-start").start()
}

/**
 * Install Pi into Termux, once.
 *
 * This is the Pi documentation's own Termux setup, run as one command. It needs the same
 * `allow-external-apps` grant as the relay, and its progress is read back from a log in shared
 * storage (the app cannot read Termux's stdout). Nothing is implied by the tap: the sheet shows the
 * last lines of that log, including the failure.
 */
internal fun MainActivity.installPiInTermux() {
  if (piBackend.busy) return
  val availability = piBackend.availability ?: TermuxBridge.availability(this, hasAllFilesAccess())
  val blocker = TermuxBridge.blocker(availability)
  if (blocker != null) {
    piBackend = piBackend.copy(availability = availability, status = blocker)
    return
  }
  val staged = TermuxBridge.installPi(this)
  step("installPi=$staged")
  piBackend = piBackend.copy(
    availability = availability,
    status = if (staged.isSuccess) "Installing Pi in Termux — this downloads node and the npm package." else "Could not start the install: ${staged.exceptionOrNull()?.message}",
    log = "",
  )
  if (staged.isFailure) return
  Thread({
    // The install is a package download plus an npm tree: minutes, not seconds. Tail the log while
    // it runs so the sheet shows progress rather than a still line.
    repeat(60) {
      try {
        Thread.sleep(3_000)
      } catch (error: InterruptedException) {
        return@Thread
      }
      val tail = TermuxBridge.tailInstallLog()
      report { it.copy(log = tail) }
      if (tail.contains("== done") || tail.contains("npm ERR!") || tail.contains("E: ")) {
        report {
          it.copy(
            status = if (tail.contains("== done")) "Pi is installed. Start the relay." else "The install failed; see the log below.",
          )
        }
        return@Thread
      }
    }
    report { it.copy(status = "The install is still running, or it stopped without saying so. Check the log below.") }
  }, "pi-install").start()
}

/** Block until the relay writes its handshake with this launch's token, or the timeout wins. */
private fun MainActivity.awaitHandshake(token: String): JSONObject? {
  val deadline = System.currentTimeMillis() + HANDSHAKE_TIMEOUT_MS
  while (System.currentTimeMillis() < deadline) {
    val handshake = TermuxBridge.readHandshake()
    // A handshake file left by an older launch carries an older token and is not this relay.
    if (handshake != null && handshake.optString("token") == token) return handshake
    try {
      Thread.sleep(400)
    } catch (error: InterruptedException) {
      return null
    }
  }
  return null
}

internal fun MainActivity.stopPiBackend() {
  // Set before close: the socket's onClosed runs on the reader thread and must not overwrite this
  // with "Disconnected", or the next resume would start the relay the person just stopped.
  piManualStop = true
  piRelay?.close()
  piRelay = null
  piBackend = piBackend.copy(connected = false, busy = false, status = "Stopped — Start brings it back.")
}

/** Update the sheet's state from the worker thread. */
private fun MainActivity.report(change: (PiBackendState) -> PiBackendState) {
  runOnUiThread { piBackend = change(piBackend) }
}

/**
 * One client for both ways in: a relay this launch started, and a relay already listening.
 *
 * Records land on the main thread as chat rows and, when Pi answered `get_state`, as the status
 * line. A text delta does not replace that line. Dialogs stay on [PiChatState.dialog] until the
 * screen answers them.
 */
private fun MainActivity.newRelayClient(): PiRelayClient = PiRelayClient(
  onRecords = { records -> applyRelayRecords(records) },
  // The relay's own log is the diagnosis a phone gives: it holds the pi spawn line and the exit
  // code, so a disconnect always arrives with the reason in the relay's words.
  onClosed = { reason ->
    val log = TermuxBridge.tailLog(3)
    runOnUiThread {
      if (piManualStop) {
        piBackend = piBackend.copy(
          connected = false,
          busy = false,
          status = "Stopped — Start brings it back.",
          log = log.ifBlank { piBackend.log },
        )
      } else {
        piBackend = piBackend.copy(
          connected = false,
          busy = false,
          status = reason?.let { "Disconnected: $it" } ?: "Disconnected",
          log = log.ifBlank { piBackend.log },
        )
        // The relay is gone on its own. A later resume may adopt or start a fresh one.
        piAutoconnectAttempted = false
      }
    }
  },
)

/** Fold a batch of Pi records into the chat, on the main thread. */
private fun MainActivity.applyRelayRecords(records: List<JSONObject>) {
  runOnUiThread {
    val chat = PiChatReducer.fromRecords(piBackend.chat, records)
    val probe = PiChatReducer.probeStatus(records)
    piBackend = piBackend.copy(chat = chat, status = probe ?: piBackend.status)
  }
}

// ---------------------------------------------------------------------------
// The relay chat: the app as what it becomes on this backend — the client
// ---------------------------------------------------------------------------

internal fun MainActivity.sendToPi() {
  val client = piRelay ?: return
  val draft = piBackend.chat.draft.trim()
  if (draft.isEmpty() || piBackend.chat.busy || piBackend.chat.dialog != null) return
  piBackend = piBackend.copy(chat = PiChatReducer.clearDraft(piBackend.chat))
  // The prompt is echoed back as the user row by Pi's own message_start, so it is not invented here.
  client.send(PiChatReducer.promptCommand("chat-${System.currentTimeMillis()}", draft, piBackend.chat.busy))
}

internal fun MainActivity.setPiDraft(draft: String) {
  piBackend = piBackend.copy(chat = PiChatReducer.setDraft(piBackend.chat, draft))
}

/**
 * Answer the dialog Pi is blocked on.
 *
 * The card closes before the reply is sent, so a second tap cannot answer twice. `confirm` uses
 * `confirmed`; `select`, `input` and `editor` use `value`; a dismissal is `cancelled`.
 */
internal fun MainActivity.answerPiDialog(confirmed: Boolean? = null, value: String? = null, cancel: Boolean = false) {
  val dialog = piBackend.chat.dialog ?: return
  val client = piRelay ?: return
  val response = when {
    cancel -> PiChatReducer.cancelResponse(dialog.id)
    dialog.method == "confirm" -> PiChatReducer.confirmResponse(dialog.id, confirmed == true)
    else -> PiChatReducer.valueResponse(dialog.id, value.orEmpty())
  }
  piBackend = piBackend.copy(chat = PiChatReducer.clearDialog(piBackend.chat))
  client.send(response)
}

// ---------------------------------------------------------------------------
// Autoconnect: the relay stops being something the reader operates
// ---------------------------------------------------------------------------

/** Stop is remembered for the life of the process: autoconnect never un-presses a person's choice. */
internal var MainActivity.piManualStop: Boolean
  get() = piManualStopFlag
  set(value) {
    piManualStopFlag = value
  }

/**
 * Connect to the relay without being asked, from launch and from resume.
 *
 * dusk bot and OpenBot never make a person press "connect" to use their own computer; the app knows
 * everything needed to do it — the package, the permission, the script, the token — and the only
 * judgement is [TermuxBridge.autoconnectDecision], which is pure and tested. A failure is reported
 * on the home card rather than retried in a loop: autoconnect is one attempt per launch, and the
 * Start button remains the recovery.
 */
internal fun MainActivity.maybeAutoconnectPi() {
  if (piBackend.busy || piBackend.connected || piAutoconnectAttempted) return
  val availability = piBackend.availability ?: TermuxBridge.availability(this, hasAllFilesAccess())
  val decision = TermuxBridge.autoconnectDecision(availability, piBackend.connected, piBackend.busy, piManualStop)
  piAutoconnectAttempted = true
  piBackend = piBackend.copy(availability = availability)
  when {
    // The reason is the line the home card shows, including "Termux is not installed". Hiding it
    // left the card on "Not started" for the case the sheet exists to explain.
    decision.blockedReason != null ->
      piBackend = piBackend.copy(status = decision.blockedReason)
    decision.adoptHandshake -> {
      piBackend = piBackend.copy(status = "Connecting…")
      Thread({
        adoptRelay()
      }, "pi-autoconnect").start()
    }
    // startPiBackend already moves its blocking work off the main thread. Calling it from another
    // thread wrote Compose state off the main thread and could return before `busy` was visible.
    decision.start -> startPiBackend()
  }
}

/** Connect to a relay that is already listening, without starting anything. */
internal fun MainActivity.adoptRelay() {
  val handshake = TermuxBridge.readHandshake()
  val token = runCatching { java.io.File(TermuxBridge.TOKEN_FILE).readText().trim() }.getOrNull()
  val port = handshake?.optInt("port") ?: 0
  if (handshake == null || token == null || token.length < 16 || port <= 0) {
    runOnUiThread {
      piBackend = piBackend.copy(status = "The relay is not answering; Start will start a new one.")
      piAutoconnectAttempted = false
    }
    return
  }
  connectAdopted(port, token)
}

private fun MainActivity.connectAdopted(port: Int, token: String) {
  val client = newRelayClient()
  val connected = client.connect(port, token)
  connected.fold(
    onSuccess = {
      piRelay = client
      runOnUiThread {
        piBackend = piBackend.copy(
          busy = false,
          connected = true,
          status = "Connected",
        )
      }
      client.send(org.json.JSONObject().put("id", "probe").put("type", "get_state"))
    },
    onFailure = { error ->
      client.close()
      // The handshake named a dead port: it belongs to a relay that already exited, and the next
      // autoconnect attempt (or Start) should not keep adopting it.
      runOnUiThread {
        piBackend = piBackend.copy(
          busy = false,
          connected = false,
          status = "The relay is not answering; Start will start a new one.",
          log = error.message?.takeIf { it.isNotBlank() } ?: piBackend.log,
        )
        piAutoconnectAttempted = false
      }
    },
  )
}
