// The cache-hit contract at the host level: through the REAL send() path and pi-ai's real request
// serialization, the prompt a prefix-caching provider sees must only ever grow at its tail.
//
// The provider reads the request as tool definitions, then the leading system message, then the
// input items. Every later request must therefore reuse (a) the byte-identical tools and system
// prompt and (b) every input item sent before it — including across a skill turn, which is what
// the old prompt-section design rewrote twice per invocation. The turn sizes below are fixed, so
// the hit rates are exact numbers and the thresholds are hard assertions, not vibes.

import test from 'node:test';
import assert from 'node:assert/strict';
import { createNativeHost } from './support/host-native.mjs';

const ANSWER = 'Here is what I found. '.repeat(35);
const TURNS = 12;
const SKILL_TURN = 3;

test('later turns cache at 90%+ through the real send path, skill turns included', async () => {
  const native = createNativeHost();
  const bodies = [];
  const ambientFetch = globalThis.fetch;
  // The ambient fetch is what pi-ai's OpenAI SDK calls in a Node test. Answer every
  // chat request with the same Responses stream and record the request body.
  globalThis.fetch = async (input, options) => {
    const body = options?.body ?? input?.body;
    if (String(input?.url ?? input).includes('api.openai.com')) bodies.push(JSON.parse(body));
    const output = [{ type: 'message', role: 'assistant', id: 'm1', content: [{ type: 'output_text', text: ANSWER }] }];
    const sse = [
      `data: ${JSON.stringify({ type: 'response.output_item.added', output_index: 0, item: { type: 'message', role: 'assistant', id: 'm1', content: [] } })}\n\n`,
      `data: ${JSON.stringify({ type: 'response.output_text.delta', output_index: 0, content_index: 0, delta: ANSWER })}\n\n`,
      `data: ${JSON.stringify({ type: 'response.completed', response: { id: `resp-${bodies.length}`, status: 'completed', output, usage: { input_tokens: 100, output_tokens: 10, total_tokens: 110 } } })}\n\n`,
    ].join('');
    return new Response(sse, { status: 200, headers: { 'content-type': 'text/event-stream' } });
  };

  const skill = 'REVIEW-INSTRUCTIONS '.repeat(80);
  native.files.set('/workspace/.pi-skills/review.md', `---\nname: review\ndescription: Review a diff\n---\n${skill}`);
  const { createPiNative } = await import('../src/host.mjs');
  const host = createPiNative(native.bridge, { autoRefresh: false });
  const turns = [];
  try {
    await host.init({ workspace: '/workspace' });
    await host.setKey({ provider: 'openai', apiKey: 'test-key' });
    await host.commands();
    for (let index = 1; index <= TURNS; index += 1) {
      const prompt = index === SKILL_TURN
        ? '/review the latest diff please'
        : `turn ${index}: ${'question text '.repeat(25)}`;
      await host.send({ provider: 'openai', modelId: 'gpt-4.1', prompt, requestId: `r${index}` });
      turns.push(bodies.at(-1));
    }

    // What the provider's prefix cache reads, in its own order: tools, system, input items.
    const stable = request => JSON.stringify(request.tools ?? []) + JSON.stringify(request.input.filter(item => item.role === 'system'));
    const promptOf = request =>
      JSON.stringify(request.tools ?? []) + '\n'
      + request.input.map(item => JSON.stringify(item)).join('\n');
    const commonPrefix = (a, b) => { let i = 0; const n = Math.min(a.length, b.length); while (i < n && a[i] === b[i]) i++; return i; };

    // Tools and the system prompt are byte-identical in every request, skill turn included.
    const base = stable(turns[0]);
    for (const request of turns) {
      assert.equal(stable(request), base, 'tools and the system prompt never change between turns');
    }
    assert.ok(
      JSON.stringify(turns[SKILL_TURN - 1].input).includes('REVIEW-INSTRUCTIONS'),
      'the skill instructions ride the invoking turn prompt',
    );

    // Every request extends the previous one at the tail only, and later turns reuse it all.
    let read = 0;
    let wrote = 0;
    let previous = null;
    turns.forEach((request, index) => {
      const text = promptOf(request);
      const cached = previous === null ? 0 : commonPrefix(previous, text);
      read += cached;
      wrote += text.length - cached;
      if (previous !== null) {
        const hit = 100 * cached / text.length;
        assert.ok(hit >= 90, `turn ${index + 1} cached only ${hit.toFixed(1)}% of its prompt`);
      }
      previous = text;
    });
    // The session-wide ledger (what `cache N%` displays) clears 90% once the session matures,
    // with the first request's unavoidable full write included.
    const hit = 100 * read / (read + wrote);
    assert.ok(hit >= 90, `the session cached only ${hit.toFixed(1)}% of its prompt traffic`);
  } finally {
    globalThis.fetch = ambientFetch;
    await host.close().catch(() => {});
    native.db.close();
  }
});
