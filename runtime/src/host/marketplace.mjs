// The marketplace surface: the phone-first catalog and what installing means.
//
// The catalog is local — a bundled seed plus `<workspace>/.pi-marketplace/*.json` side-loads —
// because this phone has no server, no Computer Use and no downloadable CLIs. Installing copies
// the template (never conversations, memories, models or workspace files): an agent becomes a
// real bot with its own folder and conversation, a skill becomes a `.pi-skills/*.md` file the
// catalog reads next turn, and an extension becomes a stored (not connected, never credentialed)
// MCP server the person connects in Settings → MCP.

import {
  MARKETPLACE_DIR,
  exportFileName,
  fileListingId,
  marketplaceDir,
  parseListing,
  seedListingId,
  skillFileDoc,
  skillInstallPath,
} from '../marketplace.mjs';
import {
  MARKETPLACE_SEED_AGENTS,
  MARKETPLACE_SEED_EXTENSIONS,
  MARKETPLACE_SEED_SKILLS,
} from '../marketplace-seed.mjs';
import { readRegistry } from '../bots.mjs';
import { parseCommandDocument } from '../commands.mjs';
import { message } from './util.mjs';

export function createMarketplaceSurface({
  bridge,
  requireOpen,
  workspaceRoot,
  readBots,
  createBot,
  mcpAdd,
  refreshCommands,
  refreshMcp,
}) {
  const seed = () => ({
    agents: MARKETPLACE_SEED_AGENTS.map(template => ({ ...template, id: seedListingId(template.name), source: 'seed' })),
    skills: MARKETPLACE_SEED_SKILLS.map(template => ({ ...template, id: seedListingId(template.name), source: 'seed' })),
    extensions: MARKETPLACE_SEED_EXTENSIONS.map(template => ({ ...template, id: seedListingId(template.name), source: 'seed' })),
  });

  /** Side-loaded listing files: parsed one by one, so one bad file cannot blank the catalog. */
  const readWorkspaceFiles = async () => {
    const dir = marketplaceDir(workspaceRoot());
    const agents = [];
    const skills = [];
    const extensions = [];
    const errors = [];
    if (!dir) return { agents, skills, extensions, errors };
    let entries;
    try {
      const listing = await bridge.call('file.list', { path: dir });
      entries = Array.isArray(listing?.entries) ? listing.entries : [];
    } catch (error) {
      if (/not_found|No such file/i.test(message(error))) return { agents, skills, extensions, errors };
      errors.push(`${MARKETPLACE_DIR}: ${message(error)}`);
      return { agents, skills, extensions, errors };
    }
    for (const entry of entries) {
      if (entry?.kind !== 'file' || !/\.json$/i.test(String(entry.name ?? ''))) continue;
      const path = `${dir}/${entry.name}`;
      try {
        const text = await bridge.call('file.read', { path });
        const template = parseListing(JSON.parse(text));
        const row = { ...template, id: fileListingId(entry.name), source: 'file', file: entry.name };
        if (template.kind === 'agent') agents.push(row);
        else if (template.kind === 'skill') skills.push(row);
        else extensions.push(row);
      } catch (error) {
        errors.push(`${entry.name}: ${message(error)}`);
      }
    }
    return { agents, skills, extensions, errors };
  };

  const catalog = async () => {
    const files = await readWorkspaceFiles();
    const seeds = seed();
    return {
      agents: [...seeds.agents, ...files.agents],
      skills: [...seeds.skills, ...files.skills],
      extensions: [...seeds.extensions, ...files.extensions],
      errors: files.errors,
    };
  };

  const findListing = async (kind, id) => {
    const { agents, skills, extensions } = await catalog();
    const rows = kind === 'agent' ? agents : kind === 'skill' ? skills : extensions;
    return rows.find(row => row.id === id) ?? null;
  };

  const result = value => {
    bridge.emit({ type: 'marketplace.result', value });
    return value;
  };

  const api = {
    /** The catalog: bundled seed first, side-loaded files after, with per-file errors. */
    async listings() {
      requireOpen();
      const value = await catalog();
      bridge.emit({ type: 'marketplace', value });
      return value;
    },

    /**
     * Install one listing. An agent becomes a bot (folder, conversation, record — no screen
     * switch, so several install in a row); its embedded skills land in `.pi-skills/` unless one
     * with that name is already installed, which is kept and reported.
     */
    async install(config = {}) {
      requireOpen();
      const kind = String(config.kind ?? '').trim();
      const id = String(config.id ?? '').trim();
      const template = await findListing(kind, id);
      if (!template) throw new Error(`Unknown marketplace listing: ${kind} ${id}`);
      if (kind === 'agent') {
        const created = await createBot({
          name: template.name,
          ...(template.avatar ? { avatar: template.avatar } : {}),
          ...(template.role ? { role: template.role } : {}),
          ...(template.instructions ? { instructions: template.instructions } : {}),
          approvalMode: template.approvalMode,
          ...(template.isChiefOfStaff ? { isChiefOfStaff: true } : {}),
        });
        const kept = [];
        const added = [];
        for (const skill of template.skills ?? []) {
          const path = skillInstallPath(workspaceRoot(), skill.name);
          if (!path) continue;
          try {
            await bridge.call('file.read', { path });
            kept.push(skill.name);
          } catch {
            await bridge.call('file.write', { path, text: skillFileDoc(skill) });
            added.push(skill.name);
          }
        }
        if (typeof refreshCommands === 'function') await refreshCommands().catch(() => {});
        const notes = [
          `Installed ${created.name} — find it in your team.`,
          ...(added.length > 0 ? [`skills: ${added.map(name => `/${name}`).join(', ')}`] : []),
          ...(kept.length > 0 ? [`kept installed: ${kept.map(name => `/${name}`).join(', ')}`] : []),
        ];
        return result({ ok: true, message: notes.join(' ') });
      }
      if (kind === 'skill') {
        const path = skillInstallPath(workspaceRoot(), template.name);
        if (!path) throw new Error('No workspace is bound, so there is nowhere to install the skill.');
        try {
          await bridge.call('file.read', { path });
          return result({ ok: false, message: `Skill /${template.name} is already installed — kept the installed copy.` });
        } catch { /* missing is what installation wants */ }
        await bridge.call('file.write', { path, text: skillFileDoc(template) });
        if (typeof refreshCommands === 'function') await refreshCommands().catch(() => {});
        return result({ ok: true, message: `Installed skill /${template.name} — it applies automatically when the work matches.` });
      }
      // An extension preset is stored, never connected and never credentialed: the person adds
      // auth in Settings → MCP, then connects. A template never carries secrets.
      const added = await mcpAdd({ name: template.name, url: template.url });
      if (typeof refreshMcp === 'function') await refreshMcp().catch(() => {});
      const row = Array.isArray(added?.servers) ? added.servers.at(-1) : null;
      return result({ ok: true, message: `Added extension ${template.name} — connect it in Settings → MCP.${row?.plaintext === true ? ' Note: plain http needs a TLS tunnel on this phone.' : ''}` });
    },

    /**
     * Share one installed bot as a template file: its name, avatar, role, instructions, approval
     * level and CoS flag. Conversations, memories, model and folder never travel — the receiver's
     * install creates those fresh. The bytes arrive as a `marketplace.export` frame for the share sheet.
     */
    async exportAgent(config = {}) {
      requireOpen();
      const bots = readRegistry(await readBots().catch(() => null)).bots;
      const bot = bots.find(row => row.id === config.id);
      if (!bot) throw new Error(`Unknown bot: ${config.id}`);
      const doc = {
        format: 'pi-marketplace-agent',
        version: 1,
        kind: 'agent',
        name: bot.name,
        ...(bot.avatar ? { avatar: bot.avatar } : {}),
        ...(bot.role ? { role: bot.role } : {}),
        ...(bot.instructions ? { instructions: bot.instructions } : {}),
        approvalMode: bot.approvalMode,
        ...(bot.isChiefOfStaff ? { isChiefOfStaff: true } : {}),
        skills: [],
      };
      const value = { filename: exportFileName('agent', bot.name), mime: 'application/json', text: `${JSON.stringify(doc, null, 2)}\n` };
      bridge.emit({ type: 'marketplace.export', value });
      return value;
    },

    /** Share one installed skill as a template file for the `marketplace.export` frame. */
    async exportSkill(config = {}) {
      requireOpen();
      const name = String(config.name ?? '').trim().toLowerCase();
      if (!name) throw new Error('Name the skill to share.');
      const path = skillInstallPath(workspaceRoot(), name);
      if (!path) throw new Error('No workspace is bound.');
      let parsed;
      try {
        parsed = parseCommandDocument(await bridge.call('file.read', { path }), name, 'skill');
      } catch {
        throw new Error(`No installed skill named "${name}".`);
      }
      if (!parsed) throw new Error(`Skill "${name}" could not be read.`);
      const doc = {
        format: 'pi-marketplace-agent',
        version: 1,
        kind: 'skill',
        name: parsed.name,
        ...(parsed.description ? { description: parsed.description } : {}),
        instructions: parsed.instructions,
      };
      const value = { filename: exportFileName('skill', parsed.name), mime: 'application/json', text: `${JSON.stringify(doc, null, 2)}\n` };
      bridge.emit({ type: 'marketplace.export', value });
      return value;
    },

    /**
     * Take a shared file's bytes and side-load them: validated first, stored under a safe name in
     * `.pi-marketplace/`, then the catalog re-emitted. A file that fails validation is refused with
     * the reason — nothing is written for it.
     */
    async importListing(config = {}) {
      requireOpen();
      const dir = marketplaceDir(workspaceRoot());
      if (!dir) throw new Error('No workspace is bound, so there is nowhere to keep the file.');
      let raw;
      try {
        raw = JSON.parse(String(config.text ?? ''));
      } catch {
        throw new Error(`"${config.filename ?? 'file'}" is not JSON.`);
      }
      const template = parseListing(raw);
      const safe = String(config.filename ?? `${template.kind}.json`)
        .split('/').pop()
        .toLowerCase()
        .replace(/[^a-z0-9._-]+/g, '-')
        .replace(/^-+|-+$/g, '')
        .slice(0, 64) || `${template.kind}.json`;
      const name = safe.endsWith('.json') ? safe : `${safe}.json`;
      await bridge.call('file.mkdir', { path: dir, recursive: true }).catch(() => {});
      await bridge.call('file.write', { path: `${dir}/${name}`, text: JSON.stringify(template, null, 2) + '\n' });
      const value = await catalog();
      bridge.emit({ type: 'marketplace', value });
      const label = template.kind === 'agent' ? template.name : template.kind === 'skill' ? `/${template.name}` : template.name;
      return result({ ok: true, message: `Added ${label} to the marketplace.` });
    },
  };

  return { api, catalog };
}
