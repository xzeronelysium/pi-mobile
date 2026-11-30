import test from 'node:test';
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { createRegistry } from '@earendil-works/pi-durable';
import {
  SEARCH_EXTENSION_NAME,
  SEARCH_TOOL_NAMES,
  canonicalUrl,
  cleanText,
  createSearchTools,
  mergeResults,
  parseBingRss,
  parseDuckDuckGoHtml,
  parseInstantAnswer,
  parseMojeekHtml,
  parseSuggestions,
  parseWikipediaOpensearch,
  unwrapUrl,
} from '../src/search-tool.mjs';
import { toolKind } from '../src/approval.mjs';

const DDG_HTML = `
<html><body>
<div class="result">
<a rel="nofollow" class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.com%2Fandroid&amp;rut=abc">Android &amp; WebView</a>
<a class="result__snippet" href="#">Fast <b>browser</b> docs</a>
</div>
<div class="result">
<a rel="nofollow" class="result__a" href="https://example.org/guide">Second hit</a>
<a class="result__snippet" href="#">Second snippet</a>
</div>
</body></html>`;

const BING_RSS = `<?xml version="1.0"?>
<rss><channel>
<item><title><![CDATA[Example Title]]></title><link>https://example.com/android</link><description>Desc here</description><pubDate>Mon, 01 Jan 2024 00:00:00 GMT</pubDate></item>
<item><title>Second</title><link>https://example.org/guide?utm_source=google&amp;utm_medium=cpc</link><description>More</description></item>
</channel></rss>`;

const WIKI_JSON = ['android', ['Android'], ['Mobile OS'], ['https://en.wikipedia.org/wiki/Android']];

function fakeTransport(routes) {
  return async (url, init = {}) => {
    const target = String(url);
    for (const [prefix, handler] of Object.entries(routes)) {
      if (target.startsWith(prefix)) return handler(target, init);
    }
    throw new Error(`Unexpected URL ${target}`);
  };
}

const okText = body => ({ ok: true, status: 200, text: async () => body });
const okJson = value => ({ ok: true, status: 200, text: async () => JSON.stringify(value) });

test('parsers extract titles, urls and snippets from real-shaped payloads', () => {
  const ddg = parseDuckDuckGoHtml(DDG_HTML);
  assert.equal(ddg.length, 2);
  assert.equal(ddg[0].url, 'https://example.com/android');
  assert.equal(ddg[0].title, 'Android & WebView');
  assert.match(ddg[0].snippet, /Fast browser docs/);
  const bing = parseBingRss(BING_RSS);
  assert.equal(bing.length, 2);
  assert.equal(bing[0].url, 'https://example.com/android');
  assert.equal(bing[0].publishedAt, 'Mon, 01 Jan 2024 00:00:00 GMT');
  const wiki = parseWikipediaOpensearch(WIKI_JSON);
  assert.equal(wiki[0].source, 'wikipedia');
  assert.equal(parseInstantAnswer({ AbstractText: 'An OS', Heading: 'Android', AbstractURL: 'https://en.wikipedia.org/wiki/Android', RelatedTopics: [] }).abstract, 'An OS');
  assert.deepEqual(parseSuggestions(['q', ['android 16', 'android studio']]), ['android 16', 'android studio']);
});

test('unwrap and canonical forms collapse tracking variants for dedupe', () => {
  assert.equal(unwrapUrl('//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.com%2Fa'), 'https://example.com/a');
  assert.equal(
    canonicalUrl('https://WWW.Example.com/Android/?utm_source=google&x=1'),
    canonicalUrl('https://example.com/Android?x=1'),
  );
  assert.equal(cleanText('<b>hi</b> &amp; bye'), 'hi & bye');
});

test('mergeResults dedupes across providers and honours offset/count', () => {
  const lists = [
    [{ title: 'A', url: 'https://example.com/a?utm_source=x', snippet: 'a', source: 'bing' }],
    [{ title: 'A dup', url: 'https://example.com/a', snippet: 'a2', source: 'duckduckgo' }],
    [{ title: 'B', url: 'https://example.org/b', snippet: '', source: 'mojeek' }],
  ];
  const merged = mergeResults(lists, { count: 10, offset: 0 });
  assert.equal(merged.length, 2);
  assert.equal(merged[0].source, 'bing');
  assert.deepEqual(mergeResults(lists, { count: 1, offset: 1 }).map(hit => hit.title), ['B']);
});

test('parseMojeekHtml tolerates title anchors and relative links', () => {
  const html = `<div><a class="title" href="/search?q=x">ignored</a></div>
  <div><a class="title" href="https://example.net/piece">Mojeek Hit</a><p class="s">A snippet</p></div>`;
  const hits = parseMojeekHtml(html);
  assert.ok(hits.some(hit => hit.url === 'https://example.net/piece' && hit.title === 'Mojeek Hit'));
});

