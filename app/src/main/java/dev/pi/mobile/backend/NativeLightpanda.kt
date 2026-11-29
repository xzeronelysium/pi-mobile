package dev.pi.mobile.backend

import android.content.Context
import android.os.Build
import android.system.Os
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONObject

/**
 * Lightpanda, running natively in the app — no server, no MCP, no second machine.
 *
 * The published aarch64 binary is a glibc ELF. Android's app seccomp filter answers several newer
 * syscalls glibc uses (faccessat2, rseq, set_robust_list, clone3) with a fatal `SIGSYS` instead of
 * `ENOSYS`, so running the loader directly kills the process. `liblightpanda_shim.so` is a tiny
 * ptrace launcher: it forks the loader, and at each SIGSYS stop it puts `-ENOSYS` in x0 and
 * suppresses the signal. That is exactly what glibc's own "kernel does not support this" fallbacks
 * test for, so the unmodified binary and unmodified glibc work unchanged.
 *
 * Two more Android facts shape this class:
 *  - Android's W^X rule only lets an app exec a file from its extracted `nativeLibraryDir`,
 *    never from app data. The executable files therefore stay there; symlinks in the cache dir
 *    give the glibc loader the `libc.so.6` / `libm.so.6` names it looks for.
 *  - Android has no `/etc/resolv.conf`, so glibc cannot resolve a hostname. `NativeBrowserProxy`
 *    is a loopback forward proxy that resolves with `InetAddress` and tunnels the connection.
 *
 * Each call runs one PandaScript with `lightpanda run`: a whole browsing session in one process
 * (open, read, click, fill, extract), which keeps the engine's footprint bounded and avoids
 * holding a second browser alive between turns.
 */
internal class NativeLightpanda(private val context: Context) : Closeable {
  private val lib = File(context.applicationInfo.nativeLibraryDir)
  private val root = File(context.cacheDir, "lightpanda")
  private val xdg = File(root, "xdg")
  private val prepared = AtomicBoolean(false)
  private val lock = Any()
  @Volatile private var proxy: NativeBrowserProxy? = null
  @Volatile private var closed = false

  private val shim = File(lib, "liblightpanda_shim.so")
  private val loader = File(lib, "liblightpanda_loader.so")
  private val engine = File(lib, "liblightpanda.so")

  /** Whether the arm64 engine is actually on this device. Other ABIs and missing files say no. */
  val available: Boolean
    get() = Build.SUPPORTED_ABIS.any { it == "arm64-v8a" } &&
      shim.isFile && loader.isFile && engine.isFile &&
      File(lib, "liblightpanda_libc.so").isFile && File(lib, "liblightpanda_libm.so").isFile

  private fun prepare() {
    if (prepared.get()) return
    synchronized(lock) {
      if (prepared.get()) return
      check(!closed) { "The native browser is closed" }
      root.mkdirs()
      xdg.mkdirs()
      // The names are the loader's contract, and the data dir must not collide with the `lightpanda`
      // symlink: XDG_DATA_HOME lives in its own subdirectory.
      link("liblightpanda_loader.so", "ld-linux-aarch64.so.1")
      link("liblightpanda_libc.so", "libc.so.6")
      link("liblightpanda_libm.so", "libm.so.6")
      link("liblightpanda.so", "lightpanda")
      prepared.set(true)
    }
  }

  private fun link(from: String, to: String) {
    val target = File(root, to)
    // File#delete predates the API 26 java.nio helpers and removes a stale symlink just as well.
    target.delete()
    Os.symlink(File(lib, from).absolutePath, target.absolutePath)
  }

  private fun proxyPort(): Int {
    proxy?.let { return it.port }
    synchronized(lock) {
      if (proxy == null) proxy = NativeBrowserProxy()
      return proxy!!.port
    }
  }

