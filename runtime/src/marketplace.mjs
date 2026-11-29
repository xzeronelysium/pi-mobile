// Phone-first marketplace: installable agent templates, skills and MCP presets.
//
// OpenBot's marketplace has Agents, Plugins and Skills backed by a server. This phone has no
// server, no Computer Use and no downloadable CLIs — so the catalog is local: a bundled seed,
// side-loaded `<workspace>/.pi-marketplace/*.json` files, and files shared between phones.
// Installing copies the template (never conversations, memories, models or workspace files),
// exactly like OpenBot's "Install agent".
//
// A listing file is one JSON object with `kind: 'agent' | 'skill' | 'extension'`:
//   agent:     { kind, name, avatar?, role?, instructions, approvalMode?, isChiefOfStaff?, skills?: [{name, description?, instructions}] }
//   skill:     { kind, name, description?, instructions }
//   extension: { kind, name, url, description? }   (Streamable-HTTP MCP; https only on-device,
//              no credentials in a template — auth is added in Settings → MCP after install)

import { APPROVAL_MODES } from './approval.mjs';
import { BOT_LIMITS, normalizeText } from './bots.mjs';
import { COMMAND_DIRS } from './commands.mjs';

export const MARKETPLACE_DIR = '.pi-marketplace';
export const MARKETPLACE_FORMAT = 'pi-marketplace-agent';
export const MARKETPLACE_VERSION = 1;

/** Listing files live directly under the workspace marketplace dir, one JSON object each. */
export function marketplaceDir(workspaceRoot) {
  const base = typeof workspaceRoot === 'string' ? workspaceRoot.replace(/\/+$/, '') : '';
  return base ? `${base}/${MARKETPLACE_DIR}` : '';
}

const SKILL_NAME_PATTERN = /^[a-z0-9][a-z0-9._-]{0,63}$/;
const LISTING_KINDS = new Set(['agent', 'skill', 'extension']);

const isText = value => typeof value === 'string';

function skillEntry(raw, where) {
  if (!raw || typeof raw !== 'object') throw new Error(`${where}: a skill must be {name, instructions}`);
  const name = String(raw.name ?? '').trim().toLowerCase();
  if (!SKILL_NAME_PATTERN.test(name)) throw new Error(`${where}: skill name must be lowercase (letters, digits, ., _, -), e.g. "release-notes"`);
  const instructions = String(raw.instructions ?? '').replace(/\r\n/g, '\n').trim();
  if (!instructions) throw new Error(`${where}: skill "${name}" needs instructions`);
  return {
    name,
    description: String(raw.description ?? '').replace(/\s+/g, ' ').trim(),
    instructions,
  };
}

/** Validate one agent template: the shape `createBot` records, plus embedded skills. */
export function validateAgentTemplate(raw) {
  if (!raw || typeof raw !== 'object') throw new Error('Agent template must be an object');
  const name = normalizeText(raw.name, BOT_LIMITS.name);
  if (!name) throw new Error('Agent template needs a name the roster can show');
  const approvalMode = raw.approvalMode === undefined
    ? 'full'
    : String(raw.approvalMode);
  if (!APPROVAL_MODES.includes(approvalMode)) throw new Error(`Agent "${name}": approvalMode must be ask, auto or full`);
  const skills = Array.isArray(raw.skills) ? raw.skills : [];
  if (skills.length > 12) throw new Error(`Agent "${name}": at most 12 embedded skills`);
  return {
    kind: 'agent',
    name,
    avatar: normalizeText(raw.avatar, BOT_LIMITS.avatar),
    role: normalizeText(raw.role, BOT_LIMITS.role),
    instructions: String(raw.instructions ?? '').replace(/\r\n/g, '\n').trim(),
    approvalMode,
    isChiefOfStaff: raw.isChiefOfStaff === true,
    skills: skills.map((skill, index) => skillEntry(skill, `agent "${name}" skill ${index + 1}`)),
  };
}

/** Validate one skill template: the shape a `.pi-skills/*.md` file carries. */
export function validateSkillTemplate(raw) {
  if (!raw || typeof raw !== 'object') throw new Error('Skill template must be an object');
  return { kind: 'skill', ...skillEntry(raw, 'skill') };
}

