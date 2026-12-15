package dev.pi.mobile

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import dev.pi.mobile.chat.ApprovalState
import dev.pi.mobile.chat.CommandCatalog
import dev.pi.mobile.chat.ComposerDraft
import dev.pi.mobile.chat.HumanAskState
import dev.pi.mobile.chat.McpState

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

/** The roster is the projection the chat's chrome renders. */
internal fun MainActivity.requestRoster() {
  requestBots()
}

/**
 * Nothing about the run in flight or its queue belongs to another conversation, so switching
 * clears both along with the transcript. History is not re-requested here: the host pushes it for
 * the conversation it actually switched to, and asking earlier would render the old rows.
 */
internal fun MainActivity.resetForSessionChange() {
  activeConversationId?.let { draftsByConversation[it] = ComposerDraft(draft, attachments) }
  applyTranscript(emptyList())
  optimisticRowIds = emptySet()
  busy = false
  activeConversationId = null
  draft = ""
  attachments = emptyList()
}

/**
 * A different workspace owns a different runtime, session list, command catalog and MCP surface.
 * Clear every one of them before the replacement runtime starts, so a workspace can never show the
 * previous workspace's conversation rows while the new database is still opening.
 */
internal fun MainActivity.resetForWorkspaceChange() {
  preparingSends.values.toList().forEach { it.cancel() }
  preparingSends.clear()
  resetForSessionChange()
  for (saved in draftsByConversation.values) {
    for (attachment in saved.attachments) attachmentLifecycle.tryDeleteIfIdle(attachment, stagingRoot())
  }
  draftsByConversation.clear()
  pendingSends.clear()
  pendingFollowUps.clear()
  pendingInteractions.clear()
  approval = ApprovalState()
  humanAsk = HumanAskState()
  commands = CommandCatalog(loading = true)
  mcp = McpState()
}

internal fun MainActivity.newSession() {
  if (busy) return
  resetForSessionChange()
  runtime?.newSession()
  requestRoster()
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