  /**
   * Run one PandaScript and return its stdout, bounded and with a real deadline.
   *
   * A timed-out process is destroyed; a body over the cap is drained but not retained, and the
   * result says it was cut. Neither can hang a tool round or quietly lie about completeness.
   */
  fun run(script: String, timeoutMs: Long): JSONObject {
    if (!available) return error("unavailable", "The native browser engine is not installed on this device/ABI")
    if (script.isBlank()) return error("invalid", "script is required")
    if (script.toByteArray(Charsets.UTF_8).size > MAX_SCRIPT_BYTES) {
      return error("too_large", "The script exceeds $MAX_SCRIPT_BYTES bytes")
    }
    val budget = timeoutMs.coerceIn(1_000L, 180_000L)
    return try {
      prepare()
      val port = proxyPort()
      val job = File(root, "job-${UUID.randomUUID().toString().take(8)}.js")
      job.writeText(script)
      val command = listOf(
        shim.absolutePath,
        loader.absolutePath,
        "--library-path", root.absolutePath,
        File(root, "lightpanda").absolutePath,
        "run", job.name,
        "--http-proxy", "http://127.0.0.1:$port",
        "--ca-path", "/system/etc/security/cacerts",
        "--log-level", "warn",
      )
      val builder = ProcessBuilder(command).apply {
        directory(root)
        redirectErrorStream(true)
        environment().apply {
          put("TMPDIR", root.absolutePath)
          put("HOME", root.absolutePath)
          put("XDG_CACHE_HOME", xdg.absolutePath)
          put("XDG_DATA_HOME", xdg.absolutePath)
          put("XDG_STATE_HOME", xdg.absolutePath)
        }
      }
      val process = builder.start()
      process.outputStream.close()
      // Read on a separate thread so a full pipe can never block the engine; the buffer is only
      // read back after the reader has joined, and both sides synchronize on it.
      val captured = ByteArrayOutputStream()
      val reader = Thread({
        val buffer = ByteArray(8192)
        val stream = process.inputStream
        try {
          while (true) {
            val read = stream.read(buffer)
            if (read < 0) break
            synchronized(captured) {
              if (captured.size() < MAX_OUTPUT_BYTES) captured.write(buffer, 0, read)
            }
          }
        } catch (_: Exception) {
          // A destroyed process closes the pipe; that is a timeout, handled below.
        }
      }, "pi-lightpanda-reader").apply { isDaemon = true; start() }
      // Process#waitFor(timeout) and #destroyForcibly are API 26; minSdk is 24. Poll exitValue()
      // instead and fall back to the API-1 destroy().
      val deadline = System.currentTimeMillis() + budget
      var finished = false
      while (System.currentTimeMillis() < deadline) {
        try {
          process.exitValue()
          finished = true
          break
        } catch (_: IllegalThreadStateException) {
          Thread.sleep(25L)
        }
      }
      if (!finished) process.destroy()
      reader.join(2_000)
      job.delete()
      val outcome = synchronized(captured) {
        String(captured.toByteArray(), Charsets.UTF_8) to captured.size()
      }
      val exit = if (finished) process.exitValue() else -1
      JSONObject()
        .put("ok", finished && exit == 0)
        .put("stdout", outcome.first)
        .put("exitCode", exit)
        .put("timedOut", !finished)
        .put("truncated", outcome.second >= MAX_OUTPUT_BYTES)
    } catch (error: Exception) {
      Log.println(Log.WARN, ConsoleRedaction.TAG, "browser.engine failed: ${error.message}")
      error("failed", error.message ?: "The native browser could not run")
    }
  }

  fun status(): JSONObject = JSONObject()
    .put("engine", "lightpanda")
    .put("available", available)
    .put("started", prepared.get())
    .put("proxyPort", proxy?.port ?: 0)

  override fun close() {
    closed = true
    proxy?.close()
    proxy = null
    // A timed-out run can leave its script behind; the next launch must not see stale jobs.
    root.listFiles { _, name -> name.startsWith("job-") && name.endsWith(".js") }
      ?.forEach { runCatching { it.delete() } }
  }

  companion object {
    const val MAX_SCRIPT_BYTES = 64 * 1024
    const val MAX_OUTPUT_BYTES = 256 * 1024

    private fun error(code: String, message: String) = JSONObject()
      .put("ok", false).put("code", code).put("message", message)
  }
}
