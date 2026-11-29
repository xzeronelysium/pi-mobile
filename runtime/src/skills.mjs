// Skills as prompt expansions.
//
// The CLI loaded a SKILL.md off disk while expanding `/skill:<name>` into the prompt. Pi Durable has
// no file loader, so a skill is instead an app-owned document (`runtime/src/commands.mjs` parses it)
// whose instructions are expanded into the invoking turn's own prompt, in the `<skill>` block shape
// the transcript presenter parses (`chat/UserMessagePresentation.kt`).
//
// Why the instructions ride the user turn instead of a system-prompt section: a section is delivered
// by writing a `pi.system` entry and then a removal patch one turn later, and every system-prompt
// change invalidates the provider's prompt cache from the system block onward — twice per skill
// invocation, the whole conversation re-written as cache writes. Appending the instructions to the
// turn's own prompt grows the transcript at its tail, which is exactly what the cache is built to
// reuse: the next request reads back everything sent before it. This is also what the upstream pi
// SDK does (`AgentSession._expandSkillCommand`), and the stored history needs no migration because
// the presenter was built for this shape.

import { matchCommand } from './commands.mjs';
import { section } from '@earendil-works/pi-durable';

/** Escape one attribute value; the presenter reads attributes with a `"([^"]*)"` pattern. */
function attributeValue(value) {
  return String(value ?? '').replace(/&/g, '&amp;').replace(/"/g, '&quot;');
}

/**
 * The prompt an invoking turn submits: the skill's instructions inside one `<skill>` block, with the
 * user's own arguments appended after it (the SDK's shape, and what the presenter splits into a
 * badge plus the human-authored body).
 *
 * `location` is the document's workspace path when discovery recorded one; the presenter shows it
 * when present and tolerates its absence.
 */
export function skillPrompt(skill, args = '') {
  const block = `<skill name="${attributeValue(skill.name)}" location="${attributeValue(skill.location)}">\n${skill.instructions}\n</skill>`;
  const rest = args.trim();
  return rest ? `${block}\n\n${rest}` : block;
}

/**
 * The skill a prompt invokes, if any.
 *
 * Only the line's first token is considered: `/name` and `/skill:name` both resolve, and a token
 * that names no discovered skill resolves to null so the caller can reject it locally instead of
 * sending an unknown slash command to the model.
 *
 * @returns `{ skill, arguments }`, or null when the prompt does not invoke a discovered skill.
 */
export function skillInvocation(text, skills) {
  const byName = new Map(skills.map(skill => [skill.name, skill]));
  const match = matchCommand(text, new Set(byName.keys()));
  if (match === null || !match.known) return null;
  return { skill: byName.get(match.name), arguments: match.arguments, prefix: match.prefix };
}

// ---------------------------------------------------------------------------
// Automatic skill selection: the catalog is always active.
//
// An explicit `/skill` invocation still wins (see above). But a bot must not wait to be told
// which skill applies: the `skills-auto` section below lists the catalog on every request, and
// these helpers let the host (send path) and the model (system guidance) pick the skill whose
// words match the work — OpenBot-style, no slash required.
// ---------------------------------------------------------------------------

/** Lowercase alphanumeric tokens of length >= 3: the shared vocabulary scoring runs on. */
export function skillTokens(text) {
  return String(text ?? '')
    .toLowerCase()
    .split(/[^a-z0-9]+/g)
    .filter(token => token.length >= 3);
}

/**
 * Keyword overlap between a prompt and one skill (name counts double, description and
 * argument-hint count singly). Deterministic and cheap: no model call to decide what to load.
 */
export function scoreSkill(skill, promptTokens) {
  const promptSet = promptTokens instanceof Set ? promptTokens : new Set(promptTokens);
  const nameTokens = skillTokens(skill?.name).flatMap(token => token.split(/[-_.]/g)).filter(Boolean);
  const descTokens = new Set([...skillTokens(skill?.description), ...skillTokens(skill?.argumentHint)]);
  let score = 0;
  for (const token of nameTokens) if (promptSet.has(token)) score += 2;
  for (const token of descTokens) if (promptSet.has(token)) score += 1;
  // A literal `/name` mention is an explicit vote even without the slash-command shape.
  const raw = String(skill?.name ?? '').toLowerCase();
  return score;
}

/** The catalog sorted by relevance to a prompt, best first; zero-score skills are dropped. */
export function suggestSkills(prompt, skills, { limit = 3 } = {}) {
  const rows = Array.isArray(skills) ? skills : [];
  if (rows.length === 0) return [];
  const tokens = new Set(skillTokens(prompt));
  if (tokens.size === 0) return [];
  const capped = Number.isInteger(limit) && limit > 0 ? limit : 3;
  return rows
    .map(skill => ({ skill, score: scoreSkill(skill, tokens) }))
    .filter(entry => entry.score > 0)
    .sort((a, b) => b.score - a.score || (a.skill.name < b.skill.name ? -1 : 1))
    .slice(0, capped);
}

/**
 * The one skill a plain-language prompt most likely wants, or null.
 *
 * Conservative by design: at least two points of overlap (a name hit, or two description hits)
 * before the host auto-expands. Below that the prompt rides unchanged and the model still sees
 * the catalog in its system section.
 */
export function autoSelectSkill(prompt, skills) {
  if (typeof prompt === 'string' && prompt.includes('<skill')) return null;
  const [top] = suggestSkills(prompt, skills, { limit: 1 });
  if (!top || top.score < 2) return null;
  return top.skill;
}

/** One-line-per-skill catalog text for the system prompt. */
export function skillsCatalogText(skills) {
  const rows = Array.isArray(skills) ? skills : [];
  if (rows.length === 0) return '';
  return rows
    .map(skill => `- /${skill.name}${skill.description ? ` — ${skill.description}` : ''}`)
    .join('\n');
}

/**
 * Expand a plain prompt with its automatically selected skill, if any.
 *
 * Explicit invocations are untouched (the caller already expanded those); a prompt that already
 * carries a `<skill>` block is returned as-is. Otherwise the best-matching skill's instructions
 * ride the turn exactly as an explicit invocation would, so the transcript presenter, the cache
 * behaviour and the stored history are identical either way.
 */
export function autoSkillPrompt(prompt, skills) {
  const text = String(prompt ?? '');
  if (!text.trim()) return text;
  if (skillInvocation(text, Array.isArray(skills) ? skills : []) !== null) return text;
  const skill = autoSelectSkill(text, Array.isArray(skills) ? skills : []);
  if (!skill) return text;
  return skillPrompt(skill, text);
}

/**
 * The `skills-auto` section: the catalog, on every request.
 *
 * Skills are app-owned documents re-read from the workspace; this section renders what discovery
 * found, so a skill added after startup is listed on the next turn without a restart. The model
 * is told to follow the matching skill automatically — the user may still type `/name`, but the
 * bot must never wait for that.
 */
export function skillsSection({ listSkills }) {
  return section('skills-auto', async () => {
    let skills = [];
    try {
      skills = typeof listSkills === 'function' ? await listSkills() : [];
    } catch {
      skills = [];
    }
    const rows = Array.isArray(skills) ? skills : [];
    if (rows.length === 0) return undefined;
    return [
      'Available skills (app-owned, always active). When the work matches one, follow its instructions automatically — do not wait to be told, and do not ask which skill applies. The user may still invoke one explicitly as /name.',
      skillsCatalogText(rows),
    ].join('\n');
  }, { tag: true });
}
