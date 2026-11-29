package dev.pi.mobile.chat

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The roster payload and the bot dialog, as pure data.
 *
 * These two are the whole of what the app decides about a bot before the runtime is asked: which
 * rows are shown, which one is marked open, and what a save sends. Everything else about a bot is
 * the runtime's answer, so nothing here invents a field.
 */
class BotListReducerTest {
  private fun payload(vararg rows: JSONObject) =
    JSONObject().put("bots", org.json.JSONArray(rows.toList()))

  private fun row(
    id: String = "bot_1",
    name: String = "Nova",
    role: String = "",
    instructions: String = "",
    model: JSONObject? = null,
    approvalMode: String = "ask",
    folder: String = "/data/bots/bot_1",
    threadId: Long? = 42,
  ): JSONObject = JSONObject().apply {
    put("id", id)
    put("name", name)
    put("role", role)
    put("instructions", instructions)
    put("approvalMode", approvalMode)
    put("folder", folder)
    put("createdAt", 10L)
    put("updatedAt", 20L)
    if (model != null) put("model", model)
    put("threadId", threadId ?: JSONObject.NULL)
  }

  @Test
  fun `a row carries the record's own fields and nothing invented`() {
    val list = BotListReducer.fromValue(
      payload(row(role = "mug prices", instructions = "You are Nova.", model = JSONObject().put("provider", "anthropic").put("modelId", "claude"))),
    )
    val bot = list.rows.single()
    assertEquals("bot_1", bot.id)
    assertEquals("Nova", bot.name)
    assertEquals("mug prices", bot.role)
    assertEquals("You are Nova.", bot.instructions)
    assertEquals("anthropic", bot.provider)
    assertEquals("claude", bot.modelId)
    assertEquals("anthropic/claude", bot.modelLine)
    assertEquals("42", bot.threadId)
    assertEquals("/data/bots/bot_1", bot.folder)
    assertEquals("mug prices", BotListReducer.subtitle(bot))
  }

  @Test
  fun `a record without a name or id is dropped rather than shown blank`() {
    val list = BotListReducer.fromValue(
      payload(
        row(id = "", name = "Nameless"),
        row(id = "bot_2", name = "   "),
        row(id = "bot_3", name = "Echo"),
      ),
    )
    assertEquals(listOf("bot_3"), list.rows.map { it.id })
  }

  @Test
  fun `the payload order is kept, not re-sorted by the app`() {
    val list = BotListReducer.fromValue(payload(row(id = "b", name = "B"), row(id = "a", name = "A")))
    assertEquals(listOf("b", "a"), list.rows.map { it.id })
  }

  @Test
  fun `opening a bot marks it current by its conversation, leaving the rest alone`() {
    val list = BotListReducer.fromValue(payload(row(id = "a", threadId = 1), row(id = "b", threadId = 2)))
    val selected = BotListReducer.select(list, "2")
    assertEquals("b", selected.current?.id)
    assertFalse(selected.rows.first { it.id == "a" }.current)
    // A session switch to a conversation no bot owns opens nothing.
    assertNull(BotListReducer.select(list, "999").current)
    // A bot with no thread in this store is never current.
    val loose = BotListReducer.fromValue(payload(row(id = "c", threadId = null)))
    assertNull(BotListReducer.select(loose, "0").current)
  }

  @Test
  fun `initials come from the name and never fetch an avatar`() {
    assertEquals("NV", BotRow(id = "x", name = "Nova Vale").initials)
    assertEquals("N", BotRow(id = "x", name = "nova").initials)
    assertEquals("E", BotRow(id = "x", name = "echo").initials)
    assertEquals("CO", BotRow(id = "x", name = "chief-of-staff").initials)
  }

  @Test
  fun `search matches the name and the role, and a blank query keeps everything`() {
    val list = BotListReducer.fromValue(
      payload(row(id = "a", name = "Nova", role = "prices"), row(id = "b", name = "Echo", role = "inbox")),
    )
    assertEquals(list.rows, BotListReducer.search(list, "  "))
    assertEquals(listOf("a"), BotListReducer.search(list, "nov").map { it.id })
    assertEquals(listOf("b"), BotListReducer.search(list, "INBOX").map { it.id })
  }

