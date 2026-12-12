// Built-in pi-ai providers, their sign-in capability matrix and catalog projection.
//
// Credentials are never stored here: `credentials.mjs` owns the Keystore-backed vault and this
// module only describes what each provider supports. The OAuth mechanism table is derived from
// the upstream flow sources in `@earendil-works/pi-ai/dist/auth/oauth/*.js`; it drives both the
// sign-in sheet and the capability report the user sees, so a provider whose flow needs a
// capability the host cannot supply is labelled instead of silently failing.

import { builtinProviders } from '@earendil-works/pi-ai/providers/all';
import { getSupportedThinkingLevels } from '@earendil-works/pi-ai/models';
import { THINKING_LEVELS } from './thinking.mjs';
import { providerAlias } from './catalog-sync.mjs';

export { THINKING_LEVELS };

/**
 * Per-provider OAuth transport requirements, read from the upstream flows:
 * - `loopback`: the flow starts a loopback HTTP callback server (`auth/oauth/callback-server.js`).
 * - `deviceCode`: the flow emits a `device_code` event and polls (`device-code.js`).
 * - `manualCode`: the flow can be finished by pasting a code or redirect URL.
 * - `loopbackRequired`: the flow awaits the callback server without a fallback, so a host that
 *   cannot listen on a TCP port cannot complete this sign-in.
 */
export const OAUTH_MECHANISMS = {
  anthropic: { loopback: true, loopbackRequired: false, deviceCode: false, manualCode: true },
  'openai-codex': { loopback: true, loopbackRequired: false, deviceCode: true, manualCode: true },
  // Provider id `openai` uses the openai-chatgpt flow; the ChatGPT sign-in refuses to start without
  // its loopback server rather than letting the callback reach another process.
  openai: { loopback: true, loopbackRequired: true, deviceCode: false, manualCode: true },
  'github-copilot': { loopback: false, loopbackRequired: false, deviceCode: true, manualCode: false },
  openrouter: { loopback: true, loopbackRequired: true, deviceCode: false, manualCode: true },
  'kimi-coding': { loopback: false, loopbackRequired: false, deviceCode: true, manualCode: false },
  meta: { loopback: false, loopbackRequired: false, deviceCode: true, manualCode: false },
  xai: { loopback: false, loopbackRequired: false, deviceCode: true, manualCode: false },
  radius: { loopback: true, loopbackRequired: true, deviceCode: true, manualCode: false },
};

function providerRow(models, provider) {
  const all = models.getAllModels(provider.id);
  const count = type => all.filter(model => (model.type ?? 'chat') === type).length;
  const oauth = provider.auth?.oauth;
  const mechanism = oauth ? (OAUTH_MECHANISMS[provider.id] ?? null) : null;
  return {
    id: provider.id,
    name: provider.name,
    apiKey: Boolean(provider.auth?.apiKey),
    oauth: Boolean(oauth),
    oauthName: oauth?.name ?? null,
    oauthLoginLabel: oauth?.loginLabel ?? null,
    oauthSubscription: oauth?.isSubscription === true,
    oauthLoopback: mechanism ? mechanism.loopback : null,
    oauthLoopbackRequired: mechanism ? mechanism.loopbackRequired : null,
    oauthDeviceCode: mechanism ? mechanism.deviceCode : null,
    oauthManualCode: mechanism ? mechanism.manualCode : null,
    oauthMechanismKnown: Boolean(mechanism),
    // A provider with OAuth that has no table entry has never been source-reviewed; the UI says so
    // rather than guessing that its flow is portable.
    deferred: typeof provider.fetchDeferred === 'function',
    counts: { chat: count('chat'), image: count('image'), classifier: count('classifier'), total: all.length },
  };
}

/** Register every built-in provider and return the catalog rows the UI enumerates. */
export function installProviders(models) {
  const catalog = [];
  for (const provider of builtinProviders()) {
    models.setProvider(provider);
    catalog.push(providerRow(models, provider));
  }
  catalog.sort((a, b) => a.name.localeCompare(b.name) || a.id.localeCompare(b.id));
  return catalog;
}

/** Keep the app's provider rows in sync without replacing registered provider instances. */
export function updateProviderCatalog(models, catalog) {
  for (const provider of models.getProviders()) {
    const row = catalog.find(entry => entry.id === provider.id);
    if (row) Object.assign(row, providerRow(models, provider));
  }
}

const ALL_LEVELS = ['off', ...THINKING_LEVELS];

/**
 * The models.dev metadata overlay the picker projection reads. Derived data, replaced wholesale by
 * the host after a restore or refresh; an empty object means "pi-ai's catalogue only".
 */
let catalogOverlay = {};

/** Replace the overlay (host-owned): `{ providerId: { modelId: { ...fields } } }`. */
export function setCatalogOverlay(overlay) {
  catalogOverlay = overlay && typeof overlay === 'object' ? overlay : {};
}

/** Read the current overlay (live discovery unions its unknown ids as runnable rows). */
export function getCatalogOverlay() {
  return catalogOverlay;
}

function overlayEntry(providerId, modelId) {
  const provider = catalogOverlay[providerAlias(providerId)] ?? catalogOverlay[providerId];
  const entry = provider?.[modelId];
  return entry && typeof entry === 'object' ? entry : undefined;
}

