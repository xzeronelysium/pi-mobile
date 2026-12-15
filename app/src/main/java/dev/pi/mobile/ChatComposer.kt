package dev.pi.mobile

import android.content.ClipData
import android.content.ClipboardManager
import androidx.lifecycle.lifecycleScope
import dev.pi.mobile.chat.AttachedFileRef
import dev.pi.mobile.chat.AttachmentKind
import dev.pi.mobile.chat.AttachmentStaging
import dev.pi.mobile.chat.ChatAttachmentReducer
import dev.pi.mobile.chat.ChatEntry
import dev.pi.mobile.chat.CommandRow
import dev.pi.mobile.chat.ComposerDraft
import dev.pi.mobile.chat.DurableEvent
import dev.pi.mobile.chat.ModelCatalogReducer
import dev.pi.mobile.chat.PendingAttachment
import dev.pi.mobile.chat.PickerSheet
import dev.pi.mobile.chat.PromptAttachments
import dev.pi.mobile.chat.SettingsUiReducer
import dev.pi.mobile.backend.RuntimeOwner
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

// ---------------------------------------------------------------------------
// Composer: sending, local commands and attachment staging
// ---------------------------------------------------------------------------

/**
 * A message to the open bot.
 *
 * This is a text to a teammate, not a command line. Slash tokens are not intercepted, a message
 * while the bot is working waits its turn instead of steering the one in flight, and the model is
 * the one [openBot] put on the composer — the bot's own.
 */
internal fun MainActivity.sendToBot() {
  if (!ready) return
  val text = draft.trim()
  if (busy) {
    if (activeConversationId?.let(preparingSends::containsKey) == true) {
      noticeDialog = getString(R.string.notice_preparing_send)
      return
    }
    if (text.isEmpty()) return
    val conversationId = activeConversationId ?: return
    val targetRuntime = runtime ?: return
    val requestId = UUID.randomUUID().toString()
    pendingFollowUps[requestId] = conversationId to text
    RuntimeOwner.markTurnStarting(requestId, conversationId)
    targetRuntime.followUp(text, conversationId, requestId)
    draft = ""
    return
  }
  if (text.isEmpty() && attachments.isEmpty()) return
  val conversationId = activeConversationId ?: return
  val targetRuntime = runtime ?: return
  // The model is decided once, here, and travels with the send: it is the same answer the header
  // and the footnote give, so a turn never runs on a model the screen did not name.
  val model = turnModel()
  if (model == null) {
    noticeDialog = getString(R.string.notice_choose_model)
    settings = SettingsUiReducer.openSheet(settings, PickerSheet.Model)
    return
  }
  val staged = attachments.toList()
  val requestId = UUID.randomUUID().toString()
  if (!pendingSends.start(conversationId, requestId, ComposerDraft(text, staged))) return
  val epoch = runtimeEpoch
  val effort = ModelCatalogReducer.clampEffort(model, settings.effort)
  RuntimeOwner.markTurnStarting(requestId, conversationId)
  attachmentLifecycle.markAccepted(staged)
  draft = ""
  busy = true
  val preview = listOf(text).filter { it.isNotBlank() } + staged.map {
    PromptAttachments.fileTag(it.displayName, it.absolutePath, PromptAttachments.kindLabel(it.kind), it.mimeType, null)
  }
  val optimistic = ChatEntry.User(text = preview.joinToString("\n\n"))
  optimisticRowIds = optimisticRowIds + optimistic.id
  transcript = transcript + optimistic
  val preparation = lifecycleScope.launch(start = CoroutineStart.LAZY) {
    try {
      val prompt = if (staged.isEmpty()) text else withContext(Dispatchers.IO) { buildPrompt(text, staged) }
      if (epoch != runtimeEpoch || runtime !== targetRuntime) {
        releasePreparedSend(conversationId, requestId, staged)
        return@launch
      }
      preparingSends.remove(conversationId)
      targetRuntime.send(
        JSONObject().put("provider", model.provider).put("prompt", prompt)
          .put("requestId", requestId).put("conversationId", conversationId)
          .put("modelId", model.modelId).put("thinkingLevel", effort),
      )
    } catch (cancelled: CancellationException) {
      if (epoch == runtimeEpoch) {
        RuntimeOwner.cancelTurnStarting(requestId)
        settlePendingSend(failed = true, conversationId = conversationId, requestId = requestId)
        if (conversationId == activeConversationId) {
          busy = conversationIsWorking(conversationId)
          transcript = transcript.filterNot { it.id == optimistic.id }
          optimisticRowIds = optimisticRowIds - optimistic.id
        }
      } else {
        releasePreparedSend(conversationId, requestId, staged)
      }
      throw cancelled
    } catch (error: Exception) {
      if (epoch == runtimeEpoch) {
        RuntimeOwner.cancelTurnStarting(requestId)
        handle(DurableEvent.Failure(
          error.message ?: "Could not prepare the message.", "send", requestId, conversationId,
        ))
      } else {
        releasePreparedSend(conversationId, requestId, staged)
      }
    } finally {
      preparingSends.remove(conversationId)
    }
  }
  preparingSends[conversationId] = preparation
  preparation.start()
}

