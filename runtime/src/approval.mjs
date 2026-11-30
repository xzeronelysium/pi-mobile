import { BROWSER_TOOL_NAMES } from './browser-tool.mjs';
import { LIGHTPANDA_TOOL_NAMES } from './lightpanda-tool.mjs';
import { SEARCH_TOOL_NAMES } from './search-tool.mjs';

// What a bot may do alone, and how a call that needs a person asks for one.
//
// THE LADDER
// The levels are dusk bot's own, minus the ones that only make sense for a provider that has a
// permission mode of its own. `full` is the default, as it is there: this app shipped with every
// tool live, and a bot that stops to ask before its first action is not the product anyone signed up
// for. `auto` hands the safe half over — reads and writes — and keeps execution and the network for a
// person. `ask` keeps everything that is not a read for a person. A level is never guessed from the
// provider or the model: it is a field on the bot's record, read at the moment a tool is called.
//
// WHY THE CLASSIFICATION IS BY NAME
// pi-ai's `ToolCall` carries the tool name and its arguments, not the registration's annotations, so
// the policy is decided from the name this app's registry actually installs (`shell`, `run_script`,
// `js_run`, `fetch_url`, …) plus read-only annotations where the registry does offer them. A tool
// nobody classified is `unknown`, which the two safe levels ask about and `full` allows: a new tool
// must not slip in as a read.

/** The extension that carries the gate's `beforeTool` hook; selected by default like every other one. */
export const APPROVAL_EXTENSION_NAME = 'approval-policy';

/** The modes, in the order a selector shows them: most asking first. */
export const APPROVAL_MODES = Object.freeze(['ask', 'auto', 'full']);

/**
 * The level a bot runs at until a person picks one: reads and edits free, execution and the
 * network ask. Unattended work is the point, but a new teammate should not start with the shell
 * and the wallet open; `full` is one deliberate choice away.
 */
export const DEFAULT_APPROVAL_MODE = 'auto';

/** How a tool call is classified, before any level is applied. */
export const TOOL_KINDS = Object.freeze(['read', 'write', 'execute', 'network', 'unknown']);

/** Calls that only read. Allowed at every level, including the one that asks about everything. */
const READ_TOOLS = new Set([
  'read',
  // Asking the person costs their attention, not the phone: a bot is never asked for permission to
  // ask, at any level. A bot that cannot reach its person is a bot that guesses instead.
  'ask_human',
  'list_flows',
  'flow_status',
  'sandbox_capabilities',
  'js_search',
  'js_info',
  'session_search',
  // Introspection and memory recall never change anything: a bot that cannot check its team or its
  // own notes is a bot that guesses instead.
  'team_status',
  'recall_memory',
  'list_jobs',
]);

/** Calls that change files inside the bot's own reach. `auto` hands these over; `ask` does not. */
/** Notes are the bot's own memory file, in its own folder: the same trust level as any file write. */
const WRITE_TOOLS = new Set(['write', 'edit', 'remember', 'create_skill', 'revise_skill', 'schedule_job', 'cancel_job']);

/** Read-only views over the app-owned skill library: free at every level. */
const SKILL_READ_TOOLS = new Set(['list_local_skills', 'read_local_skill']);

/**
 * Calls that run another agent's turn. Delegation is the most a bot can spend: a teammate's whole
 * turn, with its own tools and its own tokens, so it sits with the shell and the sandboxes — the
 * levels that ask before spending.
 *
 * Managing the roster spends the same way: creating a bot builds its folder and opens its
 * conversation, and changing your own record rewrites what the next turn runs as. Both sit here
 * so `full` runs them and `auto`/`ask` ask first — the approval setting is the gate.
 */
const EXECUTE_TOOLS = new Set(['shell', 'run_script', 'js_run', 'py_run', 'message_bot', 'delegate_bot', 'delegate_parallel', 'broadcast', 'spawn_subagent', 'update_self', 'create_bot']);

/** Calls that reach the network. */
const NETWORK_TOOLS = new Set([
  'fetch_url', 'js_resolve', 'py_resolve',
  // Both browser engines: every one of these either loads a page or acts on one that is loaded, so
  // they sit with the other egress tools rather than with reads. A screenshot is here too: it writes
  // a file, but what it writes is a page the bot opened.
  ...BROWSER_TOOL_NAMES,
  ...LIGHTPANDA_TOOL_NAMES,
  ...SEARCH_TOOL_NAMES,
]);

/** Flows run steps of their own, so starting or continuing one is not a read. */
const FLOW_TOOLS = new Set(['run_flow', 'resume_flow']);

/** The longest a tool call waits for a person before it is refused; the run stays paused, not hung. */
export const APPROVAL_TIMEOUT_MS = 10 * 60 * 1000;

/** `read` | `write` | `execute` | `network` | `unknown` for a tool name. */
export function toolKind(name) {
  const tool = typeof name === 'string' ? name : '';
  if (READ_TOOLS.has(tool)) return 'read';
  if (SKILL_READ_TOOLS.has(tool)) return 'read';
  if (WRITE_TOOLS.has(tool)) return 'write';
  if (EXECUTE_TOOLS.has(tool)) return 'execute';
  if (NETWORK_TOOLS.has(tool)) return 'network';
  if (FLOW_TOOLS.has(tool)) return 'execute';
  return 'unknown';
}

/**
 * Would this call run without asking, at this level?
 *
 * `full` allows everything — that is the whole of the level. `auto` allows reads and file writes.
 * `ask` allows reads only. A tool that was not classified is never treated as a read.
 */
