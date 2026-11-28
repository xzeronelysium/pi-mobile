// The approval gate: one async hook between the model asking for a tool and the tool running.
//
// WHY A HOOK AND NOT A SECOND TOOL
// Pi Durable's tool task calls `beforeTool` before a call is dispatched and honours a `block` with a
// message the model reads as the result. That is the only seam that sees every tool — the app's own
// `shell`, the upstream `write`/`edit`, the sandboxes, the flows, and any MCP server's tools — so a
// policy installed here cannot be bypassed by naming a tool the gate does not know: an unknown tool
// is `unknown`, which the two safer levels ask about.
//
// HOW A RUN PAUSES
// `beforeTool` is async, so the gate can await the person. `approval.ask` is a bridge call the Kotlin
// host HOLDS (the same mechanism the sign-in prompts use: the reply is evaluated later, from the UI
// thread), so the tool round is genuinely paused rather than polled, and the durable run is still on
// its own line. Two things release it: a tap, or the timeout below — a phone left in a pocket must
// not keep a run open forever, so a stale card becomes a refusal rather than a hang.

import {
  APPROVAL_TIMEOUT_MS,
  DEFAULT_APPROVAL_MODE,
  approvalRequest,
  botForConversation,
  isAllowed,
  newRequestId,
} from '../approval.mjs';
import { message } from './util.mjs';

export function createApprovalGate({ bridge, read, rememberTool, markWaiting }) {
  let sequence = 0;

  /** The answer to one request, or a refusal when the bridge fails or nobody answers in time. */
  const ask = async request => {
    let timer;
    const timeout = new Promise(resolve => {
      timer = setTimeout(() => resolve({ approved: false, timedOut: true }), APPROVAL_TIMEOUT_MS);
      // A pending timer must not keep the WebView's event loop alive after the run ends.
      if (typeof timer?.unref === 'function') timer.unref();
    });
    try {
      return await Promise.race([
        bridge.call('approval.ask', request).catch(error => ({ approved: false, reason: message(error) })),
        timeout,
      ]);
    } finally {
      clearTimeout(timer);
    }
  };

  const beforeTool = async (call, api) => {
    const tool = typeof call?.name === 'string' ? call.name : 'tool';
    // The policy is the bot's, read now: a person may have changed the level while the run was
    // going, and the next tool call is the first moment that change can matter.
    const registry = await read().catch(() => ({ bots: [] }));
    const bot = botForConversation(registry.bots, api.conversationId);
    const mode = bot?.approvalMode ?? DEFAULT_APPROVAL_MODE;
    if (isAllowed(mode, tool)) return undefined;
    if (Array.isArray(bot?.alwaysAllow) && bot.alwaysAllow.includes(tool)) return undefined;

    const request = approvalRequest({
      requestId: newRequestId((sequence += 1)),
      botId: bot?.id,
      botName: bot?.name,
      conversationId: api.conversationId,
      tool,
      args: call?.arguments,
    });
    // The card is announced before the call is held, so the UI can render it while the run is paused.
    bridge.emit({ type: 'approval.ask', value: request });
    // A held card is the roster's waiting-on-you state: the run is open and a person is the next step.
    if (markWaiting) markWaiting(api.conversationId, true);
    const answer = await ask(request);
    if (markWaiting) markWaiting(api.conversationId, false);

    if (answer?.approved !== true) {
      bridge.emit({ type: 'approval.settled', requestId: request.requestId, approved: false });
      const why = answer?.timedOut === true
        ? 'nobody answered in time'
        : typeof answer?.reason === 'string' && answer.reason
          ? answer.reason
          : 'the call was denied';
      return { block: `${tool} was not run: ${why}.\n\nAsk the person for permission, or choose a different approach.` };
    }
    // "Always allow" is remembered on the bot, which is the only thing that outlives this turn.
    if (answer.always === true && bot?.id) {
      await rememberTool(bot.id, tool).catch(error => {
        bridge.emit({ type: 'error', operation: 'approval.remember', message: message(error) });
      });
    }
    bridge.emit({ type: 'approval.settled', requestId: request.requestId, approved: true });
    return undefined;
  };

  return { beforeTool };
}
