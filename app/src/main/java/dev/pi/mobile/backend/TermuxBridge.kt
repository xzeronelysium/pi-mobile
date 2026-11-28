package dev.pi.mobile.backend

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import org.json.JSONObject
import java.io.File

/**
 * The one door between this app and a Pi running under Termux.
 *
 * Termux cannot be embedded, and it cannot hand another app its stdio, so the only supported way to
 * start something inside it is `RUN_COMMAND`: a foreground-service intent that carries a script path
 * and arguments. Two things are therefore true, and both are the user's to arrange:
 *
 * - Termux must be installed from F-Droid or its GitHub releases. The Play build is deprecated.
 * - `allow-external-apps=true` must be set in `~/.termux/termux.properties`. Without it Termux
 *   refuses the intent at the OS level, and no amount of app-side code changes that.
 *
 * This class reports those states honestly instead of pretending a start worked: [availability] is
 * read from the package manager and the permission grant, and a refused start is a typed result.
 */
object TermuxBridge {
  const val PACKAGE = "com.termux"
  // The service name must be fully qualified: `ComponentName` does not expand a leading dot the way a
  // manifest does, and a relative name resolves to nothing ("Unable to start service … not found").
  private const val SERVICE = "$PACKAGE.app.RunCommandService"
  private const val ACTION_RUN = "com.termux.RUN_COMMAND"
  const val PERMISSION = "com.termux.permission.RUN_COMMAND"

  /** Where the relay and its handshake file live: shared storage, readable by Termux and by us. */
  const val RELAY_DIR = "/sdcard/Pi"
  const val RELAY_SCRIPT = "$RELAY_DIR/pi-relay.mjs"
  const val STATE_FILE = "$RELAY_DIR/relay.json"
  const val LOG_FILE = "$RELAY_DIR/relay.log"
  const val TOKEN_FILE = "$RELAY_DIR/token"
  /** Where Pi works. Shared storage, because Termux's uid cannot enter this app's private folders. */
  const val WORK_DIR = "$RELAY_DIR/work"

  /** What the app can honestly say about Termux right now. */
  data class Availability(
    val installed: Boolean,
    /** True when this app holds `com.termux.permission.RUN_COMMAND`, which RUN_COMMAND requires. */
    val permitted: Boolean,
    /** True when the app may write [RELAY_DIR], which needs All files access on shared storage. */
    val sharedStorage: Boolean,
  ) {
    val ready: Boolean get() = installed && permitted && sharedStorage
  }

  fun availability(context: Context, sharedStorageGranted: Boolean): Availability {
    val installed = runCatching {
      context.packageManager.getPackageInfo(PACKAGE, 0)
    }.isSuccess
    val permitted = context.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED
    return Availability(installed = installed, permitted = permitted, sharedStorage = sharedStorageGranted)
  }

  /** Why a start cannot happen, in the words the sheet shows. Null when it can. */
  fun blocker(availability: Availability): String? = when {
    !availability.installed -> "Termux is not installed. Install it from F-Droid or its GitHub releases — not the Play Store build."
    !availability.permitted -> "This app has not been granted com.termux.permission.RUN_COMMAND yet. Grant it, then try again."
    !availability.sharedStorage -> "All files access is needed to place the relay where Termux can read it."
    else -> null
  }

  /**
   * Write the relay and a fresh token where Termux can read them.
   *
   * The token is minted here, not read from Termux: the app is the side that has to trust the relay,
   * and a file only this app writes is a file only Termux and this app can read. Both files are
   * rewritten on every start, so a token from an older launch cannot be reused.
   */
  fun stageRelay(context: Context, token: String): Result<File> = runCatching {
    val directory = File(RELAY_DIR)
    if (!directory.isDirectory && !directory.mkdirs()) throw IllegalStateException("Could not create $RELAY_DIR")
    val script = File(RELAY_SCRIPT)
    context.assets.open("pi-relay/pi-relay.mjs").use { input ->
      script.outputStream().use { output -> input.copyTo(output) }
    }
    // A shell script is data to the interpreter, so this is how Termux runs it (`node <path>`); the
    // file is still marked readable so a person can open it and read what will run.
    script.setReadable(true, false)
    File(TOKEN_FILE).writeText(token)
    script
  }

