// Live provider model discovery: every provider becomes dynamic.
//
// pi-ai ships a generated catalog per provider (`dist/providers/data/<id>.json`), so the runnable
// model list is frozen at package build time and only `radius` refreshes it over the network. A
// model launched after the pi-ai bump would never appear until the next bump. `installLiveDiscovery`
// closes that gap without forking pi-ai: it gives every static built-in provider a `refreshModels`
// that restores previously discovered ids from the provider's own `ModelsStore` row offline, then
// unions in whatever the account's list endpoint serves that the baseline lacks.
//
// New rows reuse the provider's most common chat `api` and inherit the model fields pi-ai needs to
// actually build a request (baseUrl, input modalities, cost, limits, compat) from that template —
// a bare `{provider, id, api}` row crashes on `model.input.includes("image")` before any provider
// call. The models.dev overlay still improves context, price and effort in the picker. Discovery
// is additive: the static baseline is never removed, so a failed refresh cannot take away what
// already worked. Providers
// with no listable endpoint (`SKIP_LIVE`) union the models.dev ids instead. `fetchLiveIds` never
// throws — failures report as "not listed", which is what selects the overlay fallback.

import { providerAlias } from './catalog-sync.mjs';

/** Per-request ceiling for a provider list call; the transport enforces its own larger caps. */
export const LIST_TIMEOUT_MS = 15_000;

/** Upper bound on discovered rows per provider: a runaway list must not bloat the store or UI. */
export const MAX_DYNAMIC_PER_PROVIDER = 1000;

/**
 * Providers with no usable live list endpoint. They still get overlay-union dynamics (see above);
 * endpoints needing SigV4/ADC/deployment ids or bespoke OAuth token shapes stay out.
 */
export const SKIP_LIVE = new Set([
  'radius', // already dynamic upstream (gateway config), leave its own refresh alone
  'amazon-bedrock',
  'google-vertex',
  'azure',
  'cloudflare-ai-gateway',
  'cloudflare-workers-ai',
  'github-copilot',
  'openai-codex',
  'opencode',
  'opencode-go',
  'typesafe',
]);

/** Which list protocol to speak for a provider. Everything not special-cased is OpenAI-compatible. */
export function liveStrategy(providerId) {
  if (providerId === 'anthropic') return 'anthropic';
  if (providerId === 'google') return 'google';
  if (providerId === 'openrouter') return 'openrouter';
  if (SKIP_LIVE.has(providerId)) return 'none';
  return 'openai';
}

const stripSlash = url => String(url ?? '').replace(/\/+$/, '');

/**
 * Ids that are almost certainly not plain chat models. Live `/models` endpoints also list audio,
 * embedding, moderation, image and realtime models, which would stream through a chat api and fail
 * on use; they stay out of the discovered set rather than appearing as broken rows.
 */
const LIKELY_NON_CHAT = /embedding|moderation|transcrib|realtime|\baudio\b|whisper|^tts[-:/]|^dall-e[-:/]|^(ada|babbage|curie|davinci)(-|$|:|\/)/i;

/** Validate a live id: non-empty, bounded, no whitespace, plausibly a chat model. */
export function cleanModelId(value) {
  if (typeof value !== 'string') return undefined;
  const id = value.trim();
  if (!id || id.length > 200 || /\s/.test(id)) return undefined;
  if (LIKELY_NON_CHAT.test(id)) return undefined;
  return id;
}

/** OpenAI-style `{ data: [{ id }] }` (also what most `/v1/models` compatibles return). */
export function idsFromOpenAiDocument(body) {
  const data = body && typeof body === 'object' ? body.data : undefined;
  if (!Array.isArray(data)) return [];
  const ids = new Set();
  for (const entry of data) {
    const id = entry && typeof entry === 'object' ? cleanModelId(entry.id) : undefined;
    if (id) ids.add(id);
  }
  return [...ids];
}

