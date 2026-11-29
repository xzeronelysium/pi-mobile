# Embedded Linux-stack replacements

`setup-linux-stack.sh` cannot run on Android: no `sudo/apt`, SELinux `W^X`
blocks exec of app-written files, shared storage is `noexec`, and
LibreOffice/Tectonic/ffmpeg binaries would never start. This app embeds the
WebView-native replacements instead, with pinned versions, CDN fallbacks and
lockfile self-heal.

Source of truth: `runtime/src/stack.mjs` (`STACK_VERSION`, `JS_PINNED`,
`PY_PREBUILT`, `LINUX_REPLACEMENTS`). Bundled manifest:
`app/src/main/assets/native-runtime/stack.json`; remote manifest (auto-update):
`runtime/stack-manifest.json` URL.

## Table

| Linux (script) | In-app replacement | Tool |
|---|---|---|
| build-essential / git / jq / curl / sqlite3 | device WebView + `/system/bin/sh` + Kotlin file/SQLite adapters | `shell`, `fetch_url`, `file.*` |
| ffmpeg | WebView MediaRecorder/canvas + jszip | `js_run(jimp, jszip)` |
| tesseract-ocr (+chi-sim/chi-tra) | tesseract.js + `tessdata.projectnaptha.com` | `js_run(tesseract.js)` |
| poppler-utils | pdfjs-dist (text) + pdf-lib (create/edit) | `js_run` / `py_run(pypdf, pdfminer.six)` |
| pandoc | mammoth (docx→html) + xlsx + pdf-lib | `js_run(mammoth, xlsx, pdf-lib)` |
| ghostscript / imagemagick / librsvg | jimp + WebView canvas | `js_run(jimp)` |
| fonts-noto-cjk | system fonts + Noto fallback | sandbox (no install) |
| python venv + data stack | Pyodide 0.26.2: prebuilt ports via `loadPackage`, pure wheels via `micropip` | `py_run` / `py_resolve` |
| LibreOffice | mammoth (read) + docx (write) + xlsx + pptxgenjs | `js_run` / `py_run` |
| Tectonic | no TeX engine; pdf-lib + MathJax/KaTeX via CDN | `js_run(pdf-lib)` |
| nodejs + playwright/sharp/mermaid-cli | no Node binary; browser ESM + Lightpanda/WebView | `js_run` / `browser_*` / `lightpanda_*` |
| Playwright Chromium | bundled Lightpanda 1.0.6 arm64 + device WebView | `lightpanda_*` / `browser_*` |

## Auto-update

- `JS_PINNED` + `PYODIDE_VERSION` are the bundled pins. `fetchStackManifest()`
  checks the remote `stack-manifest.json`; a newer `version` wins, otherwise the
  bundled pins are used (offline-first).
- `runtime/stack-manifest.json` is the published manifest; the asset copy is the
  fallback when the network fails.

## Dependency self-heal

- JS: every resolved package carries `fallbacks` (`esm.sh → jsDelivr → unpkg`).
  `sandbox-worker.js` tries each in order; one dead CDN never fails the run.
  Bare `imports:["xlsx"]` prefers the stack pin; the last-good lock
  (`.pi-js/lock.json`) reuses without network.
- Python: bare imports that resolve to a non-pure wheel for a `PY_PREBUILT`
  port (numpy, scipy, matplotlib, ...) heal to `loadPackage` instead of failing
  in `micropip`. Explicit versions still report honestly. Last-good pins live
  in `.pi-py/lock.json` with the interpreter + WebView recorded beside them.
- Both sandboxes isolate per run (new Worker, per-run import map), so two bots
  on different versions never conflict.
