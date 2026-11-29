# MCP servers

The app speaks the Model Context Protocol over **Streamable HTTP** only. A stdio server is not
reachable: the runtime runs in a WebView, which has no way to launch or pipe to one (the child
processes the app does start belong to the bundled browser engine, not to MCP). What a server
publishes becomes model tools named `mcp__<server-id>__<tool>`, installed as one extension per
server so dropping the connection drops the tools with it.

Configuration lives app-side (`mcp.servers` / `mcp.save` in `NativeRuntimeHost.kt`), not in the
workspace and not in a conversation. Settings → MCP adds a name and a URL, then connects.

## How a request leaves the phone

Every MCP request goes out through the **Kotlin HTTP client** (`runtime/src/fetch.mjs` →
`http.request`), not the WebView's `fetch`. The runtime page's origin is `https://pi.local`, and a
fetch from there is a cross-origin request: a server that does not answer that origin with CORS
headers is refused before `initialize`. Almost no self-hosted MCP server sends those headers, so
the app's own socket carries the call instead — no preflight, and the same timeouts and byte limits
the provider calls get.

The URL must still be `https`. Android refuses cleartext for this app
(`android:usesCleartextTraffic="false"`), so `http://…` fails inside `HttpURLConnection` before the
server sees anything. A TLS tunnel or a reverse proxy in front of a plaintext server is the normal
answer.

## Lightpanda

[Lightpanda](https://github.com/lightpanda-io/browser) is a headless browser built for agents, and
1.x serves its own tool surface over MCP. The phone already has its own bundled engine
([browser.md](browser.md)); this section is for a **remote** one, on a Linux box (glibc
x86_64/aarch64):

```sh
# Only the tools worth their context: identity, read, act, look.
lightpanda mcp --host 127.0.0.1 --port 9220 \
  --tools goto,markdown,links,tree,click,fill,press,screenshot,extract
```

`GET /mcp` is not the endpoint — clients POST JSON-RPC to `/mcp`, and the session comes back in the
`Mcp-Session-Id` header. Check it from a shell:

```sh
curl -sS -X POST http://127.0.0.1:9220/mcp \
  -H 'content-type: application/json' \
  -H 'accept: application/json, text/event-stream' \
  -d '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"probe","version":"1"}}}'
```

Then put TLS in front of it — but **not directly**. Lightpanda answers an MCP request whose
`Host` is not an IP literal or `localhost` with `403 Host not allowed` (a DNS-rebinding guard), and
a tunnel forwards the public hostname. A proxy that restores the host the server expects is the
missing piece:

```caddyfile
lightpanda.example.com {
    reverse_proxy 127.0.0.1:9220 {
        header_up Host 127.0.0.1:9220
    }
}
```

Point the tunnel at Caddy, not at Lightpanda (`cloudflared tunnel --url http://127.0.0.1:8080`, a
named tunnel with a config, or the same rewrite in nginx: `proxy_set_header Host 127.0.0.1:9220;`).
A quick `trycloudflare` tunnel straight at Lightpanda fails with exactly that 403, which the app
shows on the server row.

In the app: Settings → MCP → name `Lightpanda`, URL `https://<host>/mcp`, then Connect. A working
row reads `lightpanda 0.1.0 · 9 tools`, and the agent gets `mcp__lightpanda__goto`,
`mcp__lightpanda__markdown`, and the rest. Disconnecting sends the session's `DELETE`, so the
browser session behind it is torn down with the tools.

### What the tools do

`goto` and the `url` argument of the readers navigate; `tree` is the semantic overview;
`markdown` reads a page or a subtree; `links` lists targets; `click`, `fill`, `press` act on CSS
selectors; `extract` turns a selector schema into structured data; `screenshot` renders the text
layout as a PNG. The server's `initialize` reply carries its own instructions, and the app shows
them on the server row.

Keep the list small with `--tools`. Every published tool costs its definition in every request that
selects the extension; the full set is around two dozen.

### Security

- A browser tool is **unattended network egress**: it fetches whatever a bot decides to fetch, and
  the page it returns is untrusted text. A page can tell the model to do things; treat its content
  as data. The server's own instructions say the same.
- MCP tools are classified `unknown` by `runtime/src/approval.mjs`, so a bot at `auto` or `ask`
  pauses on the card the first time one is called; `full` runs it live like every other tool. That
  is deliberate: a new tool must not slip in as a read.
- The browser keeps cookies between calls in one server process. Point `--cookie-jar` at a file if
  you want them to survive a restart, and treat that file as a credential.
- The server is reachable by anyone who has the URL. The quick tunnel URL is unguessable but
  public — do not keep credentials in the browser session behind it.

## Prefer the on-device engine

Lightpanda runs **inside the app**, with no MCP server and no second machine: the arm64 binary is
bundled and driven as native tools (`web_read`, `web_run`, `web_status` in
`runtime/src/lightpanda-tool.mjs`). Android's app seccomp filter is handled by a small ptrace shim,
and DNS by a loopback proxy. The tools, the shim, the licence and the limits are described in
[browser.md](browser.md#two-engines).

Keep this MCP route when you want a *remote* engine (a bigger machine, a different Lightpanda
version, or a server several bots share). For a single phone, the native tools are simpler.
