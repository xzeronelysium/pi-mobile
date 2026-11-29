package dev.pi.mobile.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pi.mobile.PiIcons
import dev.pi.mobile.jobs.JobSchedule
import dev.pi.mobile.jobs.JobStatus
import dev.pi.mobile.jobs.PiJob
import dev.pi.mobile.theme.PiAccent
import dev.pi.mobile.theme.PiBackground
import dev.pi.mobile.theme.PiDialog
import dev.pi.mobile.theme.PiError
import dev.pi.mobile.theme.PiForeground
import dev.pi.mobile.theme.PiGeometry
import dev.pi.mobile.theme.PiLabel
import dev.pi.mobile.theme.PiMuted
import dev.pi.mobile.theme.PiRule
import dev.pi.mobile.theme.PiSecondary
import dev.pi.mobile.theme.PiSpace
import dev.pi.mobile.theme.PiType
import dev.pi.mobile.theme.PiIconButton

/**
 * The Jobs screen: what the team does on a clock.
 *
 * One list, one switch, and nothing that is not a job or the always-on promise. A row says what
 * runs, who runs it and when it last did; tapping it opens the editor, and the ON/OFF word on the
 * right pauses it without opening anything. The always-on block is first because it is the premise:
 * a job can only fire with the screen off if the app is allowed to stay on.
 */
@Composable
internal fun JobsScreen(
  jobs: List<PiJob>,
  bots: List<BotRow>,
  alwaysOn: Boolean,
  batteryExempt: Boolean,
  runningJobId: String?,
  onBack: () -> Unit,
  onNewJob: () -> Unit,
  onEditJob: (PiJob) -> Unit,
  onToggleAlwaysOn: (Boolean) -> Unit,
  onToggleJob: (PiJob, Boolean) -> Unit,
  onBatterySettings: () -> Unit,
) {
  Column(Modifier.fillMaxSize().background(PiBackground)) {
    JobsHeader(onBack)
    PiRule()
    LazyColumn(Modifier.fillMaxWidth().weight(1f).navigationBarsPadding()) {
      item(key = "always-on") {
        AlwaysOnBlock(
          enabled = alwaysOn,
          batteryExempt = batteryExempt,
          onToggle = onToggleAlwaysOn,
          onBatterySettings = onBatterySettings,
        )
      }
      item(key = "scheduled-label") {
        PiLabel(
          "SCHEDULED",
          color = PiSecondary,
          modifier = Modifier.padding(start = PiSpace.Screen, top = PiSpace.x4, bottom = PiSpace.x2),
        )
      }
      if (jobs.isEmpty()) {
        item(key = "no-jobs") {
          Column(
            Modifier.fillMaxWidth().padding(horizontal = PiSpace.Screen, vertical = PiSpace.x2),
          ) {
            Text("No jobs yet", style = PiType.Ui, color = PiForeground)
            Spacer(Modifier.height(PiSpace.x1))
            Text(
              "A job gives a teammate something to do on a schedule — a morning brief, a watch on a folder, a check you would otherwise forget. It runs with that bot's own instructions and approval level.",
              style = PiType.Meta,
              color = PiSecondary,
            )
          }
        }
      } else {
        items(jobs.size, key = { jobs[it].id }) { index ->
          val job = jobs[index]
          JobRow(
            job = job,
            botName = bots.firstOrNull { it.id == job.botId }?.name.orEmpty(),
            running = job.id == runningJobId,
            onOpen = { onEditJob(job) },
            onToggle = { onToggleJob(job, !job.enabled) },
          )
        }
      }
      item(key = "new-job") {
        Row(
          Modifier
            .fillMaxWidth()
            .heightIn(min = PiSpace.Row)
            .clickable(role = Role.Button, onClick = onNewJob)
            .padding(horizontal = PiSpace.Screen),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Icon(
            painter = painterResource(PiIcons.plus),
            contentDescription = null,
            tint = PiAccent,
            modifier = Modifier.size(PiGeometry.IconMd),
          )
          Spacer(Modifier.width(PiSpace.x2))
          Text("New job", style = PiType.UiSmall, color = PiAccent)
        }
      }
    }
  }
}

@Composable
private fun JobsHeader(onBack: () -> Unit) {
  Row(
    Modifier
      .fillMaxWidth()
      .padding(
        top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + PiSpace.x1,
        start = PiSpace.x1,
        end = PiSpace.Screen,
        bottom = PiSpace.x1,
      ),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    PiIconButton(
      onClick = onBack,
      contentDescription = "Back to the team",
      glyph = painterResource(PiIcons.back),
    )
    Column(Modifier.weight(1f)) {
      Text("Jobs", style = PiType.Header, color = PiForeground)
      Text("What the team does on a clock", style = PiType.Meta, color = PiSecondary)
    }
  }
}

