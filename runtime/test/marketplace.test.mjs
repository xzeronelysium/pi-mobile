// Phone-first marketplace: local catalog, installs, sharing and side-loads.
//
// The catalog is the bundled seed plus `<workspace>/.pi-marketplace/*.json`. Installing copies
// the template (never conversations, memories, models or files): an agent becomes a bot, a skill
// becomes a `.pi-skills/*.md` file, an extension becomes a stored MCP server. Sharing exports a
// bot or skill as JSON for the share sheet; importing validates before anything is written.

import test from 'node:test';
import assert from 'node:assert/strict';
import { createNativeHost } from './support/host-native.mjs';
import {
  agentExportDoc,
  exportFileName,
  parseListing,
  skillExportDoc,
  skillFileDoc,
  validateAgentTemplate,
  validateExtensionTemplate,
  validateSkillTemplate,
} from '../src/marketplace.mjs';

const BOTS_ROOT = '/data/user/0/dev.pi.mobile/files/bots';
const WORKSPACE = '/workspace';

async function openHost() {
  const { createPiNative } = await import('../src/host.mjs');
  const native = createNativeHost();
  const host = createPiNative(native.bridge, { autoRefresh: false });
  await host.init({ botsRoot: BOTS_ROOT, workspace: WORKSPACE });
  return { native, host };
}

const frame = (native, event) => native.events.filter(item => item.event === event).at(-1);

test('a listing parses by kind and refuses what the roster or library could not show', () => {
  const agent = parseListing({ kind: 'agent', name: '  Echo  ', role: 'inbox', instructions: 'Sort mail.' });
  assert.equal(agent.kind, 'agent');
  assert.equal(agent.name, 'Echo');
  assert.equal(agent.approvalMode, 'full');
  assert.deepEqual(agent.skills, []);

  const skill = parseListing({ kind: 'skill', name: 'Release-Notes', instructions: 'Draft notes.' });
  assert.equal(skill.name, 'release-notes');

  const extension = parseListing({ kind: 'extension', name: 'Browser', url: 'https://mcp.example.com/mcp' });
  assert.equal(extension.url, 'https://mcp.example.com/mcp');

  assert.throws(() => parseListing({ kind: 'theme', name: 'x' }), /Unknown listing kind/);
  assert.throws(() => parseListing({ kind: 'agent', name: '   ' }), /needs a name/);
  assert.throws(() => parseListing({ kind: 'agent', name: 'x', approvalMode: 'sometimes' }), /approvalMode/);
  assert.throws(() => parseListing({ kind: 'skill', name: 'Has Spaces', instructions: 'x' }), /lowercase/);
  assert.throws(() => parseListing({ kind: 'skill', name: 'ok', instructions: '  ' }), /needs instructions/);
  assert.throws(() => parseListing({ kind: 'extension', name: 'x', url: 'notaurl' }), /not a URL/);
  assert.throws(() => parseListing({ kind: 'extension', name: 'x', url: 'ftp://h/f' }), /http\(s\)/);
});

test('embedded skills ride the agent template and validate like installed ones', () => {
  const template = validateAgentTemplate({
    name: 'Writer',
    instructions: 'Write.',
    skills: [{ name: 'release-notes', instructions: 'Draft notes.' }],
  });
  assert.equal(template.skills.length, 1);
  assert.throws(
    () => validateAgentTemplate({ name: 'x', skills: [{ name: 'bad name', instructions: 'x' }] }),
    /lowercase/,
  );
  assert.throws(() => validateSkillTemplate({ name: 'ok' }), /needs instructions/);
  assert.throws(() => validateExtensionTemplate({ name: '', url: 'https://h/' }), /needs a name/);
});

test('export names are safe file names and docs carry no conversations or models', () => {
  assert.equal(exportFileName('agent', 'My Bot!'), 'pi-agent-my-bot.json');
  assert.equal(exportFileName('skill', ''), 'pi-skill-template.json');
  const doc = agentExportDoc({ name: 'Nova', avatar: '✨', role: 'prices', instructions: 'Be Nova.', approvalMode: 'auto', isChiefOfStaff: true }, []);
  assert.equal(doc.format, 'pi-marketplace-agent');
  assert.equal(doc.approvalMode, 'auto');
  assert.equal(doc.isChiefOfStaff, true);
  assert.ok(!('model' in doc) && !('threadId' in doc) && !('folder' in doc));
  const skill = skillExportDoc({ name: 'release-notes', description: 'Draft.', instructions: 'Draft notes.' });
  assert.equal(skill.kind, 'skill');
  assert.ok(skillFileDoc(skill).includes('name: release-notes'));
});

test('the catalog is the bundled seed until the workspace adds files', async () => {
  const { native, host } = await openHost();
  try {
    const value = await host.listings();
    assert.equal(value.agents.length, 3);
    assert.equal(value.skills.length, 2);
    assert.deepEqual(value.extensions, []);
    assert.deepEqual(value.errors, []);
    assert.ok(value.agents.every(row => row.id.startsWith('seed:') && row.source === 'seed'));
    assert.deepEqual(frame(native, 'marketplace').value.agents.map(row => row.name), ['Coordinator', 'Researcher', 'Writer']);
  } finally { await host.close(); native.db.close(); }
});

