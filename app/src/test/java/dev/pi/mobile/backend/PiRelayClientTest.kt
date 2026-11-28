package dev.pi.mobile.backend

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The socket half of the Pi backend, against a server this test owns.
 *
 * The points that matter are the ones a phone gets wrong: a record split across reads, a U+2028
 * inside a prompt, a refused token, and a connection that dies without being asked to.
 */
class PiRelayClientTest {
  @Test
  fun `framing splits on LF only and keeps U+2028 inside a record`() {
    val buffer = RelayFraming.Buffer()
    val text = JSONObject().put("text", "a\u2028b\u2029c").toString() + "\n"
    val bytes = text.toByteArray()
    // One byte at a time: the worst case for a decoder that reads characters instead of bytes.
    val records = ArrayList<String>()
    for (byte in bytes) records.addAll(buffer.take(byteArrayOf(byte)))
    assertEquals(1, records.size)
    assertEquals("a\u2028b\u2029c", JSONObject(records[0]).getString("text"))
  }

  @Test
  fun `framing accepts CRLF and drops empty lines`() {
    val buffer = RelayFraming.Buffer()
    assertEquals(listOf("{\"a\":1}"), buffer.take("\r\n{\"a\":1}\r\n\n".toByteArray()))
  }

  @Test
  fun `a record that never ends is refused rather than buffered forever`() {
    val buffer = RelayFraming.Buffer()
    val big = ByteArray(RelayFraming.MAX_RECORD_BYTES + 1) { 'a'.code.toByte() }
    var threw = false
    try { buffer.take(big) } catch (error: IllegalStateException) { threw = true }
    assertTrue(threw)
  }

  @Test
  fun `connect authenticates, receives records as JSON and reports the close`() {
    val server = ServerSocket(0)
    val authLine = CountDownLatch(1)
    val received = CopyOnWriteArrayList<JSONObject>()
    val closed = CountDownLatch(1)
    var closeReason: String? = null
    val peer = Thread {
      server.accept().use { socket ->
        val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
        val auth = reader.readLine()
        authLine.countDown()
        assertEquals("auth", JSONObject(auth).getString("type"))
        assertEquals("token-1234567890", JSONObject(auth).getString("token"))
        val out = socket.getOutputStream()
        out.write("{\"type\":\"auth\",\"ok\":true,\"relay\":{\"version\":1,\"pid\":42}}\n".toByteArray())
        // Two records in one write, then one split across writes: the client must not care.
        out.write("{\"type\":\"a\"}\n{\"type\":\"b\"}".toByteArray())
        out.flush()
        Thread.sleep(50)
        out.write("}\n".toByteArray())
        out.flush()
        Thread.sleep(200)
        socket.close()
      }
    }
    peer.start()
    val client = PiRelayClient(
      onRecords = { records -> received.addAll(records) },
      onClosed = { reason -> closeReason = reason; closed.countDown() },
    )
    val result = client.connect(server.localPort, "token-1234567890")
    assertTrue(result.isSuccess)
    assertEquals(42, client.relay?.optInt("pid"))
    assertTrue("the client must write the handshake", authLine.await(5, TimeUnit.SECONDS))
    assertTrue(closed.await(5, TimeUnit.SECONDS))
    assertEquals(listOf("a", "b"), received.map { it.getString("type") })
    client.close()
    server.close()
    // A peer that goes away cleanly is reported as a close, not as an error: the screen decides what
    // to say, and "disconnected" is not a failure.
    assertNull(closeReason)
  }

  @Test
  fun `a refused token is an error, not a connected client`() {
    val server = ServerSocket(0)
    val peer = Thread {
      server.accept().use { socket ->
        BufferedReader(InputStreamReader(socket.getInputStream())).readLine()
        socket.getOutputStream().write("{\"type\":\"auth\",\"ok\":false,\"error\":\"token refused\"}\n".toByteArray())
        socket.getOutputStream().flush()
      }
    }
    peer.start()
    val client = PiRelayClient(onRecords = { }, onClosed = { })
    val result = client.connect(server.localPort, "wrong")
    assertTrue(result.isFailure)
    assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("token refused"))
    assertFalse(client.isConnected)
    server.close()
  }

  @Test
  fun `sending on a closed client reports failure instead of throwing`() {
    val client = PiRelayClient(onRecords = { }, onClosed = { })
    assertFalse(client.send(JSONObject().put("type", "prompt")))
    client.close()
    assertFalse(client.isConnected)
  }
}
