// The bundled Lightpanda engine as native tools.
//
// The engine is not here — it is a child process behind `lightpanda.run`. What these tests pin is
// the contract a bot sees: the verbs, the generated PandaScript (with every value quoted, so a
// selector can never become code), the last-JSON-object readout from a stdout that also carries
// logfmt warnings, the honest shape of a failed or timed-out run, and the approval classification.

import test from 'node:test';
import assert from 'node:assert/strict';
import { createRegistry } from '@earendil-works/pi-durable';
import {
  LIGHTPANDA_EXTENSION_NAME,
  LIGHTPANDA_TOOL_NAMES,
  createLightpandaTools,
  readScript,
  renderRun,
} from '../src/lightpanda-tool.mjs';
import { toolKind } from '../src/approval.mjs';

function fakeBridge(handlers = {}) {
  const calls = [];
  return {
    calls,
    call: async (op, args) => {
      calls.push({ op, args });
      const handler = handlers[op];
      if (!handler) throw new Error(`Unexpected op ${op}`);
      return typeof handler === 'function' ? handler(args) : handler;
    },
  };
}

const toolOf = (extension, name) => extension.tools.find(tool => tool.name === name);

test('the extension offers three native web tools, registered in a real registry', () => {
  const extension = createLightpandaTools({ call: fakeBridge().call });
  assert.equal(extension.name, LIGHTPANDA_EXTENSION_NAME);
  assert.deepEqual(extension.tools.map(tool => tool.name), [...LIGHTPANDA_TOOL_NAMES]);
  for (const tool of extension.tools) {
    assert.equal(tool.parameters.type, 'object');
    assert.ok(tool.description.length > 40);
    if (tool.name !== 'web_status') assert.match(tool.description, /untrusted/i);
  }
  const registry = createRegistry();
  registry.install(extension);
  assert.deepEqual(registry.snapshot().installed().map(item => item.name), [LIGHTPANDA_EXTENSION_NAME]);
});

test('read_script quotes the URL and selector so neither can become code', () => {
  const script = readScript('https://example.com/a?b=1', 'a[href="x"]', 500);
  assert.match(script, /await p\.goto\("https:\/\/example\.com\/a\?b=1"/);
  assert.match(script, /querySelector\(\\"a\[href=/);
  assert.match(script, /slice\(0, 500\)/);
  // The selector's own quotes survive as escaped text; they never close the generated string.
  assert.ok(script.includes('\\\\\\"x\\\\\\"'), 'the selector was spliced unquoted');
  assert.doesNotMatch(script, /p\.goto\('/);
});

test('web_read bounds the page text by characters, not a second byte clip', async () => {
  const bridge = fakeBridge({
    'lightpanda.run': { ok: true, exitCode: 0, stdout: JSON.stringify({ url: 'https://x/', title: 'x', text: 'abc' }) },
  });
  const tool = toolOf(createLightpandaTools({ call: bridge.call }), 'web_read');
  const result = await tool.execute({ url: 'https://x/', maxChars: 120 }, {}, {});
  assert.match(bridge.calls[0].args.script, /slice\(0, 120\)/);
  assert.equal(result.details.chars, 3);
});

test('web_read refuses a non-http URL before the engine is touched', async () => {
  const bridge = fakeBridge();
  const tool = toolOf(createLightpandaTools({ call: bridge.call }), 'web_read');
  await assert.rejects(() => tool.execute({ url: 'file:///etc/passwd' }, {}, {}), /absolute http/);
  assert.deepEqual(bridge.calls, []);
});

test('web_read reads the last JSON object out of a stdout full of logfmt warnings', async () => {
  const payload = { url: 'https://example.com/', title: 'Example Domain', text: 'Hello from the page' };
  const bridge = fakeBridge({
    'lightpanda.run': {
      ok: true, exitCode: 0,
      stdout: `$time=123 $scope=app $level=warn $msg="telemetry"\n${JSON.stringify(payload)}\n`,
    },
  });
  const tool = toolOf(createLightpandaTools({ call: bridge.call }), 'web_read');
  const result = await tool.execute({ url: 'https://example.com' }, {}, {});
  const body = result.content[0].text;
  assert.match(body, /https:\/\/example\.com\/ — Example Domain/);
  assert.match(body, /Hello from the page/);
  assert.match(body, /untrusted data/);
  assert.equal(result.details.url, 'https://example.com/');
  assert.match(bridge.calls[0].args.script, /await p\.goto/);
});

test('a missing selector is reported from the page, not as an empty page', async () => {
  const bridge = fakeBridge({ 'lightpanda.run': { ok: true, stdout: JSON.stringify({ url: 'https://x/', title: 'x', text: null }) } });
  const tool = toolOf(createLightpandaTools({ call: bridge.call }), 'web_read');
  const result = await tool.execute({ url: 'https://x/', selector: '#nope' }, {}, {});
  assert.match(result.content[0].text, /No element matched that selector/);
});

test('an engine failure is a readable result with its own code', async () => {
  const bridge = fakeBridge({ 'lightpanda.run': { ok: false, code: 'unavailable', message: 'No arm64 engine' } });
  const tool = toolOf(createLightpandaTools({ call: bridge.call }), 'web_read');
  const result = await tool.execute({ url: 'https://example.com' }, {}, {});
  assert.equal(result.isError, true);
  assert.equal(result.details.code, 'unavailable');
  assert.match(result.content[0].text, /No arm64 engine/);
});

test('web_run returns stdout verbatim and marks a timeout or a cut', async () => {
  assert.match(renderRun({ ok: false, stdout: 'oops', timedOut: true }, 'web_run').content[0].text, /\[timed out\]/);
  assert.match(renderRun({ ok: true, stdout: 'abc', truncated: true }, 'web_run').content[0].text, /\[truncated/);
  assert.equal(renderRun({ ok: true, stdout: '' }, 'web_run').content[0].text, 'web_run produced no output.');
  const bridge = fakeBridge({ 'lightpanda.run': { ok: true, stdout: 'result text' } });
  const tool = toolOf(createLightpandaTools({ call: bridge.call }), 'web_run');
  const result = await tool.execute({ script: 'console.log("result text")' }, {}, {});
  assert.equal(result.content[0].text, 'result text');
  assert.equal(bridge.calls[0].args.script, 'console.log("result text")');
});

test('web_status reports the engine honestly on a device without it', async () => {
  const bridge = fakeBridge({ 'lightpanda.status': { available: false, started: false } });
  const tool = toolOf(createLightpandaTools({ call: bridge.call }), 'web_status');
  const result = await tool.execute({}, {}, {});
  assert.match(result.content[0].text, /not available/);
  assert.equal(result.details.available, false);
});

test('every native web tool is classified as network egress', () => {
  for (const name of LIGHTPANDA_TOOL_NAMES) assert.equal(toolKind(name), 'network', `${name} is not network`);
});