/**
 * Release a preparation that never left, without touching the screen it was prepared for. The
 * runtime was replaced under it, so the reservation, the send slot and the accepted files are
 * dropped here and nothing is put back.
 */
private fun MainActivity.releasePreparedSend(conversationId: Long, requestId: String, staged: List<PendingAttachment>) {
  RuntimeOwner.cancelTurnStarting(requestId)
  pendingSends.finish(conversationId, requestId)
  attachmentLifecycle.unmarkAccepted(staged)
}

internal fun MainActivity.stopCurrentTurn() {
  val preparation = activeConversationId?.let { preparingSends[it] }
  if (preparation != null) preparation.cancel() else runtime?.abort()
}

/**
 * Run one of the app's own commands. None of them calls the model or reads a credential, so they
 * all work before any provider is signed in — which is the point of keeping them reachable.
 */
internal fun MainActivity.runLocalCommand(row: CommandRow, arguments: String) {
  val handled = when (row.name) {
    "new" -> { newSession(); true }
    "reload" -> { refreshModels(); true }
    else -> false
  }
  draft = ""
  // A local command is not a send: the chips stay in the composer and nothing was submitted.
  // A command that ran needs no confirmation; one this build cannot run says so.
  if (!handled) noticeDialog = getString(R.string.notice_no_handler, row.name)
}

/** The prompt the model receives: the user's own text, then one `<file …>` block per staged file. */
internal fun MainActivity.buildPrompt(text: String, staged: List<PendingAttachment>): String =
  PromptAttachments.build(
    prompt = text,
    staged = staged.map { attachment ->
      val content = if (attachment.kind == AttachmentKind.TEXT && attachment.sizeBytes <= PromptAttachments.MAX_TEXT_INLINE) {
        runCatching { File(attachment.absolutePath).readText() }.getOrNull()
      } else {
        null
      }
      PromptAttachments.Staged(attachment, content)
    },
  )

/** Drop one chip; its staged file is deleted only when nothing else owns it. */
internal fun MainActivity.removeAttachment(id: String) {
  val target = attachments.firstOrNull { it.id == id } ?: return
  attachments = ChatAttachmentReducer.remove(attachments, id)
  attachmentLifecycle.tryDeleteIfIdle(target, stagingRoot())
}

/** Show a card's real path and copy it, so the user can reach the staged file on the device. */
internal fun MainActivity.openAttachment(file: AttachedFileRef) {
  val path = file.path ?: return
  val clipboard = getSystemService(ClipboardManager::class.java)
  if (clipboard == null) {
    noticeDialog = "Attachment path\n$path"
    return
  }
  clipboard.setPrimaryClip(ClipData.newPlainText("attachment path", path))
  noticeDialog = "Attachment path copied\n$path"
}

/** The workspace staging root: files the agent's own tools can read by absolute path. */
internal fun MainActivity.stagingRoot(): File? = workspace?.root?.let { File(it, AttachmentStaging.STAGING_DIR_NAME) }

/**
 * Sweep the staging root the agent can see, at every runtime start. The policy lives in
 * [dev.pi.mobile.chat.AttachmentLifecycle] and the Android half in [dev.pi.mobile.chat.AttachmentController].
 */
internal fun MainActivity.pruneStagedAttachments() {
  attachmentController.prune(attachmentLifecycle)
}
