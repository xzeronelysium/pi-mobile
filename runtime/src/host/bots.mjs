// The bot surface: the roster, and every operation that creates, changes or opens a bot.
//
// Kept apart from `host/sessions.mjs` on purpose. A session operation moves the ONE open
// conversation and re-reads its transcript; a bot operation changes an identity that outlives any
// workspace and then, sometimes, reaches into the conversation that identity owns. Mixing the two in
// one module is how "open a bot" quietly becomes "switch a session" and the roster stops being able
// to answer for a bot whose thread lives in another store.
//
// The registry is the app's own JSON store (`bots.read` / `bots.write`). The conversation is the
// durable store's. This module is where those two facts meet, and it is the only place that knows
// both.

import {
  BOT_LIMITS,
  activeBots,
  archivedBots,
  agentChangeFor,
  botFolder,
  sharedFolder,
  botThread,
  findBot,
  newBot,
  newBotId,
  patchBot,
  readRegistry,
  renameBotThread,
  replaceBot,
  writeRegistry,
} from '../bots.mjs';
import { openSession as openDurableSession } from '../sessions.mjs';
import { message } from './util.mjs';

export function createBotSurface({ bridge, context, state, requireOpen, activate, historyFrame, emitConversations }) {
  /** The stored records, projected; a store that has never been written is empty, not an error. */
  const read = async () => readRegistry(await bridge.call('bots.read').catch(() => null));

  /** Write the registry and push both rosters in the same call, so no screen lags a write. */
  const save = async registry => {
    const stored = writeRegistry(registry);
    await bridge.call('bots.write', stored);
    bridge.emit({ type: 'bots', value: { bots: activeBots(stored) } });
    bridge.emit({ type: 'hiddenBots', value: { bots: archivedBots(stored) } });
    return stored;
  };

  /** A bot's folder is created before anything is recorded, so a bot never exists without it. */
  const makeFolder = async folder => {
    if (!folder) return;
    await bridge.call('file.mkdir', { path: folder, recursive: true });
  };

  /** Archive or restore one record. Both operations differ only in the flag they write. */
  const setArchived = async (id, archived) => {
    requireOpen();
    const registry = await read();
    const current = findBot(registry, id);
    if (!current) throw new Error(`Unknown bot: ${id}`);
    const updated = patchBot(current, { archived });
    await save(replaceBot(registry, updated));
    return updated;
  };

  /**
   * Build the folder, conversation and record for a new bot, without touching the UI.
   * Both the person's tap and an agent's `create_bot` call come through here.
   */
  const createRecord = async (config = {}) => {
    requireOpen();
    const registry = await read();
    const active = activeBots(registry);
    if (active.length >= BOT_LIMITS.bots) throw new Error(`A device may keep ${BOT_LIMITS.bots} bots`);

    const id = newBotId();
    const folder = botFolder(state.botsRoot, id);
    await makeFolder(folder);
    // The shared folder teammates hand files through: best-effort, never a creation failure.
    if (state.botsRoot) await makeFolder(sharedFolder(state.botsRoot)).catch(() => {});
    const bot = newBot(config, { id, folder });
    const opened = await botThread(state.harness, bot, context);
    const created = { ...bot, threadId: opened.conversation.id };
    await save({ bots: [...registry.bots, created] });
    return { ...created, conversation: opened.conversation };
  };

  const api = {
    /** The `bots` frame: every active bot, newest first. */
    async bots() {
      const registry = await read();
      const value = { bots: activeBots(registry) };
      bridge.emit({ type: 'bots', value });
      return value;
    },

    /**
     * Create a bot: its folder, then its conversation, then the record.
     *
     * The order matters. A folder that cannot be made is a refused creation, not a bot with a broken
     * computer; a conversation that cannot be created is refused before anything is stored. The
     * record is written last, so a half-created bot can never appear in the roster.
     */
    async createBot(config = {}) {
      const created = await createRecord(config);
      // Creating opens the chat. The home navigates there on the same tap, so the transcript and
      // the next message have to be this bot's, not the conversation that was on screen before.
      const page = await openDurableSession(state.harness, created.threadId, context);
      await activate(created.conversation);
      if (page) bridge.emit({ type: 'history', conversationId: created.threadId, value: historyFrame({ items: page.items, ...(page.cursor ? { next: page.cursor } : {}) }) });
      await emitConversations().catch(() => undefined);
      const { conversation, ...record } = created;
      return record;
    },

    /**
     * Create a bot without opening its chat: the agent path (`create_bot`).
     *
     * Same folder-then-conversation-then-record order as the UI path, but no activation and no
     * history read — a teammate created mid-turn must not steal the screen. The roster and the
     * session drawer are still re-emitted so the person sees the new bot immediately.
     */
    async createBotRecord(config = {}) {
      const created = await createRecord(config);
      await emitConversations().catch(() => undefined);
      const { conversation, ...record } = created;
      return record;
    },

    /**
     * Change a bot. What it is told, what it runs on and where it works all live in the
     * conversation's own agent document, so a change here is applied there too — otherwise the
     * roster would show one thing and the next turn would run another.
     */
    async updateBot(config = {}) {
      requireOpen();
      const registry = await read();
      const current = findBot(registry, config.id);
      if (!current) throw new Error(`Unknown bot: ${config.id}`);
      const updated = patchBot(current, config);
      await save(replaceBot(registry, updated));

      if (Number.isInteger(updated.threadId)) {
        const conversation = await state.harness.conversation(updated.threadId, context);
        if (conversation) {
          // Rename first: `renameSession` writes the one title both surfaces read.
          if (updated.name !== current.name) await renameBotThread(state.harness, updated, context).catch(() => undefined);
          await conversation.configure(agentChangeFor(updated), context).catch(error => {
            bridge.emit({ type: 'error', operation: 'updateBot', message: message(error) });
          });
        }
      }
      await emitConversations().catch(() => undefined);
      return updated;
    },

    /**
     * Open a bot: its conversation becomes the one on screen.
     *
     * The recorded thread may not be in this store — the registry is app-level and the conversation
     * database is per workspace — so the missing case creates one for the bot and records its id.
     * It is never an error to come back to a bot in a workspace it has not run in yet.
     */
    async openBot(config = {}) {
      requireOpen();
      const registry = await read();
      const bot = findBot(registry, config.id);
      if (!bot) throw new Error(`Unknown bot: ${config.id}`);
      const opened = await botThread(state.harness, bot, context);
      if (opened.conversation.id !== bot.threadId) {
        await save(replaceBot(registry, { ...bot, threadId: opened.conversation.id }));
      }
      // Read the transcript before the switch, exactly as `openSession` does: a page read after the
      // activation would be a second read of the same conversation, and the frame is what the
      // transcript reducer merges.
      const page = await openDurableSession(state.harness, opened.conversation.id, context, { limit: config?.limit });
      await activate(opened.conversation);
      if (page) bridge.emit({ type: 'history', conversationId: opened.conversation.id, value: historyFrame({ items: page.items, ...(page.cursor ? { next: page.cursor } : {}) }) });
      await emitConversations().catch(() => undefined);
      return { botId: bot.id, conversationId: opened.conversation.id, created: opened.created };
    },

    /**
     * Remember "always allow" for one tool on one bot.
     *
     * Written to the record, because that is the only thing that outlives the turn: the gate reads
     * the list on the next call, and a restart cannot re-ask something a person already answered.
     */
    async rememberTool(botId, tool) {
      requireOpen();
      const registry = await read();
      const current = findBot(registry, botId);
      if (!current) return null;
      const tools = Array.isArray(current.alwaysAllow) ? current.alwaysAllow : [];
      if (tools.includes(tool)) return current;
      const updated = patchBot(current, { alwaysAllow: [...tools, tool] });
      await save(replaceBot(registry, updated));
      return updated;
    },

    /**
     * Take a bot out of the roster. Its conversation and its folder are kept: hiding a bot must not
     * destroy the work it did, and [restoreBot] brings the same record back.
     */
    async archiveBot(config = {}) {
      return setArchived(config.id, true);
    },

    /** The hidden roster, pushed as its own frame so the active list stays clean. */
    async hiddenBots() {
      const registry = await read();
      const value = { bots: archivedBots(registry) };
      bridge.emit({ type: 'hiddenBots', value });
      return value;
    },

    /** Bring a hidden bot back; only the archive flag changes. */
    async restoreBot(config = {}) {
      return setArchived(config.id, false);
    },
  };

  return { api, read };
}
