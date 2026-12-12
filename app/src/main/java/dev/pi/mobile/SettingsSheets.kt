package dev.pi.mobile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import dev.pi.mobile.backend.WorkspaceBinding
import dev.pi.mobile.chat.ChatModelOption
import dev.pi.mobile.chat.DurableEvent
import dev.pi.mobile.chat.ModelCatalogReducer
import dev.pi.mobile.chat.PickerProviderGroup
import dev.pi.mobile.chat.SettingsUiReducer
import dev.pi.mobile.chat.SettingsUiState
import dev.pi.mobile.chat.SignInSessionState
import dev.pi.mobile.theme.PiAccent
import dev.pi.mobile.theme.PiCard
import dev.pi.mobile.theme.PiCodeSurface
import dev.pi.mobile.theme.PiEmptyState
import dev.pi.mobile.theme.PiError
import dev.pi.mobile.theme.PiForeground
import dev.pi.mobile.theme.PiGeometry
import dev.pi.mobile.theme.PiIconTile
import dev.pi.mobile.theme.PiInsetDivider
import dev.pi.mobile.theme.PiInlineError
import dev.pi.mobile.theme.PiLiveRule
import dev.pi.mobile.theme.PiMuted
import dev.pi.mobile.theme.PiRule
import dev.pi.mobile.theme.PiSecondary
import dev.pi.mobile.theme.PiSpace
import dev.pi.mobile.theme.PiSwitch
import dev.pi.mobile.theme.PiType
import dev.pi.mobile.theme.piPressable
import dev.pi.mobile.theme.PiSectionHeader

// ---------------------------------------------------------------------------
// The settings sheets themselves
// ---------------------------------------------------------------------------

/** The one control that closes a sheet, in the platform's own words. */
@Composable
private fun SheetDone(onDismiss: () -> Unit) {
  Text(
    stringResource(R.string.done),
    style = PiType.Ui,
    color = PiAccent,
    modifier = Modifier
      .heightIn(min = PiSpace.Touch)
      .piPressable(onClick = onDismiss)
      .padding(start = PiSpace.x2),
  )
}

/**
 * The settings index: grouped rows, each with its current value, under one sheet.
 */
@Composable
internal fun SettingsIndexSheet(
  effort: String,
  alwaysOn: Boolean,
  batteryExempt: Boolean,
  advanced: Boolean,
  runtimeReady: Boolean,
  onEffort: () -> Unit,
  onToggleAlwaysOn: () -> Unit,
  onBatterySettings: () -> Unit,
  onAdvanced: () -> Unit,
  onDismiss: () -> Unit,
) {
  SheetBody {
    SheetTitle(stringResource(R.string.settings), trailing = { SheetDone(onDismiss) })
    Spacer(Modifier.height(PiSpace.x2))
    PiCard {
      SettingsIndexRow(PiIcons.model, stringResource(R.string.thinking_effort), effort, onEffort)
      PiInsetDivider(startInset = PiSpace.Screen + PiGeometry.IconTile + PiSpace.x3)
      SettingsIndexRow(
        PiIcons.team,
        stringResource(R.string.stay_on),
        "",
        onToggleAlwaysOn,
        toggle = true,
        on = alwaysOn,
      )
      if (alwaysOn && !batteryExempt) {
        PiInsetDivider(startInset = PiSpace.Screen + PiGeometry.IconTile + PiSpace.x3)
        SettingsIndexRow(PiIcons.history, stringResource(R.string.battery), stringResource(R.string.battery_allow), onBatterySettings)
      }
      PiInsetDivider(startInset = PiSpace.Screen + PiGeometry.IconTile + PiSpace.x3)
      SettingsIndexRow(
        PiIcons.settings,
        stringResource(R.string.advanced),
        stringResource(if (advanced) R.string.on_upper else R.string.off_upper),
        onAdvanced,
      )
    }
    Spacer(Modifier.height(PiSpace.x3))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
      Box(
        Modifier
          .size(PiGeometry.DotSm)
          .background(if (runtimeReady) PiAccent else PiSecondary),
      )
      Spacer(Modifier.width(PiSpace.x2))
      Text(
        if (runtimeReady) stringResource(R.string.runtime_ready) else stringResource(R.string.starting_runtime_short),
        style = PiType.Meta,
        color = PiSecondary,
      )
    }
  }
}