/** Apply explicit published effort options to the same model the runtime sends to the provider. */
export function applyModelMetadata(model) {
  const entry = overlayEntry(model.provider, model.id);
  if (!entry) return model;
  const levels = entry.thinkingLevels;
  if (!Array.isArray(levels) || levels.length === 0) {
    return entry.reasoning === true && model.reasoning !== true ? { ...model, reasoning: true } : model;
  }
  const map = Object.fromEntries(ALL_LEVELS.map(level => {
    if (!levels.includes(level)) return [level, null];
    const known = model.thinkingLevelMap?.[level];
    return [level, known === null ? null : (known ?? (level === 'off' ? 'none' : level))];
  }));
  return { ...model, reasoning: entry.reasoning === true || model.reasoning === true || levels.some(level => level !== 'off'), thinkingLevelMap: map };
}

/** Apply metadata to all providers, including providers with their own refresh implementation. */
export function installModelMetadata(models) {
  for (const provider of models.getProviders()) {
    const getModels = provider.getModels.bind(provider);
    const getAll = typeof provider.getAllModels === 'function' ? provider.getAllModels.bind(provider) : getModels;
    provider.getModels = () => getModels().map(applyModelMetadata);
    provider.getAllModels = () => getAll().map(applyModelMetadata);
  }
}

/**
 * Apply the overlay to one project row.
 *
 * Missing metadata is filled from models.dev; metadata pi-ai already publishes is kept, because it
 * is curated per API variant (a context window or price can legitimately differ by endpoint). The
 * exception is the effort ladder: models.dev's `reasoning_options` are explicit about which levels
 * the model accepts, while pi-ai's `thinkingLevelMap` is a projection hint, so an overlay ladder
 * wins when present.
 */
function withOverlay(row, entry) {
  if (!entry) return row;
  if (row.contextWindow === undefined && entry.contextWindow !== undefined) row.contextWindow = entry.contextWindow;
  if (row.maxTokens === undefined && entry.maxTokens !== undefined) row.maxTokens = entry.maxTokens;
  if (row.cost === undefined && entry.cost !== undefined) row.cost = entry.cost;
  if ((!row.input || row.input.length === 0) && Array.isArray(entry.input) && entry.input.length > 0) row.input = entry.input;
  if ((!row.output || row.output.length === 0) && Array.isArray(entry.output) && entry.output.length > 0) row.output = entry.output;
  if (entry.reasoning === true) row.reasoning = true;
  return row;
}

/**
 * Catalog projection for the picker. Everything the Model sheet shows travels with the row —
 * context window, pricing, input/output modalities and the model's own thinking levels — so the
 * UI never has to guess or re-derive provider metadata.
 *
 * Fields a model genuinely does not carry stay absent instead of becoming a default; a missing
 * `thinkingLevelMap` means "provider defaults apply", which is not the same as "no levels".
 */
export function modelRows(list) {
  return list.map(source => {
    const model = applyModelMetadata(source);
    const entry = overlayEntry(model.provider, model.id);
    const reasoningKnown = !model.piDiscovered || typeof entry?.reasoning === 'boolean' || Array.isArray(entry?.thinkingLevels);
    const levels = reasoningKnown ? getSupportedThinkingLevels(model) : undefined;
    // Discovered rows need a provider template to run, but its prices, limits and modalities
    // describe a different model. Only show those fields when this model has its own metadata.
    const detail = model.piDiscovered ? (entry ?? {}) : model;
    const row = {
      provider: model.provider,
      id: model.id,
      name: model.name ?? model.id,
      reasoning: model.reasoning === true,
      reasoningKnown,
      type: model.type ?? 'chat',
      api: model.api ?? null,
      ...(typeof detail.contextWindow === 'number' ? { contextWindow: detail.contextWindow } : {}),
      ...(typeof detail.maxTokens === 'number' ? { maxTokens: detail.maxTokens } : {}),
      ...(Array.isArray(detail.input) ? { input: detail.input } : {}),
      ...(Array.isArray(detail.output) ? { output: detail.output } : {}),
      ...(detail.cost && typeof detail.cost === 'object' ? { cost: detail.cost } : {}),
      ...(levels ? { thinkingLevels: levels } : {}),
    };
    return withOverlay(row, entry);
  });
}

/**
 * Operations this build can actually attempt for a provider, with the reason when it cannot.
 * Used by the capability report so the UI never implies a feature works because metadata exists.
 */
export function capabilityRows(catalog) {
  return catalog.map(provider => {
    const signIn = [];
    if (provider.apiKey) signIn.push('api key');
    if (provider.oauth) {
      if (!provider.oauthMechanismKnown) signIn.push('subscription (flow not source-reviewed)');
      else {
        if (provider.oauthDeviceCode) signIn.push('device code');
        if (provider.oauthLoopback) signIn.push(`browser loopback${provider.oauthLoopbackRequired ? ' (required)' : ''}`);
        if (provider.oauthManualCode) signIn.push('pasted code');
      }
    }
    const operations = [];
    if (provider.counts.chat > 0) operations.push('chat');
    if (provider.counts.image > 0) operations.push('images');
    if (provider.counts.classifier > 0) operations.push('classify');
    if (provider.deferred) operations.push('deferred');
    return { id: provider.id, name: provider.name, signIn, operations };
  });
}