/** The one switch that decides whether any of this can happen with the screen off. */
@Composable
private fun AlwaysOnBlock(
  enabled: Boolean,
  batteryExempt: Boolean,
  onToggle: (Boolean) -> Unit,
  onBatterySettings: () -> Unit,
) {
  Column(
    Modifier
      .fillMaxWidth()
      .clickable(role = Role.Switch) { onToggle(!enabled) }
      .padding(horizontal = PiSpace.Screen, vertical = PiSpace.x3),
  ) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Column(Modifier.weight(1f)) {
        Text("Stay on with the phone", style = PiType.Ui, color = PiForeground)
        Spacer(Modifier.height(PiSpace.x1))
        Text(
          if (enabled) {
            "Pi keeps the runtime running after you leave the app, so a due job fires with the screen off."
          } else {
            "Off: jobs only run from Run now while the app is open."
          },
          style = PiType.Meta,
          color = PiSecondary,
        )
      }
      Spacer(Modifier.width(PiSpace.x2))
      Text(
        if (enabled) "ON" else "OFF",
        style = PiType.Label,
        color = if (enabled) PiAccent else PiMuted,
      )
    }
    if (enabled && !batteryExempt) {
      Spacer(Modifier.height(PiSpace.x2))
      Text(
        "Android may delay background work. Allow Pi to ignore battery optimisation →",
        style = PiType.Meta,
        color = PiAccent,
        modifier = Modifier.clickable(onClick = onBatterySettings),
      )
    }
  }
  PiRule()
}

