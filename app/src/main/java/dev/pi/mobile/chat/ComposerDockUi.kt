package dev.pi.mobile.chat

/**
 * The state MORE's footnote reads: which model is answering and its effort. Usage and the queue
 * are deliberately not here — they are diagnostics, not the product.
 */
data class ComposerDockState(
  val model: String = "",
  val effort: String = "",
)
