// Skills as prompt expansions: the invocation resolves against the catalog, and the invoking
// turn's prompt carries the instructions in the `<skill>` block the transcript presenter parses —
// so the system prompt is never rewritten and the provider cache keeps every earlier request.

import test from 'node:test';
import assert from 'node:assert/strict';
import { fauxAssistantMessage } from '@earendil-works/pi-ai/providers/faux';
import { getCurrentSystemMessage } from '@earendil-works/pi-ai/utils/transcript';
import { createRegistry } from '@earendil-works/pi-durable';
import { parseCommandDocument } from '../src/commands.mjs';
import { skillInvocation, skillPrompt } from '../src/skills.mjs';
import { withFauxHarness } from './support/durable.mjs';

const demo = parseCommandDocument('---\nname: demo\ndescription: Demo\n---\nDEMO-SKILL-INSTRUCTIONS', 'demo.md', 'skill');
const located = { ...demo, location: '/workspace/.pi-skills/demo.md' };

test('a skill invocation resolves only against the discovered catalog', () => {
  assert.equal(skillInvocation('/demo', [demo]).skill, demo);
  assert.equal(skillInvocation('/skill:demo please', [demo]).arguments, 'please');
  assert.equal(skillInvocation('/demo', [demo]).prefix, 'demo');
  assert.equal(skillInvocation('/nope', [demo]), null);
  assert.equal(skillInvocation('/demolish', [demo]), null);
  assert.equal(skillInvocation('plain text', [demo]), null);
});

test('the expansion carries the instructions in one skill block, then the arguments', () => {
  const prompt = skillPrompt(located, 'please review the diff');
  assert.match(prompt, /^<skill name="demo" location="\/workspace\/\.pi-skills\/demo\.md">\n/);
  assert.ok(prompt.includes('DEMO-SKILL-INSTRUCTIONS'));
  assert.ok(prompt.trim().endsWith('</skill>\n\nplease review the diff'));
  // No arguments: the block alone, no trailing separator.
  assert.equal(skillPrompt(located), `<skill name="demo" location="/workspace/.pi-skills/demo.md">\nDEMO-SKILL-INSTRUCTIONS\n</skill>`);
});

test('the expansion escapes attribute values and tolerates a missing location', () => {
  const plain = skillPrompt({ name: demo.name, instructions: demo.instructions });
  assert.match(plain, /^<skill name="demo" location="">/);
  const quoted = skillPrompt({ name: 'a"b&c', instructions: 'BODY', location: '/x/"y' });
  assert.match(quoted, /^<skill name="a&quot;b&amp;c" location="\/x\/&quot;y">/);
});

test('an invoking turn carries the instructions and no request rewrites the system prompt', async () => {
  const registry = createRegistry();
  registry.install({ name: 'approvals', hooks: [] });
  const seen = [];
  await withFauxHarness(async ({ context, faux, root }) => {
    const agent = await root.agent(context);
    // What the host selects by default: every installed extension — skills are not extensions.
    assert.deepEqual(agent.extensions.map(e => e.name), ['approvals']);
    faux.setResponses([
      contextFor => { seen.push(contextFor); return fauxAssistantMessage('invoked'); },
      contextFor => { seen.push(contextFor); return fauxAssistantMessage('after'); },
    ]);
    // The invoking turn, exactly as the host submits it: the expansion rides the prompt.
    const invoking = await root.submit({ type: 'input', content: skillPrompt(located, 'hello'), requestId: 'r1' }, context);
    await invoking.wait(context);
    const after = await root.submit({ type: 'input', content: 'another plain question', requestId: 'r2' }, context);
    await after.wait(context);
  }, { registry });
  assert.equal(seen.length, 2);
  for (const request of seen) {
    // No `pi.system` entry ever carries a skill section, so no request invalidates the cached
    // prefix with a system-prompt rewrite.
    const sections = getCurrentSystemMessage(request.messages)?.sections ?? {};
    assert.deepEqual(Object.keys(sections).filter(key => key.startsWith('skill-')), []);
  }
  // The instructions are in the transcript, where the cache reads them back instead of re-writing.
  const carried = seen[0].messages.find(message => message.role === 'user');
  assert.equal(carried.content.includes('DEMO-SKILL-INSTRUCTIONS'), true);
  assert.equal(carried.content.endsWith('hello'), true);
});
