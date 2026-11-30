package dev.pi.mobile

import dev.pi.mobile.chat.ChatModelOption
import dev.pi.mobile.chat.ModelCatalogReducer
import dev.pi.mobile.chat.ModelKind
import dev.pi.mobile.chat.SettingsUiReducer

// ---------------------------------------------------------------------------
// Model catalog and sign-in
// ---------------------------------------------------------------------------

internal fun MainActivity.chatCatalog(): List<ChatModelOption> = catalog[ModelKind.Chat].orEmpty()

internal fun MainActivity.selectedModel(): ChatModelOption? = chatCatalog()
  .firstOrNull { it.provider == settings.selectedProvider && it.modelId == settings.selectedModel }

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