  /**
   * Start the relay inside Termux.
   *
   * The command is an absolute path to Termux's own `node` and this app's staged script — no shell,
   * no `PATH` lookup, nothing a stale environment could redirect. It runs in the background so
   * closing the terminal session does not end it.
   */
  fun startRelay(context: Context, botFolder: String, extraArgs: List<String> = emptyList()): Result<Unit> = runCatching {
    val token = File(TOKEN_FILE).readText().trim()
    require(token.length >= 16) { "Stage the relay before starting it" }
    // Started through `bash -c` for one reason: the redirect. RUN_COMMAND passes argv, not a shell
    // line, so without this a crash inside node (a missing module, a bad flag, a stack trace) would
    // go to a terminal session nobody is looking at — the failure mode this code just spent an hour
    // chasing. With it, `/sdcard/Pi/relay.log` holds whatever node said before it died.
    val command = buildString {
      append("exec /data/data/").append(PACKAGE).append("/files/usr/bin/node ")
      append(RELAY_SCRIPT)
      append(" --port 0")
      append(" --token ").append(token)
      append(" --state ").append(STATE_FILE)
      append(" --log ").append(LOG_FILE)
      append(" --cwd ").append(botFolder)
      for (arg in extraArgs) append(' ').append(arg)
      append(" >> ").append(LOG_FILE).append(" 2>&1")
    }
    val intent = Intent(ACTION_RUN).apply {
      component = ComponentName(PACKAGE, SERVICE)
      putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/$PACKAGE/files/usr/bin/bash")
      putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-c", command))
      putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
      // Termux's own default session action is "switch to the new session AND OPEN THE ACTIVITY"
      // (TermuxService.handleSessionAction), which is why every Start yanked the reader into the
      // terminal. "2" means switch to the session but do NOT open the activity: if the background
      // flag is honored this extra is ignored entirely, and if it ever is not, the app stays put.
      putExtra("com.termux.RUN_COMMAND_SESSION_ACTION", "2")
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
    else context.startService(intent)
  }

  const val INSTALL_SCRIPT = "$RELAY_DIR/install-pi.sh"
  const val INSTALL_LOG = "$RELAY_DIR/install.log"

  /**
   * Install Pi inside Termux: `pkg install nodejs git` and the npm package, in the background.
   *
   * The same one-time setup the Pi documentation gives for Termux, run for the person instead of
   * asking them to type it. Its output goes to a log in shared storage, because the app cannot read
   * Termux's own stdout — the sheet tails that file, so "it is installing" and "it failed" are
   * different things on screen instead of one spinner.
   */
  fun installPi(context: Context): Result<Unit> = runCatching {
    val script = File(INSTALL_SCRIPT)
    script.writeText(
      """
      #!/data/data/$PACKAGE/files/usr/bin/bash
      # Step by step, and every step says what it did: the log is the only thing a person can see from
      # outside Termux. `libicu` is not optional — Termux's nodejs links against it, and a missing copy
      # makes `node` refuse to start at all ("CANNOT LINK EXECUTABLE"), which reads like a broken install
      # of this app rather than a missing library.
      echo "== pkg install nodejs git libicu"
      pkg install -y nodejs git libicu || echo "== pkg install failed"
      echo "== node --version"
      node --version || echo "== node does not run"
      echo "== npm install @earendil-works/pi-coding-agent"
      npm install -g --ignore-scripts @earendil-works/pi-coding-agent || echo "== npm install failed"
      # npm writes `#!/usr/bin/env node`, and Termux has no /usr/bin/env, so the launcher npm
      # leaves in Termux's bin directory is born broken ("bad interpreter"). Termux ships the tool
      # that rewrites those shebangs; the path is hardcoded because it is Termux's own prefix, not
      # a variable this side knows.
      echo "== termux-fix-shebang"
      termux-fix-shebang /data/data/com.termux/files/usr/bin/pi 2>/dev/null || echo "== shebang fix failed"
      echo "== pi --version"
      pi --version || echo "== pi does not run"
      echo "== done"
      """.trimIndent() + "\n",
    )
    script.setReadable(true, false)
    // `bash -c` is the only way to get the redirect: RUN_COMMAND passes argv, not a shell line.
    val intent = Intent(ACTION_RUN).apply {
      component = ComponentName(PACKAGE, SERVICE)
      putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/$PACKAGE/files/usr/bin/bash")
      putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-c", "bash $INSTALL_SCRIPT > $INSTALL_LOG 2>&1"))
      putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
      // Same as the relay: never open the terminal on the reader.
      putExtra("com.termux.RUN_COMMAND_SESSION_ACTION", "2")
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
    else context.startService(intent)
  }

  /** The tail of the install log, for the sheet's progress line. */
  fun tailInstallLog(lines: Int = 6): String = runCatching {
    File(INSTALL_LOG).readLines().takeLast(lines).joinToString("\n")
  }.getOrDefault("")

  /**
   * The folder Pi runs in for a bot.
   *
   * Deliberately NOT the bot's app-private folder: the relay runs as Termux's user, which cannot
   * enter another app's data directory at all. Shared storage is the one place both sides can reach,
   * and it is the phone's own disk either way — "their computer is the phone" does not stop being
   * true because the path starts with /sdcard.
   */
  fun workDir(botId: String): String {
    val safe = botId.ifBlank { "default" }.replace(Regex("[^A-Za-z0-9._-]"), "_")
    val directory = File("$WORK_DIR/$safe")
    directory.mkdirs()
    return directory.path
  }

  /** The relay's handshake: the port and token it is listening on, once it is listening. */
  fun readHandshake(): JSONObject? = runCatching {
    val text = File(STATE_FILE).readText()
    JSONObject(text)
  }.getOrNull()

  /** The last lines of the relay's own log, for the sheet's status line. */
  fun tailLog(lines: Int = 6): String = runCatching {
    File(LOG_FILE).readLines().takeLast(lines).joinToString("\n")
  }.getOrDefault("")


  /**
   * What autoconnect should do on this launch, decided from facts only.
   *
   * The decision is pure so it is testable without a phone: a Termux that cannot run commands never
   * gets a start fired at it, a relay that is already listening is adopted instead of duplicated,
   * and a person who pressed Stop is never quietly overridden (their choice stands until the next
   * launch of the app).
   */
  data class AutoconnectDecision(
    /** Adopt an already-listening relay: its handshake names a port and this launch's token is not needed. */
    val adoptHandshake: Boolean,
    /** Start a fresh relay: stage the script, mint a token, fire RUN_COMMAND. */
    val start: Boolean,
    /** The reason nothing should happen, in the words the home card shows. */
    val blockedReason: String? = null,
  )

  fun autoconnectDecision(
    availability: Availability,
    connected: Boolean,
    busy: Boolean,
    manualStop: Boolean,
  ): AutoconnectDecision = when {
    connected || busy -> AutoconnectDecision(adoptHandshake = false, start = false)
    !availability.ready -> AutoconnectDecision(
      adoptHandshake = false,
      start = false,
      blockedReason = TermuxBridge.blocker(availability),
    )
    // Stop is a person's answer; autoconnect is not allowed to un-press it this launch.
    manualStop -> AutoconnectDecision(adoptHandshake = false, start = false, blockedReason = "Stopped — Start brings it back.")
    // A handshake file left by a live relay is adopted: connecting is cheaper than starting, and
    // starting would orphan the process that is already answering.
    readHandshake() != null -> AutoconnectDecision(adoptHandshake = true, start = false)
    else -> AutoconnectDecision(adoptHandshake = false, start = true)
  }
}
