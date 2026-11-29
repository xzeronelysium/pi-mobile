package dev.pi.mobile

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import dev.pi.mobile.chat.BotListReducer
import dev.pi.mobile.chat.CommandDiscoveryReducer
import dev.pi.mobile.chat.ExtensionsSheet
import dev.pi.mobile.chat.McpSheet
import dev.pi.mobile.chat.McpUiReducer
import dev.pi.mobile.chat.ModelCatalogReducer
import dev.pi.mobile.chat.PickerSheet
import dev.pi.mobile.chat.ResourceCatalogUi
import dev.pi.mobile.chat.SettingsUiReducer
import dev.pi.mobile.chat.TemplatesSheet

// ---------------------------------------------------------------------------
// The settings sheets behind the composer's chevron
// ---------------------------------------------------------------------------

/** The string resource for a sheet's back row: the sheet it returns to, not an index it never came from. */
@StringRes
internal fun sheetBackLabel(sheet: PickerSheet): Int = when (sheet) {
  PickerSheet.Index -> R.string.settings
  PickerSheet.Workspace -> R.string.workspace_resources
  PickerSheet.Model -> R.string.model
  PickerSheet.Effort -> R.string.thinking_effort
  PickerSheet.Connect -> R.string.connect
  PickerSheet.Operations -> R.string.operations
  PickerSheet.Templates -> R.string.templates
  PickerSheet.Extensions -> R.string.extensions
  PickerSheet.Mcp -> R.string.mcp
}

/**
 * Render whichever settings sheet is open. This is the one place the sheet catalogue is dispatched;
 * the state transitions stay in [SettingsUiReducer], and every runtime call goes through the
 * Activity's own helpers.
 */
