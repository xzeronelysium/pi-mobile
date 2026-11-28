package dev.pi.mobile.chat

import org.json.JSONArray
import org.json.JSONObject

/**
 * One question card: a bot stopped mid-run to ask the person something.
 *
 * The same interaction an approval is — a run, held open, waiting on a person — with one extra
 * dimension: the answer is text, chosen from a short list or typed, not a yes/no. The choices come
 * from the bot and are capped where they were made; this only renders what it is given.
 */
data class HumanAskRow(
  val requestId: String,
  val question: String,
  val choices: List<String> = emptyList(),
  val botName: String = "",
)

/** The one card on screen, and the text the person typed into it. */
data class HumanAskState(
  val card: HumanAskRow? = null,
  val typed: String = "",
) {
  val isOpen: Boolean get() = card != null
}

/**
 * Pure projection of the `human.ask` / `human.settled` frames.
 *
 * `settled` clears the card whether it was answered or dismissed, and the typed text goes with it:
 * what a person typed for one question is never offered as the answer to a later one.
 */
object HumanAskReducer {
  fun fromValue(value: JSONObject?): HumanAskState {
    val row = value ?: return HumanAskState()
    val requestId = row.optString("requestId").trim()
    val question = row.optString("question").trim()
    if (requestId.isEmpty() || question.isEmpty()) return HumanAskState()
    val choices = ArrayList<String>()
    val array = row.optJSONArray("choices") ?: JSONArray()
    for (index in 0 until array.length()) {
      val choice = array.optString(index).trim()
      if (choice.isNotEmpty()) choices.add(choice)
    }
    return HumanAskState(HumanAskRow(requestId, question, choices, row.optString("botName").trim()))
  }

  fun settled(state: HumanAskState, requestId: String?): HumanAskState {
    val card = state.card ?: return state
    if (requestId != null && requestId != card.requestId) return state
    return HumanAskState()
  }

  fun setTyped(state: HumanAskState, text: String): HumanAskState =
    state.copy(typed = text)

  /** The answer a send carries: the typed text, or a choice the person tapped. */
  fun answerText(state: HumanAskState): String = state.typed.trim()

  /** The card's title: who is asking, or just the question when no bot owns the conversation. */
  fun title(state: HumanAskState): String {
    val card = state.card ?: return ""
    return if (card.botName.isBlank()) card.question else "${card.botName} asks"
  }
}
