package dev.pi.mobile.chat

/** Requests are independent: a background result cannot clear another conversation's turn. */
class ActiveTurns {
  private val requests = mutableMapOf<String, Long>()
  val any: Boolean get() = requests.isNotEmpty()
  fun start(requestId: String, conversationId: Long?) {
    if (requestId.isNotBlank() && conversationId != null) requests[requestId] = conversationId
  }
  fun finish(requestId: String?) { if (requestId != null) requests.remove(requestId) }
  fun contains(conversationId: Long?): Boolean = conversationId != null && conversationId in requests.values
  fun clear() = requests.clear()
}
