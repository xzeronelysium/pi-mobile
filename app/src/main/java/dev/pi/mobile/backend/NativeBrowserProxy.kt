package dev.pi.mobile.backend

import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * A loopback forward proxy for the bundled browser engine.
 *
 * glibc (and therefore Lightpanda) resolves names through `/etc/resolv.conf`, which Android does
 * not have; Android's own resolver lives in netd and is reached through `InetAddress`. Rather than
 * patching the binary, the engine is pointed at this proxy: it sends `CONNECT host:port` for HTTPS
 * and absolute-form requests for HTTP, and this proxy resolves the host with the platform resolver
 * and tunnels the bytes. TLS still terminates in the engine, using Android's system CA store.
 *
 * Nothing about this is reachable off the device: the listener is bound to 127.0.0.1 only.
 */
internal class NativeBrowserProxy : Closeable {
  private val server = ServerSocket()
  private val running = AtomicBoolean(true)
  private val connections = ConcurrentHashMap<Socket, Boolean>()

  /** Bound to loopback; the port is ephemeral and handed only to the engine process. */
  val port: Int = run {
    server.reuseAddress = true
    server.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0))
    server.localPort
  }

  init {
    Thread({ acceptLoop() }, "pi-browser-proxy").apply { isDaemon = true; start() }
  }

  private fun acceptLoop() {
    while (running.get() && !server.isClosed) {
      val client = try {
        server.accept()
      } catch (error: SocketException) {
        return
      } catch (error: Exception) {
        continue
      }
      connections[client] = true
      client.soTimeout = IDLE_TIMEOUT_MS
      Thread({ handle(client) }, "pi-browser-proxy-client").apply { isDaemon = true; start() }
    }
  }

  private fun handle(client: Socket) {
    try {
      val input = client.getInputStream()
      val output = client.getOutputStream()
      val (head, extra) = readHead(input) ?: return
      val lines = head.split("\r\n")
      val request = lines.firstOrNull()?.split(' ') ?: return
      if (request.size < 3) return
      val method = request[0]
      val target = request[1]

      if (method.equals("CONNECT", ignoreCase = true)) {
        val host = target.substringBeforeLast(':')
        val port = target.substringAfterLast(':', "443").toIntOrNull() ?: return
        val upstream = connect(host, port) ?: return
        try {
          output.write(CONNECTED)
          output.flush()
          if (extra.isNotEmpty()) upstream.getOutputStream().write(extra)
          tunnel(input, output, upstream)
        } finally {
          upstream.close()
        }
        return
      }

      if (!target.startsWith("http://") && !target.startsWith("https://")) {
        output.write(BAD_REQUEST)
        output.flush()
        return
      }
      val uri = URI(target)
      val host = uri.host ?: return
      val port = if (uri.port > 0) uri.port else 80
      val upstream = connect(host, port) ?: return
      try {
        // Origin-form request line. Proxy-only headers are dropped; every origin header (including
        // Content-Length and Transfer-Encoding) is kept verbatim, so a POST body needs no parsing.
        // `Connection: close` makes the response end deterministically.
        val forwarded = lines.drop(1).filter { line ->
          line.substringBefore(':', "").lowercase() !in PROXY_HEADERS
        }
        val rewritten = buildString {
          append(method).append(' ').append(uri.rawPath ?: "/")
          append(uri.rawQuery?.let { "?$it" } ?: "").append(" HTTP/1.1\r\n")
          append("Host: ").append(host).append(if (port != 80) ":$port" else "").append("\r\n")
          for (line in forwarded) append(line).append("\r\n")
          append("Connection: close\r\n\r\n")
        }
        upstream.getOutputStream().write(rewritten.toByteArray(Charsets.US_ASCII))
        if (extra.isNotEmpty()) upstream.getOutputStream().write(extra)
        upstream.getOutputStream().flush()
        tunnel(input, output, upstream)
      } finally {
        upstream.close()
      }
    } catch (error: Exception) {
      Log.println(Log.WARN, ConsoleRedaction.TAG, "browser.proxy failed: ${error.message}")
    } finally {
      connections.remove(client)
      runCatching { client.close() }
    }
  }

  private fun connect(host: String, port: Int): Socket? = runCatching {
    Socket().also { socket ->
      socket.connect(InetSocketAddress(InetAddress.getByName(host), port), CONNECT_TIMEOUT_MS)
      socket.soTimeout = IDLE_TIMEOUT_MS
    }
  }.getOrNull()

  /** Read through the end of the head; anything already read beyond it belongs to the body. */
  private fun readHead(input: InputStream): Pair<String, ByteArray>? {
    val buffer = ByteArrayOutputStream()
    val chunk = ByteArray(4096)
    while (buffer.size() < MAX_HEAD_BYTES) {
      val read = input.read(chunk)
      if (read < 0) return null
      buffer.write(chunk, 0, read)
      val bytes = buffer.toByteArray()
      val at = bytes.indexOfSubsequence(HEAD_END)
      if (at >= 0) {
        return String(bytes, 0, at, Charsets.US_ASCII) to bytes.copyOfRange(at + HEAD_END.size, bytes.size)
      }
    }
    return null
  }

  private fun ByteArray.indexOfSubsequence(needle: ByteArray): Int {
    if (size < needle.size) return -1
    outer@ for (i in 0..(size - needle.size)) {
      for (j in needle.indices) if (this[i + j] != needle[j]) continue@outer
      return i
    }
    return -1
  }

  private fun pipe(input: InputStream, output: OutputStream) {
    val buffer = ByteArray(16 * 1024)
    try {
      while (true) {
        val read = input.read(buffer)
        if (read < 0) break
        output.write(buffer, 0, read)
        output.flush()
      }
    } catch (_: Exception) {
      // A closed side is how either tunnel ends.
    }
  }

  /**
   * Both directions, with the response on this thread. The origin closes when the response ends
   * (`Connection: close`), which ends the tunnel; the request-side thread is then interrupted.
   * Bytes after the head are forwarded as-is, so fixed-length and chunked bodies both work.
   */
  private fun tunnel(clientIn: InputStream, clientOut: OutputStream, upstream: Socket) {
    val toOrigin = Thread({ pipe(clientIn, upstream.getOutputStream()) }, "pi-proxy-c2s")
      .apply { isDaemon = true; start() }
    pipe(upstream.getInputStream(), clientOut)
    runCatching { upstream.close() }
    toOrigin.interrupt()
  }

  override fun close() {
    running.set(false)
    runCatching { server.close() }
    for (socket in connections.keys.toList()) runCatching { socket.close() }
    connections.clear()
  }

  companion object {
    private const val CONNECT_TIMEOUT_MS = 20_000
    private const val IDLE_TIMEOUT_MS = 120_000
    private const val MAX_HEAD_BYTES = 64 * 1024
    private val PROXY_HEADERS = setOf("proxy-connection", "proxy-authorization", "connection", "host")
    private val HEAD_END = "\r\n\r\n".toByteArray(Charsets.US_ASCII)
    private val CONNECTED = "HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray(Charsets.US_ASCII)
    private val BAD_REQUEST = "HTTP/1.1 400 Bad Request\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII)
  }
}