  @Test
  fun `subtitle falls back from role to model to empty`() {
    assertEquals("", BotListReducer.subtitle(BotRow(id = "x", name = "N")))
    assertEquals("p/m", BotListReducer.subtitle(BotRow(id = "x", name = "N", provider = "p", modelId = "m")))
    assertEquals("job", BotListReducer.subtitle(BotRow(id = "x", name = "N", role = "job", provider = "p", modelId = "m")))
  }

  @Test
  fun `every level of the runtime's ladder survives the payload`() {
    for (mode in listOf("ask", "auto", "full")) {
      assertEquals(mode, BotListReducer.fromValue(payload(row(approvalMode = mode))).rows.single().approvalMode)
    }
    // A level this build does not know is read as `ask`: it must never be displayed as permission.
    assertEquals("ask", BotListReducer.fromValue(payload(row(approvalMode = "whatever"))).rows.single().approvalMode)
    // A record written before the ladder had `full` still reads as something valid.
    assertEquals("ask", BotListReducer.fromValue(payload(row(approvalMode = ""))).rows.single().approvalMode)
  }
}

/** The dialog's transitions: what opens, what is saveable, and exactly what a save sends. */
class BotDialogReducerTest {
  @Test
  fun `create starts empty and at full access, the app's own default`() {
    val state = BotDialogReducer.create()
    assertTrue(state.isOpen)
    assertFalse(state.isEditing)
    assertEquals("full", state.draft?.approvalMode)
    assertFalse("a nameless bot cannot be saved", BotDialogReducer.canSave(state, busy = false))
    assertNull("create has no update payload", BotDialogReducer.updatePayload(state))
  }

  @Test
  fun `edit carries the record in and keeps its id`() {
    val row = BotRow(
      id = "bot_9",
      name = "Nova",
      role = "prices",
      instructions = "You are Nova.",
      approvalMode = "auto",
    )
    val state = BotDialogReducer.edit(row)
    assertTrue(state.isEditing)
    assertEquals("bot_9", state.draft?.editingId)
    assertEquals("Nova", state.draft?.name)
    assertEquals("auto", state.draft?.approvalMode)
    val payload = BotDialogReducer.updatePayload(state)!!
    assertEquals("bot_9", payload.getString("id"))
    assertEquals("Nova", payload.getString("name"))
    assertEquals("prices", payload.getString("role"))
    assertEquals("You are Nova.", payload.getString("instructions"))
    assertEquals("auto", payload.getString("approvalMode"))
    // The model, folder and thread belong to the record's owner, not this dialog: a rename that
    // sent them back would let a stale draft overwrite a computer.
    assertFalse(payload.has("model"))
    assertFalse(payload.has("folder"))
    assertFalse(payload.has("threadId"))
  }

  @Test
  fun `a saveable name is trimmed, and the save is blocked while the app is busy`() {
    var state = BotDialogReducer.setName(BotDialogReducer.create(), "  Nova  ")
    assertEquals("Nova", BotDialogReducer.name(state))
    assertTrue(BotDialogReducer.canSave(state, busy = false))
    assertFalse(BotDialogReducer.canSave(state, busy = true))
    assertFalse(BotDialogReducer.canSave(BotDialogReducer.setName(state, "   "), busy = false))
    state = BotDialogReducer.setRole(state, " prices ")
    state = BotDialogReducer.setInstructions(state, "  You are Nova.\n")
    assertEquals("prices", BotDialogReducer.role(state))
    assertEquals("You are Nova.", BotDialogReducer.instructions(state))
  }

  @Test
  fun `the approval choice only takes the modes the runtime stores`() {
    var state = BotDialogReducer.setApprovalMode(BotDialogReducer.create(), "auto")
    assertEquals("auto", BotDialogReducer.approvalMode(state))
    state = BotDialogReducer.setApprovalMode(state, "ask")
    assertEquals("ask", BotDialogReducer.approvalMode(state))
    state = BotDialogReducer.setApprovalMode(state, "full")
    assertEquals("full", BotDialogReducer.approvalMode(state))
    state = BotDialogReducer.setApprovalMode(state, "sometimes")
    assertEquals("full", BotDialogReducer.approvalMode(state))
  }

