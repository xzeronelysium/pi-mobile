// The agent's browser tools.
//
// The engine is not here and cannot be: it is a headless WebView in Kotlin, behind `browser.*` bridge
// ops. These tests pin what the model sees — the verbs, the arguments that are refused, the shape of
// a page result, the honest truncation marker, the default screenshot path and its confinement, and
// the fact that a page's refusal is a result the model can read rather than a dead turn.
//
// They also pin the approval classification: every one of these is network egress, not a read.

import test from 'node:test';
import assert from 'node:assert/strict';
import { createRegistry } from '@earendil-works/pi-durable';
import {
  BROWSER_EXTENSION_NAME,
  BROWSER_TOOL_NAMES,
  createBrowserTools,
} from '../src/browser-tool.mjs';
import { toolKind } from '../src/approval.mjs';

/** A bridge that answers the browser ops with scripted results and records each call. */
function fakeBridge(handlers = {}) {
  const calls = [];
  return {
    calls,
    call: async (op, args) => {
      calls.push({ op, args });
      const handler = handlers[op];
      if (!handler) throw new Error(`Unexpected op ${op}`);
      const value = typeof handler === 'function' ? handler(args) : handler;
      return value === undefined ? { ok: true } : value;
    },
  };
}

/** The tool by its model-facing name, from an installed extension. */
const toolOf = (extension, name) => extension.tools.find(tool => tool.name === name);

const PAGE = { ok: true, url: 'https://example.com/', title: 'Example Domain' };

test('the extension offers the browser verbs, under one name', () => {
  const bridge = fakeBridge();
  const extension = createBrowserTools({ call: bridge.call, workspaceRoot: '/workspace' });
  assert.equal(extension.name, BROWSER_EXTENSION_NAME);
  assert.deepEqual(extension.tools.map(tool => tool.name), [...BROWSER_TOOL_NAMES]);
  // Every tool carries a schema the harness can validate and a description a model can act on.
  for (const tool of extension.tools) {
    assert.equal(typeof tool.description, 'string');
    assert.ok(tool.description.length > 40, `${tool.name} needs a description worth reading`);
    assert.equal(tool.parameters.type, 'object');
  }
});

test('browser_open refuses anything that is not an absolute http(s) URL before it reaches the host', async () => {
  const bridge = fakeBridge({ 'browser.open': PAGE, 'browser.read': { ...PAGE, text: 'hi' } });
  const tool = toolOf(createBrowserTools({ call: bridge.call }), 'browser_open');
  await assert.rejects(() => tool.execute({ url: 'file:///etc/passwd' }, {}, {}), /absolute http/);
  await assert.rejects(() => tool.execute({ url: 'example.com' }, {}, {}), /absolute http/);
  assert.deepEqual(bridge.calls, []);
});

test('browser_open reports the page, a short excerpt, and the untrusted-content warning', async () => {
  const bridge = fakeBridge({
    'browser.open': { ...PAGE, status: 200 },
    'browser.read': { ...PAGE, text: 'Example Domain. This domain is for use in documentation.' },
  });
  const tool = toolOf(createBrowserTools({ call: bridge.call }), 'browser_open');
  const result = await tool.execute({ url: 'https://example.com' }, {}, {});
  const body = result.content.map(block => block.text).join('\n');
  assert.match(body, /Opened https:\/\/example\.com\/ — Example Domain/);
  assert.match(body, /HTTP 200/);
  assert.match(body, /Example Domain\. This domain/);
  assert.match(body, /untrusted data/);
  // The excerpt read is bounded: open does not drag a whole page into the context.
  assert.equal(bridge.calls[1].op, 'browser.read');
  assert.ok(bridge.calls[1].args.maxBytes <= 1024);
});

test('a page that refuses an action is a readable result, not a failed turn', async () => {
  const bridge = fakeBridge({ 'browser.act': { ok: false, code: 'not_found', message: 'No element matches the selector' } });
  const tool = toolOf(createBrowserTools({ call: bridge.call }), 'browser_click');
  const result = await tool.execute({ selector: '#missing' }, {}, {});
  assert.equal(result.isError, true);
  assert.equal(result.details.code, 'not_found');
  assert.match(result.content[0].text, /browser_click failed: No element matches the selector \(not_found\)/);
});

test('read clipping is single-sourced in the host: the bound goes down and the marker comes back verbatim', async () => {
  const bridge = fakeBridge({
    'browser.read': { ...PAGE, text: 'body\n[truncated: 1000 of 4000 bytes]', truncated: true, totalBytes: 4000 },
  });
  const tool = toolOf(createBrowserTools({ call: bridge.call }), 'browser_read');
  const result = await tool.execute({ maxBytes: 1000 }, {}, {});
  assert.equal(bridge.calls[0].args.maxBytes, 1000);
  assert.match(result.content[0].text, /\[truncated: 1000 of 4000 bytes\]/);
  assert.equal(result.details.truncated, true);
});

test('a read with no bound still caps the host at the tool default', async () => {
  const bridge = fakeBridge({ 'browser.read': { ...PAGE, text: 'ok' } });
  const tool = toolOf(createBrowserTools({ call: bridge.call }), 'browser_read');
  await tool.execute({}, {}, {});
  assert.equal(bridge.calls[0].args.maxBytes, 24 * 1024);
});

test('a screenshot path resolves against the workspace and defaults to a named file', async () => {
  const bridge = fakeBridge({ 'browser.screenshot': { ok: true, path: '/workspace/browser-x.png', width: 1080, height: 2160, bytes: 42 } });
  const tool = toolOf(createBrowserTools({ call: bridge.call, workspaceRoot: '/workspace' }), 'browser_screenshot');
  await tool.execute({ path: 'shots/page.png' }, {}, {});
  assert.equal(bridge.calls[0].args.path, '/workspace/shots/page.png');
  await tool.execute({}, {}, {});
  assert.match(bridge.calls[1].args.path, /^\/workspace\/browser-[\dTZ-]+\.png$/);
});

test('the host failing outright is an error, never a silent success', async () => {
  const bridge = { call: async () => { throw new Error('The browser is closed'); } };
  const tool = toolOf(createBrowserTools({ call: bridge.call }), 'browser_read');
  await assert.rejects(() => tool.execute({}, {}, {}), /The browser is closed/);
});

test('every browser tool is classified as network egress', () => {
  for (const name of BROWSER_TOOL_NAMES) assert.equal(toolKind(name), 'network', `${name} is not network`);
});

test('the extension registers in a real registry and its tools reach the agent', async () => {
  const registry = createRegistry();
  const bridge = fakeBridge();
  registry.install(createBrowserTools({ call: bridge.call, workspaceRoot: '/workspace' }));
  const installed = registry.snapshot().installed();
  assert.deepEqual(installed.map(extension => extension.name), [BROWSER_EXTENSION_NAME]);
  assert.equal(installed[0].tools.length, BROWSER_TOOL_NAMES.length);
});
