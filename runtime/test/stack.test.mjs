// The embedded Linux-stack replacement table: pinned versions, CDN fallbacks,
// Pyodide prebuilt healing and the auto-update check.

import test from 'node:test';
import assert from 'node:assert/strict';
import {
  JS_PINNED,
  LINUX_REPLACEMENTS,
  STACK_VERSION,
  fetchStackManifest,
  isPyPrebuilt,
  jsFallbackUrls,
  pyodideUrls,
} from '../src/stack.mjs';
import { PYODIDE_VERSION } from '../src/py-tools.mjs';

test('every Linux-stack row names a WebView-native replacement, not an apt binary', () => {
  assert.ok(STACK_VERSION >= 1);
  assert.ok(LINUX_REPLACEMENTS.length >= 10);
  for (const row of LINUX_REPLACEMENTS) {
    assert.ok(row.linux && row.replacement && row.via, `row is complete: ${JSON.stringify(row)}`);
    assert.equal(/\bapt-get\b|\bsudo apt\b|\bsoffice\b|\btectonic\b/i.test(row.replacement), false, `no apt binary leaks into replacement: ${row.replacement}`);
  }
  const covers = LINUX_REPLACEMENTS.map(row => row.linux).join(' ');
  for (const need of ['ffmpeg', 'tesseract', 'poppler', 'pandoc', 'LibreOffice', 'Tectonic', 'playwright', 'Chromium']) {
    assert.ok(covers.toLowerCase().includes(need.toLowerCase()), `table covers ${need}`);
  }
});

test('JS pins resolve to an ordered esm.sh → jsDelivr → unpkg fallback chain', () => {
  for (const [name, version] of Object.entries(JS_PINNED)) {
    const urls = jsFallbackUrls(name, version);
    assert.equal(urls.length, 3);
    assert.ok(urls[0].startsWith('https://esm.sh/'));
    assert.ok(urls[1].includes('cdn.jsdelivr.net'));
    assert.ok(urls[2].startsWith('https://unpkg.com/'));
    assert.ok(urls.every(url => url.includes(`${name}@${version}`)));
  }
  assert.ok(JS_PINNED['pdf-lib'] && JS_PINNED['tesseract.js'] && JS_PINNED['xlsx']);
});

test('only compiled ports heal via loadPackage; pure wheels stay on micropip', () => {
  for (const name of ['numpy', 'pandas', 'pillow', 'scipy', 'scikit-learn', 'matplotlib']) {
    assert.equal(isPyPrebuilt(name), true);
  }
  for (const name of ['pypdf', 'openpyxl', 'python-docx', 'six', 'nope-not-real']) {
    assert.equal(isPyPrebuilt(name), false);
  }
});

test('Pyodide URLs carry a jsDelivr primary plus an unpkg fallback on the same version', () => {
  const urls = pyodideUrls(PYODIDE_VERSION);
  assert.ok(urls.url.includes('cdn.jsdelivr.net'));
  assert.ok(urls.indexUrl.includes('cdn.jsdelivr.net'));
  assert.ok(Array.isArray(urls.fallbacks) && urls.fallbacks.length === 1);
  assert.ok(urls.fallbacks[0].url.includes('unpkg.com'));
  assert.notEqual(urls.fallbacks[0].url, urls.url, 'a fallback must not repeat the primary');
  assert.notEqual(urls.fallbacks[0].indexUrl, urls.indexUrl);
});

test('a failed manifest fetch never throws; a newer remote version wins', async () => {
  const failing = async () => { throw new Error('offline'); };
  assert.equal(await fetchStackManifest(failing), null);
  const stale = async () => new Response(JSON.stringify({ version: 0 }), { status: 200 });
  assert.equal(await fetchStackManifest(stale), null);
  const fresh = async () => new Response(JSON.stringify({ version: STACK_VERSION + 1, jsPins: {} }), { status: 200 });
  const doc = await fetchStackManifest(fresh);
  assert.equal(doc.version, STACK_VERSION + 1);
});
