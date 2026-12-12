// models.dev metadata overlay.
//
// pi-ai ships a generated model catalogue per provider (`dist/providers/data/<id>.json`), so the
// runnable model list, API choice and base URL are frozen at package build time. Its metadata is
// also the reason the picker can show context, pricing and effort at all. This module refreshes the
// part of that metadata models.dev publishes independently — context/output limits, cost,
// modalities, the reasoning flag and the model's own effort levels (`reasoning_options`) — without
// pretending the provider APIs expose any of it. Provider model-listing endpoints are not uniform,
// and most return little more than ids, so live listing is deliberately NOT this module's job:
// discovery of *new* runnable models stays with the pi-ai catalogue (or a provider descriptor that
// can supply an API and base URL), while this overlay keeps known models honest.
//
// The overlay never invents data: a field models.dev does not publish stays absent, and the
// projection keeps the existing provider row when a value is already present (see providers.mjs).
// That way a curated pi-ai value — e.g. a context window that encodes an API's real cap — is not
// replaced by a broader platform figure.

import { THINKING_LEVELS } from './thinking.mjs';

export const MODELS_DEV_URL = 'https://models.dev/api.json';
/** models.dev's document is ~6 MB; anything far larger is not the catalogue we expect. */
export const MAX_CATALOG_BYTES = 12 * 1024 * 1024;

/**
 * pi-ai provider ids whose models.dev entry is named differently. Only exact, source-checked
 * renames belong here; a guessed alias would attach one provider's pricing to another.
 */
export const PROVIDER_ALIASES = Object.freeze({
  fireworks: 'fireworks-ai',
  together: 'togetherai',
  'vercel-ai-gateway': 'vercel',
});

/** The models.dev entry name for a pi-ai provider id. */
export function providerAlias(providerId) {
  return PROVIDER_ALIASES[providerId] ?? providerId;
}

const finite = value => (typeof value === 'number' && Number.isFinite(value) ? value : undefined);

const stringsOf = value => (Array.isArray(value) ? value.filter(entry => typeof entry === 'string') : undefined);

/**
 * Turn models.dev `reasoning_options` into the flat effort ladder the picker renders.
 * `none` is the dataset's "off"; `toggle`/`budget_tokens`-only models declare no ladder, so they
 * keep whatever pi-ai's own `thinkingLevelMap` projects rather than being guessed into one.
 */
export function effortLevels(options) {
  const found = new Set();
  for (const option of Array.isArray(options) ? options : []) {
    if (!option || option.type !== 'effort' || !Array.isArray(option.values)) continue;
    for (const value of option.values) {
      if (value === 'none') found.add('off');
      else if (THINKING_LEVELS.includes(value)) found.add(value);
    }
  }
  if (found.size === 0) return undefined;
  return ['off', ...THINKING_LEVELS].filter(level => found.has(level));
}

function costOf(cost) {
  if (!cost || typeof cost !== 'object') return undefined;
  const input = finite(cost.input);
  const output = finite(cost.output);
  const cacheRead = finite(cost.cache_read);
  const cacheWrite = finite(cost.cache_write);
  const value = {
    ...(input === undefined ? {} : { input }),
    ...(output === undefined ? {} : { output }),
    ...(cacheRead === undefined ? {} : { cacheRead }),
    ...(cacheWrite === undefined ? {} : { cacheWrite }),
  };
  return Object.keys(value).length > 0 ? value : undefined;
}

/**
 * Project a models.dev document into `{ providerId: { modelId: entry } }`.
 *
 * `providerIds` limits the projection to the providers this build knows (mapped through
 * `PROVIDER_ALIASES`), so the persisted overlay never carries 235 providers' worth of models the
 * app cannot run.
 */
export function projectModelsDev(document, { providerIds } = {}) {
  const overlay = {};
  if (!document || typeof document !== 'object') return overlay;
  const wanted = Array.isArray(providerIds)
    ? new Set(providerIds.map(providerAlias))
    : undefined;
  for (const [providerId, provider] of Object.entries(document)) {
    if (wanted && !wanted.has(providerId)) continue;
    const models = provider && typeof provider === 'object' ? provider.models : undefined;
    if (!models || typeof models !== 'object') continue;
    const entries = {};
    for (const [modelId, model] of Object.entries(models)) {
      if (!model || typeof model !== 'object') continue;
      const entry = {};
      const contextWindow = finite(model.limit?.context);
      if (contextWindow !== undefined) entry.contextWindow = contextWindow;
      const maxTokens = finite(model.limit?.output);
      if (maxTokens !== undefined) entry.maxTokens = maxTokens;
      const cost = costOf(model.cost);
      if (cost) entry.cost = cost;
      const input = stringsOf(model.modalities?.input);
      if (input?.length) entry.input = input;
      const output = stringsOf(model.modalities?.output);
      if (output?.length) entry.output = output;
      if (typeof model.reasoning === 'boolean') entry.reasoning = model.reasoning;
      const levels = effortLevels(model.reasoning_options);
      if (levels) entry.thinkingLevels = levels;
      if (Object.keys(entry).length > 0) entries[modelId] = entry;
    }
    if (Object.keys(entries).length > 0) overlay[providerId] = entries;
  }
  return overlay;
}