  @Test
  fun `closing drops the draft, so a dismissed edit cannot be saved later`() {
    val open = BotDialogReducer.setName(BotDialogReducer.create(), "Nova")
    val closed = BotDialogReducer.close()
    assertFalse(closed.isOpen)
    assertFalse(BotDialogReducer.canSave(closed, busy = false))
    // A closed dialog ignores edits instead of resurrecting a draft.
    assertNull(BotDialogReducer.setName(closed, "Echo").draft)
    assertTrue(open.isOpen)
  }

  @Test
  fun `the title names the mode`() {
    assertEquals("New bot", BotDialogReducer.title(BotDialogReducer.create()))
    assertEquals("Edit bot", BotDialogReducer.title(BotDialogReducer.edit(BotRow(id = "b", name = "N"))))
  }
}

/** The one card that can hold a run: what renders it, and what answering it means. */
class ApprovalReducerTest {
  private fun frame(
    requestId: String = "ap_1",
    tool: String = "shell",
    summary: String = "rm -rf build",
    kind: String = "execute",
    botName: String = "Nova",
  ) = JSONObject().put("value", JSONObject()
    .put("requestId", requestId)
    .put("tool", tool)
    .put("summary", summary)
    .put("kind", kind)
    .put("botName", botName))

  @Test
  fun `the card says who is asking and what the call is`() {
    val state = ApprovalReducer.fromValue(frame().optJSONObject("value"))
    val card = state.card!!
    assertTrue(state.isOpen)
    assertEquals("ap_1", card.requestId)
    assertEquals("shell", card.tool)
    assertEquals("Nova wants to run shell", card.title)
    assertEquals("rm -rf build  ·  execute", card.body)
  }

  @Test
  fun `a session without a bot asks in the tool's own name`() {
    val card = ApprovalReducer.fromValue(frame(botName = "").optJSONObject("value")).card!!
    assertEquals("Allow shell?", card.title)
  }

  @Test
  fun `a frame with no id or tool renders nothing rather than a blank card`() {
    assertFalse(ApprovalReducer.fromValue(JSONObject()).isOpen)
    assertFalse(ApprovalReducer.fromValue(JSONObject().put("requestId", "ap_1")).isOpen)
    // A missing summary falls back to the tool name: the card must never say nothing.
    val card = ApprovalReducer.fromValue(frame(summary = "").optJSONObject("value")).card!!
    assertEquals("shell  ·  execute", card.body)
  }

  @Test
  fun `settling clears only the card it names`() {
    val state = ApprovalReducer.fromValue(frame().optJSONObject("value"))
    // The card that was answered goes away.
    assertFalse(ApprovalReducer.settled(state, "ap_1").isOpen)
    // A settle for some other request leaves this one alone.
    assertEquals(state, ApprovalReducer.settled(state, "ap_other"))
    // A settle with no id is the gate's own timeout: nothing on screen is waiting any more.
    assertFalse(ApprovalReducer.settled(state, null).isOpen)
  }

  @Test
  fun `a stale tap cannot answer a newer call`() {
    val state = ApprovalReducer.fromValue(frame(requestId = "ap_2").optJSONObject("value"))
    assertFalse(ApprovalReducer.canAnswer(state, "ap_1"))
    assertTrue(ApprovalReducer.canAnswer(state, "ap_2"))
    assertFalse(ApprovalReducer.canAnswer(state, "ap_2", busy = true))
  }
}

/** The question card: what renders it, and what each kind of answer means. */
class HumanAskReducerTest {
  private fun frame(
    requestId: String = "hq_1",
    question: String = "Include discontinued mugs?",
    choices: org.json.JSONArray = org.json.JSONArray().put("Yes").put("No"),
    botName: String = "Nova",
  ) = JSONObject()
    .put("requestId", requestId)
    .put("question", question)
    .put("choices", choices)
    .put("botName", botName)

  @Test fun `the card carries the question, the choices and who is asking`() {
    val state = HumanAskReducer.fromValue(frame())
    val card = state.card!!
    assertEquals("Nova asks", HumanAskReducer.title(state))
    assertEquals("Include discontinued mugs?", card.question)
    assertEquals(listOf("Yes", "No"), card.choices)
  }

