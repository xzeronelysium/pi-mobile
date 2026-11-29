package dev.pi.mobile

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import dev.pi.mobile.backend.WorkspaceBinding
import dev.pi.mobile.chat.ChatModelOption
import dev.pi.mobile.chat.DurableEvent
import dev.pi.mobile.chat.ModelCatalogReducer
import dev.pi.mobile.chat.ModelKind
import dev.pi.mobile.chat.PickerProviderGroup
import dev.pi.mobile.chat.SettingsUiReducer
import dev.pi.mobile.chat.SettingsUiState
import dev.pi.mobile.chat.SignInSessionState
import dev.pi.mobile.theme.PiAccent
import dev.pi.mobile.theme.PiEmptyState
import dev.pi.mobile.theme.PiError
import dev.pi.mobile.theme.PiForeground
import dev.pi.mobile.theme.PiGeometry
import dev.pi.mobile.theme.PiHairline
import dev.pi.mobile.theme.PiIconButton
import dev.pi.mobile.theme.PiInlineError
import dev.pi.mobile.theme.PiLiveRule
import dev.pi.mobile.theme.PiMuted
import dev.pi.mobile.theme.PiRule
import dev.pi.mobile.theme.PiSecondary
import dev.pi.mobile.theme.PiSpace
import dev.pi.mobile.theme.PiType
import dev.pi.mobile.theme.piPressable
import androidx.compose.ui.res.stringResource

// ---------------------------------------------------------------------------
// The settings sheets themselves
// ---------------------------------------------------------------------------

/**
 * The one settings index. Every row carries its current value; every detail has a named back.
 * Model and Effort are also reachable directly from the composer, so the index is orientation,
 * not a maze.
 */