test('the extension offers web_search and web_news with precise schemas', () => {
  const extension = createSearchTools({ transport: async () => ({ ok: true, status: 200, text: async () => '' }) });
  assert.equal(extension.name, SEARCH_EXTENSION_NAME);
  assert.deepEqual(extension.tools.map(tool => tool.name), [...SEARCH_TOOL_NAMES]);
  for (const tool of extension.tools) {
    assert.equal(tool.parameters.type, 'object');
    assert.deepEqual(tool.parameters.required, ['query']);
    assert.equal(tool.parameters.additionalProperties, false);
    assert.ok(tool.description.length > 100);
  }
});

test('web_search federates providers, dedupes and never echoes API keys', async () => {
  const secret = 'tvly-DO-NOT-LEAK-0123456789';
  const transport = fakeTransport({
    'https://www.bing.com/search': async () => okText(BING_RSS),
    'https://html.duckduckgo.com/html/': async () => okText(DDG_HTML),
    'https://www.mojeek.com/search': async () => { throw new Error('mojeek down'); },
    'wikipedia.org/w/api.php': async () => okJson(WIKI_JSON),
    'https://api.duckduckgo.com/': async () => okJson({ AbstractText: '', Heading: '', RelatedTopics: [] }),
    'https://duckduckgo.com/ac/': async () => okJson(['q', ['q a', 'q b']]),
  });
  const [tool] = createSearchTools({ transport }).tools.filter(entry => entry.name === 'web_search');
  const result = await tool.execute({ query: 'android', count: 5, tavilyApiKey: secret }, {}, {});
  const text = result.content.map(part => part.text).join('\n');
  assert.match(text, /Web search for "android"/);
  assert.match(text, /example\.com\/android/);
  assert.equal(result.details.results.length <= 5, true);
  // One provider failed but the search still answered from the others.
  assert.equal(result.details.providers.mojeek.ok, false);
  assert.equal(result.details.providers.bing.ok, true);
  assert.equal(JSON.stringify(result).includes(secret), false, 'the key never reaches the transcript');
  assert.ok(result.details.suggestions.length >= 1);
});

test('web_news prefers the news vertical and honours freshness client-side', async () => {
  const fresh = new Date(Date.now() - 2 * 24 * 60 * 60 * 1000).toUTCString();
  const old = new Date(Date.now() - 400 * 24 * 60 * 60 * 1000).toUTCString();
  const rss = `<?xml version="1.0"?><rss><channel>`
    + `<item><title>Fresh</title><link>https://n.example/fresh</link><description>d</description><pubDate>${fresh}</pubDate></item>`
    + `<item><title>Old</title><link>https://n.example/old</link><description>d</description><pubDate>${old}</pubDate></item>`
    + `</channel></rss>`;
  const transport = fakeTransport({
    'https://www.bing.com/news/search': async () => okText(rss),
    'https://html.duckduckgo.com/html/': async () => okText(''),
    'wikipedia.org/w/api.php': async () => okJson(['q', [], [], []]),
  });
  const [tool] = createSearchTools({ transport }).tools.filter(entry => entry.name === 'web_news');
  const result = await tool.execute({ query: 'phones', freshness: 'month' }, {}, {});
  assert.ok(result.details.results.some(hit => hit.url.includes('/fresh')));
  assert.equal(result.details.results.some(hit => hit.url.includes('/old')), false);
});

test('empty and out-of-range arguments are refused before any request', async () => {
  let calls = 0;
  const transport = async () => { calls += 1; return okText(''); };
  const [tool] = createSearchTools({ transport }).tools;
  for (const args of [{}, { query: '' }, { query: 'x', count: 0 }, { query: 'x', count: 99 }, { query: 'x', offset: -1 }, { query: 'x', freshness: 'hour' }]) {
    await assert.rejects(tool.execute(args, {}, {}), /query|count|offset|freshness/);
  }
  assert.equal(calls, 0);
});

test('a total provider outage is a readable empty result, not a thrown turn', async () => {
  const transport = async () => { throw new Error('OFFLINE'); };
  const [tool] = createSearchTools({ transport }).tools;
  const result = await tool.execute({ query: 'android offline' }, {}, {});
  assert.equal(result.isError, undefined);
  assert.match(result.content[0].text, /No results/);
  assert.equal(result.details.results.length, 0);
});

test('every search tool is classified as network egress', () => {
  for (const name of SEARCH_TOOL_NAMES) assert.equal(toolKind(name), 'network', `${name} is not network`);
});

test('the tool registers in a real registry', () => {
  const registry = createRegistry();
  registry.install(createSearchTools({ transport: async () => ({ ok: true, status: 200, text: async () => '' }) }));
  const installed = registry.snapshot().installed().find(entry => entry.name === SEARCH_EXTENSION_NAME);
  assert.notEqual(installed, undefined);
  assert.equal(installed.tools.length, 2);
});

test('the module reaches no Node API, so the WebView bundle stays Node-free', async () => {
  const source = await readFile(new URL('../src/search-tool.mjs', import.meta.url), 'utf8');
  for (const banned of ['node:', 'require(', 'process.', 'Buffer.']) {
    assert.equal(source.includes(banned), false, banned);
  }
  assert.equal(source.includes('globalThis.fetch'), false, 'must use the injected transport only');
  assert.equal(source.includes('ambientFetch'), false, 'must use the injected transport only');
});
