// The embedded Linux-stack replacement table + auto-update manifest.
// The Debian script (setup-linux-stack.sh) cannot run on Android: no sudo/apt,
// SELinux W^X blocks exec of app-written files, shared storage is noexec, and
// LibreOffice/Tectonic/ffmpeg binaries would never start. This module is the
// single place that maps each script entry to the WebView-native replacement
// the sandboxes actually run, with pinned versions, CDN fallbacks and the
// remote manifest check that keeps those pins fresh without an app update.

export const STACK_VERSION = 1;

/** Remote manifest checked on launch; a newer `version` wins, the bundled copy is the fallback. */
export const STACK_MANIFEST_URL =
  'https://raw.githubusercontent.com/xzeronelysium/pi-mobile/main/runtime/stack-manifest.json';

/** How long a manifest check may take before the bundled pins are used. */
export const STACK_MANIFEST_TIMEOUT_MS = 8_000;

/**
 * JS replacements for the script's `npm -g` set + the apt tools they cover.
 * Pinned exactly like Pyodide: a version bump is a source change, the lockfile
 * records what a good run actually used, and the worker tries each URL in order.
 */
export const JS_PINNED = {
  // PDF create/edit (replaces reportlab / ghostscript / poppler for generation).
  'pdf-lib': '1.17.1',
  // PDF text/render (replaces poppler-utils pdftotext/pdfinfo).
  'pdfjs-dist': '4.0.379',
  // Archives (replaces unzip/tar for agent tasks).
  jszip: '3.10.1',
  // DOCX read (replaces pandoc / docx2txt / LibreOffice-reader for .docx).
  mammoth: '1.9.1',
  // XLSX read/write (replaces openpyxl/xlsxwriter/xlrd + LibreOffice-calc).
  xlsx: '0.18.5',
  // PPTX create (replaces python-pptx + LibreOffice-impress for generation).
  pptxgenjs: '3.12.0',
  // DOCX create (replaces python-docx for generation).
  docx: '9.1.0',
  // OCR (replaces tesseract-ocr + chi-sim/chi-tra binaries; traineddata loads
  // from tessdata.projectnaptha.com, already in the sandbox CSP).
  'tesseract.js': '5.1.0',
  // Diagrams (replaces mermaid-cli binary: render to SVG in the Worker).
  mermaid: '11.1.1',
  // Image ops (replaces imagemagick/librsvg/sharp which need native binaries).
  jimp: '0.22.12',
};

export const JSDELIVR_CDN = 'https://cdn.jsdelivr.net/npm';
export const ESM_SH = 'https://esm.sh';
export const UNPKG = 'https://unpkg.com';

/** Primary + fallback ESM URLs for one pinned package, tried in order by the Worker. */
export function jsFallbackUrls(name, version) {
  const pinned = `${name}@${version}`;
  return [
    `${ESM_SH}/${pinned}`,
    `${JSDELIVR_CDN}/${pinned}/+esm`,
    `${UNPKG}/${pinned}`,
  ];
}

/**
 * Python packages Pyodide 0.26 ships as prebuilt loadPackage ports (no micropip,
 * no pure-wheel check). micropip would refuse these as non-pure; loadPackage
 * is the correct installer. Only consulted when the PyPI file for a *bare*
 * import is non-pure — an explicit version still reports honestly, and pure
 * wheels (pypdf, openpyxl, ...) always stay on micropip.
 */
export const PY_PREBUILT = new Set([
  'numpy',
  'pandas',
  'pillow',
  'scipy',
  'scikit-learn',
  'matplotlib',
  'seaborn',
  'statsmodels',
  'lxml',
]);

export function isPyPrebuilt(name) {
  return PY_PREBUILT.has(String(name ?? '').toLowerCase());
}

/** Pyodide interpreter URLs. The primary lives once at the parent; `fallbacks` holds only the
 *  alternatives, so the worker never queues the same URL twice (auto-update keeps the version). */
