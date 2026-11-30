// Bots: the app's teammates, and the one place their records are described.
//
// A bot is NOT a conversation. It is the identity that owns one: a name, a job in plain words, a
// model, how much it may do alone, and a folder of its own under the app's private storage. Its
// turns land in an ordinary durable conversation — the same forked, compactable, queueable
// conversation the app already had — so nothing about the transcript, the reducer or the drawer
// changes when a session becomes a bot's chat.
//
// WHY THE REGISTRY IS NOT IN THE DURABLE STORE
// The durable database is per workspace (`WorkspaceIdentity.databaseName`): binding a different
// project folder opens a different store. A bot must not disappear because the person pointed the
// app at another folder, so the records live in the app's own JSON store behind two bridge ops
// (`bots.read` / `bots.write`), exactly like the MCP server list. The durable store keeps what it
// is good at: the conversation. A bot's `threadId` therefore names a conversation that can
// legitimately be absent in the workspace the app is in now — `botThread` opens a fresh one for the
// bot instead of resurrecting an id from another store.
//
// WHAT A BOT MAY DO ALONE
// `approvalMode` and `alwaysAllow` are enforced by the approval gate (`host/approvals.mjs`), which
// reads them off the record at the moment a tool is called: the level is never inferred from the
// provider, the model or the conversation's age. `auto` is the default: reads and edits are free,
// execution and the network ask. A new teammate does not start with the shell and the wallet open.

import { APPROVAL_MODES, DEFAULT_APPROVAL_MODE } from './approval.mjs';
import { TitleDoc, renameSession } from './sessions.mjs';

/** Caps, in the same spirit as every other cap here: a refusal, never a silent truncation. */
export const BOT_LIMITS = Object.freeze({
  /** How many bots one install may keep. */
  bots: 24,
  name: 40,
  /** The one-line "what it does", shown under the name. */
  role: 120,
  /** The instructions the model reads on every turn. */
  instructions: 8000,
  /** Short avatar text (emoji or initials), shown when present, initials otherwise. */
  avatar: 16,
});

// The ladder lives in `approval.mjs` (one source for the modes, the default and the classification);
// the record below only carries which rung this bot is on.

/** `bots.read` answers this shape; a store that has never been written is empty, not broken. */
const EMPTY = Object.freeze({ bots: [] });

const isText = value => typeof value === 'string';

/** Whitespace-collapsed and capped, or '' — one normalisation for every text field. */
export function normalizeText(value, cap) {
  const text = isText(value) ? value.replace(/\s+/g, ' ').trim() : '';
  return text.length > cap ? text.slice(0, cap - 1).trimEnd() + '…' : text;
}

/**
 * The model instructions keep their line breaks: a job description is prose, and collapsing it
 * would silently rewrite what the person wrote. Only the outer whitespace goes.
 */
function normalizeInstructions(value) {
  const text = isText(value) ? value.replace(/\r\n/g, '\n').trim() : '';
  return text.length > BOT_LIMITS.instructions ? text.slice(0, BOT_LIMITS.instructions) : text;
}

/** A provider/model pair as `send` stores it, or null when the bot follows the app's selection. */
function normalizeModel(value) {
  if (!value || typeof value !== 'object') return null;
  const provider = normalizeText(value.provider, 80);
  const modelId = normalizeText(value.modelId, 160);
  return provider && modelId ? { provider, modelId } : null;
}

/**
 * The tools a bot may run without asking again. Names only, deduplicated, capped: the list is a
 * convenience a person adds to from the approval card, and it must never be a place to smuggle an
 * arbitrary payload.
 */
function normalizeAlwaysAllow(value) {
  if (!Array.isArray(value)) return [];
  const seen = new Set();
  const tools = [];
  for (const item of value) {
    const name = normalizeText(item, 80);
    if (!name || seen.has(name)) continue;
    seen.add(name);
    tools.push(name);
    if (tools.length >= 40) break;
  }
  return tools;
}

/** An id is generated here and never derived from the name, so renaming a bot cannot move its folder. */
export function newBotId(now = Date.now, random = Math.random) {
  const stamp = Math.floor(now()).toString(36);
  const noise = Math.floor(random() * 0xffffff).toString(36).padStart(5, '0');
  return `bot_${stamp}${noise}`;
}

/** The folder a bot works in: app-private, one per bot, stable for its whole life. */
export function botFolder(botsRoot, id) {
  const root = isText(botsRoot) ? botsRoot.replace(/[\\/]+$/, '') : '';
  return root ? `${root}/${id}` : '';
}

/** The folder teammates share: files a bot hands to another bot live here. */
export function sharedFolder(botsRoot) {
  const root = isText(botsRoot) ? botsRoot.replace(/[\\/]+$/, '') : '';
  return root ? `${root}/shared` : '';
}