@Composable
private fun SettingsIndexRow(
  icon: Int,
  title: String,
  value: String,
  onClick: () -> Unit,
  /** A row that flips a switch shows a switch, not a chevron into a page that does not exist. */
  toggle: Boolean = false,
  on: Boolean = false,
) {
  Row(
    Modifier
      .fillMaxWidth()
      .heightIn(min = PiSpace.Row)
      .piPressable(onClick = onClick)
      .padding(horizontal = PiSpace.x4, vertical = PiSpace.x2),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    PiIconTile(painterResource(icon), PiAccent)
    Spacer(Modifier.width(PiSpace.x3))
    Column(Modifier.weight(1f)) {
      Text(title, style = PiType.Ui, color = PiForeground)
      if (value.isNotBlank()) {
        Text(value, style = PiType.Meta, color = PiSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
      }
    }
    if (toggle) {
      PiSwitch(checked = on, onCheckedChange = { onClick() })
    } else {
      Icon(
        painter = painterResource(PiIcons.chevron),
        contentDescription = null,
        tint = PiMuted,
        modifier = Modifier.size(PiGeometry.IconSm).rotate(90f),
      )
    }
  }
}

/**
 * The one gate for power. Off is the product: files, shell, one browser, search, memory, a clock
 * and bots that route work between themselves. On adds the pack, and the rest of the sheet.
 */
@Composable
internal fun AdvancedSheet(
  enabled: Boolean,
  onToggle: () -> Unit,
  onWorkspace: () -> Unit,
  onTemplates: () -> Unit,
  onExtensions: () -> Unit,
  onMcp: () -> Unit,
  onDismiss: () -> Unit,
) {
  SheetBody {
    SheetTitle(stringResource(R.string.advanced), trailing = { SheetDone(onDismiss) })
    Spacer(Modifier.height(PiSpace.x2))
    PiCard {
      Row(
        Modifier
          .fillMaxWidth()
          .heightIn(min = PiSpace.RowTall)
          .piPressable(onClick = onToggle, role = Role.Switch)
          .padding(horizontal = PiSpace.x4, vertical = PiSpace.x2),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        PiIconTile(painterResource(PiIcons.model), PiAccent)
        Spacer(Modifier.width(PiSpace.x3))
        Column(Modifier.weight(1f)) {
          Text(stringResource(R.string.power_tools), style = PiType.Ui, color = PiForeground)
          Text(stringResource(R.string.power_tools_detail), style = PiType.Meta, color = PiSecondary)
        }
        PiSwitch(checked = enabled, onCheckedChange = { onToggle() })
      }
    }
    Spacer(Modifier.height(PiSpace.x2))
    // The folder is not a power tool: a person may want a real project folder without turning on
    // sandboxes and MCP.
    PiCard {
      PopupChoice(stringResource(R.string.workspace_resources), false) { onWorkspace() }
      if (enabled) {
        PiInsetDivider()
        PopupChoice(stringResource(R.string.templates_ellipsis), false) { onTemplates() }
        PiInsetDivider()
        PopupChoice(stringResource(R.string.extensions_ellipsis), false) { onExtensions() }
        PiInsetDivider()
        PopupChoice(stringResource(R.string.mcp_ellipsis), false) { onMcp() }
      }
    }
  }
}

@Composable
internal fun WorkspaceSheet(
  workspace: WorkspaceBinding.Resolved?,
  allFilesAccess: Boolean,
  onWorkspaceDefault: () -> Unit,
  onWorkspaceExternal: () -> Unit,
  onWorkspacePickFolder: () -> Unit,
  onRequestAllFilesAccess: () -> Unit,
  onDismiss: () -> Unit,
) {
  SheetBody {
    SheetTitle(stringResource(R.string.workspace_resources), trailing = { SheetDone(onDismiss) })
    Text(
      workspaceLabel(workspace),
      style = PiType.Ui,
      color = PiForeground,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.padding(top = PiSpace.x2),
    )
    Text(
      workspace?.root?.path ?: "—",
      style = PiType.Meta,
      color = PiSecondary,
      maxLines = 2,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.padding(bottom = PiSpace.x2),
    )
    PiCard {
      PopupChoice(stringResource(R.string.app_private), workspace?.kind == WorkspaceBinding.Kind.APP_PRIVATE) { onWorkspaceDefault(); onDismiss() }
      PiInsetDivider()
      PopupChoice(stringResource(R.string.app_external), workspace?.kind == WorkspaceBinding.Kind.APP_EXTERNAL) { onWorkspaceExternal(); onDismiss() }
      PiInsetDivider()
      PopupChoice(
        when (workspace?.kind) {
          WorkspaceBinding.Kind.CUSTOM -> "Folder · ${workspace.label}"
          WorkspaceBinding.Kind.SAF_MIRROR -> "Folder mirror · ${workspace.label}"
          else -> stringResource(R.string.choose_folder)
        },
        workspace?.kind == WorkspaceBinding.Kind.CUSTOM || workspace?.kind == WorkspaceBinding.Kind.SAF_MIRROR,
      ) { onWorkspacePickFolder(); onDismiss() }
    }
    Spacer(Modifier.height(PiSpace.x2))
    PiCard {
      if (!allFilesAccess) {
        PopupChoice(stringResource(R.string.enable_all_files), false) { onRequestAllFilesAccess(); onDismiss() }
      } else {
        Row(
          Modifier.fillMaxWidth().padding(horizontal = PiSpace.x4, vertical = PiSpace.x3),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(stringResource(R.string.all_files_on), style = PiType.Ui, color = PiForeground, modifier = Modifier.weight(1f))
          Icon(painterResource(PiIcons.check), contentDescription = null, tint = PiAccent, modifier = Modifier.size(PiGeometry.Icon))
        }
      }
    }
  }
}

// ---------------------------------------------------------------------------
// Model sheet
// ---------------------------------------------------------------------------

/**
 * The model picker: the models this device can actually run, grouped per provider, with the chosen
 * one marked. Search narrows the list.
 */
@Composable
internal fun ModelSheet(
  query: String,
  onQuery: (String) -> Unit,
  groups: List<PickerProviderGroup>,
  selected: ChatModelOption?,
  onSelect: (ChatModelOption) -> Unit,
  onConnect: () -> Unit,
) {
  val listState = rememberLazyListState()
  val matching = remember(groups, query) { SettingsUiReducer.modelGroups(groups, query) }
  LaunchedEffect(query) { listState.scrollToItem(0) }
  Column(Modifier.fillMaxSize().imePadding().padding(horizontal = PiSpace.Screen)) {
    SheetTitle(
      stringResource(R.string.model),
      trailing = {
        Row(verticalAlignment = Alignment.CenterVertically) {
          PiSwitchlessAdd(onConnect)
        }
      },
    )
    FlatField(query, onQuery, placeholder = stringResource(R.string.search_models), modifier = Modifier.padding(vertical = PiSpace.x2))
    LazyColumn(state = listState, modifier = Modifier.weight(1f).fillMaxWidth()) {
      if (groups.isEmpty()) {
        item(key = "empty") {
          PiEmptyState(
            headline = stringResource(R.string.no_models),
            detail = stringResource(R.string.no_models_detail),
            actionLabel = stringResource(R.string.connect_provider),
            onAction = onConnect,
            modifier = Modifier.padding(vertical = PiSpace.x4),
          )
        }
      } else if (matching.isEmpty()) {
        item(key = "no-results") {
          Text(stringResource(R.string.no_model_match), style = PiType.Meta, color = PiSecondary, modifier = Modifier.padding(vertical = PiSpace.x2))
        }
      }
      for (group in matching) {
        item(key = "provider:${group.provider}") {
          PiSectionHeader(group.providerName)
        }
        item(key = "card:${group.provider}") {
          val rows = group.models
          PiCard(Modifier.padding(bottom = PiSpace.x1)) {
            rows.forEachIndexed { index, option ->
              if (index > 0) PiInsetDivider()
              ModelChoice(option, selected?.provider == option.provider && selected.modelId == option.modelId) { onSelect(option) }
            }
          }
        }
      }
      item(key = "bottom-space") { Spacer(Modifier.height(PiSpace.x4)) }
    }
  }
}

/** The picker's "connect a provider" control: a plus, in the platform's blue. */
@Composable
private fun PiSwitchlessAdd(onConnect: () -> Unit) {
  val label = stringResource(R.string.connect_provider)
  Icon(
    painter = painterResource(PiIcons.plus),
    contentDescription = label,
    tint = PiAccent,
    modifier = Modifier
      .size(PiSpace.Touch)
      .piPressable(onClick = onConnect)
      .padding(PiSpace.x2),
  )
}

@Composable
private fun ModelChoice(option: ChatModelOption, selected: Boolean, onClick: () -> Unit) {
  Row(
    Modifier
      .fillMaxWidth()
      .heightIn(min = PiSpace.Row)
      .semantics { this.selected = selected }
      .piPressable(onClick = onClick, role = Role.RadioButton)
      .padding(horizontal = PiSpace.x4, vertical = PiSpace.x2),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(Modifier.weight(1f)) {
      Text(option.name, style = PiType.Ui, color = PiForeground, maxLines = 2)
      val line = ModelCatalogReducer.infoLine(option)
      if (line.isNotBlank()) Text(line, style = PiType.Meta, color = PiSecondary)
    }
    if (selected) {
      Icon(
        painter = painterResource(PiIcons.check),
        contentDescription = null,
        tint = PiAccent,
        modifier = Modifier.size(PiGeometry.Icon),
      )
    }
  }
}

// ---------------------------------------------------------------------------
// Effort sheet
// ---------------------------------------------------------------------------

@Composable
internal fun EffortSheet(selected: ChatModelOption?, effort: String, onEffort: (String) -> Unit) {
  SheetBody {
    SheetTitle(stringResource(R.string.thinking_effort))
    Spacer(Modifier.height(PiSpace.x2))
    PiCard {
      val levels = ModelCatalogReducer.effortsFor(selected)
      levels.forEachIndexed { index, level ->
        if (index > 0) PiInsetDivider()
        PopupChoice(level, level == effort) { onEffort(level) }
      }
    }
    if (selected != null && (!selected.reasoningKnown || selected.thinkingLevels.isEmpty())) {
      Text(
        stringResource(if (selected.reasoningKnown) R.string.no_level_map else R.string.reasoning_unknown),
        style = PiType.Meta,
        color = PiSecondary,
        modifier = Modifier.padding(top = PiSpace.x2),
      )
    }
  }
}

// ---------------------------------------------------------------------------
// Connect sheet
// ---------------------------------------------------------------------------

/**
 * The sign-in surface: the app's own provider catalog, searchable, with every row running the
 * provider's own flow, and the stored sign-ins the vault holds, each with a log-out.
 */
@Composable
internal fun ConnectSheet(
  state: SettingsUiState,
  authRows: List<DurableEvent.AuthRow>,
  providerChoices: List<DurableEvent.CatalogProvider>,
  onQuery: (String) -> Unit,
  onSignIn: (String, String) -> Unit,
  onAnswerPrompt: (String) -> Unit,
  onDismissPrompt: (String) -> Unit,
  onCancelSignIn: () -> Unit,
  onLogout: (String) -> Unit,
  onOpenUrl: (String) -> Unit,
  onRefresh: () -> Unit,
) {
  val groups = remember(providerChoices, authRows, state.connectQuery) {
    SettingsUiReducer.connectGroups(providerChoices, authRows, state.connectQuery)
  }
  SheetBody(scrollResetKey = state.loginGeneration to state.signIn?.prompt?.requestId) {
    SheetTitle(stringResource(R.string.connect))
    state.signIn?.let { session ->
      key(state.loginGeneration) {
        SignInSteps(
          session = session,
          onAnswer = onAnswerPrompt,
          onDismissPrompt = onDismissPrompt,
          onCancel = onCancelSignIn,
          onOpenUrl = onOpenUrl,
        )
      }
      Spacer(Modifier.height(PiSpace.x2))
    }
    SectionLabel(stringResource(R.string.providers), top = PiSpace.x1)
    FlatField(state.connectQuery, onQuery, placeholder = stringResource(R.string.search_providers))
    Spacer(Modifier.height(PiSpace.x2))
    if (providerChoices.isEmpty()) {
      Text(stringResource(R.string.catalog_loading), color = PiSecondary, style = PiType.Micro)
    } else if (groups.isEmpty()) {
      Text(stringResource(R.string.no_provider_match), color = PiSecondary, style = PiType.Micro)
    }
    for (group in groups) {
      PiSectionHeader(group.title)
      PiCard {
        group.rows.forEachIndexed { index, row ->
          if (index > 0) PiInsetDivider()
          PopupChoice(row.label + if (row.configured) stringResource(R.string.connected_suffix) else "", row.configured, enabled = state.signIn == null) {
            onSignIn(row.provider, row.authType)
          }
        }
      }
    }
    val stored = authRows.filter { it.configured }
    if (stored.isNotEmpty()) {
      PiSectionHeader(stringResource(R.string.stored_signins))
      PiCard {
        stored.forEachIndexed { index, row ->
          if (index > 0) PiInsetDivider()
          Row(
            Modifier.fillMaxWidth().heightIn(min = PiSpace.Row).padding(horizontal = PiSpace.x4, vertical = PiSpace.x2),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column(Modifier.weight(1f)) {
              Text(row.name.ifBlank { row.provider }, style = PiType.Ui, color = PiForeground)
              Text(
                listOfNotNull(row.source, row.type, row.detail).joinToString(" · ").ifBlank { "configured" },
                style = PiType.Meta,
                color = PiSecondary,
              )
            }
            Text(
              stringResource(R.string.log_out),
              style = PiType.Ui,
              color = PiError,
              modifier = Modifier
                .piPressable(onClick = { if (state.signIn == null) onLogout(row.provider) })
                .padding(PiSpace.x2),
            )
          }
        }
      }
    }
    Spacer(Modifier.height(PiSpace.x4))
    ActionRow(stringResource(R.string.reload_models_lower)) { onRefresh() }
  }
}

/**
 * The live part of a sign-in: notices straight from `interaction.notify`, and the prompt the flow
 * is blocked on.
 */
@Composable
private fun SignInSteps(
  session: SignInSessionState,
  onAnswer: (String) -> Unit,
  onDismissPrompt: (String) -> Unit,
  onCancel: () -> Unit,
  onOpenUrl: (String) -> Unit,
) {
  var typed by remember(session.prompt?.requestId) { mutableStateOf("") }
  PiCard {
    Column(Modifier.padding(PiSpace.x4), verticalArrangement = Arrangement.spacedBy(PiSpace.x2)) {
      Text(
        when {
          session.authType == SettingsUiReducer.AUTH_TYPE_API_KEY -> "${session.name} · API key sign-in"
          session.subscription -> "${session.name} · subscription sign-in"
          else -> "${session.name} · sign-in"
        },
        color = PiSecondary,
        style = PiType.Meta,
      )
      session.deviceCode?.let { (code, uri) ->
        Text(stringResource(R.string.device_step1, uri), color = PiForeground, style = PiType.Meta)
        Text(stringResource(R.string.device_step2, code), color = PiForeground, style = PiType.BodyStrong)
        session.deviceCodeMinutes?.let {
          Text(stringResource(R.string.expires_min, it), color = PiSecondary, style = PiType.Micro)
        }
        if (session.busy) {
          PiLiveRule(live = true, modifier = Modifier.padding(top = PiSpace.x1))
          Text(stringResource(R.string.waiting_approval), color = PiSecondary, style = PiType.Micro)
        }
      }
      for (line in session.notices) {
        if (line == session.deviceCodeNotice) continue
        Text(line, color = PiForeground, style = PiType.Micro)
      }
      session.openedUrl?.let { url -> ActionRow(stringResource(R.string.open_in_browser)) { onOpenUrl(url) } }
    }
  }
  val prompt = session.prompt
  if (prompt != null) {
    Spacer(Modifier.height(PiSpace.x2))
    Text(prompt.message.ifBlank { stringResource(R.string.signin_step) }, color = PiForeground, style = PiType.Meta)
    when (prompt.type) {
      "select" -> {
        PiCard {
          prompt.options.forEachIndexed { index, option ->
            if (index > 0) PiInsetDivider()
            Column {
              PopupChoice(option.label, false) { onAnswer(option.id) }
              option.description?.let {
                Text(it, color = PiSecondary, style = PiType.Micro, modifier = Modifier.padding(start = PiSpace.x4, bottom = PiSpace.x2))
              }
            }
          }
        }
      }
      else -> {
        FlatField(
          typed,
          { typed = it },
          placeholder = prompt.placeholder ?: if (prompt.type == "secret") "secret" else "value",
          secret = prompt.type == "secret",
          modifier = Modifier.padding(top = PiSpace.x1),
        )
        ActionRow(stringResource(R.string.submit)) { onAnswer(typed) }
      }
    }
    ActionRow(stringResource(R.string.skip_step), color = PiSecondary) { onDismissPrompt(prompt.requestId) }
  } else if (session.busy) {
    Text(stringResource(R.string.waiting_provider), color = PiSecondary, style = PiType.Micro, modifier = Modifier.padding(top = PiSpace.x1))
  }
  session.error?.let { PiInlineError(it, modifier = Modifier.padding(top = PiSpace.x1)) }
  session.settled?.let { Text(stringResource(R.string.signed_in, it), color = PiAccent, style = PiType.Micro, modifier = Modifier.padding(top = PiSpace.x1)) }
  // Cancellable whenever the flow has not finished — including while a prompt is open.
  if (session.busy || session.prompt != null) ActionRow(stringResource(R.string.cancel_signin), color = PiError, onClick = onCancel)
  else ActionRow(stringResource(R.string.done), onClick = onCancel)
}
