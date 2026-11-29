package dev.pi.mobile.backend

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The bundled headless browser, on a real app process.
 *
 * This is the part no JVM test can prove: an unmodified glibc ELF must actually exec from the app's
 * native library directory, survive Android's seccomp SIGSYS traps through the ptrace shim, reach
 * the loopback proxy, run a PandaScript and report its stdout. The first test needs no network;
 * the second reads a real HTTPS page, which exercises the proxy's DNS and CONNECT tunnel too.
 */
@RunWith(AndroidJUnit4::class)
class NativeLightpandaDeviceTest {
  @Test
  fun theBundledEngineStartsAndRunsAScript() {
    val host = NativeLightpanda(ApplicationProvider.getApplicationContext<Context>())
    try {
      val status = host.status()
      assumeTrue("arm64 engine not installed on this device", status.optBoolean("available"))

      val result = host.run("console.log(\"native-ok\");", 60_000)
      assertEquals(result.toString(), true, result.optBoolean("ok"))
      assertEquals(0, result.optInt("exitCode"))
      assertTrue(result.toString(), result.optString("stdout").contains("native-ok"))
      // The proxy is listening on loopback for the engine's DNS/TLS traffic.
      assertTrue(host.status().optInt("proxyPort") > 0)
    } finally {
      host.close()
    }
  }

  @Test
  fun theEngineReadsARealHttpsPageThroughTheLoopbackProxy() {
    val host = NativeLightpanda(ApplicationProvider.getApplicationContext<Context>())
    try {
      assumeTrue("arm64 engine not installed on this device", host.status().optBoolean("available"))
      val script = """
        const p = new Page();
        await p.goto("https://example.com", { waitUntil: "domcontentloaded" });
        console.log(await p.evaluate("JSON.stringify({url: location.href, title: document.title})"));
      """.trimIndent()
      val result = host.run(script, 90_000)
      assertEquals(result.toString(), true, result.optBoolean("ok"))
      assertTrue(result.toString(), result.optString("stdout").contains("Example Domain"))
    } finally {
      host.close()
    }
  }

  @Test
  fun aMissingOrOversizedScriptIsRefusedBeforeAProcessStarts() {
    val host = NativeLightpanda(ApplicationProvider.getApplicationContext<Context>())
    try {
      assumeTrue("arm64 engine not installed on this device", host.status().optBoolean("available"))
      val blank = host.run("   ", 10_000)
      assertEquals(false, blank.optBoolean("ok"))
      assertEquals("invalid", blank.optString("code"))
      val huge = host.run("x".repeat(NativeLightpanda.MAX_SCRIPT_BYTES + 1), 10_000)
      assertEquals(false, huge.optBoolean("ok"))
      assertEquals("too_large", huge.optString("code"))
    } finally {
      host.close()
    }
  }
}
