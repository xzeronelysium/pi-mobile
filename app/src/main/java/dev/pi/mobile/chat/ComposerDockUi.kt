package dev.pi.mobile.chat

/**
 * The state MORE's footnote and the queue dialog read: which model is answering, its effort, the
 * session's usage, and what is queued. Formatting lives in the reducers that own each value.
 */
data class ComposerDockState(
  val model: String = "",
  val effort: String = "",
  val usage: UsageState = UsageState(),
  val inbox: InboxState = InboxState(),
)