test('a side-loaded file joins the catalog and a broken one is reported, not fatal', async () => {
  const { native, host } = await openHost();
  try {
    native.files.set(`${WORKSPACE}/.pi-marketplace/echo.json`, JSON.stringify({ kind: 'agent', name: 'Echo', instructions: 'Sort mail.' }));
    native.files.set(`${WORKSPACE}/.pi-marketplace/broken.json`, '{not json');
    native.files.set(`${WORKSPACE}/.pi-marketplace/notes.txt`, 'ignored');
    const value = await host.listings();
    assert.equal(value.agents.length, 4);
    assert.equal(value.agents.at(-1).id, 'file:echo.json');
    assert.equal(value.errors.length, 1);
    assert.match(value.errors[0], /broken\.json/);
  } finally { await host.close(); native.db.close(); }
});

test('installing an agent creates its bot and lands its embedded skills', async () => {
  const { native, host } = await openHost();
  try {
    native.files.set(`${WORKSPACE}/.pi-marketplace/writer.json`, JSON.stringify({
      kind: 'agent', name: 'Writer', role: 'drafts', instructions: 'Write drafts.',
      skills: [{ name: 'release-notes', description: 'Draft.', instructions: 'Draft notes.' }],
    }));
    const installed = await host.install({ kind: 'agent', id: 'file:writer.json' });
    assert.equal(installed.ok, true);
    assert.match(installed.message, /Installed Writer/);
    assert.match(installed.message, /\/release-notes/);
    assert.equal((await host.bots()).bots.length, 1);
    assert.equal(native.files.get(`${WORKSPACE}/.pi-skills/release-notes.md`).includes('Draft notes.'), true);
    // Installing again keeps the existing skill and reports it instead of overwriting.
    const again = await host.install({ kind: 'agent', id: 'file:writer.json' });
    assert.match(again.message, /kept installed/);
    assert.equal((await host.bots()).bots.length, 2);
    await assert.rejects(host.install({ kind: 'agent', id: 'file:missing.json' }), /Unknown marketplace listing/);
  } finally { await host.close(); native.db.close(); }
});

test('installing a skill writes the library and refuses a duplicate', async () => {
  const { native, host } = await openHost();
  try {
    const first = await host.install({ kind: 'skill', id: 'seed:release-notes' });
    assert.equal(first.ok, true);
    assert.ok(native.files.has(`${WORKSPACE}/.pi-skills/release-notes.md`));
    const second = await host.install({ kind: 'skill', id: 'seed:release-notes' });
    assert.equal(second.ok, false);
    assert.match(second.message, /already installed/);
  } finally { await host.close(); native.db.close(); }
});

test('installing an extension stores the server, unconnected and credential-free', async () => {
  const { native, host } = await openHost();
  try {
    native.files.set(`${WORKSPACE}/.pi-marketplace/remote.json`, JSON.stringify({
      kind: 'extension', name: 'Remote browser', url: 'https://mcp.example.com/mcp',
    }));
    const installed = await host.install({ kind: 'extension', id: 'file:remote.json' });
    assert.equal(installed.ok, true);
    assert.match(installed.message, /Settings → MCP/);
    const state = await host.mcpState();
    assert.equal(state.servers.length, 1);
    assert.equal(state.servers[0].url, 'https://mcp.example.com/mcp');
    assert.equal(state.servers[0].state, 'disconnected');
  } finally { await host.close(); native.db.close(); }
});

test('sharing exports a bot or skill as JSON for the share sheet', async () => {
  const { native, host } = await openHost();
  try {
    const bot = await host.createBot({ name: 'Nova', role: 'prices', instructions: 'Be Nova.', approvalMode: 'auto' });
    const exported = await host.exportAgent({ id: bot.id });
    assert.equal(exported.filename, 'pi-agent-nova.json');
    const doc = JSON.parse(exported.text);
    assert.equal(doc.kind, 'agent');
    assert.equal(doc.name, 'Nova');
    assert.ok(!('model' in doc) && !('threadId' in doc));
    const sent = frame(native, 'marketplace.export');
    assert.equal(sent.value.filename, 'pi-agent-nova.json');

    native.files.set(`${WORKSPACE}/.pi-skills/release-notes.md`, '---\nname: release-notes\n---\nDraft notes.\n');
    const skill = await host.exportSkill({ name: 'release-notes' });
    assert.equal(skill.filename, 'pi-skill-release-notes.json');
    assert.equal(JSON.parse(skill.text).kind, 'skill');
    await assert.rejects(host.exportAgent({ id: 'bot_missing' }), /Unknown bot/);
    await assert.rejects(host.exportSkill({ name: 'missing' }), /No installed skill/);
  } finally { await host.close(); native.db.close(); }
});

test('importing validates before anything is written', async () => {
  const { native, host } = await openHost();
  try {
    await assert.rejects(host.importListing({ filename: 'x.json', text: 'nope' }), /not JSON/);
    await assert.rejects(host.importListing({ filename: 'x.json', text: '{}' }), /Unknown listing kind/);
    assert.equal(native.files.has(`${WORKSPACE}/.pi-marketplace/x.json`), false);
    const imported = await host.importListing({
      filename: 'Echo Shared.json',
      text: JSON.stringify({ kind: 'agent', name: 'Echo', instructions: 'Sort mail.' }),
    });
    assert.equal(imported.ok, true);
    const value = await host.listings();
    assert.ok(value.agents.some(row => row.id === 'file:echo-shared.json'));
  } finally { await host.close(); native.db.close(); }
});