@Composable
internal fun SettingsIndexSheet(
  workspaceLabel: String,
  modelName: String,
  effort: String,
  runtimeReady: Boolean,
  onModel: () -> Unit,
  onEffort: () -> Unit,
  onWorkspace: () -> Unit,
  onDismiss: () -> Unit,
) {
  SheetBody {
    SheetTitle(
      stringResource(R.string.settings),
      trailing = {
        PiIconButton(
          onClick = onDismiss,
          contentDescription = stringResource(R.string.close_settings),
          glyph = painterResource(PiIcons.close),
          tint = PiSecondary,
          target = PiSpace.Touch,
          glyphSize = PiGeometry.Icon,
        )
      },
    )
    SettingsIndexRow(stringResource(R.string.model), modelName.ifBlank { stringResource(R.string.no_model) }, onModel)
    SettingsIndexRow(stringResource(R.string.thinking_effort), effort, onEffort)
    SettingsIndexRow(stringResource(R.string.workspace_resources), workspaceLabel, onWorkspace)
    Spacer(Modifier.height(PiSpace.x6))
    Row(verticalAlignment = Alignment.CenterVertically) {
      Box(Modifier.size(PiGeometry.DotSm).background(if (runtimeReady) PiAccent else PiSecondary))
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
private fun SettingsIndexRow(title: String, value: String, onClick: () -> Unit) {
  Row(
    Modifier
      .fillMaxWidth()
      .heightIn(min = PiSpace.Header)
      .piPressable(onClick = onClick)
      .padding(vertical = PiSpace.x2),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(Modifier.weight(1f)) {
      Text(title, style = PiType.Ui, color = PiForeground)
      Text(
        value,
        style = PiType.Meta,
        color = PiSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(top = PiGeometry.Rule),
      )
    }
    Icon(
      painter = painterResource(PiIcons.chevron),
      contentDescription = null,
      tint = PiMuted,
      // The base glyph points up; +90° opens to the right, into the detail.
      modifier = Modifier.size(PiGeometry.IconSm).rotate(90f),
    )
  }
  PiRule()
}

@Composable
internal fun WorkspaceSheet(
  workspace: WorkspaceBinding.Resolved?,
  allFilesAccess: Boolean,
  onWorkspaceDefault: () -> Unit,
  onWorkspaceExternal: () -> Unit,
  onWorkspacePickFolder: () -> Unit,
  onRequestAllFilesAccess: () -> Unit,
  onOpenOperations: () -> Unit,
  onOpenTemplates: () -> Unit,
  onOpenExtensions: () -> Unit,
  onOpenMcp: () -> Unit,
  onRefresh: () -> Unit,
  onDismiss: () -> Unit,
) {
  SheetBody {
    SheetTitle(stringResource(R.string.workspace_resources))
    Text(
      workspaceLabel(workspace),
      style = PiType.Ui,
      color = PiForeground,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
    Text(
      workspace?.root?.path ?: "—",
      style = PiType.Meta,
      color = PiSecondary,
      maxLines = 2,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.padding(top = PiGeometry.Rule, bottom = PiSpace.x2),
    )
    PopupChoice(stringResource(R.string.app_private), workspace?.kind == WorkspaceBinding.Kind.APP_PRIVATE) { onWorkspaceDefault(); onDismiss() }
    PopupChoice(stringResource(R.string.app_external), workspace?.kind == WorkspaceBinding.Kind.APP_EXTERNAL) { onWorkspaceExternal(); onDismiss() }
    // The folder picker is a real SAF tree: binding it is what makes the picked directory the cwd
    // the agent's tools actually run in. Primary storage only resolves to a real path once All
    // files access is granted; otherwise the binding is an app-private mirror and says so.
    PopupChoice(
      when (workspace?.kind) {
        WorkspaceBinding.Kind.CUSTOM -> "Folder · ${workspace.label}"
        WorkspaceBinding.Kind.SAF_MIRROR -> "Folder mirror · ${workspace.label}"
        else -> stringResource(R.string.choose_folder)
      },
      workspace?.kind == WorkspaceBinding.Kind.CUSTOM || workspace?.kind == WorkspaceBinding.Kind.SAF_MIRROR,
    ) { onWorkspacePickFolder(); onDismiss() }
    if (!allFilesAccess) {
      PopupChoice(stringResource(R.string.enable_all_files), false) { onRequestAllFilesAccess(); onDismiss() }
    } else {
      Text(stringResource(R.string.all_files_on), style = PiType.Meta, color = PiSecondary, modifier = Modifier.padding(top = PiSpace.x1))
    }
    SectionLabel(stringResource(R.string.resources), top = PiSpace.x3)
    // The command and server surfaces the composer's chevron menu deliberately does not hold. Each
    // is its own sheet rather than a list inside this one, and each is one tap from here.
    PopupChoice(stringResource(R.string.reload_models), false) { onRefresh(); onDismiss() }
    PopupChoice(stringResource(R.string.templates_ellipsis), false) { onOpenTemplates() }
    PopupChoice(stringResource(R.string.extensions_ellipsis), false) { onOpenExtensions() }
    PopupChoice(stringResource(R.string.mcp_ellipsis), false) { onOpenMcp() }
    SectionLabel(stringResource(R.string.testing), top = PiSpace.x3)
    // Images and classification are one-shot operations rather than chat: they live one tap
    // behind the Workspace sheet instead of crowding the Model and Connect sheets, and they never
    // become a fourth entry in the chevron menu.
    PopupChoice(stringResource(R.string.images_classifier), false) { onOpenOperations() }
  }
}

// ---------------------------------------------------------------------------
// Model sheet
// ---------------------------------------------------------------------------

/**
 * The model picker: one section per provider this app's own runtime can reach, each with the
 * models its sign-in offers. A tap selects; the per-section "Edit" checklist decides which rows
 * stay in the list at all — a hidden model is recoverable, and a section is never dropped for
 * having everything hidden.
 */
@Composable
internal fun ModelSheet(
  query: String,
  onQuery: (String) -> Unit,
  editingProvider: String?,
  groups: List<PickerProviderGroup>,
  selected: ChatModelOption?,
  onEdit: (String?) -> Unit,
  onToggleHidden: (ChatModelOption, Boolean) -> Unit,
  onHideAll: (String) -> Unit,
  onShowAll: (String) -> Unit,
  onSelect: (ChatModelOption) -> Unit,
  onConnect: () -> Unit,
) {
  val listState = rememberLazyListState()
  val matching = remember(groups, query, editingProvider) {
    SettingsUiReducer.modelGroups(groups, query, editingProvider)
  }
  // Reset for a user filter change, not for catalog refreshes or visibility toggles.
  LaunchedEffect(query, editingProvider) { listState.scrollToItem(0) }
  Column(Modifier.fillMaxSize().imePadding().padding(horizontal = PiSpace.Screen)) {
    SheetTitle(
      stringResource(R.string.model),
      trailing = {
        PiIconButton(
          onClick = onConnect,
          contentDescription = stringResource(R.string.connect_provider),
          glyph = painterResource(PiIcons.plus),
          tint = PiForeground,
          target = PiSpace.Touch,
          glyphSize = PiGeometry.IconMd,
        )
      },
    )
    FlatField(query, onQuery, placeholder = stringResource(R.string.search_models))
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
          Text(stringResource(R.string.no_model_match), style = PiType.Meta, color = PiSecondary)
        }
      }
      for (group in matching) {
        val editing = editingProvider == group.provider
        item(key = "provider:${group.provider}") {
          Row(Modifier.fillMaxWidth().padding(top = PiSpace.x2, bottom = PiSpace.Hairline), verticalAlignment = Alignment.CenterVertically) {
            Text(group.providerName, style = PiType.Ui, color = PiSecondary, modifier = Modifier.weight(1f))
            Box(
              Modifier.heightIn(min = PiSpace.Touch)
                .semantics { contentDescription = "Choose which ${group.providerName} models stay in this list" }
                .clickable { onEdit(if (editing) null else group.provider) }
                .padding(horizontal = PiSpace.x2),
              contentAlignment = Alignment.Center,
            ) {
              Text(if (editing) stringResource(R.string.done) else stringResource(R.string.edit), color = PiSecondary, style = PiType.UiSmall)
            }
          }
          PiRule()
          if (editing) {
            Text(stringResource(R.string.checked_models), style = PiType.Meta, color = PiSecondary)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(PiSpace.x3)) {
              ActionRow(stringResource(R.string.hide_all), modifier = Modifier.weight(1f)) { onHideAll(group.provider) }
              ActionRow(stringResource(R.string.show_all), modifier = Modifier.weight(1f)) { onShowAll(group.provider) }
            }
          } else if (group.visible.isEmpty()) {
            Text(stringResource(R.string.all_hidden), style = PiType.Meta, color = PiSecondary)
          }
        }
        val rows = if (editing) group.models else group.visible
        items(rows.size, key = { index -> "model:${group.provider}:${rows[index].modelId}" }) { index ->
          val option = rows[index]
          if (editing) {
            val shown = option.modelId !in group.hiddenIds
            ModelVisibilityRow(option, shown) { onToggleHidden(option, shown) }
          } else {
            ModelChoice(option, selected?.provider == option.provider && selected.modelId == option.modelId) { onSelect(option) }
          }
        }
      }
      item(key = "bottom-space") { Spacer(Modifier.height(PiSpace.x4)) }
    }
  }
}

