package dev.pi.mobile.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import dev.pi.mobile.MainActivity
import dev.pi.mobile.R
import dev.pi.mobile.chat.ApprovalRow
import dev.pi.mobile.chat.HumanAskRow
import dev.pi.mobile.jobs.JobStatus
import dev.pi.mobile.jobs.PiJob

/**
 * Every notification this app posts, in one place.
 *
 * Three channels, because they answer to different people:
 *
 * - **Pi is on** — the always-on service's own notification. Quiet, ongoing, has a Stop action.
 * - **Jobs** — a scheduled job finished or failed. Default importance; one tap opens the app.
 * - **Approvals** — a job has stopped on a tool its bot may not run alone. High importance, with
 *   Allow once and Deny, because until it is answered the run is standing still.
 *
 * A person who denied the notification permission still gets the service and the jobs; only the
 * cards are silent. That is Android's contract, not a choice this app can override.
 */
object JobNotifications {
  const val CHANNEL_ON = "pi-on"
  const val CHANNEL_JOBS = "pi-jobs"
  const val CHANNEL_APPROVALS = "pi-approvals"

  const val ONGOING_ID = 8101
  private const val OPEN_REQUEST = 8102
  private const val RESULT_BASE = 8200
  private const val APPROVAL_BASE = 8400

