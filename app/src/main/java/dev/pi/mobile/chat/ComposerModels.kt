package dev.pi.mobile.chat

/**
 * Minimal composer draft / attachment model.
 *
 * The draft and chip shapes the composer and [ComposerSnapshotReconciler] share. Limits, the
 * classifier and the name sanitiser live in `AttachmentModels.kt`; staging on disk lives in
 * `AttachmentStaging.kt`; this file holds only the values that cross between them.
 */

/** Staged attachment class. Binary files are tool-accessible via path, never pretended as
 * model-native vision or as extracted document text. */
enum class AttachmentKind { IMAGE, TEXT, BINARY }

/** One staged attachment owned by the app (real path under workspace staging). */
data class PendingAttachment(
  val id: String,
  val displayName: String,
  val mimeType: String,
  val kind: AttachmentKind,
  val absolutePath: String,
  val sizeBytes: Long,
)

/** The composer's current text plus its staged attachment chips. */
data class ComposerDraft(
  val text: String,
  val attachments: List<PendingAttachment> = emptyList(),
)
