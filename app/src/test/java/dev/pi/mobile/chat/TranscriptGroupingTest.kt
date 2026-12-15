package dev.pi.mobile.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TranscriptGroupingTest {
  private fun user(id: String = "u") = ChatEntry.User(id = id, text = "hi")
  private fun assistant(id: String = "a") = ChatEntry.Assistant(id = id, markdown = "hello")
  private fun thinking(id: String) = ChatEntry.Thinking(id = id, text = "hmm")
  private fun tool(id: String, name: String = "bash", status: ChatEntry.ToolStatus = ChatEntry.ToolStatus.Ok) =
    ChatEntry.Tool(id = id, toolCallId = id, name = name, arguments = "{}", status = status)

  @Test
  fun consecutiveWorkFoldsIntoOneRow() {
    val rows = TranscriptGrouping.group(
      listOf(user("u1"), thinking("t1"), tool("c1"), thinking("t2"), assistant("a1")),
    )
    assertEquals(3, rows.size)
    assertEquals("u1", (rows[0] as TranscriptRow.Message).entry.id)
    val work = rows[1] as TranscriptRow.Work
    assertEquals("t1", work.id)
    assertEquals(3, work.entries.size)
    assertEquals("a1", (rows[2] as TranscriptRow.Message).entry.id)
  }

  @Test
  fun loneToolIsFoldedToo() {
    val rows = TranscriptGrouping.group(listOf(user("u1"), tool("c1"), assistant("a1")))
    assertEquals(3, rows.size)
    assertEquals(listOf("c1"), (rows[1] as TranscriptRow.Work).entries.map { it.id })
  }

  @Test
  fun conversationHidesRoutineStepsButRetainsFailuresAndMessages() {
    val rows = TranscriptGrouping.visibleRows(listOf(
      user(), thinking("t"), tool("ok"), assistant("a"),
      tool("failed", status = ChatEntry.ToolStatus.Error), assistant("result"),
    ))
    assertEquals(listOf("u", "work-failed", "result"), rows.map { it.key })
    assertTrue(TranscriptGrouping.hasError((rows[1] as TranscriptRow.Work).entries))
  }

  @Test
  fun inFlightStepsStayOutOfConversation() {
    val rows = TranscriptGrouping.visibleRows(listOf(user(), tool("running", status = ChatEntry.ToolStatus.Running)))
    assertEquals(listOf("u"), rows.map { it.key })
  }

  @Test
  fun showsOnlyTheFinalAnswerOfEachCompletedTurn() {
    val entries = listOf(user("u1"), assistant("draft1"), tool("t1"), assistant("final1"),
      user("u2"), assistant("draft2"), tool("t2"), assistant("final2"))
    assertEquals(listOf("u1", "final1", "u2", "final2"),
      TranscriptGrouping.visibleRows(entries).map { it.key })
  }

  @Test
  fun theAnswerStaysOnScreenWhileItStreams() {
    val entries = listOf(user("u1"), assistant("final1"), user("u2"), assistant("draft"), tool("t2"),
      assistant("streaming"))
    assertEquals(listOf("u1", "final1", "u2", "streaming"),
      TranscriptGrouping.visibleRows(entries).map { it.key })
  }

  @Test
  fun theTypingBubbleYieldsToTheFirstReplyText() {
    val waiting = TranscriptGrouping.visibleRows(listOf(user("u1")))
    val working = TranscriptGrouping.visibleRows(
      listOf(user("u1"), tool("t1", status = ChatEntry.ToolStatus.Running)),
    )
    val answering = TranscriptGrouping.visibleRows(listOf(user("u1"), assistant("first token")))
    assertTrue(TranscriptGrouping.showsTyping(waiting, busy = true))
    assertTrue(TranscriptGrouping.showsTyping(working, busy = true))
    assertFalse(TranscriptGrouping.showsTyping(answering, busy = true))
    assertFalse(TranscriptGrouping.showsTyping(waiting, busy = false))
  }

  @Test
  fun doesNotPromoteAnInterimMessageWhenTheTurnEndsAfterATool() {
    val entries = listOf(user(), assistant("draft"), tool("failed", status = ChatEntry.ToolStatus.Error))
    assertEquals(listOf("u", "work-failed"), TranscriptGrouping.visibleRows(entries).map { it.key })
  }

  @Test
  fun keepsEveryTextBlockOfTheFinalAssistantMessage() {
    val entries = listOf(user(), assistant("11:text0"), tool("tool"),
      assistant("20:text0"), thinking("20:think1"), assistant("20:text2"))
    assertEquals(listOf("u", "20:text0", "20:text2"),
      TranscriptGrouping.visibleRows(entries).map { it.key })
  }

  @Test
  fun separateRunsDoNotMergeAcrossMessages() {
    val rows = TranscriptGrouping.group(
      listOf(tool("c1"), tool("c2"), assistant("a1"), tool("c3"), tool("c4")),
    )
    assertEquals(3, rows.size)
    assertEquals(listOf("c1", "c2"), (rows[0] as TranscriptRow.Work).entries.map { it.id })
    assertEquals("a1", (rows[1] as TranscriptRow.Message).entry.id)
    assertEquals(listOf("c3", "c4"), (rows[2] as TranscriptRow.Work).entries.map { it.id })
  }

  @Test
  fun errorsAreDetectedInFoldedEntries() {
    val ok = listOf(tool("a"), tool("b"))
    assertFalse(TranscriptGrouping.hasError(ok))

    val bad = listOf(tool("a"), tool("b", status = ChatEntry.ToolStatus.Error))
    assertTrue(TranscriptGrouping.hasError(bad))

  }

  @Test
  fun keysAreStableAcrossStreamingRegroup() {
    val before = TranscriptGrouping.group(listOf(user("u1"), tool("c1"), tool("c2")))
    val after = TranscriptGrouping.group(listOf(user("u1"), tool("c1"), tool("c2"), tool("c3")))
    assertEquals(before[1].key, after[1].key)
  }
}
