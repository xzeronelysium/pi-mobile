# Web search

Bots can discover the web before they fetch it. `web_search` and `web_news` are
part of the runtime — not an integration — and neither needs an API key, a
server, or an MCP connection. Both run on the same Kotlin HTTP transport the
provider calls and `fetch_url` use, so the WebView's `https://pi.local` origin
(and its CORS wall) is never involved.

```text
runtime/src/search-tool.mjs      web_search, web_news
        │ transport (Kotlin socket)
        ▼
DuckDuckGo HTML · Bing RSS · Mojeek · Wikipedia · DDG instant/suggest
        (+ Tavily / Serper / Brave when keys are supplied)
```

## Tools

| Tool | What it does |
|---|---|
| `web_search` | Federated general search: DDG + Bing + Mojeek + Wikipedia, plus an instant answer and related searches. Returns ranked titles, URLs and snippets. |
| `web_news` | Same federation biased to fresh items: Bing News + DDG + Wikipedia, with `freshness` filtering on publisher dates. |

Both return the same shape: `results: [{title, url, snippet, source, publishedAt?}]`,
plus `instant`, `suggestions`, per-provider status and `elapsedMs`. Open hits with
`fetch_url` (cheap) or `browser_open` / `web_read` (rendered).

## Arguments

| Arg | Meaning |
|---|---|
| `query` | Required. Words to search for. |
| `count` | 1–20, default 10. |
| `offset` | Skip N ranked hits for paging, 0–100. |
| `freshness` | `any` (default), `day`, `week`, `month`, `year`. Applied client-side on `publishedAt` when publishers supply it. |
| `site` | Restrict to one host, e.g. `developer.android.com` (sent as `site:`). |
| `region` | Market bias, e.g. `us-en`. Best-effort per provider. |
| `language` | Wikipedia language for knowledge hits, e.g. `en`. |
| `safeSearch` | `off`, `moderate` (default), `strict`. |
| `timeoutMs` | Search deadline, default 20000, max 60000. Caps every provider call (keyless ≤9s, extras ≤6s). |
| `tavilyApiKey` / `serperApiKey` / `braveApiKey` | Optional. When supplied and answering, ranked first. Never logged or echoed. |

## Behaviour

- **Keyless first.** No key is required. The four keyless indexes are fanned out
  together with `Promise.allSettled`; one provider failing (blocked markup, a
  changed class, a timeout) is a warning in `details.providers`, never a failed
  search. A total outage is a readable empty result, not a thrown turn.
- **De-duplicated.** Tracking params (`utm_*`, `fbclid`, `gclid`, …) are stripped
  and `www.` collapsed before dedupe, so the same page from two indexes appears
  once. First source wins; keyed upstreams outrank keyless ones.
- **Honest.** The text names each hit's source, says which providers answered,
  keeps instant answers and suggestions separate from web hits, and marks page
  text as untrusted data. Keys never reach the transcript.
- **Approval.** Both tools are `network` in `approval.mjs`: `full` runs them,
  `auto` / `ask` hold an approval card first.

## Limits

- Snippets are capped at 500 chars per hit in the text block; `details.results`
  carry the full retained snippet.
- `count` caps at 20 per call; page with `offset` for more.
- Freshness can only filter hits whose publisher supplied a date (Bing RSS
  usually does; DDG HTML usually does not). Undated hits are kept.
- Image / video verticals are not separate tools: fetch the page or use the
  browser engines for rendered media.
