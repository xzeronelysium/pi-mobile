import test from 'node:test';
import assert from 'node:assert/strict';
import { withInputOrigin } from '../src/input-origin.mjs';

test('automated origin survives as a single header while the model prompt remains intact', () => {
  const prompt = 'Nova handed you this work: Line one\nLine two\n\nDo the work, then answer with what you made, found or decided. Your answer is returned to Nova verbatim.';
  const value = withInputOrigin(prompt, { kind: 'delegate', label: 'Nova', body: 'Line one\nLine two' });
  const [header, ...rest] = value.split('\n');
  assert.deepEqual(JSON.parse(header.slice('[[pi-origin:'.length, -2)),
    { kind: 'delegate', label: 'Nova' });
  assert.equal(rest.join('\n'), prompt);
  assert.equal(withInputOrigin(prompt, null), prompt);
  assert.equal(withInputOrigin(prompt, { kind: 'unknown', label: 'X' }), prompt);
});

test('job text is included separately only when automatic expansion changed the prompt', () => {
  const header = text => JSON.parse(text.split('\n')[0].slice('[[pi-origin:'.length, -2));
  assert.deepEqual(header(withInputOrigin('check', { kind: 'job', label: 'Morning', body: 'check' })),
    { kind: 'job', label: 'Morning' });
  assert.deepEqual(header(withInputOrigin('expanded skill', { kind: 'job', label: 'Morning', body: 'check' })),
    { kind: 'job', label: 'Morning', body: 'check' });
});