/** Google-style `{ models: [{ name: 'models/<id>' }] }`. */
export function idsFromGoogleDocument(body) {
  const list = body && typeof body === 'object' ? body.models : undefined;
  if (!Array.isArray(list)) return [];
  const ids = new Set();
  for (const entry of list) {
    if (!entry || typeof entry !== 'object') continue;
    if (Array.isArray(entry.supportedGenerationMethods) && !entry.supportedGenerationMethods.includes('generateContent')) continue;
    const raw = typeof entry.name === 'string' ? entry.name.split('/').pop() : entry.id;
    const id = cleanModelId(raw);
    if (id) ids.add(id);
  }
  return [...ids];
}

/** Either list shape; OpenAI-compat endpoints occasionally serve one or the other. */
export function idsFromListDocument(body) {
  const openai = idsFromOpenAiDocument(body);
  return openai.length > 0 ? openai : idsFromGoogleDocument(body);
}

/** The caller's signal with a ceiling, where the runtime supports one. */
function limitSignal(signal) {
  try {
    if (typeof AbortSignal.timeout !== 'function') return signal;
    const timeout = AbortSignal.timeout(LIST_TIMEOUT_MS);
    if (!signal) return timeout;
    if (typeof AbortSignal.any === 'function') return AbortSignal.any([signal, timeout]);
    return signal;
  } catch {
    return signal;
  }
}

async function getJson(transport, url, { headers, signal } = {}) {
  const limited = limitSignal(signal);
  const response = await transport(url, { method: 'GET', headers, ...(limited ? { signal: limited } : {}) });
  if (!response) return undefined;
  const status = typeof response.status === 'number' ? response.status : 0;
  const ok = response.ok === true || (status >= 200 && status < 300);
  let json;
  try {
    json = await response.json();
  } catch {
    json = undefined;
  }
  return { status, ok, json };
}

const bearerFor = credential => {
  const key = credential?.type === 'oauth' ? credential.access : credential?.key;
  return typeof key === 'string' && key ? key : undefined;
};

const bearerHeaders = credential => {
  const key = bearerFor(credential);
  return { accept: 'application/json', ...(key ? { authorization: `Bearer ${key}` } : {}) };
};

/**
 * One entry per `liveStrategy`: where to list, what to send, how to read the answer. A 404/405
 * moves to the next candidate URL; any other answer (including a refused key) ends the attempt.
 */
const LISTERS = {
  anthropic: {
    urls: base => [`${base}/v1/models?limit=1000`],
    headers: credential => {
      const key = bearerFor(credential);
      return {
        accept: 'application/json',
        'anthropic-version': '2023-06-01',
        ...(key ? (credential?.type === 'oauth' ? { authorization: `Bearer ${key}` } : { 'x-api-key': key }) : {}),
      };
    },
    parse: idsFromListDocument,
  },
  google: {
    urls: (base, credential) => {
      const key = credential?.type === 'api_key' ? credential.key : undefined;
      const suffix = typeof key === 'string' && key ? `&key=${encodeURIComponent(key)}` : '';
      return [`${base}/models?pageSize=1000${suffix}`];
    },
    headers: credential => ({
      accept: 'application/json',
      ...(credential?.type === 'oauth' && credential.access ? { authorization: `Bearer ${credential.access}` } : {}),
    }),
    parse: idsFromGoogleDocument,
  },
  openrouter: {
    urls: base => [`${base}/models`],
    headers: bearerHeaders,
    parse: idsFromListDocument,
  },
  openai: {
    // `{base}/models`, falling back to `{origin}/v1/models` for bases that carry a path prefix
    // instead (e.g. `.../inference`, `.../anthropic`).
    urls: base => {
      let origin;
      try {
        origin = new URL(base).origin;
      } catch {
        origin = undefined;
      }
      return [...new Set([`${base}/models`, ...(origin ? [`${origin}/v1/models`] : [])])];
    },
    headers: bearerHeaders,
    parse: idsFromListDocument,
  },
};