  fun ensureChannels(context: Context) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
    val manager = context.getSystemService(NotificationManager::class.java) ?: return
    manager.createNotificationChannel(
      NotificationChannel(CHANNEL_ON, "Pi is on", NotificationManager.IMPORTANCE_LOW).apply {
        description = "Pi stays available with the screen off and runs scheduled jobs."
        setShowBadge(false)
      },
    )
    manager.createNotificationChannel(
      NotificationChannel(CHANNEL_JOBS, "Jobs", NotificationManager.IMPORTANCE_DEFAULT).apply {
        description = "A scheduled job finished, failed, or needs a person."
      },
    )
    manager.createNotificationChannel(
      NotificationChannel(CHANNEL_APPROVALS, "Approvals", NotificationManager.IMPORTANCE_HIGH).apply {
        description = "A running job is paused on a tool its bot may not run alone."
      },
    )
  }

  /** The always-on service's own notification. [text] is the one line under "Pi". */
  fun ongoing(context: Context, text: String): Notification =
    base(context, CHANNEL_ON)
      .setSmallIcon(R.drawable.ic_pi_notification)
      .setContentTitle("Pi is on")
      .setContentText(text)
      .setOngoing(true)
      .setOnlyAlertOnce(true)
      .setShowWhen(false)
      .setCategory(Notification.CATEGORY_SERVICE)
      .setContentIntent(openApp(context, openJobs = false))
      .addAction(
        Notification.Action.Builder(
          Icon.createWithResource(context, R.drawable.ic_pi_notification),
          "Stop",
          serviceAction(context, PiService.ACTION_STOP, requestCode = 8103),
        ).build(),
      )
      .build()

  fun updateOngoing(context: Context, text: String) {
    val manager = context.getSystemService(NotificationManager::class.java) ?: return
    manager.notify(ONGOING_ID, ongoing(context, text))
  }

  /** A finished or failed run. Replaces the previous card for the same job instead of stacking. */
  fun result(context: Context, job: PiJob, status: String, note: String) {
    val title = when (status) {
      JobStatus.DONE -> "${job.name} · done"
      JobStatus.FAILED -> "${job.name} · failed"
      JobStatus.STOPPED -> "${job.name} · stopped"
      JobStatus.NEEDS_YOU -> "${job.name} · needs you"
      else -> job.name
    }
    val text = note.takeIf { it.isNotBlank() }
      ?: when (status) {
        JobStatus.DONE -> "The bot finished the job. Open Pi to read it."
        JobStatus.FAILED -> "The run did not finish."
        else -> status
      }
    post(
      context,
      resultId(job.id),
      base(context, CHANNEL_JOBS)
        .setSmallIcon(R.drawable.ic_pi_notification)
        .setContentTitle(title)
        .setContentText(text)
        .setStyle(Notification.BigTextStyle().bigText(text))
        .setAutoCancel(true)
        .setCategory(Notification.CATEGORY_STATUS)
        .setContentIntent(openApp(context, openJobs = true))
        .build(),
    )
  }

  /** A job is paused on a tool call: the one card a person can answer without opening the app. */
  fun approval(context: Context, card: ApprovalRow, jobName: String) {
    val text = if (card.botName.isBlank()) card.summary else "${card.botName}: ${card.summary}"
    val allow = serviceAction(
      context,
      PiService.ACTION_APPROVAL,
      requestCode = approvalRequestCode(card.requestId, true),
      requestId = card.requestId,
      approved = true,
      jobId = jobName,
    )
    val deny = serviceAction(
      context,
      PiService.ACTION_APPROVAL,
      requestCode = approvalRequestCode(card.requestId, false),
      requestId = card.requestId,
      approved = false,
      jobId = jobName,
    )
    val builder = base(context, CHANNEL_APPROVALS)
      .setSmallIcon(R.drawable.ic_pi_notification)
      .setContentTitle(if (jobName.isBlank()) "Approval needed" else "$jobName needs approval")
      .setContentText(text)
      .setStyle(Notification.BigTextStyle().bigText("${card.title}\n\n$text\n\nIt is paused until you answer; unanswered after 10 minutes is a no."))
      .setAutoCancel(false)
      .setOngoing(false)
      .setCategory(Notification.CATEGORY_REMINDER)
      .setContentIntent(openApp(context, openJobs = false))
      .addAction(
        Notification.Action.Builder(
          Icon.createWithResource(context, R.drawable.ic_pi_notification),
          "Allow once",
          allow,
        ).build(),
      )
      .addAction(
        Notification.Action.Builder(
          Icon.createWithResource(context, R.drawable.ic_pi_notification),
          "Deny",
          deny,
        ).build(),
      )
    post(context, approvalId(card.requestId), builder.build())
  }

  /** A job stopped to ask a question. It has to be answered in the app; the card points there. */
  fun needsYou(context: Context, card: HumanAskRow, jobName: String) {
    val text = card.question.ifBlank { "A job is waiting on your answer." }
    post(
      context,
      needsYouId(card.requestId),
      base(context, CHANNEL_JOBS)
        .setSmallIcon(R.drawable.ic_pi_notification)
        .setContentTitle("${jobName.takeIf { it.isNotBlank() } ?: "A job"} asks")
        .setContentText(text)
        .setStyle(Notification.BigTextStyle().bigText(text))
        .setAutoCancel(true)
        .setCategory(Notification.CATEGORY_REMINDER)
        .setContentIntent(openApp(context, openJobs = false))
        .build(),
    )
  }

  fun dismissApproval(context: Context, requestId: String) {
    cancel(context, approvalId(requestId))
  }

  fun dismissNeedsYou(context: Context, requestId: String) {
    cancel(context, needsYouId(requestId))
  }

  private fun cancel(context: Context, id: Int) {
    context.getSystemService(NotificationManager::class.java)?.cancel(id)
  }

  private fun post(context: Context, id: Int, notification: Notification) {
    context.getSystemService(NotificationManager::class.java)?.notify(id, notification)
  }

  private fun base(context: Context, channel: String): Notification.Builder =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      Notification.Builder(context, channel)
    } else {
      @Suppress("DEPRECATION")
      Notification.Builder(context).setPriority(
        if (channel == CHANNEL_APPROVALS) Notification.PRIORITY_HIGH else Notification.PRIORITY_DEFAULT,
      )
    }

  private fun openApp(context: Context, openJobs: Boolean): PendingIntent {
    val intent = Intent(context, MainActivity::class.java).apply {
      addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
      if (openJobs) putExtra(MainActivity.EXTRA_OPEN_JOBS, true)
    }
    return PendingIntent.getActivity(
      context,
      if (openJobs) OPEN_REQUEST + 1 else OPEN_REQUEST,
      intent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
  }

  private fun serviceAction(
    context: Context,
    action: String,
    requestCode: Int,
    requestId: String? = null,
    approved: Boolean = false,
    jobId: String? = null,
  ): PendingIntent {
    val intent = Intent(context, PiService::class.java).setAction(action)
    if (requestId != null) intent.putExtra(PiService.EXTRA_REQUEST_ID, requestId)
    if (requestId != null) intent.putExtra(PiService.EXTRA_APPROVED, approved)
    if (jobId != null) intent.putExtra(PiService.EXTRA_JOB_NAME, jobId)
    return PendingIntent.getService(
      context,
      requestCode,
      intent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
  }

  private fun resultId(jobId: String): Int = RESULT_BASE + (jobId.hashCode() and 0x1FFF)
  private fun approvalId(requestId: String): Int = APPROVAL_BASE + (requestId.hashCode() and 0x1FFF)
  private fun needsYouId(requestId: String): Int = APPROVAL_BASE + 0x1000 + (requestId.hashCode() and 0x7FF)

  private fun approvalRequestCode(requestId: String, allow: Boolean): Int =
    requestId.hashCode() xor if (allow) 0x55 else 0xAA
}