/** True when the record marks this bot as the team's Chief of Staff orchestrator. */
export function normalizeChiefOfStaff(input) {
  if (!input || typeof input !== 'object') return false;
  if (input.isChiefOfStaff === true) return true;
  if (typeof input.kind === 'string' && input.kind.toLowerCase() === 'cos') return true;
  return false;
}

/**
 * Is this bot the Chief of Staff? Explicit flag wins; otherwise the role text names it.
 * Kept here (in addition to team.mjs) so the roster and registry can answer without the team layer.
 */
export function isChiefOfStaff(bot) {
  if (!bot || typeof bot !== 'object') return false;
  if (bot.isChiefOfStaff === true) return true;
  if (typeof bot.kind === 'string' && bot.kind.toLowerCase() === 'cos') return true;
  return /chief\s*of\s*staff|\bcos\b/i.test(`${bot.name ?? ''} ${bot.role ?? ''} ${bot.instructions ?? ''}`);
}

/**
 * Build a record from what the person typed.
 *
 * `id` and `folder` are supplied, not derived, so a record can be rebuilt identically from the
 * store. A missing name is refused here rather than stored as an empty row the roster cannot show.
 */
export function newBot(input = {}, { id, folder, now = Date.now() } = {}) {
  const name = normalizeText(input.name, BOT_LIMITS.name);
  if (!name) throw new Error('Bot name required');
  if (!isText(id) || !id) throw new Error('Bot id required');
  const mode = APPROVAL_MODES.includes(input.approvalMode) ? input.approvalMode : DEFAULT_APPROVAL_MODE;
  const avatar = normalizeText(input.avatar, BOT_LIMITS.avatar);
  return {
    id,
    name,
    avatar,
    role: normalizeText(input.role, BOT_LIMITS.role),
    instructions: normalizeInstructions(input.instructions),
    model: normalizeModel(input.model),
    approvalMode: mode,
    /** Tool names this bot may run without asking again, added by "always allow" on the card. */
    alwaysAllow: normalizeAlwaysAllow(input.alwaysAllow),
    /** Chief of Staff orchestrator: splits goals, fans work out, synthesizes answers. */
    isChiefOfStaff: normalizeChiefOfStaff(input),
    folder: isText(folder) ? folder : '',
    // Filled in by the host once the conversation exists; a record without one is still a bot.
    threadId: Number.isInteger(input.threadId) ? input.threadId : null,
    createdAt: now,
    updatedAt: now,
    archived: false,
  };
}

/**
 * Apply a patch: a given field replaces the stored one, `null` clears a model, `undefined` changes
 * nothing. An empty name is refused — a bot the roster cannot name is not a usable bot.
 */
export function patchBot(bot, patch = {}, { now = Date.now() } = {}) {
  const next = { ...bot };
  if (patch.name !== undefined) {
    const name = normalizeText(patch.name, BOT_LIMITS.name);
    if (!name) throw new Error('Bot name required');
    next.name = name;
  }
  if (patch.role !== undefined) next.role = normalizeText(patch.role, BOT_LIMITS.role);
  if (patch.avatar !== undefined) next.avatar = normalizeText(patch.avatar, BOT_LIMITS.avatar);
  if (patch.instructions !== undefined) next.instructions = normalizeInstructions(patch.instructions);
  if (patch.model !== undefined) next.model = patch.model === null ? null : normalizeModel(patch.model);
  if (patch.approvalMode !== undefined) {
    if (!APPROVAL_MODES.includes(patch.approvalMode)) throw new Error(`Unsupported approval mode: ${patch.approvalMode}`);
    next.approvalMode = patch.approvalMode;
  }
  if (patch.alwaysAllow !== undefined) next.alwaysAllow = normalizeAlwaysAllow(patch.alwaysAllow);
  if (patch.isChiefOfStaff !== undefined || patch.kind !== undefined) {
    const merged = { isChiefOfStaff: next.isChiefOfStaff, kind: next.kind, ...patch };
    next.isChiefOfStaff = normalizeChiefOfStaff(merged);
    if (typeof patch.kind === 'string') next.kind = patch.kind;
  }
  if (patch.threadId !== undefined && Number.isInteger(patch.threadId)) next.threadId = patch.threadId;
  if (patch.archived !== undefined) next.archived = patch.archived === true;
  next.updatedAt = now;
  return next;
}

/**
 * Project one stored record.
 *
 * A record that fails to parse is dropped and the rest of the list survives: one bad write must not
 * blank the roster. Nothing is invented for a missing field — a bot with no folder reports none.
 */