/** Ask the provider for its current ids. Never throws: failures report as "not listed". */
export async function fetchLiveIds({ providerId, baseUrl, credential, transport, signal } = {}) {
  const strategy = liveStrategy(providerId);
  if (strategy === 'none' || typeof transport !== 'function') return { ids: [], listed: false };
  const lister = LISTERS[strategy] ?? LISTERS.openai;
  const base = stripSlash(baseUrl);
  if (!base) return { ids: [], listed: false };
  const headers = lister.headers(credential);
  try {
    for (const url of lister.urls(base, credential)) {
      let result;
      try {
        result = await getJson(transport, url, { headers, signal });
      } catch {
        continue;
      }
      if (!result || result.status === 404 || result.status === 405) continue;
      if (!result.ok) return { ids: [], listed: false };
      if (!Array.isArray(result.json?.data) && !Array.isArray(result.json?.models)) return { ids: [], listed: false };
      const ids = new Set(lister.parse(result.json));
      let page = result.json;
      const seen = new Set();
      for (let count = 0; count < 20 && ids.size < MAX_DYNAMIC_PER_PROVIDER; count++) {
        const token = strategy === 'google' ? page?.nextPageToken
          : strategy === 'anthropic' && page?.has_more ? page?.last_id : undefined;
        if (typeof token !== 'string' || !token) return { ids: [...ids], listed: true };
        if (seen.has(token)) return { ids: [...ids], listed: false };
        seen.add(token);
        const next = new URL(url);
        next.searchParams.set(strategy === 'google' ? 'pageToken' : 'after_id', token);
        try {
          const response = await getJson(transport, next.toString(), { headers, signal });
          if (!response?.ok || (!Array.isArray(response.json?.data) && !Array.isArray(response.json?.models))) return { ids: [...ids], listed: false };
          page = response.json;
          for (const id of lister.parse(page)) ids.add(id);
        } catch {
          return { ids: [...ids], listed: false };
        }
      }
      return { ids: [...ids].slice(0, MAX_DYNAMIC_PER_PROVIDER), listed: true };
    }
  } catch {
    // Fall through to "not listed".
  }
  return { ids: [], listed: false };
}

/** models.dev ids for this provider (both spellings) that pass the chat plausibility check. */
export function overlayIdsFor(providerId, overlay) {
  if (!overlay || typeof overlay !== 'object') return [];
  const ids = new Set();
  for (const key of new Set([providerAlias(providerId), providerId])) {
    const entry = overlay[key];
    if (!entry || typeof entry !== 'object') continue;
    for (const id of Object.keys(entry)) {
      const clean = cleanModelId(id);
      if (clean) ids.add(clean);
    }
  }
  return [...ids];
}

/**
 * The provider's most common chat `api`, represented by the first model that uses it. Discovered
 * rows borrow that model's endpoint and request fields, so they dispatch through an implementation
 * the provider already owns.
 */
function chatTemplate(baseline) {
  const counts = new Map();
  let best;
  for (const model of Array.isArray(baseline) ? baseline : []) {
    if ((model?.type ?? 'chat') !== 'chat' || typeof model?.api !== 'string') continue;
    const count = (counts.get(model.api) ?? 0) + 1;
    counts.set(model.api, count);
    if (!best || count > counts.get(best.api)) best = model;
  }
  return best;
}

/**
 * Complete a discovered (or restored) row from the provider's chat template. The template supplies
 * the fields pi-ai reads while shaping a request (`input`, `cost`, `contextWindow`, `compat`, …);
 * a bare `{provider, id, api}` row otherwise throws on `model.input.includes(...)` before any
 * provider call. The row's own values win, then the account endpoint, then the template's.
 */
export function completeExtra(model, template, baseUrl) {
  if (!model || typeof model !== 'object' || !template) return model;
  const row = { ...template, ...model, name: model.name ?? model.id, api: model.api ?? template.api };
  const base = stripSlash(baseUrl) || stripSlash(template.baseUrl);
  if (base && !stripSlash(model.baseUrl)) row.baseUrl = base;
  if (!Array.isArray(row.input) || row.input.length === 0) row.input = ['text'];
  return row;
}

/**
 * Build additive rows for ids the baseline lacks, each completed from the chat template. Ids must
 * already be validated (see the parsers and `overlayIdsFor`).
 */
