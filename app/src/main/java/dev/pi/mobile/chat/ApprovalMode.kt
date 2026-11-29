package dev.pi.mobile.chat

import androidx.annotation.StringRes
import dev.pi.mobile.R
import java.util.Locale

/**
 * The runtime's approval ladder: what a bot may do without asking.
 *
 * One type, one label table and one wire vocabulary, because this is a permission setting: an
 * absent or unrecognised value must never read as "more asking" in one code path and "less asking"
 * in another.
 */
enum class ApprovalMode(val wire: String, @StringRes val labelRes: Int) {
  /** Ask before anything that is not a read. */
  Ask("ask", R.string.approval_ask_first),

  /** Hand over reads and edits; the shell still asks. */
  Auto("auto", R.string.approval_auto),

  /** Run as the tool gate allows, without asking. */
  Full("full", R.string.approval_full),
  ;

  companion object {
    /** The safe rung: what a missing or unrecognised mode falls back to. */
    val DEFAULT = Ask

    fun ofWire(value: String?): ApprovalMode =
      entries.firstOrNull { it.wire == value?.trim()?.lowercase(Locale.US) } ?: DEFAULT
  }
}
