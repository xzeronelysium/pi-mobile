package dev.pi.mobile.backend

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean

/**
 * LF framing, byte for byte.
 *
 * The rule the relay and Pi both follow: a record ends at `0x0A` and nowhere else. A JSON string may
 * legally contain U+2028 and U+2029, so anything that splits on a character reader (Kotlin's
 * `readLine()` does not, but a charset-decoding buffered reader can mangle a multi-byte sequence
 * split across reads) would corrupt a prompt at random. This accumulates bytes between 0x0A bytes and
 * decodes each complete record whole.
 */
object RelayFraming {
  /** The largest record a client will assemble; a peer that never sends a newline is refused. */
  const val MAX_RECORD_BYTES = 8 * 1024 * 1024

  class Buffer {
    private val pending = ByteArrayOutputStream()

    /** Feed raw bytes, take back every complete record as text. A CR before the LF is dropped. */
    fun take(chunk: ByteArray, length: Int = chunk.size): List<String> {
      val records = ArrayList<String>(1)
      var start = 0
      for (index in 0 until length) {
        if (chunk[index] != 0x0A.toByte()) continue
        if (pending.size() > 0) {
          pending.write(chunk, start, index - start)
          val bytes = pending.toByteArray()
          pending.reset()
          val end = if (bytes.isNotEmpty() && bytes.last() == 0x0D.toByte()) bytes.size - 1 else bytes.size
          if (end > 0) records.add(String(bytes, 0, end, Charsets.UTF_8))
        } else {
          // The common case: a whole record inside one read, encoded straight into a string.
          val end = if (index > start && chunk[index - 1] == 0x0D.toByte()) index - 1 else index
          if (end > start) records.add(String(chunk, start, end - start, Charsets.UTF_8))
        }
        start = index + 1
      }
      if (start < length) pending.write(chunk, start, length - start)
      if (pending.size() > MAX_RECORD_BYTES) {
        pending.reset()
        throw IllegalStateException("Record exceeds $MAX_RECORD_BYTES bytes")
      }
      return records
    }

    fun clear() = pending.reset()
  }
}

/**
 * The app's client for the Pi relay inside Termux.
 *
 * It is deliberately dumb: authenticate once, then hand every record the relay sends to [onRecords]
 * untouched. Everything above this — turning Pi's `message_update` into transcript rows — belongs to
 * the screen, not to the socket. Nothing here retries: a connection that drops is reported once, and
 * the caller decides whether a new relay should be started.
 */
class PiRelayClient(
  private val onRecords: (List<JSONObject>) -> Unit,
  /** Called exactly once, with the reason, when the connection ends. */
  private val onClosed: (String?) -> Unit,
  private val socketFactory: () -> Socket = { Socket() },
) : Closeable {
  private var socket: Socket? = null
  private var reader: Thread? = null
  private val closed = AtomicBoolean(false)
  @Volatile private var handshake: JSONObject? = null

  /** The relay's own facts from the handshake (`version`, `pid`, `cwd`), once authenticated. */
  val relay: JSONObject? get() = handshake
  val isConnected: Boolean get() = socket?.isConnected == true && !closed.get()

  /**
   * Connect and authenticate. Blocking: call it off the main thread, which is why it takes the token
   * rather than reading it from a file itself — the caller has already staged that file.
   */
  fun connect(port: Int, token: String, timeoutMs: Int = 5_000): Result<JSONObject> = runCatching {
    if (isConnected) throw IllegalStateException("Already connected")
    val next = socketFactory().apply { connect(InetSocketAddress("127.0.0.1", port), timeoutMs) }
    socket = next
    closed.set(false)
    // A handshake that fails leaves nothing behind: a half-open socket would make `isConnected` true
    // for a client that never authenticated.
    try {
      val (auth, carried) = handshake(next, token, timeoutMs)
      handshake = auth.optJSONObject("relay")
      startReader(next.getInputStream(), carried.buffer, carried.records)
      auth
    } catch (error: Throwable) {
      runCatching { next.close() }
      socket = null
      closed.set(true)
      throw error
    }
  }

  /** What the handshake read, including any records that arrived in the same read as it. */
  private class Handshake(val buffer: RelayFraming.Buffer, val records: List<JSONObject>)

  private fun handshake(next: Socket, token: String, timeoutMs: Int): Pair<JSONObject, Handshake> {
    val output = next.getOutputStream()
    output.write("${JSONObject().put("type", "auth").put("token", token)}\n".toByteArray())
    output.flush()

    // The handshake is read inline, before the reader thread exists: the first record means something
    // different from every later one, and a UI must not see Pi's stream before it is authorised.
    val buffer = RelayFraming.Buffer()
    val input = next.getInputStream()
    val deadline = System.currentTimeMillis() + timeoutMs
    var auth: JSONObject? = null
    // Records that arrived in the same read as the handshake belong to the reader, not to this loop:
    // dropping them would lose the first thing Pi said.
    val carried = ArrayList<JSONObject>(2)
    while (auth == null) {
      if (System.currentTimeMillis() > deadline) throw IllegalStateException("The relay did not answer the handshake")
      val chunk = ByteArray(8 * 1024)
      val read = input.read(chunk)
      if (read < 0) throw IllegalStateException("The relay closed before the handshake")
      for (record in buffer.take(chunk, read)) {
        val parsed = runCatching { JSONObject(record) }.getOrNull() ?: continue
        if (parsed.optString("type") != "auth") {
          // Before OR after the batch that answered the handshake: the record belongs to the
          // reader. A drop here lost the first thing Pi said whenever TCP delivered the handshake
          // and the first records in the same segment.
          carried.add(parsed)
          continue
        }
        if (!parsed.optBoolean("ok")) throw IllegalStateException(parsed.optString("error").ifBlank { "The relay refused this app" })
        auth = parsed
      }
    }
    return auth to Handshake(buffer, carried)
  }

  private fun startReader(input: InputStream, carried: RelayFraming.Buffer, firstRecords: List<JSONObject>) {
    val thread = Thread({
      val reason = try {
        if (firstRecords.isNotEmpty()) onRecords(firstRecords)
        val chunk = ByteArray(16 * 1024)
        while (!closed.get()) {
          val read = input.read(chunk)
          if (read < 0) break
          val records = carried.take(chunk, read).mapNotNull { line ->
            runCatching { JSONObject(line) }.getOrNull()
          }
          if (records.isNotEmpty()) onRecords(records)
        }
        null
      } catch (error: Exception) {
        if (closed.get()) null else error.message ?: error.javaClass.simpleName
      } finally {
        closed.set(true)
        runCatching { socket?.close() }
      }
      onClosed(reason)
    }, "pi-relay-reader")
    thread.isDaemon = true
    reader = thread
    thread.start()
  }

  /** One record to Pi. False when the socket is gone, so a caller never believes a send landed. */
  fun send(record: JSONObject): Boolean {
    val current = socket ?: return false
    if (closed.get()) return false
    return runCatching {
      synchronized(this) {
        val output = current.getOutputStream()
        output.write("${record}\n".toByteArray())
        output.flush()
      }
      true
    }.getOrDefault(false)
  }

  /** Ask the relay for a pong. Only tells a dead socket from a quiet agent — never a prompt. */
  fun ping(): Boolean = send(JSONObject().put("type", "ping"))

  override fun close() {
    closed.set(true)
    runCatching { socket?.close() }
    socket = null
  }
}
