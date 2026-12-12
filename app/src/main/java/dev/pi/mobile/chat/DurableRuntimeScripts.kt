package dev.pi.mobile.chat

import java.util.UUID
import org.json.JSONObject

/**
 * The JavaScript calls the Kotlin host makes into the durable runtime (`runtime/src/index.mjs`).
 *
 * Kept as pure builders so the exact scripts are unit-tested rather than assembled inline at
 * call sites. Each call is wrapped so a rejected promise surfaces as a host `error` event instead
 * of an unhandled rejection inside the WebView.
 *
 * Values go through `JSONObject`/`JSONObject.quote`, which produce valid JavaScript literals and
 * escape embedded quotes, so a workspace path can never break out of the call.
 */
object DurableRuntimeScripts {
  private fun guard(call: String): String =
    "$call.catch(e=>AndroidNative.postMessage(JSON.stringify({event:'error',message:String(e&&e.message||e)})))"

  /**
   * Start the runtime. [conversationId] asks it to resume the conversation the user was last reading
   * when there is one; the runtime opens it only while it still exists, so a stale id falls back to
   * the conversation it would have opened anyway rather than failing the launch. [botsRoot] is the
   * app-private directory every bot keeps its own folder under; without it a bot records no folder
   * instead of one the router would refuse.
   */
  fun init(
    workspace: String?,
    probeShell: Boolean = true,
    conversationId: Long? = null,
    botsRoot: String? = null,
    advancedTools: Boolean = true,
  ): String {
    val options = JSONObject().put("probeShell", probeShell).put("advancedTools", advancedTools)
    if (!workspace.isNullOrBlank()) options.put("workspace", workspace)
    if (!botsRoot.isNullOrBlank()) options.put("botsRoot", botsRoot)
    if (conversationId != null) options.put("conversationId", conversationId)
    return guard("window.PiNative.init($options)")
  }

  fun history(): String = guard("window.PiNative.history()")

  private fun guardedTurn(call: String, config: JSONObject): String {
    val context = JSONObject().put("event", "error").put("operation", "send")
    if (config.has("requestId")) context.put("requestId", config.optString("requestId"))
    if (config.has("conversationId")) context.put("conversationId", config.optLong("conversationId"))
    return "$call.catch(e=>AndroidNative.postMessage(JSON.stringify(Object.assign($context,{message:String(e&&e.message||e)}))))"
  }

  fun send(config: JSONObject): String = guardedTurn("window.PiNative.send($config)", config)

  /** Chat, image or classifier models of one provider (all providers when [provider] is blank). */
  fun models(provider: String?, type: String = "chat"): String {
    val query = JSONObject().put("type", type)
    if (!provider.isNullOrBlank()) query.put("provider", provider)
    return guard("window.PiNative.models($query)")
  }

  /** Models whose provider has complete auth configuration right now. */
  fun available(provider: String?, type: String = "chat"): String {
    val query = JSONObject().put("type", type)
    if (!provider.isNullOrBlank()) query.put("provider", provider)
    return guard("window.PiNative.available($query)")
  }

  /** Re-list models from the providers. `allowNetwork=false` is a cache-only pass. */
  fun refresh(provider: String?, allowNetwork: Boolean = true): String {
    val query = JSONObject().put("allowNetwork", allowNetwork)
    if (!provider.isNullOrBlank()) query.put("provider", provider)
    return guard("window.PiNative.refresh($query)")
  }

  /** Runs the provider's own sign-in flow; `type` is `api_key` or `oauth`. */
  fun login(config: JSONObject): String = guard("window.PiNative.login($config)")

  fun logout(provider: String): String = guard("window.PiNative.logout(${JSONObject().put("provider", provider)})")

  fun cancelLogin(): String = guard("window.PiNative.cancelLogin()")

  fun authState(): String = guard("window.PiNative.authState()")

  // ------------------------------------------------------------------ sessions
  //
  // Exactly the session operations the simplified app uses. Its ids are integers, so a numeric
  // string travels as a number and anything else travels as text, which the runtime rejects rather
  // than acting on the wrong conversation.

  /** Switch the host to another conversation; its history and event stream follow. */
  fun openSession(id: String): String =
    guard("window.PiNative.openSession(${JSONObject().put("conversationId", idArg(id))})")

  /** Create a fresh conversation and switch to it. */
  fun newSession(): String = guard("window.PiNative.newSession()")

  /** Admit input that starts the next run once the current answer lands. */
  fun followUp(text: String, conversationId: Long? = null, requestId: String = UUID.randomUUID().toString()): String {
    val config = JSONObject().put("text", text).put("requestId", requestId).put("trackTurn", true)
    if (conversationId != null) config.put("conversationId", conversationId)
    return guardedTurn("window.PiNative.followUp($config)", config)
  }

  /**
   * Re-read the app-owned command documents. The host reads them through the bridge itself, parses
   * them and returns the rows the pickers render — no path travels from here.
   */
  fun commands(): String = guard("window.PiNative.commands()")

  /** The persisted MCP server list and the live state of each one. */
  fun mcpState(): String = guard("window.PiNative.mcpState()")

  /** Configure a server. It is stored, not connected; connecting is a separate call. */
  fun mcpAdd(name: String, url: String): String =
    guard("window.PiNative.mcpAdd(${JSONObject().put("name", name).put("url", url)})")

  fun mcpRemove(id: String): String =
    guard("window.PiNative.mcpRemove(${JSONObject().put("id", id)})")