@Composable
private fun JobRow(
  job: PiJob,
  botName: String,
  running: Boolean,
  onOpen: () -> Unit,
  onToggle: () -> Unit,
) {
  Row(
    Modifier
      .fillMaxWidth()
      .heightIn(min = PiSpace.Row + PiSpace.x3)
      .clickable(role = Role.Button, onClick = onOpen)
      .padding(start = PiSpace.Screen, end = PiSpace.x1),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(Modifier.size(PiGeometry.Dot).background(if (running) PiAccent else PiBackground, CircleShape))
    Spacer(Modifier.width(PiSpace.x2))
    Column(Modifier.weight(1f)) {
      Text(
        job.name,
        style = PiType.Ui,
        color = if (job.enabled) PiForeground else PiMuted,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        listOf(botName.ifBlank { "No bot" }, JobSchedule.describe(job)).joinToString(" · "),
        style = PiType.Meta,
        color = PiSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(statusLine(job, running), style = PiType.Micro, color = if (running) PiAccent else PiMuted, maxLines = 1)
    }
    Text(
      if (job.enabled) "ON" else "OFF",
      style = PiType.Label,
      color = if (job.enabled) PiAccent else PiMuted,
      modifier = Modifier
        .clickable(role = Role.Switch, onClick = onToggle)
        .padding(horizontal = PiSpace.x2, vertical = PiSpace.x2),
    )
  }
  PiRule(Modifier.padding(start = PiSpace.Screen))
}

private fun statusLine(job: PiJob, running: Boolean): String = when {
  running -> "Running now"
  job.lastStatus.isBlank() -> "Never run"
  else -> buildString {
    append("Last ")
    append(JobSchedule.timeOf(job.lastRunAt))
    append(" · ")
    append(JobStatus.label(job.lastStatus))
    val duration = JobSchedule.duration(job.lastDurationMs)
    if (duration.isNotEmpty()) append(" in $duration")
    if (job.lastNote.isNotBlank() && job.lastStatus == JobStatus.FAILED) append(" · ${job.lastNote.take(80)}")
  }
}

/**
 * The home's one line about jobs, above the roster.
 *
 * It exists only when there is something to say — a job or the always-on promise — so an untouched
 * install's front door stays a list of people.
 */
@Composable
internal fun JobsBand(line: String, onClick: () -> Unit) {
  Column {
    Row(
      Modifier
        .fillMaxWidth()
        .heightIn(min = PiSpace.Touch)
        .clickable(role = Role.Button, onClick = onClick)
        .padding(horizontal = PiSpace.Screen),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      PiLabel("JOBS", color = PiMuted)
      Spacer(Modifier.width(PiSpace.x2))
      Text(line, style = PiType.Meta, color = PiSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
      Spacer(Modifier.weight(1f))
      Icon(
        painter = painterResource(PiIcons.chevron),
        contentDescription = null,
        tint = PiMuted,
        modifier = Modifier.size(PiGeometry.IconSm),
      )
    }
    PiRule()
  }
}

/** The editor. One dialog for create and edit, like a bot's. */
@Composable
internal fun JobDialog(
  state: JobDialogState,
  bots: List<BotRow>,
  onName: (String) -> Unit,
  onPrompt: (String) -> Unit,
  onBot: (String) -> Unit,
  onKind: (JobKind) -> Unit,
  onEvery: (String) -> Unit,
  onTime: (String) -> Unit,
  onEnabled: (Boolean) -> Unit,
  onSave: () -> Unit,
  onRun: () -> Unit,
  onDelete: () -> Unit,
  onDismiss: () -> Unit,
) {
  val draft = state.draft ?: return
  val error = JobDialogReducer.scheduleError(state)
  PiDialog(
    onDismissRequest = onDismiss,
    title = JobDialogReducer.title(state),
    text = {
      Column(
        Modifier
          .heightIn(max = PiSpace.SheetMax)
          .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(PiSpace.x2),
      ) {
        JobField("Name", draft.name, singleLine = true, onValueChange = onName)
        JobField("What to say to the bot", draft.prompt, singleLine = false, onValueChange = onPrompt)
        PiRule()
        Text("Who runs it", style = PiType.Meta, color = PiSecondary)
        Row(
          Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        ) {
          for (bot in bots) {
            Text(
              bot.name,
              style = PiType.UiSmall,
              color = if (draft.botId == bot.id) PiAccent else PiSecondary,
              modifier = Modifier
                .clickable { onBot(bot.id) }
                .padding(end = PiSpace.x4, top = PiSpace.x1, bottom = PiSpace.x1),
            )
          }
          if (bots.isEmpty()) {
            Text("Create a bot first.", style = PiType.Meta, color = PiError)
          }
        }
        PiRule()
        Text("When", style = PiType.Meta, color = PiSecondary)
        Row(verticalAlignment = Alignment.CenterVertically) {
          for (kind in JobKind.entries) {
            Text(
              if (kind == JobKind.Daily) "Daily" else "Every",
              style = PiType.UiSmall,
              color = if (draft.kind == kind) PiAccent else PiSecondary,
              modifier = Modifier
                .clickable { onKind(kind) }
                .padding(end = PiSpace.x4, top = PiSpace.x1, bottom = PiSpace.x1),
            )
          }
        }
        if (draft.kind == JobKind.Daily) {
          JobField("Time · 24-hour HH:mm", draft.timeText, singleLine = true, onValueChange = onTime)
        } else {
          JobField("Minutes between runs", draft.everyText, singleLine = true, onValueChange = onEvery)
        }
        if (error != null) {
          Text(error, style = PiType.Meta, color = PiError)
        } else {
          Text(JobDialogReducer.preview(state), style = PiType.Meta, color = PiSecondary)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(
            if (draft.enabled) "Enabled" else "Paused",
            style = PiType.UiSmall,
            color = if (draft.enabled) PiAccent else PiMuted,
            modifier = Modifier
              .clickable(role = Role.Switch) { onEnabled(!draft.enabled) }
              .padding(end = PiSpace.x4, top = PiSpace.x1, bottom = PiSpace.x1),
          )
        }
      }
    },
    confirmButton = {
      Row {
        if (draft.isEditing) {
          TextButton(onClick = onRun) { Text("Run now", color = PiAccent) }
        }
        TextButton(enabled = JobDialogReducer.canSave(state), onClick = onSave) {
          Text("Save", color = PiForeground)
        }
      }
    },
    dismissButton = {
      Row {
        if (draft.isEditing) {
          TextButton(onClick = onDelete) { Text("Delete", color = PiError) }
        }
        TextButton(onClick = onDismiss) { Text("Cancel", color = PiSecondary) }
      }
    },
  )
}

@Composable
private fun JobField(
  label: String,
  value: String,
  singleLine: Boolean,
  onValueChange: (String) -> Unit,
) {
  Column(Modifier.fillMaxWidth()) {
    Text(label, style = PiType.Meta, color = PiSecondary)
    BasicTextField(
      value = value,
      onValueChange = onValueChange,
      singleLine = singleLine,
      textStyle = PiType.BodySmall.copy(color = PiForeground),
      cursorBrush = SolidColor(PiAccent),
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(min = if (singleLine) 0.dp else 64.dp)
        .padding(vertical = PiSpace.x1),
    )
    PiRule()
  }
}
