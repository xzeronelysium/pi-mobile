package dev.pi.mobile.chat

/** One preparation/send per conversation; only the matching request may settle it. */
class PendingSends {
  private data class Pending(val requestId: String, val draft: ComposerDraft)
  private val entries = mutableMapOf<Long, Pending>()

  fun start(conversationId: Long, requestId: String, draft: ComposerDraft): Boolean {
    if (conversationId in entries) return false
    entries[conversationId] = Pending(requestId, draft)
    return true
  }

  fun finish(conversationId: Long, requestId: String?): ComposerDraft? {
    val pending = entries[conversationId] ?: return null
    if (requestId != pending.requestId) return null
    entries.remove(conversationId)
    return pending.draft
  }

  fun clear() = entries.clear()
}