  @Test fun `choices are trimmed and a card needs a question`() {
    val choices = org.json.JSONArray().put("  Yes  ").put("").put("No")
    assertEquals(listOf("Yes", "No"), HumanAskReducer.fromValue(frame(choices = choices)).card!!.choices)
    assertFalse(HumanAskReducer.fromValue(frame(question = "  ")).isOpen)
    assertFalse(HumanAskReducer.fromValue(null).isOpen)
  }

  @Test fun `settling clears the card and the typed text goes with it`() {
    val state = HumanAskReducer.setTyped(HumanAskReducer.fromValue(frame()), "maybe tomorrow")
    val settled = HumanAskReducer.settled(state, "hq_1")
    assertFalse(settled.isOpen)
    assertEquals("", settled.typed)
    // A settle for another card leaves this one on screen.
    assertEquals(state, HumanAskReducer.settled(state, "hq_other"))
  }

  @Test fun `the answer is the typed text, trimmed`() {
    val state = HumanAskReducer.setTyped(HumanAskReducer.fromValue(frame()), "  all of them  ")
    assertEquals("all of them", HumanAskReducer.answerText(state))
  }

  @Test fun `a bot with no name asks in the question's own words`() {
    assertEquals("Just checking?", HumanAskReducer.title(HumanAskReducer.fromValue(frame(question = "Just checking?", botName = ""))))
  }

  @Test fun `the roster reads activity and refuses to invent it`() {
    val rows = org.json.JSONArray()
      .put(JSONObject().put("id", "a").put("name", "Nova").put("activity", "working"))
      .put(JSONObject().put("id", "b").put("name", "Echo").put("activity", "waiting-on-you"))
      .put(JSONObject().put("id", "c").put("name", "Quill").put("activity", "vibing"))
      .put(JSONObject().put("id", "d").put("name", "Rivet"))
    val list = BotListReducer.fromValue(JSONObject().put("bots", rows))
    assertEquals("working", list.rows[0].activity)
    assertEquals("waiting-on-you", list.rows[1].activity)
    // Not the (expected, actual, message) overload — that reads (message, expected, actual).
    assertEquals("an unknown activity is not shown as one", "", list.rows[2].activity)
    assertEquals("", list.rows[3].activity)
    assertTrue(list.rows[0].isWorking)
    assertTrue(list.rows[1].isWaiting)
    assertFalse(list.rows[3].isWorking)
  }

  @Test fun `a bot that needs you is listed before one that is working`() {
    val idle = BotRow(id = "q", name = "Quill", role = "drafts")
    val working = BotRow(id = "n", name = "Nova", role = "mug prices", activity = "working")
    val waiting = BotRow(id = "e", name = "Echo", role = "inbox", activity = "waiting-on-you")
    val ordered = BotListReducer.attentionFirst(listOf(idle, working, waiting))
    assertEquals(listOf("e", "n", "q"), ordered.map { it.id })
    assertEquals("Needs you · inbox", BotListReducer.listLine(waiting))
    assertEquals("Working · mug prices", BotListReducer.listLine(working))
    assertEquals("drafts", BotListReducer.listLine(idle))
    assertEquals("Ask first", BotListReducer.approvalLabel("ask"))
    assertEquals("Full access", BotListReducer.approvalLabel("full"))
    assertEquals("Ask first", BotListReducer.approvalLabel("nope"))
  }

  @Test fun `the home summary counts the team and names who needs a person`() {
    assertEquals("No teammates yet", BotListReducer.teamSummary(emptyList()))
    val idle = BotRow(id = "q", name = "Quill")
    assertEquals("1 bot", BotListReducer.teamSummary(listOf(idle)))
    val working = BotRow(id = "n", name = "Nova", activity = "working")
    val waiting = BotRow(id = "e", name = "Echo", activity = "waiting-on-you")
    assertEquals("1 bot · 1 working", BotListReducer.teamSummary(listOf(working)))
    assertEquals("1 bot · 1 needs you", BotListReducer.teamSummary(listOf(waiting)))
    assertEquals(
      "3 bots · 1 needs you · 1 working",
      BotListReducer.teamSummary(listOf(idle, working, waiting)),
    )
    val waitingToo = waiting.copy(id = "a", name = "Atlas")
    assertEquals("2 bots · 2 need you", BotListReducer.teamSummary(listOf(waiting, waitingToo)))
  }
}