export function buildExtras({ providerId, baseline, ids, baseUrl } = {}) {
  const template = chatTemplate(baseline);
  if (!template) return [];
  const known = new Set((Array.isArray(baseline) ? baseline : []).map(model => model?.id));
  const extras = [];
  for (const id of Array.isArray(ids) ? ids : []) {
    if (typeof id !== 'string' || known.has(id)) continue;
    known.add(id);
    extras.push(completeExtra({ provider: providerId, id, name: id, api: template.api,
      reasoning: false, thinkingLevelMap: undefined, piDiscovered: true }, template, baseUrl));
  }
  return extras;
}

/**
 * Discover what the baseline lacks: live ids first, then — only when the provider could not be
 * listed (no endpoint, refused key, network failure) — the models.dev overlay ids. A successful
 * listing is authoritative for what the account serves, so the overlay never adds rows beside it.
 */
export async function discoverProvider({ providerId, baseline, credential, baseUrl, transport, signal, overlay } = {}) {
  const result = await fetchLiveIds({ providerId, baseUrl, credential, transport, signal });
  const ids = [...result.ids];
  if (!result.listed) ids.push(...overlayIdsFor(providerId, overlay));
  return buildExtras({ providerId, baseline, ids, baseUrl });
}

/** Give one static provider the same restore-then-refresh shape `radius` uses upstream. */
function patchProvider(provider, baseline, { transport, getOverlay }) {
  const baselineIds = new Set(baseline.map(model => model?.id));
  const template = chatTemplate(baseline);
  const baselineChat = provider.getModels.bind(provider);
  const baselineAll = typeof provider.getAllModels === 'function' ? provider.getAllModels.bind(provider) : baselineChat;
  let extra = [];
  provider.getModels = () => [...baselineChat(), ...extra];
  provider.getAllModels = () => [...baselineAll(), ...extra];
  provider.refreshModels = async context => {
    const baseUrl = context.baseUrl ?? provider.baseUrl;
    if (context.stored && Array.isArray(context.stored.models)) {
      const restored = context.stored.models
        .filter(model => model && model.provider === provider.id && typeof model.id === 'string' && !baselineIds.has(model.id))
        // Old cached extras also inherited their template's reasoning map; that map described a
        // different model and cannot serve as evidence about this one.
        .map(model => completeExtra({ ...model, reasoning: false, thinkingLevelMap: undefined, piDiscovered: true }, template, baseUrl));
      if (!(await context.publish({ update: () => { extra = restored.slice(0, MAX_DYNAMIC_PER_PROVIDER); } }))) return;
    }
    if (!context.allowNetwork || context.signal?.aborted) return;
    const discovered = await discoverProvider({
      providerId: provider.id,
      baseline,
      credential: context.credential,
      baseUrl,
      transport,
      signal: context.signal,
      overlay: typeof getOverlay === 'function' ? getOverlay() : undefined,
    });
    if (context.signal?.aborted) return;
    const merged = new Map();
    for (const model of extra) merged.set(model.id, model);
    for (const model of discovered) merged.set(model.id, model);
    const next = [...merged.values()].slice(0, MAX_DYNAMIC_PER_PROVIDER);
    await context.publish({
      persist: { models: next, checkedAt: Date.now() },
      update: () => { extra = next; },
    });
  };
}

/**
 * Patch every static built-in provider with a `refreshModels` (see module header). Providers that
 * already refresh upstream keep their own implementation. Returns the patched provider ids.
 */
export function installLiveDiscovery(models, { transport, getOverlay } = {}) {
  if (!models || typeof models.getProviders !== 'function' || typeof transport !== 'function') return [];
  const installed = [];
  for (const provider of models.getProviders()) {
    if (!provider || typeof provider.getModels !== 'function') continue;
    if (typeof provider.refreshModels === 'function') continue;
    const baseline = typeof provider.getAllModels === 'function' ? provider.getAllModels() : provider.getModels();
    patchProvider(provider, baseline, { transport, getOverlay });
    installed.push(provider.id);
  }
  return installed;
}