export function projectBot(raw) {
  if (!raw || typeof raw !== 'object') return null;
  const id = normalizeText(raw.id, 80);
  const name = normalizeText(raw.name, BOT_LIMITS.name);
  if (!id || !name) return null;
  const createdAt = Number.isFinite(raw.createdAt) ? raw.createdAt : 0;
  return {
    id,
    name,
    avatar: normalizeText(raw.avatar, BOT_LIMITS.avatar),
    role: normalizeText(raw.role, BOT_LIMITS.role),
    instructions: normalizeInstructions(raw.instructions),
    model: normalizeModel(raw.model),
    approvalMode: APPROVAL_MODES.includes(raw.approvalMode) ? raw.approvalMode : DEFAULT_APPROVAL_MODE,
    alwaysAllow: normalizeAlwaysAllow(raw.alwaysAllow),
    isChiefOfStaff: normalizeChiefOfStaff(raw),
    folder: isText(raw.folder) ? raw.folder : '',
    threadId: Number.isInteger(raw.threadId) ? raw.threadId : null,
    createdAt,
    updatedAt: Number.isFinite(raw.updatedAt) ? raw.updatedAt : createdAt,
    archived: raw.archived === true,
  };
}

/** Every record the store holds, projected; order kept so the roster is stable. */
export function readRegistry(value) {
  const rows = Array.isArray(value?.bots) ? value.bots : Array.isArray(value) ? value : EMPTY.bots;
  const bots = [];
  const seen = new Set();
  for (const raw of rows.slice(0, BOT_LIMITS.bots)) {
    const bot = projectBot(raw);
    if (!bot || seen.has(bot.id)) continue;
    seen.add(bot.id);
    bots.push(bot);
  }
  return { bots };
}

/** The shape `bots.write` receives: projected records only, so the store cannot gain stray fields. */
export function writeRegistry(registry) {
  return { version: 1, bots: readRegistry(registry).bots };
}

/** Active bots, newest first, which is the order the roster renders. */
export function activeBots(registry) {
  return readRegistry(registry).bots
    .filter(bot => !bot.archived)
    .sort((a, b) => b.createdAt - a.createdAt);
}

/**
 * Hidden bots, most recently changed first. Hiding a bot is an archive, not a delete: the record,
 * its conversation and its folder all survive, and this is the list that lets a person bring one
 * back without touching the registry by hand.
 */
export function archivedBots(registry) {
  return readRegistry(registry).bots
    .filter(bot => bot.archived)
    .sort((a, b) => b.updatedAt - a.updatedAt);
}

export function findBot(registry, id) {
  return readRegistry(registry).bots.find(bot => bot.id === id) ?? null;
}

/** Replace one record in place, keeping the others' order; the whole registry is what is written. */
export function replaceBot(registry, bot) {
  const { bots } = readRegistry(registry);
  const index = bots.findIndex(candidate => candidate.id === bot.id);
  if (index < 0) throw new Error(`Unknown bot: ${bot.id}`);
  bots[index] = bot;
  return { bots };
}

/**
 * The agent change that makes a bot's conversation behave like that bot: its instructions, its
 * model (when it has one) and its own folder as the working directory. `undefined` fields change
 * nothing, so a bot without a model keeps following the app's selection.
 */
export function agentChangeFor(bot) {
  return {
    ...(bot.model ? { model: { provider: bot.model.provider, modelId: bot.model.modelId } } : {}),
    ...(bot.instructions ? { instructions: bot.instructions } : { instructions: null }),
    ...(bot.folder ? { cwd: bot.folder } : {}),
  };
}

/**
 * Open a bot's conversation in this store, creating one when its recorded thread is not here.
 *
 * The recorded id can legitimately name nothing: the registry is app-level and the conversation
 * store is per workspace, so a bot first used in another workspace arrives without a thread. It is
 * created with the bot's own agent change and title in the creating commit, then recorded back.
 */
export async function botThread(harness, bot, context, { now = Date.now() } = {}) {
  if (Number.isInteger(bot.threadId)) {
    const existing = await harness.conversation(bot.threadId, context);
    if (existing) return { conversation: existing, created: false };
  }
  const conversation = await harness.createConversation({
    ownership: { kind: 'ownerless' },
    agent: agentChangeFor(bot),
    init: async (tx, conversationId) => {
      Object.assign(await tx.doc(TitleDoc, conversationId), { name: bot.name });
    },
  }, context);
  return { conversation, created: true, threadId: conversation.id, now };
}

/** Rename the bot's conversation so the drawer and the roster never disagree about its name. */
export async function renameBotThread(harness, bot, context) {
  if (!Number.isInteger(bot.threadId)) return;
  const conversation = await harness.conversation(bot.threadId, context);
  if (!conversation) return;
  await renameSession(harness, bot.threadId, bot.name, context);
}