export function isAllowed(mode, name) {
  if (mode === 'full') return true;
  const kind = toolKind(name);
  if (kind === 'read') return true;
  if (mode === 'auto' && kind === 'write') return true;
  return false;
}

/** What the card says the call will do, in the shortest true form. Never the whole JSON blob. */
export function summarizeCall(name, args) {
  const value = args && typeof args === 'object' ? args : {};
  const firstText = (...keys) => {
    for (const key of keys) {
      const candidate = value[key];
      if (typeof candidate === 'string' && candidate.trim()) return candidate.trim().replace(/\s+/g, ' ');
    }
    return '';
  };
  const cap = text => (text.length > 200 ? `${text.slice(0, 199)}…` : text);
  const tool = typeof name === 'string' ? name : 'tool';
  switch (tool) {
    case 'shell':
      return cap(firstText('command') || 'a shell command');
    case 'run_script':
      return cap(firstText('script', 'path') || 'a script');
    case 'schedule_job':
    case 'cancel_job':
      return cap(firstText('name', 'prompt') || 'a scheduled job');
    case 'read':
    case 'write':
    case 'edit':
      return cap(firstText('path', 'file') || 'a file');
    case 'fetch_url':
    case 'browser_open':
    case 'web_read':
    case 'web_search':
    case 'web_news':
      return cap(firstText('query', 'url') || 'a URL');
    case 'web_run':
      return cap(firstText('script') || 'a browser script');
    case 'browser_screenshot':
      return cap(firstText('path') || 'a screenshot');
    case 'run_flow':
    case 'resume_flow':
      return cap(firstText('flow', 'threadId') || 'a flow');
    case 'js_run':
    case 'py_run': {
      const packages = Array.isArray(value.packages) ? value.packages : [];
      const names = packages.map(item => (typeof item === 'string' ? item : item?.name)).filter(Boolean);
      return cap(names.length > 0 ? `code with ${names.join(', ')}` : 'code in the sandbox');
    }
    case 'js_resolve':
    case 'py_resolve':
      return cap(firstText('package', 'name') || 'a package');
    case 'delegate_bot':
      return cap(firstText('brief') ? `work for ${firstText('bot') || 'a teammate'}` : 'work for a teammate');
    case 'delegate_parallel': {
      const count = Array.isArray(value.delegations) ? value.delegations.length : 0;
      return cap(count > 0 ? `work for ${count} teammates at once` : 'work for teammates at once');
    }
    case 'broadcast':
      return cap(firstText('message') || 'a message to every teammate');
    case 'message_bot':
      return cap(firstText('question') ? `a question for ${firstText('bot') || 'a teammate'}` : 'a question for a teammate');
    case 'spawn_subagent':
      return cap(firstText('task') || 'a subagent task');
    case 'team_status':
      return 'the teammate list';
    case 'recall_memory':
      return cap(firstText('query') || 'a memory lookup');
    case 'update_self':
      return cap(firstText('name', 'role') ? `own settings (${firstText('name', 'role')})` : 'own settings');
    case 'create_bot':
      return cap(firstText('name') ? `a new bot (${firstText('name')})` : 'a new bot');
    case 'create_skill':
    case 'revise_skill':
      return cap(firstText('name') ? `a skill (${firstText('name')})` : 'a skill file');
    case 'list_local_skills':
      return 'the skill list';
    case 'read_local_skill':
      return cap(firstText('name') || 'a skill');
    default: {
      const keys = Object.keys(value);
      return cap(keys.length === 0 ? `${tool} with no arguments` : `${tool} (${keys.slice(0, 4).join(', ')})`);
    }
  }
}

/**
 * The `approval.ask` request body the Kotlin host holds until a person answers.
 *
 * It carries what the card needs and nothing secret: the tool, its one-line summary, the bot and
 * the conversation. Arguments are deliberately not sent whole — a command can contain a token.
 */
export function approvalRequest({ requestId, botId, botName, conversationId, tool, args }) {
  return {
    requestId: String(requestId),
    ...(botId ? { botId: String(botId) } : {}),
    ...(botName ? { botName: String(botName) } : {}),
    ...(conversationId === undefined ? {} : { conversationId: Number(conversationId) }),
    tool: String(tool ?? 'tool'),
    kind: toolKind(tool),
    summary: summarizeCall(tool, args),
  };
}

/** A unique id for one request: the gate is per host, and the Kotlin side keys pending replies by it. */
export function newRequestId(sequence, now = Date.now()) {
  return `ap_${Math.floor(now).toString(36)}_${sequence}`;
}

/**
 * A conversation id as a number, or undefined when it is not one.
 *
 * Ids cross a JSON bridge and a storage layer that disagree about their type — the roster holds
 * integers, while a task's `conversationId` can arrive as the same number in a string. One
 * normaliser here keeps every consumer (`team`, `memory`, `autonomy`, the approval gate) agreeing
 * about whose conversation it is looking at.
 */
function conversationNumber(value) {
  const id = typeof value === 'number' ? value : Number(value);
  return Number.isInteger(id) ? id : undefined;
}

/** The bot a conversation belongs to, or undefined for an ordinary session (which runs at `full`). */
export function botForConversation(bots, conversationId) {
  const id = conversationNumber(conversationId);
  if (id === undefined) return undefined;
  // Either shape: a caller may hand the list, or the registry document it ships in.
  const rows = Array.isArray(bots) ? bots : Array.isArray(bots?.bots) ? bots.bots : [];
  return rows.find(bot => conversationNumber(bot.threadId) === id);
}
