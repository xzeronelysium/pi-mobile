# The agent's browser

Bots can open a page, read it, click and fill, and take a screenshot. The tools are part of the
runtime — not an integration — and neither of the two engines needs an MCP server or anything
installed on another machine. Both are native to the app.

```text
runtime/src/browser-tool.mjs      browser_open, browser_read, browser_links, browser_click,
        │                         browser_fill, browser_press, browser_scroll, browser_back,
        │ bridge                  browser_screenshot, browser_status
        ▼
backend/NativeBrowserHost.kt      one headless WebView: no bridge, http(s) only, one page

runtime/src/lightpanda-tool.mjs   web_read, web_run, web_status
        │ bridge
        ▼
backend/NativeLightpanda.kt       bundled Lightpanda 1.0.6 (arm64), one process per call
        │                         ├─ liblightpanda_shim.so  (seccomp SIGSYS -> -ENOSYS)
        │                         └─ NativeBrowserProxy.kt  (loopback DNS + CONNECT tunnel)
```

## Two engines

**The WebView** is the Chromium that ships on every Android device — the same component the app's
own runtime runs in. It renders real sites with real scripts, real TLS and real cookies, and it costs
the APK nothing. It holds one page open across calls, so `open` → `fill` → `press` → `read` is a
session. The `browser_*` tools use it.

**Lightpanda** is bundled as an aarch64 ELF and runs natively, in the app. Two Android facts had to
be handled before the published binary would start:

- Android's `untrusted_app` seccomp filter answers a handful of newer syscalls glibc uses
  (`faccessat2`, `rseq`, `set_robust_list`, `clone3`) with a fatal `SIGSYS` instead of `ENOSYS`.
  `liblightpanda_shim.so` is a small ptrace launcher: at each `SIGSYS` stop it puts `-ENOSYS` in x0
  and suppresses the signal, which is exactly what glibc's "kernel does not support this" fallbacks
  test for. **No byte of Lightpanda or glibc is patched**, and the fix covers every future syscall
  the filter rejects.
- Android has no `/etc/resolv.conf`, so glibc cannot resolve a hostname. `NativeBrowserProxy.kt` is
  a loopback forward proxy: it resolves with `InetAddress` and tunnels the connection (CONNECT for
  HTTPS, origin-form forwarding for HTTP), while TLS still terminates in the engine using
  `/system/etc/security/cacerts`. Nothing is reachable off the device.

The executable files live in the app's extracted native-library directory (Android's W^X rule makes
that the only place an app may exec a file), symlinked into a private cache dir under the names the
glibc loader expects. `NativeLightpanda.run` starts one `lightpanda run` process per call with a
PandaScript and returns its bounded stdout.

The `browser_*` verbs mirror Lightpanda's Page API (open, read, links, click, fill, press,
screenshot), so prompting transfers between the two engines.

## Tools

### WebView — `browser_*`

| Tool | What it does |
|---|---|
| `browser_open` | Navigate and wait for the page. Returns final URL, title, HTTP status and a short excerpt. |
| `browser_read` | The page as text, optionally scoped to a CSS selector. A cut body says it was cut, with the true byte count. |
| `browser_links` | The page's links as `text — href`. |
| `browser_click` | A real tap on the element, scrolled into view first. A target with no visible box, or one another element covers, is refused with what stands in the way. **Waits for a navigation it starts** and reports where it landed. |
| `browser_fill` | Sets the value through the native setter and dispatches `input`/`change`, which is what React and friends listen for. Does not submit. |
| `browser_press` | Sends a key. Enter on a form control **taps the form's submit control** (a synthetic key event alone cannot submit) and waits for the result. |
| `browser_scroll` | Scrolls to a vertical offset. |
| `browser_back` | History back, and waits for the page. |
| `browser_screenshot` | Saves a PNG of the viewport, through the same path rules as a file write. |
| `browser_status` | Current URL and title, and whether a page is open. |

One page, one session: cookies, storage and the open page survive between calls until the app
closes. That is what makes `open` → `fill` → `press` → `read` a workflow instead of four unrelated
fetches.