export function pyodideUrls(version) {
  const base = `https://cdn.jsdelivr.net/pyodide/v${version}/full`;
  return {
    url: `${base}/pyodide.mjs`,
    indexUrl: `${base}/`,
    fallbacks: [
      {
        url: `https://unpkg.com/pyodide@${version}/full/pyodide.mjs`,
        indexUrl: `https://unpkg.com/pyodide@${version}/full/`,
      },
    ],
  };
}

/**
 * What the Debian script installs vs what the app runs. Rendered into
 * `sandbox_capabilities` so the model stops asking for apt/LibreOffice/Tectonic
 * and reaches for the replacement on the same row instead.
 */
export const LINUX_REPLACEMENTS = [
  { linux: 'build-essential / git / jq / curl / sqlite3', replacement: 'device WebView + /system/bin/sh (toybox/curl) + Kotlin file/SQLite adapters', via: 'shell / fetch_url / file.*' },
  { linux: 'ffmpeg', replacement: 'WebView MediaRecorder/canvas + jszip for remux; no native ffmpeg binary', via: 'js_run(jimp, jszip)' },
  { linux: 'tesseract-ocr (+chi-sim/chi-tra)', replacement: 'tesseract.js + tessdata.projectnaptha.com (eng/chi_sim/chi_tra)', via: "js_run(tesseract.js)" },
  { linux: 'poppler-utils', replacement: 'pdfjs-dist (text) + pdf-lib (create/edit)', via: 'js_run(pdfjs-dist, pdf-lib) / py_run(pypdf, pdfminer.six)' },
  { linux: 'pandoc', replacement: 'mammoth (docx→html) + xlsx + pdf-lib; no universal converter', via: 'js_run(mammoth, xlsx, pdf-lib)' },
  { linux: 'ghostscript / imagemagick / librsvg', replacement: 'jimp + WebView canvas (resize/convert); no gs/convert binary', via: 'js_run(jimp)' },
  { linux: 'fonts-noto-cjk', replacement: 'system fonts + bundled Noto fallback; Worker renders with device fonts', via: 'sandbox (no install step)' },
  { linux: 'python3 venv + numpy/pandas/scipy/sklearn/matplotlib/...', replacement: 'Pyodide 0.26.2: prebuilt ports via loadPackage, pure wheels via micropip', via: 'py_run / py_resolve' },
  { linux: 'LibreOffice', replacement: 'mammoth (read docx) + docx (write) + xlsx (sheets) + pptxgenjs (slides)', via: 'js_run / py_run(python-docx, openpyxl, python-pptx)' },
  { linux: 'Tectonic (LaTeX)', replacement: 'no TeX engine; pdf-lib for generated PDFs, MathJax/KaTeX via CDN for math', via: 'js_run(pdf-lib)' },
  { linux: 'nodejs 24 + npm -g (playwright, sharp, mermaid-cli)', replacement: 'no Node binary; browser ESM via esm.sh/jsDelivr/unpkg + Lightpanda/WebView instead of Playwright', via: 'js_run / browser_* / lightpanda' },
  { linux: 'Playwright Chromium', replacement: 'bundled Lightpanda 1.0.6 arm64 + device WebView (already in APK)', via: 'lightpanda_* / browser_*' },
];

/**
 * Auto-update check for the pinned stack. Never throws: a failed fetch means
 * "keep the bundled pins". Returns `{ version, jsPins, pyodide }` or null.
 */
export async function fetchStackManifest(transport, timeoutMs = STACK_MANIFEST_TIMEOUT_MS) {
  if (typeof transport !== 'function') return null;
  try {
    const response = await transport(STACK_MANIFEST_URL, {
      method: 'GET',
      headers: { accept: 'application/json' },
      timeoutMs,
    });
    const body = await response.text();
    if (!response.ok) return null;
    const doc = JSON.parse(body);
    if (!doc || typeof doc.version !== 'number') return null;
    if (doc.version <= STACK_VERSION) return null;
    return doc;
  } catch {
    return null;
  }
}
