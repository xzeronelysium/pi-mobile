package dev.pi.mobile.chat

import dev.pi.mobile.jobs.JobSchedule
import dev.pi.mobile.jobs.PiJob
import java.util.Locale
import java.util.UUID

/** Which clock a job is on. Two, because "every so often" and "every morning" are different work. */
enum class JobKind { Every, Daily }

/**
 * The editor's draft: a job that has not been saved yet.
 *
 * Like the bot dialog, nothing here reaches the store until the person saves, so an abandoned edit
 * cannot half-write a schedule. [existing] is the record being edited — its id, run history and
 * creation time are carried back on save, which is what makes an edit an edit rather than a copy.
 */
data class JobDraft(
  val existing: PiJob? = null,
  val name: String = "",
  val botId: String = "",
  val prompt: String = "",
  val kind: JobKind = JobKind.Daily,
  val everyText: String = "60",
  val timeText: String = "09:00",
  val enabled: Boolean = true,
) {
  val isEditing: Boolean get() = existing != null
}

data class JobDialogState(val draft: JobDraft? = null) {
  val isOpen: Boolean get() = draft != null
}

/**
 * Pure transitions for the job editor.
 *
 * Everything the screen depends on is here so it is testable off a phone: which draft the two modes
 * open with, when a save is allowed, how a typed interval or clock becomes a schedule, and that an
 * edit keeps the record it came from. The one rule worth naming: an interval below
 * [JobSchedule.MIN_INTERVAL_MINUTES] is not a schedule, it is a loop, and it is refused.
 */
object JobDialogReducer {
  fun create(botId: String, timeText: String = "09:00"): JobDialogState = JobDialogState(
    JobDraft(botId = botId, timeText = timeText),
  )

  fun edit(job: PiJob): JobDialogState = JobDialogState(
    JobDraft(
      existing = job,
      name = job.name,
      botId = job.botId,
      prompt = job.prompt,
      kind = if (job.isInterval) JobKind.Every else JobKind.Daily,
      everyText = if (job.isInterval) job.everyMinutes.toString() else "60",
      timeText = if (job.isDaily) JobSchedule.clock(job.atHour, job.atMinute) else "09:00",
      enabled = job.enabled,
    ),
  )

  fun close(): JobDialogState = JobDialogState()

  fun setName(state: JobDialogState, value: String): JobDialogState =
    state.copy(draft = state.draft?.copy(name = value))

  fun setBot(state: JobDialogState, botId: String): JobDialogState =
    state.copy(draft = state.draft?.copy(botId = botId))

  fun setPrompt(state: JobDialogState, value: String): JobDialogState =
    state.copy(draft = state.draft?.copy(prompt = value))

  fun setKind(state: JobDialogState, kind: JobKind): JobDialogState =
    state.copy(draft = state.draft?.copy(kind = kind))

  fun setEvery(state: JobDialogState, value: String): JobDialogState =
    state.copy(draft = state.draft?.copy(everyText = value.filter { it.isDigit() }.take(4)))

  fun setTime(state: JobDialogState, value: String): JobDialogState =
    state.copy(draft = state.draft?.copy(timeText = value.filter { it.isDigit() || it == ':' }.take(5)))

  fun setEnabled(state: JobDialogState, enabled: Boolean): JobDialogState =
    state.copy(draft = state.draft?.copy(enabled = enabled))

  /** The interval in minutes, or null when the field is not a usable schedule. */
  fun everyMinutes(state: JobDialogState): Int? {
    val draft = state.draft ?: return null
    val minutes = draft.everyText.trim().toIntOrNull() ?: return null
    return minutes.takeIf { it >= JobSchedule.MIN_INTERVAL_MINUTES }
  }

  /** `HH:mm` as a local hour and minute, or null when the field is not a time. */
  fun timeParts(state: JobDialogState): Pair<Int, Int>? {
    val text = state.draft?.timeText ?: return null
    val pieces = text.split(":")
    if (pieces.size != 2) return null
    val hour = pieces[0].toIntOrNull() ?: return null
    val minute = pieces[1].toIntOrNull() ?: return null
    if (hour !in 0..23 || minute !in 0..59) return null
    return hour to minute
  }

  /** Why the schedule field cannot be saved, or null when it can. */
  fun scheduleError(state: JobDialogState): String? {
    val draft = state.draft ?: return "No draft"
    return when (draft.kind) {
      JobKind.Every -> if (everyMinutes(state) == null) {
        "Every needs at least ${JobSchedule.MIN_INTERVAL_MINUTES} minutes."
      } else {
        null
      }
      JobKind.Daily -> if (timeParts(state) == null) "Time is a 24-hour HH:mm, like 07:30." else null
    }
  }

  fun canSave(state: JobDialogState): Boolean {
    val draft = state.draft ?: return false
    return draft.name.trim().isNotEmpty() &&
      draft.prompt.trim().isNotEmpty() &&
      draft.botId.isNotBlank() &&
      scheduleError(state) == null
  }

  /** The record the save writes; null when the draft is not savable. */
  fun toJob(state: JobDialogState, now: Long = System.currentTimeMillis()): PiJob? {
    val draft = state.draft ?: return null
    if (!canSave(state)) return null
    val existing = draft.existing
    val parts = timeParts(state)
    val minutes = everyMinutes(state)
    return PiJob(
      id = existing?.id ?: UUID.randomUUID().toString(),
      name = draft.name.trim(),
      botId = draft.botId,
      prompt = draft.prompt.trim(),
      everyMinutes = if (draft.kind == JobKind.Every) minutes ?: 0 else 0,
      atHour = if (draft.kind == JobKind.Daily) parts?.first ?: -1 else -1,
      atMinute = if (draft.kind == JobKind.Daily) parts?.second ?: 0 else 0,
      enabled = draft.enabled,
      createdAt = existing?.createdAt?.takeIf { it > 0 } ?: now,
      lastRunAt = existing?.lastRunAt ?: 0L,
      lastStatus = existing?.lastStatus.orEmpty(),
      lastNote = existing?.lastNote.orEmpty(),
      lastDurationMs = existing?.lastDurationMs ?: 0L,
      runs = existing?.runs.orEmpty(),
    )
  }

  fun title(state: JobDialogState): String = if (state.draft?.isEditing == true) "Edit job" else "New job"

  /** The sentence under the dialog's title: what a job actually is. */
  fun hint(state: JobDialogState): String =
    "A job sends the prompt to this bot on schedule, with its own instructions, memory and approval level."

  /** A one-line preview of what will be saved, so the schedule is never a guess. */
  fun preview(state: JobDialogState): String {
    val draft = state.draft ?: return ""
    val every = everyMinutes(state)
    val parts = timeParts(state)
    return when (draft.kind) {
      JobKind.Every -> every?.let { "Runs every ${JobSchedule.interval(it)}." }.orEmpty()
      JobKind.Daily -> parts?.let {
        String.format(Locale.US, "Runs daily at %02d:%02d.", it.first, it.second)
      }.orEmpty()
    }
  }
}