Clicks and form submits are dispatched as **trusted touch input**, not script calls. That is what
gives their navigation a normal history entry: a script click has no user activation, and WebView
files the page it starts somewhere `back` refuses to visit, so a bot could click into a page and
then find `browser_back` skipped it. A point a person could not reach is reported rather than
clicked through: the result names the element that covers the target, or says the target has no
visible box. One page also means one action at a time — tool calls that arrive together are
serialized, so a read can never run against a page a click is replacing.

### Native Lightpanda — `web_*`

| Tool | What it does |
|---|---|
| `web_read` | One-shot read of a real page by the bundled engine: final URL, title, visible text, optionally scoped to a CSS selector. |
| `web_run` | Run a complete PandaScript session: `new Page()`, `goto`, `click`, `fill`, `evaluate`, `screenshot`, all in one process. |
| `web_status` | Whether the arm64 engine is installed and started on this device. |

`web_run` is the powerful one. A PandaScript runs in Lightpanda's own V8 — never in the app's
WebView or Kotlin — and page text is untrusted data. Example:

```js
const p = new Page();
await p.goto("https://example.com", { waitUntil: "domcontentloaded" });
console.log(await p.evaluate("document.title"));
await p.click("a[href]");
console.log(await p.evaluate("location.href"));
```

**Which to use:** `browser_*` for an interactive session you step through (a login, a wizard, a page
you keep coming back to) and for screenshots of a rendered layout. `web_*` for fast, cheap reading
of text-heavy pages and for a whole workflow written as one script.

## Limits

WebView:

- **One page.** No tabs, no parallel loads. A second `browser_open` replaces the first.
- **Viewport screenshots.** A 411×823 dp viewport at device density, not the full scroll height.
- **No `evaluate`.** Page JavaScript is not exposed as a tool; the verbs above are the surface.
- **Synthetic keys are not trusted input.** Enter is translated into a real tap on the form's own
  submit control; other keys reach page handlers but not the browser's native shortcuts.
- **Certificates are never bypassed.** A page with a bad chain fails, with the reason.

Native Lightpanda:

- **One process is one session.** Page state and cookies are not kept between calls; do the whole
  workflow in one `web_run` script. The WebView engine is the one that keeps cookies.
- **arm64 only.** On another ABI `web_status` says so, and the `browser_*` WebView tools still work.
- **APK size.** The engine adds about 27 MB compressed (~74 MB uncompressed) plus 2.5 MB of glibc.
- **Script bounds.** A script is capped at 64 KB, its stdout at 256 KB, and each run has a real
  deadline; a cut result says so.

Both engines refuse `file://` pages, block `intent:`/`tel:`/store links, and allow only http(s)
navigation. Only the WebView has a persistent session; only Lightpanda runs a complete scripted
session in one process.

## Security

- The WebView has **no `AndroidNative` bridge**: page JavaScript cannot reach the app, its files,
  its shell or its credentials. The Lightpanda engine is a separate child process with no bridge
  either; its script runs in that process's V8, and its proxy listens on loopback only.
- Page text is **untrusted data**, and every read says so once. A page can tell the model to do
  things; that is prompt injection, not an instruction. Treat fetched content accordingly.
- Every tool in both families is classified **network** in `runtime/src/approval.mjs`, so a bot at
  `auto` or `ask` pauses on the approval card the first time it browses; `full` runs it live.
- WebView cookies are the process-wide jar and persist on disk. A session the agent signs into stays
  signed in — treat it exactly like a credential.
- Lightpanda is **AGPL-3.0**; the licence text and source offer ship in the APK and in
  [NOTICE](../NOTICE). The app itself stays MIT — the engine is a separate program started as a
  child process, not linked in.

## A bigger engine elsewhere

If you want a remote Lightpanda (a larger machine, a different version, or one server several bots
share), `lightpanda mcp` publishes its tools over MCP and the app can attach over https. That route
is documented in [mcp.md](mcp.md). For a single phone it is more machinery than the native tools
need.
