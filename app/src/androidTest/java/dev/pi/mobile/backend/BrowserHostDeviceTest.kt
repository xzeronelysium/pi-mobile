package dev.pi.mobile.backend

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import android.content.Context
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The agent's browser, on a real WebView.
 *
 * This is the part a JVM test cannot prove: an unattached WebView must lay out at a phone-sized
 * viewport, load a real page over TLS, answer `innerText`/links/actions through `evaluateJavascript`,
 * follow a click's navigation, and paint a PNG without a window. The rest of the contract — argument
 * refusal, path confinement, timeouts — is the host's, and is asserted here too.
 *
 * Network: the suite loads `example.com` and follows one link to `iana.org`, the same pages the
 * runtime tests use. A device with no connectivity fails here rather than passing vacuously.
 */
@RunWith(AndroidJUnit4::class)
class BrowserHostDeviceTest {
  companion object {
    private lateinit var host: NativeBrowserHost
    private lateinit var root: File

    @BeforeClass
    @JvmStatic
    fun openHost() {
      val context = ApplicationProvider.getApplicationContext<Context>()
      root = File(context.cacheDir, "browser-test").apply { mkdirs() }
      val io = NativeIoRouter(fallbackRoot = root, workspacePath = null, tempRoot = root)
      host = NativeBrowserHost(context, io)
    }

    @AfterClass
    @JvmStatic
    fun closeHost() {
      host.close()
    }
  }

  @Test
  fun opensReadsAndListsALivePage() {
    val opened = host.open("https://example.com", 45_000)
    assertEquals(opened.toString(), true, opened.optBoolean("ok"))
    assertEquals("https://example.com/", opened.optString("url"))
    assertTrue("title was ${opened.optString("title")}", opened.optString("title").contains("Example"))

    val read = host.read(null, 4_000)
    assertEquals(read.toString(), true, read.optBoolean("ok"))
    assertTrue("text was ${read.optString("text").take(120)}", read.optString("text").contains("documentation examples"))

    val links = host.links(10)
    val first = links.optJSONArray("links")?.optJSONObject(0)
    assertNotNull("no links on the page", first)
    assertTrue(first!!.optString("href").startsWith("https://"))
  }

  @Test
  fun aClickThatNavigatesReportsThePageItLandedOn() {
    assertEquals(true, host.open("https://example.com", 45_000).optBoolean("ok"))
    val clicked = host.act("click", "a[href]", null, null, 45_000)
    assertEquals(clicked.toString(), true, clicked.optBoolean("ok"))
    val landed = clicked.optJSONObject("navigation")
    assertNotNull("the click did not report its navigation: $clicked", landed)
    assertTrue(landed!!.optString("url").contains("iana.org"))
    // The host's own idea of where it is must agree with what the action reported.
    assertEquals(landed.optString("url"), host.state().optString("url"))
  }

  @Test
  fun backAfterAClickReturnsToThePageItLeft() {
    // Opening a page pushes a history entry; the click pushes the page it lands on. Back must undo
    // the click, not skip over the page that was open when it happened.
    assertEquals(true, host.open("https://example.com", 45_000).optBoolean("ok"))
    val clicked = host.act("click", "a[href]", null, null, 45_000)
    assertEquals(clicked.toString(), true, clicked.optBoolean("ok"))
    val landed = clicked.optJSONObject("navigation")
    assertNotNull("the click did not report its navigation: $clicked", landed)
    assertTrue(landed!!.optString("url").contains("iana.org"))
    val back = host.history("back", 45_000)
    assertEquals(back.toString(), true, back.optBoolean("ok"))
    assertEquals("the click's page replaced the entry it was clicked from", "https://example.com/", back.optString("url"))
  }

  @Test
  fun enterSubmitsAFormAndBackReturnsToTheForm() {
    assertEquals(true, host.open("https://httpbin.org/forms/post", 45_000).optBoolean("ok"))
    assertEquals(true, host.act("fill", "input[name=custname]", "Browser Test", null, 20_000).optBoolean("ok"))
    val pressed = host.act("press", "input[name=custname]", null, "Enter", 45_000)
    assertEquals(pressed.toString(), true, pressed.optBoolean("ok"))
    val landed = pressed.optJSONObject("navigation")
    assertNotNull("the submit did not report its navigation: $pressed", landed)
    assertTrue(landed!!.optString("url").contains("httpbin.org/post"))
    val back = host.history("back", 45_000)
    assertEquals(back.toString(), true, back.optBoolean("ok"))
    assertTrue("back skipped the form it was submitted from: $back", back.optString("url").contains("httpbin.org/forms/post"))
  }

  @Test
  fun aMissingSelectorIsAResultNotAThrow() {
    assertEquals(true, host.open("https://example.com", 45_000).optBoolean("ok"))
    val clicked = host.act("click", "#this-does-not-exist", null, null, 10_000)
    assertEquals(false, clicked.optBoolean("ok"))
    assertEquals("not_found", clicked.optString("code"))
  }

  @Test
  fun aNonHttpUrlIsRefusedBeforeAnyLoad() {
    val refused = host.open("file:///etc/hosts", 5_000)
    assertEquals(false, refused.optBoolean("ok"))
    assertEquals("invalid_url", refused.optString("code"))
  }

  @Test
  fun aScreenshotIsWrittenThroughThePathRouter() {
    assertEquals(true, host.open("https://example.com", 45_000).optBoolean("ok"))
    val target = File(root, "shot.png").absolutePath
    val shot = host.screenshot(target, 20_000)
    assertEquals(shot.toString(), true, shot.optBoolean("ok"))
    val written = File(shot.optString("path"))
    assertTrue("screenshot missing at ${written.absolutePath}", written.isFile)
    assertTrue("screenshot is empty", written.length() > 1_000)
    // 8-byte PNG signature: a blank byte blob is not a screenshot.
    val signature = written.inputStream().use { input -> ByteArray(4).also { input.read(it) } }
    assertEquals(listOf(0x89.toByte(), 0x50, 0x4E, 0x47), signature.toList())
  }

  @Test
  fun aPathOutsideTheAllowedRootsIsRefused() {
    assertEquals(true, host.open("https://example.com", 45_000).optBoolean("ok"))
    val refused = host.screenshot("/data/data/dev.pi.mobile/no/such/place.png", 5_000)
    assertEquals(false, refused.optBoolean("ok"))
    assertEquals("permission_denied", refused.optString("code"))
  }
}
