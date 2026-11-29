package dev.pi.mobile.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import dev.pi.mobile.PiIcons
import dev.pi.mobile.jobs.JobSchedule
import dev.pi.mobile.jobs.JobStatus
import dev.pi.mobile.jobs.PiJob
import dev.pi.mobile.theme.PiAccent
import dev.pi.mobile.theme.PiBackground
import dev.pi.mobile.theme.PiEmptyState
import dev.pi.mobile.theme.PiForeground
import dev.pi.mobile.theme.PiGeometry
import dev.pi.mobile.theme.PiIconButton
import dev.pi.mobile.theme.PiLabel
import dev.pi.mobile.theme.PiMuted
import dev.pi.mobile.theme.PiRule
import dev.pi.mobile.theme.PiScreenFrame
import dev.pi.mobile.theme.PiSecondary
import dev.pi.mobile.theme.PiSpace
import dev.pi.mobile.theme.PiType
import dev.pi.mobile.theme.piPressable
import androidx.compose.ui.res.stringResource
import dev.pi.mobile.R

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
  onBack: () -> Unit,
  onNewJob: () -> Unit,
  onEditJob: (PiJob) -> Unit,
  onToggleAlwaysOn: (Boolean) -> Unit,
  onToggleJob: (PiJob, Boolean) -> Unit,
  onBatterySettings: () -> Unit,
) {
  PiScreenFrame {
  Column(Modifier.fillMaxSize()) {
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
          stringResource(R.string.scheduled),
          color = PiSecondary,
          modifier = Modifier.padding(start = PiSpace.Screen, top = PiSpace.x4, bottom = PiSpace.x2),
        )
      }
      if (jobs.isEmpty()) {
        item(key = "no-jobs") {
          PiEmptyState(
            headline = stringResource(R.string.no_jobs),
            detail = stringResource(R.string.no_jobs_detail),
            actionLabel = stringResource(R.string.new_job),
            onAction = onNewJob,
            modifier = Modifier.padding(horizontal = PiSpace.Screen, vertical = PiSpace.x4),
          )
        }
      } else {
        items(jobs.size, key = { jobs[it].id }) { index ->
          val job = jobs[index]
          JobRow(
            job = job,
            botName = bots.firstOrNull { it.id == job.botId }?.name.orEmpty(),
            running = job.lastStatus == JobStatus.RUNNING,
            onOpen = { onEditJob(job) },
            onToggle = { onToggleJob(job, !job.enabled) },
          )
        }
      }
      if (jobs.isNotEmpty()) {
        item(key = "new-job") {
          Row(
            Modifier
              .fillMaxWidth()
              .heightIn(min = PiSpace.Row)
              .piPressable(onClick = onNewJob)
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
            Text(stringResource(R.string.new_job), style = PiType.UiSmall, color = PiAccent)
          }
        }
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
      contentDescription = stringResource(R.string.back_to_team),
      glyph = painterResource(PiIcons.back),
    )
    // One title column: the back target plus this gap lands on HeaderTitleInset, matching chat.
    Column(
      Modifier
        .weight(1f)
        .padding(start = PiSpace.HeaderTitleInset - PiSpace.x1 - PiSpace.Touch),
    ) {
      Text(stringResource(R.string.jobs), style = PiType.Header, color = PiForeground)
      Text(stringResource(R.string.jobs_detail), style = PiType.Meta, color = PiSecondary)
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
      .piPressable(onClick = { onToggle(!enabled) }, role = Role.Switch)
      .padding(horizontal = PiSpace.Screen, vertical = PiSpace.x3),
  ) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Column(Modifier.weight(1f)) {
        Text(stringResource(R.string.stay_on), style = PiType.Ui, color = PiForeground)
        Spacer(Modifier.height(PiSpace.x1))
        Text(
          if (enabled) {
            stringResource(R.string.stay_on_on)
          } else {
            stringResource(R.string.stay_on_off)
          },
          style = PiType.Meta,
          color = PiSecondary,
        )
      }
      Spacer(Modifier.width(PiSpace.x2))
      Text(
        if (enabled) stringResource(R.string.on_upper) else stringResource(R.string.off_upper),
        style = PiType.Label,
        color = if (enabled) PiAccent else PiMuted,
      )
    }
    if (enabled && !batteryExempt) {
      Spacer(Modifier.height(PiSpace.x2))
      Text(
        stringResource(R.string.battery_hint),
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
      .heightIn(min = PiSpace.RowTall)
      .piPressable(onClick = onOpen)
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
        listOf(botName.ifBlank { stringResource(R.string.no_bot) }, JobSchedule.describe(job)).joinToString(" · "),
        style = PiType.Meta,
        color = PiSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(statusLine(job, running), style = PiType.Micro, color = if (running) PiAccent else PiMuted, maxLines = 1)
    }
    Box(
      modifier = Modifier
        .size(PiSpace.Touch)
        .clickable(role = Role.Switch, onClick = onToggle),
      contentAlignment = Alignment.Center,
    ) {
      Text(
        if (job.enabled) stringResource(R.string.on_upper) else stringResource(R.string.off_upper),
        style = PiType.Label,
        color = if (job.enabled) PiAccent else PiMuted,
      )
    }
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
        .piPressable(onClick = onClick)
        .padding(horizontal = PiSpace.Screen),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      PiLabel(stringResource(R.string.jobs_label), color = PiMuted)
      Spacer(Modifier.width(PiSpace.x2))
      Text(line, style = PiType.Meta, color = PiSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
      Spacer(Modifier.weight(1f))
      Icon(
        painter = painterResource(PiIcons.chevron),
        contentDescription = null,
        tint = PiMuted,
        // The base glyph points up; +90° makes it point into the route, like every other row.
        modifier = Modifier.size(PiGeometry.IconSm).rotate(90f),
      )
    }
    PiRule()
  }
}