@Composable
private fun ModelChoice(option: ChatModelOption, selected: Boolean, onClick: () -> Unit) {
  Row(
    Modifier
      .fillMaxWidth()
      .heightIn(min = PiSpace.Touch)
      .semantics { this.selected = selected }
      .piPressable(onClick = onClick, role = Role.RadioButton)
      .padding(end = PiSpace.x1),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(
      Modifier
        .width(PiSpace.RailWidth)
        .height(PiGeometry.Rail)
        .background(if (selected) PiAccent else androidx.compose.ui.graphics.Color.Transparent),
    )
    Spacer(Modifier.width(PiSpace.x3))
    Column(Modifier.weight(1f)) {
      Text(option.name, style = PiType.Ui, color = if (selected) PiForeground else PiSecondary, maxLines = 2)
      val line = ModelCatalogReducer.infoLine(option)
      if (line.isNotBlank()) Text(line, style = PiType.Meta, color = PiMuted)
    }
    if (selected) {
      Icon(
        painter = painterResource(PiIcons.check),
        contentDescription = null,
        tint = PiAccent,
        modifier = Modifier.size(PiGeometry.IconSm),
      )
    }
  }
}

/** A checklist row: a filled box means "keep in this list", never the selection checkmark. */
@Composable
private fun ModelVisibilityRow(option: ChatModelOption, shown: Boolean, onToggle: () -> Unit) {
  val hideLabel = stringResource(R.string.hide_from_picker)
  val showLabel = stringResource(R.string.show_in_picker)
  val shownState = stringResource(R.string.shown_in_picker)
  val hiddenState = stringResource(R.string.hidden_in_picker)
  Row(
    Modifier.fillMaxWidth().heightIn(min = PiSpace.Row)
      .clickable(role = Role.Checkbox, onClickLabel = if (shown) hideLabel else showLabel, onClick = onToggle)
      .semantics { stateDescription = if (shown) shownState else hiddenState }
      .padding(vertical = PiSpace.Hairline),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(
      Modifier.size(PiGeometry.IconSm).border(PiSpace.Hairline, if (shown) PiAccent else PiMuted),
      contentAlignment = Alignment.Center,
    ) {
      if (shown) {
        Icon(
          painter = painterResource(PiIcons.check),
          contentDescription = null,
          tint = PiAccent,
          modifier = Modifier.size(PiGeometry.IconMd),
        )
      }
    }
    Spacer(Modifier.width(PiSpace.x2))
    Column(Modifier.weight(1f)) {
      Text(option.name, style = PiType.Ui, color = if (shown) PiForeground else PiSecondary, maxLines = 2)
      val line = ModelCatalogReducer.infoLine(option)
      if (line.isNotBlank()) Text(line, style = PiType.Meta, color = PiMuted)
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
    for (level in ModelCatalogReducer.effortsFor(selected)) {
      PopupChoice(level, level == effort) { onEffort(level) }
    }
    if (selected != null && selected.thinkingLevels.isEmpty()) {
      Text(
        stringResource(R.string.no_level_map),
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
 * The sign-in surface for the app's own runtime: the provider catalog, searchable, with every
 * row running the provider's own flow — an OAuth hand-off or an API-key prompt — and the stored
 * sign-ins the vault holds, each with a log-out. Nothing here reaches outside the app.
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
  // A prompt can arrive after a provider was chosen far down the list. Bring it into view.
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
      HorizontalDivider(color = PiHairline, modifier = Modifier.padding(vertical = PiSpace.x1))
    }
    SectionLabel(stringResource(R.string.providers), top = PiSpace.x1)
    FlatField(state.connectQuery, onQuery, placeholder = stringResource(R.string.search_providers))
    if (providerChoices.isEmpty()) {
      Text(stringResource(R.string.catalog_loading), color = PiSecondary, style = PiType.Micro)
    } else if (groups.isEmpty()) {
      Text(stringResource(R.string.no_provider_match), color = PiSecondary, style = PiType.Micro)
    }
    for (group in groups) {
      SectionLabel(group.title, top = PiSpace.x2)
      for (row in group.rows) {
        key(row.provider, row.authType) {
          PopupChoice(row.label + if (row.configured) stringResource(R.string.connected_suffix) else "", row.configured, enabled = state.signIn == null) {
            onSignIn(row.provider, row.authType)
          }
        }
      }
    }
    val stored = authRows.filter { it.configured }
    if (stored.isNotEmpty()) {
      SectionLabel(stringResource(R.string.stored_signins), top = PiSpace.x3)
      for (row in stored) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
          Column(Modifier.weight(1f)) {
            Text(row.name.ifBlank { row.provider }, style = PiType.Ui, color = PiForeground)
            Text(
              listOfNotNull(row.source, row.type, row.detail).joinToString(" · ").ifBlank { "configured" },
              style = PiType.Meta,
              color = PiSecondary,
            )
          }
          ActionRow(stringResource(R.string.log_out), color = PiError, modifier = Modifier.width(PiSpace.x8)) { if (state.signIn == null) onLogout(row.provider) }
        }
      }
    }
    ActionRow(stringResource(R.string.reload_models_lower)) { onRefresh() }
  }
}

