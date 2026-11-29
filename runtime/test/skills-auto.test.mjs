// Automatic skill selection: the catalog is always active.
//
// An explicit `/skill` still wins. But a bot must not wait to be told which skill applies: the
// `skills-auto` section lists the catalog on every request, and plain language that clearly wants
// a skill is auto-expanded on the send path.

import test from 'node:test';
import assert from 'node:assert/strict';
import { BACKGROUND_CONTEXT } from '@earendil-works/chord/context';
import { parseCommandDocument } from '../src/commands.mjs';
import {
  autoSelectSkill,
  autoSkillPrompt,
  scoreSkill,
  skillsCatalogText,
  skillsSection,
  suggestSkills,
} from '../src/skills.mjs';

const priceSkill = parseCommandDocument('---\nname: prices\ndescription: Chart mug prices into CSV\n---\nCHART THE PRICES', 'prices.md', 'skill');
const inboxSkill = parseCommandDocument('---\nname: inbox\ndescription: Triage the inbox to zero\n---\nTRIAGE THE INBOX', 'inbox.md', 'skill');

test('scoring favours the skill whose words match the work', () => {
  const tokens = new Set(['chart', 'mug', 'prices', 'csv']);
  assert.equal(scoreSkill(priceSkill, tokens) >= 2, true);
  assert.equal(scoreSkill(inboxSkill, tokens), 0);
  const top = suggestSkills('chart the mug prices into a csv', [priceSkill, inboxSkill]);
  assert.equal(top[0].skill.name, 'prices');
  assert.equal(autoSelectSkill('chart the mug prices into a csv', [priceSkill, inboxSkill]).name, 'prices');
});

test('selection is conservative: weak overlap selects nothing', () => {
  assert.equal(autoSelectSkill('hello there', [priceSkill, inboxSkill]), null);
  assert.equal(autoSelectSkill('chart', [priceSkill]), null);
  assert.deepEqual(suggestSkills('', [priceSkill]), []);
  assert.deepEqual(suggestSkills('chart prices', []), []);
});

test('auto-expansion rides the turn exactly like an explicit invocation', () => {
  const prompt = autoSkillPrompt('chart the mug prices into a csv please', [priceSkill, inboxSkill]);
  assert.ok(prompt.includes('<skill name="prices"'));
  assert.ok(prompt.includes('CHART THE PRICES'));
  assert.ok(prompt.endsWith('chart the mug prices into a csv please'));
  // Explicit blocks are untouched, and weak prompts ride unchanged.
  assert.equal(autoSkillPrompt('<skill name="prices">x</skill>', [priceSkill]), '<skill name="prices">x</skill>');
  assert.equal(autoSkillPrompt('hello there', [priceSkill]), 'hello there');
  assert.ok(skillsCatalogText([priceSkill]).includes('- /prices'));
});

test('the skills-auto section lists the catalog on every request', async () => {
  const section = skillsSection({ listSkills: async () => [priceSkill, inboxSkill] });
  const text = await section.render({}, BACKGROUND_CONTEXT);
  assert.equal(typeof text, 'string');
  assert.ok(text.includes('Available skills'));
  assert.ok(text.includes('/prices'));
  assert.ok(text.includes('/inbox'));
  assert.ok(text.includes('automatically'));
  const empty = skillsSection({ listSkills: async () => [] });
  assert.equal(await empty.render({}, BACKGROUND_CONTEXT), undefined);
  // The host passes a sync getter (`commandSurface.skills` returns an array, not a promise):
  // a sync array, a sync throw and a rejected promise must all render without throwing.
  const sync = skillsSection({ listSkills: () => [priceSkill, inboxSkill] });
  assert.ok((await sync.render({}, BACKGROUND_CONTEXT)).includes('/prices'));
  const syncThrow = skillsSection({ listSkills: () => { throw new Error('no workspace'); } });
  assert.equal(await syncThrow.render({}, BACKGROUND_CONTEXT), undefined);
  const rejected = skillsSection({ listSkills: async () => { throw new Error('no workspace'); } });
  assert.equal(await rejected.render({}, BACKGROUND_CONTEXT), undefined);
});
