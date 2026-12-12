package dev.pi.mobile

import dev.pi.mobile.chat.ChatModelOption
import dev.pi.mobile.chat.BotListReducer
import dev.pi.mobile.chat.ModelCatalogReducer
import dev.pi.mobile.chat.ModelKind
import dev.pi.mobile.chat.SettingsUiReducer

// ---------------------------------------------------------------------------
// Model catalog and sign-in
// ---------------------------------------------------------------------------

internal fun MainActivity.chatCatalog(): List<ChatModelOption> = catalog[ModelKind.Chat].orEmpty()

internal fun MainActivity.selectedModel(): ChatModelOption? = chatCatalog()
  .firstOrNull { it.provider == settings.selectedProvider && it.modelId == settings.selectedModel }

/** The bot whose conversation the runtime is reading right now, when a bot owns it. */
internal fun MainActivity.currentBot() =
  BotListReducer.select(bots, activeConversationId?.toString()).current

/**
 * The model the open bot's next turn runs on: one answer for the wire, the composer's status
 * line and MORE's footnote.
 *
 * A bot with its own model runs on it while the catalog still offers it; otherwise it follows the
 * app's selection, which is what `send` would be told either way. Because every surface reads this
 * function, the screen cannot name one model while the wire carries another.
 */
internal fun MainActivity.turnModel(): ChatModelOption? {
  currentBot()?.let { bot -> botModelOption(bot)?.let { return it } }
  selectedModel()?.let { return it }
  val provider = settings.selectedProvider
  val modelId = settings.selectedModel
  // A selection the catalog has not listed (yet) is still the selection; it is named by its id.
  return if (provider.isBlank() || modelId.isBlank()) null else ChatModelOption(provider = provider, modelId = modelId, name = modelId)
}

/** The thinking level the next turn carries: the stored effort, brought to a level its model can run. */
internal fun MainActivity.turnEffort(): String =
  turnModel()?.let { ModelCatalogReducer.clampEffort(it, settings.effort) } ?: settings.effort

/** The picker's sections: the reachable catalog grouped per provider, names from the catalog. */
internal fun MainActivity.modelGroups() = ModelCatalogReducer.groups(
  catalog = chatCatalog(),
  available = available[ModelKind.Chat].orEmpty(),
  providerNames = providers.associate { it.id to it.name },
)

/** Everything the Model sheet needs, re-requested after any change to credentials. */
internal fun MainActivity.requestCatalogs() {
  // Chat is the only kind the simplified surface uses; image and classifier operations are gone.
  runtime?.models(null, ModelKind.Chat.wire)
  runtime?.available(null, ModelKind.Chat.wire)
  runtime?.authState()
}

/**
 * The user-asked-for reload: re-list from the providers with the network allowed. This is never
 * run on startup, because it would hit all 42 providers before the first message.
 */
internal fun MainActivity.refreshModels() {
  requestCatalogs()
  runtime?.refresh(null)
}

internal fun MainActivity.startSignIn(provider: String, authType: String) {
  val row = providers.firstOrNull { it.id == provider }
  val before = settings
  settings = SettingsUiReducer.startSignIn(
    state = before,
    provider = provider,
    name = row?.name ?: provider,
    authType = authType,
    subscription = row?.oauthSubscription == true,
  )
  // A refused start (one login already running) leaves the generation alone and must not call
  // the runtime a second time.
  if (settings.loginGeneration == before.loginGeneration) return
  authGeneration = settings.loginGeneration
  runtime?.login(provider, authType)
}

/** Closing a sheet abandons a sign-in that is still running, so the flow is aborted too. */
internal fun MainActivity.dismissSheet() {
  val before = settings
  settings = SettingsUiReducer.dismissSheet(before)
  if (SettingsUiReducer.shouldCancelLogin(before, settings)) runtime?.cancelLogin()
}