  /** Connect a server and install the tools it publishes; a failure is reported, never assumed away. */
  fun mcpConnect(id: String): String =
    guard("window.PiNative.mcpConnect(${JSONObject().put("id", id)})")

  fun mcpDisconnect(id: String): String =
    guard("window.PiNative.mcpDisconnect(${JSONObject().put("id", id)})")

  // ------------------------------------------------------------------ flows
  //
  // The flow layer the runtime already owns: what this build can run, running one, continuing a
  // paused one, reading a thread back, and listing the threads. A flow is data — an agent-authored
  // JSON spec under `<workspace>/.pi-flows` compiles into the SAME registry as the shipped flows —
  // and every operation answers with the frames `runtime/src/host.mjs` emits unchanged, so the
  // Kotlin consumer reads exactly the payloads the runtime's own tests pin.
  //
  // These five operations existed in the runtime but had no builder here, which made the whole
  // shipped flow layer unreachable from the app: nothing could evaluate `window.PiNative.flows()`.
  // The argument shapes below mirror what `host.mjs`'s flows block reads, field for field.

  /** The `flows` frame: every flow this build can run, with its entry, steps and state schema. */
  fun flows(): String = guard("window.PiNative.flows()")

  /**
   * Run a flow by the name it declares. [threadId] names the run so it can be read back or resumed —
   * the runtime chooses one when it is blank, and the chosen id comes back on the result. [input]
   * seeds the flow's declared state fields; [limits] overrides the flow's own step budget.
   */
  fun runFlow(flow: String, threadId: String? = null, input: JSONObject? = null, limits: JSONObject? = null): String {
    val config = JSONObject().put("flow", flow)
    if (!threadId.isNullOrBlank()) config.put("threadId", threadId.trim())
    if (input != null) config.put("input", input)
    if (limits != null) config.put("limits", limits)
    return guard("window.PiNative.runFlow($config)")
  }

  /**
   * Continue a paused flow: the steps it awaited re-run with [value] as their resume result. A `null`
   * [value] is omitted, which the runtime reads as "no value" rather than a literal JSON null.
   */
  fun resumeFlow(threadId: String, value: Any?, limits: JSONObject? = null): String {
    val config = JSONObject().put("threadId", threadId.trim())
    if (value != null) config.put("value", value)
    if (limits != null) config.put("limits", limits)
    return guard("window.PiNative.resumeFlow($config)")
  }

  /** One flow thread: its newest state, what it awaits, whether it failed, and its boundary history. */
  fun flowStatus(threadId: String, limit: Int? = null): String {
    val query = JSONObject().put("threadId", threadId.trim())
    if (limit != null) query.put("limit", limit)
    return guard("window.PiNative.flowStatus($query)")
  }

  /** Every known flow thread, newest boundary first; [limit] bounds how many are rendered. */
  fun flowThreads(limit: Int? = null): String {
    val query = JSONObject()
    if (limit != null) query.put("limit", limit)
    return guard("window.PiNative.flowThreads($query)")
  }

  /** A JSON number for a numeric id, text otherwise. */
  private fun idArg(id: String): Any = id.trim().toLongOrNull() ?: id.trim()

  // ------------------------------------------------------------------ bots
  //
  // A bot is an identity with a name, a job in plain words, a model, an approval policy and a folder
  // of its own. Its conversation is an ordinary durable one, so opening a bot is a session switch
  // the app already knows how to do — the registry that outlives the workspace is what is new, and
  // it is why these calls are not `session` calls.

  /** The `bots` frame: every active bot, newest first. */
  fun bots(): String = guard("window.PiNative.bots()")

  /**
   * Create a bot. The runtime makes its folder, opens its conversation and records it; the record
   * that comes back is the one the roster renders.
   */
  fun createBot(name: String, role: String, instructions: String, model: JSONObject?, approvalMode: String, isChiefOfStaff: Boolean = false): String {
    val config = JSONObject()
      .put("name", name.trim())
      .put("role", role.trim())
      .put("instructions", instructions.trim())
      .put("approvalMode", approvalMode)
      .put("isChiefOfStaff", isChiefOfStaff)
    if (model != null) config.put("model", model)
    return guard("window.PiNative.createBot($config)")
  }

  /** Change a bot. Fields the caller does not send are left alone by the runtime. */
  fun updateBot(config: JSONObject): String = guard("window.PiNative.updateBot($config)")

  /**
   * Open a bot: its conversation becomes the one on screen. The runtime creates a conversation when
   * the bot's recorded thread is not in this workspace's store, which is a normal first visit.
   */
  fun openBot(id: String): String = guard("window.PiNative.openBot(${JSONObject().put("id", id)})")

  /** The hidden roster: archived bots the person can bring back with one tap. */
  fun hiddenBots(): String = guard("window.PiNative.hiddenBots()")

  /** Archive one bot: off the roster, with its record, conversation and folder kept. */
  fun archiveBot(id: String): String = guard("window.PiNative.archiveBot(${JSONObject().put("id", id)})")

  /** Un-archive one bot. The same record, conversation and folder come back. */
  fun restoreBot(id: String): String = guard("window.PiNative.restoreBot(${JSONObject().put("id", id)})")

  // There is deliberately no builder for answering an approval card: the gate is awaiting the reply to
  // its OWN `approval.ask` bridge call, which the host releases with `window.nativeReply` when a person
  // taps (see [dev.pi.mobile.backend.NativeRuntimeHost.answerApproval]). A second entry point here would
  // be a second place for a card to be answered.

  fun abort(): String = guard("window.PiNative.abort()")

  fun close(): String = "window.PiNative.close()"
}