/**
 * The live part of a sign-in: notices straight from `interaction.notify`, and the prompt the flow
 * is blocked on. Answering resolves exactly that upstream call; the provider's own semantics are
 * not reimplemented here.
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
  Text(
    when {
      session.authType == SettingsUiReducer.AUTH_TYPE_API_KEY -> "${session.name} · API key sign-in"
      session.subscription -> "${session.name} · subscription sign-in"
      else -> "${session.name} · sign-in"
    },
    color = PiSecondary,
    style = PiType.Micro,
  )
  // A device-code sign-in is two numbered steps and a spinner, as the approved sign-in screen had
  // it — the code is what the user types into the provider's page, so it is the largest text here.
  session.deviceCode?.let { (code, uri) ->
    SectionLabel(stringResource(R.string.device_code), top = PiSpace.x2)
    Text(stringResource(R.string.device_step1, uri), color = PiForeground, style = PiType.Meta)
    Text(stringResource(R.string.device_step2, code), color = PiForeground, style = PiType.BodyStrong)
    session.deviceCodeMinutes?.let {
      Text(stringResource(R.string.expires_min, it), color = PiSecondary, style = PiType.Micro)
    }
    if (session.busy) {
      PiLiveRule(live = true, modifier = Modifier.padding(top = PiSpace.x2))
      Text(stringResource(R.string.waiting_approval), color = PiSecondary, style = PiType.Micro, modifier = Modifier.padding(top = PiSpace.x1))
    }
  }
  for (line in session.notices) {
    // The device code is already shown as the two numbered steps above, not twice.
    if (line == session.deviceCodeNotice) continue
    Text(line, color = PiForeground, style = PiType.Micro, modifier = Modifier.padding(top = PiSpace.x1))
  }
  session.openedUrl?.let { url -> ActionRow(stringResource(R.string.open_in_browser)) { onOpenUrl(url) } }
  val prompt = session.prompt
  if (prompt != null) {
    Text(prompt.message.ifBlank { stringResource(R.string.signin_step) }, color = PiForeground, style = PiType.Micro, modifier = Modifier.padding(top = PiSpace.x2))
    when (prompt.type) {
      "select" -> {
        for (option in prompt.options) {
          Column(Modifier.padding(top = PiSpace.x1)) {
            PopupChoice(option.label, false) { onAnswer(option.id) }
            option.description?.let { Text(it, color = PiSecondary, style = PiType.Micro) }
          }
        }
      }
      else -> {
        FlatField(typed, { typed = it }, placeholder = prompt.placeholder ?: if (prompt.type == "secret") "secret" else "value", secret = prompt.type == "secret")
        ActionRow(stringResource(R.string.submit)) { onAnswer(typed) }
      }
    }
    ActionRow(stringResource(R.string.skip_step)) { onDismissPrompt(prompt.requestId) }
  } else if (session.busy) {
    Text(stringResource(R.string.waiting_provider), color = PiSecondary, style = PiType.Micro, modifier = Modifier.padding(top = PiSpace.x1))
  }
  session.error?.let { PiInlineError(it, modifier = Modifier.padding(top = PiSpace.x1)) }
  session.settled?.let { Text(stringResource(R.string.signed_in, it), color = PiAccent, style = PiType.Micro, modifier = Modifier.padding(top = PiSpace.x1)) }
  // Cancellable whenever the flow has not finished — including while a prompt is open.
  if (session.busy || session.prompt != null) ActionRow(stringResource(R.string.cancel_signin), color = PiError, onClick = onCancel)
  else ActionRow(stringResource(R.string.done), onClick = onCancel)
}

// ---------------------------------------------------------------------------
// Operations sheet (images + classification)
// ---------------------------------------------------------------------------

@Composable
internal fun OperationsSheet(
  kind: ModelKind,
  modelId: String,
  models: List<ChatModelOption>,
  query: String,
  imagePrompt: String,
  classifyState: String,
  classifyQuestion: String,
  result: String?,
  providerNote: String,
  onKind: (ModelKind) -> Unit,
  onQuery: (String) -> Unit,
  onModel: (ChatModelOption) -> Unit,
  onImagePrompt: (String) -> Unit,
  onClassifyState: (String) -> Unit,
  onClassifyQuestion: (String) -> Unit,
  onRunImages: () -> Unit,
  onRunClassify: () -> Unit,
) {
  SheetBody {
    SheetTitle(stringResource(R.string.operations))
    Text(
      providerNote.ifBlank { stringResource(R.string.no_provider_selected) },
      color = PiSecondary,
      style = PiType.Micro,
    )
    Row(Modifier.padding(top = PiSpace.x2), horizontalArrangement = Arrangement.spacedBy(PiSpace.x2)) {
      for (option in listOf(ModelKind.Image, ModelKind.Classifier)) {
        Text(
          if (option == kind) stringResource(R.string.bracketed, option.label) else option.label,
          color = if (option == kind) PiForeground else PiSecondary,
          style = PiType.Micro,
          modifier = Modifier
            .heightIn(min = PiSpace.Touch)
            .piPressable(onClick = { onKind(option) })
            .padding(vertical = PiSpace.x1),
        )
      }
    }
    FlatField(query, onQuery, placeholder = stringResource(R.string.search_kind_models, kind.label))
    val matches = models.filter { ModelCatalogReducer.matches(it, query) }
    Text(stringResource(R.string.model_count, matches.size, models.size, kind.label), color = PiSecondary, style = PiType.Micro)
    if (models.isEmpty()) {
      Text(
        stringResource(R.string.no_kind_models, kind.label),
        color = PiSecondary,
        style = PiType.Micro,
        modifier = Modifier.padding(top = PiSpace.x1),
      )
    }
    for (option in matches) {
      ModelChoice(option, option.modelId == modelId) { onModel(option) }
    }
    when (kind) {
      ModelKind.Image -> {
        FlatField(imagePrompt, onImagePrompt, placeholder = stringResource(R.string.image_prompt))
        ActionRow(stringResource(R.string.run_images)) { onRunImages() }
      }
      else -> {
        FlatField(classifyState, onClassifyState, placeholder = stringResource(R.string.state_json))
        FlatField(classifyQuestion, onClassifyQuestion, placeholder = stringResource(R.string.question))
        ActionRow(stringResource(R.string.run_classify)) { onRunClassify() }
      }
    }
    result?.let { Text(it, color = PiForeground, style = PiType.Micro, modifier = Modifier.padding(top = PiSpace.x1)) }
  }
}