export function countModels(overlay) {
  let total = 0;
  for (const models of Object.values(overlay ?? {})) total += Object.keys(models).length;
  return total;
}

const errorText = error => (error instanceof Error ? error.message : String(error));

/**
 * Fetch, project, persist and hand back the overlay.
 *
 * `store` is `createCatalogStore` (or a compatible object); `transport` is the host's fetch (the
 * Kotlin bridge in the app, a stub in tests). The synchronous state stays here; the caller decides
 * when to apply it to the catalogue, so a failed or aborted refresh leaves the previous overlay in
 * place and the picker unchanged.
 */
export function createCatalogSync({ transport, store, url = MODELS_DEV_URL, providerIds, timeoutMs = 20_000 } = {}) {
  let overlay = null;
  let meta = { etag: null, fetchedAt: null };
  const ids = Array.isArray(providerIds) ? [...providerIds] : undefined;

  const snapshot = () => ({
    providers: overlay ? Object.keys(overlay).length : 0,
    models: overlay ? countModels(overlay) : 0,
    fetchedAt: meta.fetchedAt,
  });

  return {
    /** Load the persisted overlay; never touches the network. */
    async restore(signal) {
      const saved = await store.load(signal);
      overlay = saved.overlay;
      meta = saved.meta;
      return { ...snapshot(), overlay };
    },

    /**
     * Fetch the catalogue and replace the cache. Returns a status rather than throwing: a failed
     * refresh is a note on the refresh event, not a reason to take the picker's metadata away.
     */
    async refresh({ signal, force = false, allowNetwork = true } = {}) {
      if (!allowNetwork) return { status: 'offline', ...snapshot() };
      if (signal?.aborted) return { status: 'aborted', ...snapshot() };
      const outerSignal = signal;
      const controller = new AbortController();
      signal = controller.signal;
      let timer;
      let onAbort;
      const deadline = new Promise(resolve => {
        timer = setTimeout(() => {
          controller.abort();
          resolve({ status: 'failed', ...snapshot(), error: 'models.dev request timed out' });
        }, timeoutMs);
        onAbort = () => { controller.abort(); resolve({ status: 'aborted', ...snapshot() }); };
        if (outerSignal?.aborted) onAbort();
        else outerSignal?.addEventListener('abort', onAbort, { once: true });
      });
      const work = async () => {
        const headers = { accept: 'application/json' };
        if (meta.etag && !force) headers['if-none-match'] = meta.etag;
        let response;
        try {
          response = await transport(url, { method: 'GET', headers, ...(signal ? { signal } : {}) });
        } catch (error) {
          return { status: signal?.aborted ? 'aborted' : 'failed', ...snapshot(), error: errorText(error) };
        }
        if (response?.status === 304) return { status: 'not-modified', ...snapshot() };
        if (!response?.ok) {
          return { status: 'failed', ...snapshot(), error: `models.dev returned HTTP ${response?.status ?? 'unknown'}` };
        }
        let text;
        try {
          text = await response.text();
        } catch (error) {
          return { status: 'failed', ...snapshot(), error: errorText(error) };
        }
        if (typeof text !== 'string' || text.length > MAX_CATALOG_BYTES) {
          return { status: 'failed', ...snapshot(), error: 'models.dev catalogue is too large' };
        }
        if (signal.aborted) return { status: 'aborted', ...snapshot() };
        let document;
        try {
          document = JSON.parse(text);
        } catch {
          return { status: 'failed', ...snapshot(), error: 'models.dev catalogue is not valid JSON' };
        }
        const next = projectModelsDev(document, { providerIds: ids });
        const fetchedAt = new Date().toISOString();
        const etag = response.headers?.get?.('etag') ?? null;
        try {
          await store.save({ overlay: next, etag, fetchedAt, signal });
        } catch (error) {
          return { status: 'failed', ...snapshot(), error: errorText(error) };
        }
        if (signal.aborted) return { status: 'aborted', ...snapshot() };
        overlay = next;
        meta = { etag, fetchedAt };
        return { status: 'updated', ...snapshot(), overlay };
      };
      try {
        return await Promise.race([work(), deadline]);
      } finally {
        clearTimeout(timer);
        outerSignal?.removeEventListener('abort', onAbort);
      }
    },

    /** What the last successful restore/refresh knows, for the refresh event. */
    snapshot,
  };
}
