// Persistence for the models.dev metadata overlay.
//
// The overlay is derived data, not a provider-owned catalogue: `catalog_overlay` holds one JSON row
// per provider (the enrichment for that provider's models) and `catalog_meta` holds the HTTP
// validators, so a restart can show the last good overlay without touching the network. It shares
// the host's database facade, so writes serialize with durable commits and flow checkpoints.
export function createCatalogStore(database) {
  let opening;
  const ready = () => opening ??= (async () => {
    await database.exec('CREATE TABLE IF NOT EXISTS catalog_overlay (provider_id TEXT PRIMARY KEY NOT NULL, payload TEXT NOT NULL, fetched_at TEXT NOT NULL)');
    await database.exec('CREATE TABLE IF NOT EXISTS catalog_meta (key TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL)');
  })().catch(error => { opening = undefined; throw error; });

  return {
    /** The persisted overlay and its validators; an absent cache is an empty overlay. */
    async load(signal) {
      signal?.throwIfAborted();
      await ready();
      signal?.throwIfAborted();
      const rows = await database.all('SELECT provider_id, payload FROM catalog_overlay');
      const metaRows = await database.all('SELECT key, value FROM catalog_meta');
      const overlay = {};
      for (const row of rows) {
        try {
          const payload = JSON.parse(row.payload);
          if (payload && typeof payload === 'object') overlay[row.provider_id] = payload;
        } catch {
          // One unreadable row must not hide the rest of the cache; the next refresh rewrites it.
        }
      }
      const meta = Object.fromEntries(metaRows.map(row => [row.key, row.value]));
      return {
        overlay,
        meta: { etag: meta.etag || null, fetchedAt: meta.fetchedAt || null },
      };
    },

    /** Replace the cache atomically: the overlay and its validators land in one transaction. */
    async save({ overlay, etag, fetchedAt, signal }) {
      signal?.throwIfAborted();
      await ready();
      signal?.throwIfAborted();
      await database.transaction(async tx => {
        await tx.run('DELETE FROM catalog_overlay');
        for (const [provider, models] of Object.entries(overlay)) {
          await tx.run(
            'INSERT INTO catalog_overlay (provider_id, payload, fetched_at) VALUES (?, ?, ?)',
            provider, JSON.stringify(models), fetchedAt,
          );
        }
        await tx.run('INSERT OR REPLACE INTO catalog_meta (key, value) VALUES (?, ?)', 'etag', etag ?? '');
        await tx.run('INSERT OR REPLACE INTO catalog_meta (key, value) VALUES (?, ?)', 'fetchedAt', fetchedAt);
      });
    },

    /** Drop the cache (used when the app decides a stale overlay is worse than none). */
    async clear(signal) {
      signal?.throwIfAborted();
      await ready();
      await database.transaction(async tx => {
        await tx.run('DELETE FROM catalog_overlay');
        await tx.run('DELETE FROM catalog_meta');
      });
    },
  };
}
