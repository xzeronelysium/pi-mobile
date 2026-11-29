package dev.pi.mobile

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import dev.pi.mobile.chat.CommandCatalog
import dev.pi.mobile.chat.ConversationTree
import dev.pi.mobile.chat.DurableEvent
import dev.pi.mobile.chat.ExportFiles
import dev.pi.mobile.chat.InboxState
import dev.pi.mobile.chat.McpState
import dev.pi.mobile.chat.SessionList
import dev.pi.mobile.chat.UsageState

// ---------------------------------------------------------------------------
// Session surface: switching, the roster, export and device intents
// ---------------------------------------------------------------------------

/**
 * Gate for a runtime call: true once the runtime can answer, false — with the one notice — before.
 * A tap that lands during startup is not an error the user should have to infer from silence.
 */
internal fun MainActivity.requireRuntime(): Boolean {
  if (runtime != null && ready) return true
  noticeDialog = "The runtime is still starting."
  return false
}

/**
 * The session list, the usage line and the queue are one request each, and the roster rides with
 * them: between them they are everything the chat's chrome and MORE render.
 */
internal fun MainActivity.requestSessionSurface() {
  runtime?.sessions()
  runtime?.usage()
  runtime?.queue()
  requestBots()
}

internal fun MainActivity.requestInbox() {
  runtime?.queue()
}

/**
 * Nothing about the run in flight or its queue belongs to another conversation, so switching
 * clears both along with the transcript. History is not re-requested here: the host pushes it for
 * the conversation it actually switched to, and asking earlier would render the old rows.
 */
internal fun MainActivity.resetForSessionChange() {
  applyTranscript(emptyList())
  optimisticRowIds = emptySet()
  busy = false
  usage = UsageState()
  inbox = InboxState()
  tree = ConversationTree()
  activeConversationId = null
  dropStagedForReset()
}

/**
 * A different workspace owns a different runtime, session list, command catalog and MCP surface.
 * Clear every one of them before the replacement runtime starts, so a workspace can never show the
 * previous workspace's conversation rows while the new database is still opening.
 */
internal fun MainActivity.resetForWorkspaceChange() {
  resetForSessionChange()
  sessions = SessionList()
  commands = CommandCatalog(loading = true)
  mcp = McpState()
}

internal fun MainActivity.newSession() {
  if (busy) return
  resetForSessionChange()
  runtime?.newSession()
  requestSessionSurface()
}

/** An export writes a real file the user can take off the phone; a fork switches conversation. */
internal fun MainActivity.export(format: String) {
  if (busy || sessions.rows.isEmpty()) {
    noticeDialog = "Stop the current reply before exporting."
    return
  }
  runtime?.exportSession(format)
}

/**
 * Write the exported document beside the app's other files, so the user has a real file to take
 * off the phone. [ExportFiles] owns the write and the report; this only surfaces the notice.
 */
internal fun MainActivity.writeExport(result: DurableEvent.ExportResult) {
  if (!result.hasContent) {
    noticeDialog = "The runtime returned no export content."
    return
  }
  val directory = ExportFiles.directory(getExternalFilesDir("exports"), filesDir)
  ExportFiles.write(result, directory).fold(
    onSuccess = { file -> noticeDialog = ExportFiles.notice(file, result) },
    onFailure = { error -> noticeDialog = error.message ?: "Could not write the export." },
  )
}

/**
 * Hand an upstream sign-in URL to the device browser; the loopback callback comes back to us.
 * A failure is surfaced to the user rather than swallowed — the sheet keeps its manual button.
 */
internal fun MainActivity.openInBrowser(url: String) {
  try {
    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
  } catch (error: ActivityNotFoundException) {
    noticeDialog = "No browser is installed for $url; open it on another device and paste the code here."
  } catch (error: Exception) {
    noticeDialog = "Could not open the browser (${error.javaClass.simpleName}); open $url on another device and paste the code here."
  }
}

/**
 * The system's special "All files access" page for this app. Granting it is what lets a bound
 * folder on shared storage be used as the real cwd instead of an app-private mirror.
 */
internal fun MainActivity.openAllFilesAccessSettings() {
  val packageUri = Uri.fromParts("package", packageName, null)
  try {
    val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, packageUri)
    } else {
      Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri)
    }
    startActivity(intent)
  } catch (error: ActivityNotFoundException) {
    noticeDialog = "This device has no All files access settings page."
  } catch (error: Exception) {
    noticeDialog = "Could not open All files access settings (${error.javaClass.simpleName})."
  }
}