@Composable
internal fun MainActivity.SettingsSheetHost() {
  settings.sheet?.let { sheet ->
    val parent = settings.sheetUnder.lastOrNull()
    val backOne: (() -> Unit)? = parent?.let { { settings = SettingsUiReducer.popSheet(settings) } }
    // A new key per sheet gives the modal a fresh sheet state. Without it, returning from a detail
    // reuses the hidden state the back gesture left behind and the parent never shows.
    key(sheet) {
      FlatSheet(
        // A tap outside closes the whole stack. Back returns one sheet, and a root sheet has no
        // back row: the model picker on the team, and a bot's own model, do not open the old index.
        onDismissRequest = ::dismissSheet,
        onBack = backOne,
        backLabel = parent?.let(::sheetBackLabel),
        // The index is a short orientation page; a detail gets the extra room its list needs.
        heightFraction = if (sheet == PickerSheet.Index) 0.56f else 0.66f,
      ) {
        when (sheet) {
        PickerSheet.Index -> SettingsIndexSheet(
          workspaceLabel = workspaceLabel(workspace),
          modelName = selectedModel()?.name ?: settings.selectedModel,
          effort = settings.effort,
          runtimeReady = ready,
          onModel = {
            settings = SettingsUiReducer.pushSheet(settings, PickerSheet.Model)
          },
          onEffort = { settings = SettingsUiReducer.pushSheet(settings, PickerSheet.Effort) },
          onWorkspace = { settings = SettingsUiReducer.pushSheet(settings, PickerSheet.Workspace) },
          onDismiss = ::dismissSheet,
        )
        PickerSheet.Workspace -> WorkspaceSheet(
          workspace = workspace,
          allFilesAccess = allFilesAccess,
          onWorkspaceDefault = {
            binding.useDefault()
            startRuntime()
          },
          onWorkspaceExternal = {
            binding.useExternal()
            startRuntime()
          },
          onWorkspacePickFolder = { openWorkspaceTree.launch(null) },
          onRequestAllFilesAccess = ::openAllFilesAccessSettings,
          onOpenOperations = { settings = SettingsUiReducer.pushSheet(settings, PickerSheet.Operations) },
          onOpenTemplates = { commandQuery = ""; settings = SettingsUiReducer.pushSheet(settings, PickerSheet.Templates) },
          onOpenExtensions = { commandQuery = ""; settings = SettingsUiReducer.pushSheet(settings, PickerSheet.Extensions) },
          onOpenMcp = { commandQuery = ""; runtime?.mcpState(); settings = SettingsUiReducer.pushSheet(settings, PickerSheet.Mcp) },
          onRefresh = ::refreshModels,
          onDismiss = ::dismissSheet,
        )
        PickerSheet.Model -> ModelSheet(
          query = settings.modelQuery,
          onQuery = { settings = SettingsUiReducer.setModelQuery(settings, it) },
          editingProvider = settings.editingProvider,
          groups = modelGroups(),
          selected = selectedModel(),
          onEdit = { settings = SettingsUiReducer.setEditingProvider(settings, it) },
          onToggleHidden = { option, hidden -> settings = SettingsUiReducer.toggleHidden(settings, option, hidden) },
          onHideAll = { provider -> settings = SettingsUiReducer.hideAll(settings, provider, chatCatalog()) },
          onShowAll = { provider -> settings = SettingsUiReducer.showAll(settings, provider) },
          onSelect = { option ->
            val open = if (screen == HomeScreen.Chat) {
              BotListReducer.select(bots, sessions.currentId).current
            } else {
              null
            }
            if (open != null) assignBotModel(open, option) else settings = SettingsUiReducer.selectModel(settings, option)
          },
          onConnect = {
            settings = SettingsUiReducer.pushSheet(settings, PickerSheet.Connect)
          },
        )
        PickerSheet.Effort -> EffortSheet(
          selected = selectedModel(),
          effort = settings.effort,
          onEffort = { level ->
            settings = SettingsUiReducer.selectEffort(settings, level, ModelCatalogReducer.effortsFor(selectedModel()))
          },
        )
        PickerSheet.Connect -> ConnectSheet(
          state = settings,
          authRows = authRows,
          providerChoices = providers,
          onQuery = { settings = SettingsUiReducer.setConnectQuery(settings, it) },
          onSignIn = ::startSignIn,
          onAnswerPrompt = { value ->
            settings.signIn?.prompt?.let { prompt ->
              settings = SettingsUiReducer.promptAnswered(settings, prompt.requestId)
              runtime?.answerPrompt(prompt.requestId, value)
            }
          },
          onDismissPrompt = { requestId ->
            settings = SettingsUiReducer.promptAnswered(settings, requestId)
            runtime?.dismissPrompt(requestId)
          },
          onCancelSignIn = {
            runtime?.cancelLogin()
            settings = SettingsUiReducer.cancelSignIn(settings)
          },
          // No catalog re-request here: the logout's own single-provider auth.state event arrives
          // after the credential is deleted and triggers the re-request then. Requesting here would
          // race the delete and capture the pre-logout state, leaving stale sections behind.
          onLogout = { provider ->
            runtime?.logout(provider)
          },
          onOpenUrl = ::openInBrowser,
          onRefresh = ::refreshModels,
        )
        PickerSheet.Operations -> OperationsSheet(
          kind = operationKind,
          modelId = operationModel(operationKind) ?: "",
          models = (available[operationKind].orEmpty() + catalog[operationKind].orEmpty())
            .distinctBy { it.provider to it.modelId },
          query = settings.operationQuery,
          imagePrompt = imagePrompt,
          classifyState = classifyState,
          classifyQuestion = classifyQuestion,
          result = settings.operationResult,
          providerNote = capabilityNote(providers.firstOrNull { it.id == settings.selectedProvider }),
          onKind = { kind ->
            operationKind = kind
            settings = SettingsUiReducer.setOperationQuery(settings, "")
          },
          onQuery = { settings = SettingsUiReducer.setOperationQuery(settings, it) },
          onModel = { option -> operationModels = operationModels + (operationKind to option.modelId) },
          onImagePrompt = { imagePrompt = it },
          onClassifyState = { classifyState = it },
          onClassifyQuestion = { classifyQuestion = it },
          onRunImages = ::runImages,
          onRunClassify = ::runClassify,
        )
        // The app-owned commands. Templates insert their prompt and Extensions run here, both
        // under the one query field the sheet itself owns.
        PickerSheet.Templates -> TemplatesSheet(
          rows = ResourceCatalogUi.templateRows(
            CommandDiscoveryReducer.catalog(commands),
            commandQuery,
          ),
          query = commandQuery,
          onQuery = { commandQuery = it },
          onInsert = { row ->
            draft = ResourceCatalogUi.templateInsert(row)
            dismissSheet()
          },
        )
        PickerSheet.Extensions -> ExtensionsSheet(
          rows = ResourceCatalogUi.extensionRows(
            CommandDiscoveryReducer.catalog(commands),
            commandQuery,
          ),
          query = commandQuery,
          busy = busy,
          notice = noticeDialog,
          onQuery = { commandQuery = it },
          onRun = { row, arguments ->
            runLocalCommand(row, arguments)
            dismissSheet()
          },
        )
        PickerSheet.Mcp -> McpSheet(
          state = mcp,
          busy = busy,
          query = commandQuery,
          onQuery = { commandQuery = it },
          onDraftName = { mcp = McpUiReducer.setDraftName(mcp, it) },
          onDraftUrl = { mcp = McpUiReducer.setDraftUrl(mcp, it) },
          onAdd = {
            val error = McpUiReducer.addError(mcp)
            if (error != null) noticeDialog = error
            else {
              runtime?.mcpAdd(mcp.draftName.trim(), mcp.draftUrl.trim())
              mcp = mcp.copy(draftName = "", draftUrl = "")
            }
          },
          onRemove = { id -> runtime?.mcpRemove(id) },
          onConnect = { id -> runtime?.mcpConnect(id) },
          onDisconnect = { id -> runtime?.mcpDisconnect(id) },
          onRefresh = { runtime?.mcpState() },
        )
        }
      }
    }
  }
}