/** Validate one extension template: an MCP preset — name plus an https URL, never credentials. */
export function validateExtensionTemplate(raw) {
  if (!raw || typeof raw !== 'object') throw new Error('Extension template must be an object');
  const name = String(raw.name ?? '').replace(/\s+/g, ' ').trim();
  if (!name) throw new Error('Extension template needs a name');
  let url;
  try {
    url = new URL(String(raw.url ?? ''));
  } catch {
    throw new Error(`Extension "${name}": not a URL`);
  }
  if (url.protocol !== 'https:' && url.protocol !== 'http:') {
    throw new Error(`Extension "${name}": only http(s) MCP servers are supported`);
  }
  return {
    kind: 'extension',
    name: name.slice(0, 80),
    url: url.href,
    description: String(raw.description ?? '').replace(/\s+/g, ' ').trim(),
  };
}

/**
 * Parse one listing file. Returns the validated template, or throws with a message that names
 * the file — a broken side-load must never blank the catalog beside it.
 */
export function parseListing(raw) {
  if (!raw || typeof raw !== 'object') throw new Error('Listing must be a JSON object with kind, and the listing fields');
  const kind = String(raw.kind ?? '').trim().toLowerCase();
  if (!LISTING_KINDS.has(kind)) throw new Error(`Unknown listing kind "${raw.kind ?? ''}": agent, skill or extension`);
  if (kind === 'agent') return validateAgentTemplate(raw);
  if (kind === 'skill') return validateSkillTemplate(raw);
  return validateExtensionTemplate(raw);
}

/** The markdown a skill template installs as: frontmatter the parser reads, body it expands. */
export function skillFileDoc({ name, description, instructions }) {
  const desc = String(description ?? '').trim();
  const body = String(instructions ?? '').replace(/\r\n/g, '\n').trim();
  return `---\nname: ${name}\n${desc ? `description: ${desc}\n` : ''}---\n${body}\n`;
}

/** Where an installed skill lives: the app-owned library the catalog reads. */
export function skillInstallPath(workspaceRoot, name) {
  const base = typeof workspaceRoot === 'string' ? workspaceRoot.replace(/\/+$/, '') : '';
  return base ? `${base}/${COMMAND_DIRS.skill}/${name}.md` : '';
}

/** Stable listing ids: seeds sort first, files by their file name. */
export function seedListingId(name) {
  return `seed:${String(name ?? '').trim().toLowerCase()}`;
}

export function fileListingId(fileName) {
  return `file:${String(fileName ?? '').trim()}`;
}

/**
 * The shareable export of one installed bot: its template fields plus the named skills, so one
 * file carries everything the receiver's install needs. Conversations, memories, model and folder
 * never travel — the receiver's install creates those fresh.
 */
export function agentExportDoc(bot, skills = []) {
  return {
    format: MARKETPLACE_FORMAT,
    version: MARKETPLACE_VERSION,
    kind: 'agent',
    name: bot?.name ?? '',
    ...(bot?.avatar ? { avatar: bot.avatar } : {}),
    ...(bot?.role ? { role: bot.role } : {}),
    ...(bot?.instructions ? { instructions: bot.instructions } : {}),
    approvalMode: bot?.approvalMode ?? 'full',
    ...(bot?.isChiefOfStaff ? { isChiefOfStaff: true } : {}),
    skills: skills.map(skill => ({
      name: skill.name,
      ...(skill.description ? { description: skill.description } : {}),
      instructions: skill.instructions,
    })),
  };
}

/** The shareable export of one installed skill. */
export function skillExportDoc(skill) {
  return {
    format: MARKETPLACE_FORMAT,
    version: MARKETPLACE_VERSION,
    kind: 'skill',
    name: skill.name,
    ...(skill.description ? { description: skill.description } : {}),
    instructions: skill.instructions,
  };
}

/** A shared file's name for an agent or skill export. */
export function exportFileName(kind, name) {
  const safe = String(name ?? '')
    .toLowerCase()
    .replace(/[^a-z0-9._-]+/g, '-')
    .replace(/^-+|-+$/g, '')
    .slice(0, 48) || 'template';
  return `pi-${kind}-${safe}.json`;
}
