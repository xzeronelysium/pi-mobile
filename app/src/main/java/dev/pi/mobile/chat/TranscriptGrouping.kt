package dev.pi.mobile.chat

/**
 * One row in the transcript canvas after collapsing consecutive agent work.
 *
 * Agent work is any run of [ChatEntry.Thinking] / [ChatEntry.Tool] rows. Collapsing them into a
 * single [Work] row keeps the conversation readable: the prose stays open, the machinery folds.
 */
sealed interface TranscriptRow {
  /** Stable identity for LazyColumn keys; survives regrouping while streaming. */
  val key: String

  /** A message row that always renders open (user turn, assistant prose, system notice). */
  data class Message(val entry: ChatEntry) : TranscriptRow {
    override val key: String get() = entry.id
  }

  /** A folded run of thinking/tool rows. [id] is the first entry's id, stable per run. */
  data class Work(val id: String, val entries: List<ChatEntry>) : TranscriptRow {
    override val key: String get() = "work-$id"
  }
}

/** Pure transcript → display-row folding. No Android dependencies so it stays unit-testable. */
object TranscriptGrouping {
  private val textBlockSuffix = Regex(":text[0-9]+$")
  /**
   * The rows a conversation shows: every message, each turn's last answer, and only the work runs
   * that failed. Text written before a tool call was the agent's process, so it folds away with the
   * call. The text after the last call is the answer, and it stays on screen while it streams and
   * after the turn ends.
   */
  fun visibleRows(entries: List<ChatEntry>): List<TranscriptRow> {
    val rows = group(entries)
    val finalAnswers = mutableSetOf<Int>()
    val currentAnswer = mutableListOf<Int>()
    var currentMessage: String? = null
    rows.forEachIndexed { index, row ->
      val entry = (row as? TranscriptRow.Message)?.entry
      if (entry is ChatEntry.User) {
        finalAnswers.addAll(currentAnswer)
        currentAnswer.clear()
        currentMessage = null
      } else if (row is TranscriptRow.Work && row.entries.any { it is ChatEntry.Tool }) {
        // Text before a tool call was part of the agent's process, not a final answer.
        currentAnswer.clear()
        currentMessage = null
      } else if (entry is ChatEntry.Assistant) {
        val message = entry.id.replace(textBlockSuffix, "")
        if (message != currentMessage) currentAnswer.clear()
        currentMessage = message
        currentAnswer.add(index)
      }
    }
    finalAnswers.addAll(currentAnswer)
    return rows.filterIndexed { index, row ->
      when (row) {
        is TranscriptRow.Work -> hasError(row.entries)
        is TranscriptRow.Message -> row.entry !is ChatEntry.Assistant || index in finalAnswers
      }
    }
  }

  /**
   * True while the bot works and no reply text is on screen yet. The answer streams in place, so
   * once it is visible it is the live indication and the typing bubble steps aside.
   */
  fun showsTyping(rows: List<TranscriptRow>, busy: Boolean): Boolean {
    if (!busy) return false
    val last = rows.lastOrNull() as? TranscriptRow.Message ?: return true
    val entry = last.entry
    return entry !is ChatEntry.Assistant || entry.markdown.isBlank()
  }

  /** Rows that count as agent machinery and fold into a [TranscriptRow.Work]. */
  private fun isWork(entry: ChatEntry): Boolean =
    entry is ChatEntry.Thinking || entry is ChatEntry.Tool

  fun group(entries: List<ChatEntry>): List<TranscriptRow> {
    val rows = ArrayList<TranscriptRow>(entries.size)
    var run = ArrayList<ChatEntry>()
    fun flush() {
      if (run.isEmpty()) return
      rows.add(TranscriptRow.Work(id = run.first().id, entries = run))
      run = ArrayList()
    }
    for (entry in entries) {
      if (isWork(entry)) {
        run.add(entry)
      } else {
        flush()
        rows.add(TranscriptRow.Message(entry))
      }
    }
    flush()
    return rows
  }

  /** True when any folded tool failed, so the collapsed header can flag it without expanding. */
  fun hasError(entries: List<ChatEntry>): Boolean =
    entries.any { it is ChatEntry.Tool && it.status == ChatEntry.ToolStatus.Error }

}
