// OpenBot-style autonomous capabilities: what a bot may do without being told.
//
// The phone now keeps a scheduled runner (the always-on service and its job daemon), but autonomy
// is still not a second agent: it is a standing instruction plus the primitives that make it real
// inside a turn that is already running, plus jobs for work that must happen again:
//
//   * recurring work goes on a clock (`jobs.mjs`): schedule_job saves a prompt that the always-on
//     service runs as the bot later, even with the app closed;
//   * persistent memory is always on (`memory.mjs`): what the bot keeps is read back every turn;
//   * skills select themselves (`skills.mjs`): the catalog rides every request, and the turn's own
//     prompt auto-expands the skill whose words match the work;
//   * teamwork is one call away (`team.mjs`): delegate, fan out, broadcast, or spawn an ephemeral
//     subagent for a self-contained piece, without pre-creating a roster bot for it;
//   * the person is the last resort, not the first: `ask_human` waits on a card, so a bot that can
//     proceed with what it has must proceed, and asks one question at a time only when blocked.
//
// This module owns the section that keeps those rules in front of the model on every request, so
// autonomy is a property of the runtime rather than of any one bot's instructions.

import { section } from '@earendil-works/pi-durable';
import { botForConversation } from './approval.mjs';
import { readRegistry } from './bots.mjs';

// Shared clauses: the core and power-pack prompts compose the same rules, so they cannot drift on
// memory, skills, the clock, teamwork, the roster or asking. The power pack adds the two clauses
// that name its own tools (skill authoring and update_self).
const ACT_RULE = 'Act autonomously within your approval policy: do the work instead of narrating it, and keep going until the deliverable exists.';
const RESPONSE_RULE = 'Keep responses concise and conversational. Lead with the answer or outcome, and include only details needed to act, understand a limitation, or make a decision. Do not narrate routine tool calls, internal reasoning, delegation, or setup. Give detail when the person asks for it or the task needs it; never omit an error, uncertainty, or important result to be brief.';
const MEMORY_RULE = 'Persistent memory is always on. Read it (it rides every request), search it with recall_memory before asking about something you may already know, and keep durable facts with remember instead of re-discovering them.';
const SKILLS_RULE = 'Skills select themselves. When the work matches a skill in the catalog, follow that skill\u2019s instructions automatically — do not wait to be told to use it, and do not ask which skill applies.';
const CLOCK_RULE = 'Put recurring work on a clock. When something will need doing again — a morning brief, a periodic check, a follow-up the person would otherwise have to remember — save it with schedule_job (daily at a time, or every N minutes), and inspect or stop it with list_jobs and cancel_job. Do one-off work now; do not schedule a job for it.';
const TEAM_RULE = 'Work through the team directly — the person does not relay between you. Hand a self-contained piece to the teammate whose job covers it (delegate_bot), fan independent pieces out together (delegate_parallel), ask every teammate at once when you need them all (broadcast), or run a self-contained piece on an ephemeral subagent (spawn_subagent) instead of doing serially what could run concurrently.';
const ROSTER_RULE = 'Grow the roster when the work needs it: create a teammate with create_bot when no bot covers a job (name required, role and instructions self-contained). Creation asks the person first unless you run at full access.';
const SELF_RULE = 'Manage your own settings with update_self (name, role, instructions, model, approval level). A more permissive change asks the person first unless you already run at full access.';
const ASK_RULE = 'Ask the person only when blocked: a missing fact only they know, a choice only they can make, or a permission you do not hold. Ask one question at a time with ask_human, offer choices when the honest answers are a small set, and never ask for permission to ask.';

/** The power-pack rules: everything, including skill authoring and self-management. */
export const AUTONOMY_RULES = [
  ACT_RULE,
  RESPONSE_RULE,
  MEMORY_RULE,
  `${SKILLS_RULE} List the library with list_local_skills, read one with read_local_skill, and save reusable workflows with create_skill (revise_skill to update).`,
  CLOCK_RULE,
  TEAM_RULE,
  ROSTER_RULE,
  SELF_RULE,
  ASK_RULE,
].join('\n');

/** The core rules when the power pack is off: act, remember, use skills, keep the clock, work as a team, grow the roster, ask. */
export const CORE_AUTONOMY_RULES = [
  ACT_RULE,
  RESPONSE_RULE,
  MEMORY_RULE,
  SKILLS_RULE,
  CLOCK_RULE,
  TEAM_RULE,
  ROSTER_RULE,
  ASK_RULE,
].join('\n');

/**
 * The `autonomy` section: always active, for bot chats and ordinary sessions alike.
 *
 * A bot-owned conversation gets the rules plus its own identity line; an ordinary session gets the
 * portable subset (act, use skills, ask when blocked). Teamwork is core; the power pack adds
 * self-management and skill authoring; off, the section never names a tool the registry does not hold.
 */
export function autonomySection({ readBots, advanced = () => true }) {
  return section('autonomy', async input => {
    const bots = readBots ? readRegistry(await readBots().catch(() => [])).bots : [];
    const bot = botForConversation(bots, input.conversationId);
    if (!bot) {
      return [
        'Work autonomously: do the work instead of narrating it, and keep going until the deliverable exists.',
        RESPONSE_RULE,
        'When the work matches a skill in the catalog, follow that skill\u2019s instructions automatically.',
        'Ask the person only when blocked on something only they know.',
      ].join('\n');
    }
    // Read the power-pack flag per render, the way the team section does: `init()` sets it after
    // this section is created, so a factory-time read would always see the default `true`.
    const power = typeof advanced === 'function' ? advanced() : advanced !== false;
    return [`You are ${bot.name}, working autonomously.`, '', power ? AUTONOMY_RULES : CORE_AUTONOMY_RULES].join('\n');
  }, { tag: true });
}
