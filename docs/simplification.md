# The Simplification Audit

A three-step pass over the whole application: first principles, Pareto, second-order.

**Verdict up front:** pi-bot is visually one of the simplest apps in its class and
conceptually one of the busiest. The last release simplified the pixels. The remaining
complexity is the product model, the tool surface, and the number of places a piece of work
can live. Another design pass will not fix it. Subtraction will.

**Implementation status.** The first pass is in the tree:

- Two screens: Team and Agent. The Chat tab and the global Jobs screen are gone.
- A schedule belongs to its teammate: the next run is a band on the timeline, and About → Jobs
  lists, adds, edits and runs every schedule that teammate owns.
- New bots default to `auto` (reads and edits free; execution and the network ask), not `full`.
- The empty roster is onboarding: no model → choose one; model chosen → create the first teammate.
- The bot dialog on create asks only for a name and a job; instructions and approval are on About.
- The core registry is files, shell, fetch, one browser, search, memory, questions, the clock and
  direct bot-to-bot teamwork. Sandboxes, flows, MCP, Lightpanda, self-management and skill authoring
  are one Settings → Advanced switch, off by default; the runtime uninstalls the pack and the prompt
  sections render a core version that never names a missing tool.
- Removed completely, not just hidden: the session drawer/list, tree, usage and queue projections,
  export, the queue/context panels, the teammate switcher, archive/hide, image/classifier
  operations, the model visibility checklist, and the Workspace subtree's extra entries. The
  runtime still emits those frames on old paths; the client ignores them without logging noise.
- Kept deliberately: the approval gate and question card, the transcript, one runtime, path
  checks, the credential vault, schedule/doze handling and notification approvals — these are the
  trust layer, not the 80%.

What the audit is based on:

- **3 top-level screens** — Team, Chat, Jobs ([HomeNav.kt](../app/src/main/java/dev/pi/mobile/HomeNav.kt)).
- **9 settings sheets** plus roughly a dozen dialogs and panels
  ([SettingsUi.kt](../app/src/main/java/dev/pi/mobile/chat/SettingsUi.kt)).
- **~50 fixed model-facing tools**, all installed by default, plus every MCP tool
  ([host.mjs](../runtime/src/host.mjs)).
- **Two browser engines, two code sandboxes, flows, templates, MCP, team orchestration,
  jobs, memory and skills** — about 12.6k lines of runtime and 10k lines of chat UI.
- **250 strings**, 225 source files.
- The architecture document still says background execution is not implemented
  ([architecture.md](architecture.md)) while the README sells jobs that run with the screen
  off. The app's own story has drifted.

That last point is the tell: the product has accumulated layers faster than its story.

---

## 1. First Principles — strip the noise

Remove the labels: bot, team, Chief of Staff, session, job, skill, flow, MCP. What is left?

A person hands a machine a piece of work in ordinary language. The machine does it with the
phone's files and network. The person is not watching. Later, the person sees what happened
and can stop or correct it. The machine remembers next time. It can be told to do it again on
a clock.

That is the application. Everything else is either a way to do that, or a way to avoid doing
that.

### The five truths

1. **The turn is the atom.** A bot, a session, a job and a delegation are all containers for
   turns. Today the UI exposes three of those containers as three separate places, so the
   person has to know which container they are in.
2. **The phone is hostile territory.** Background execution is borrowed from the OS, not
   owned. "Always on" is a best-effort claim, never a server SLA.
3. **The model is rented.** Provider connection is not a settings row; it is the front door.
   A person with no model has an empty app.
4. **Trust is the product.** An agent that acts is only usable if the person can see what it
   did, stop it, and approve the dangerous parts. The transcript and the approval card are
   not chrome.
5. **Memory is a folder.** The app already gets this right. Protect it; do not turn it into a
   feature with a dashboard.

### Rebuild from scratch

- One record: **Agent**.
- One stream: the agent's **timeline** — typed turns, scheduled runs, approvals, outcomes.
- One action: **send now, or schedule**.
- One gate: the **approval**.
- One place for depth: **Advanced**.

The target is **two screens, not three**:

- **Team** — the agents, attention-first.
- **Agent** — one agent's timeline, next run, composer, and a small "about" affordance.

Jobs stop being a place. A job becomes a property of an agent — "Every day at 07:00" — shown
as a chip and as entries in the timeline. Chat stops being a tab. The Chat tab currently
reopens whatever was last open
([MainActivity.kt](../app/src/main/java/dev/pi/mobile/MainActivity.kt)), which is a second
door to the same room. Remove it.

This is not a UI trick. It collapses three state machines (screen, job dialog, session list)
into one hierarchy: **agent → work → turn**.

### The "best practices" to ignore

- **"More integrations = more capable."** On a phone every tool is a token cost and a
  wrong-tool opportunity.
- **"Multi-agent orchestration is the frontier."** On a phone it is latency, cost and a
  debugging surface. The person can be the orchestrator.
- **"Chat is the product."** Chat is the log. The clock is the product.
- **"Settings should expose power."** Power belongs behind Advanced. Onboarding does not.
- **"Always-on is a feature."** It is a promise with a notification and a battery cost. Make
  it honest.
- **"Another design pass will fix it."** The design system is already the strongest part of
  the app. The remaining noise is conceptual.

---

## 2. Pareto — find the leverage

### The vital 20% — eight things

1. **Connect a provider, pick a model.** This is onboarding, not settings.
2. **The turn loop** — send, stream, stop, retry.
3. **Hands** — one folder, read/write/edit, one shell.
4. **One web path** — fetch, search, one browser.
5. **The approval gate** and the question card.
6. **Memory** — `NOTES.md` plus `MEMORY.md`.
7. **The clock** — schedule, survive app close, honest last/next run.
8. **The transcript** — durable, resumable, honest.

Everything else is a multiplier on these, or a distraction. If any of the eight is weak, the
others do not save it.

### The trivial 80% — explicitly not on the critical path

The team's org chart is deliberately *not* here: CoS, `delegate_bot`, `delegate_parallel`,
`broadcast`, `spawn_subagent`, `team_status` and roster growth with `create_bot` are core, because
teammates route work between themselves and grow the team instead of using the person as a
middleman.

- **Self-modification:** `update_self`.
- **Skill authoring:** `create_skill`, `revise_skill`, `list_local_skills`,
  `read_local_skill`. Keep automatic use of a shipped catalog; drop authoring from the core.
- **Flows and templates:** `list_flows`, `run_flow`, `resume_flow`, `flow_status`.
- **Code sandboxes:** `js_search`/`js_info`/`js_resolve`/`js_run`, `py_resolve`/`py_run`,
  `run_script`, `sandbox_capabilities`.
- **The second browser:** `web_read`, `web_run`, `web_status` (Lightpanda).
- **MCP servers.**
- **Image and classifier operations.**
- **Model visibility:** hide-all, per-provider edit checklists, picker search, manual refresh.
- **Context usage, pending queue, compact/reset, export.**
- **Workspace modes beyond app-private:** external, mirror, SAF, all-files access.
- **Archive/restore and hidden bots.**
- **Notification approvals** — keep the in-app card.
- **Cost and usage dashboards.**
- **More localization, theming and animation.**

"Trivial" does not mean "delete tomorrow." It means **not in the default prompt, not on the
first screen, not on the roadmap.** Some of it is genuinely useful to a power user. Put it in
one Advanced pack, off by default, and stop paying for it on every turn.

### The biggest single lever: the tool surface

Fifty fixed tools are installed by default, plus every MCP tool. Each one is a description in
the prompt and a choice the model can get wrong. The app does not have a capability problem;
it has a **selection** problem.

Collapse verbs before deleting capabilities:

- **One browser interface**, engine behind it. WebView first, Lightpanda as a fallback. The
  model should never choose an engine.
- **One web search**, with a `fresh` flag. Providers behind it. This is mostly true already.
- **One code runner** — `shell` and `run_code` — mechanism behind it. The model should not
  choose a language sandbox.
- **One memory surface** — `remember` and `recall` as one tool.
- **One schedule surface** — `schedule`, `list`, `cancel` as one tool.

That alone can take ~50 tools to ~15 without losing a capability. Then put the rest behind
Advanced.

**Measure before cutting:** which tools are actually called, which fail, which MORE rows are
opened, where onboarding drops off, and the job success rate. Cut by usage and failure, not
by taste.

---

## 3. Second-Order Thinking — stress-test

### First-order benefits

- 3 screens → 2; ~20 surfaces → ~6.
- ~50 tools → ~15, or 8 core capabilities.
- One place to answer "what is my agent doing?"
- Onboarding becomes the first screen, not a scavenger hunt.
- Shorter prompts, faster first token, fewer wrong-tool calls.
- Less code, fewer states, fewer tests, fewer ways for the two halves to disagree.

### Second-order risks

1. **Capability regression.** Remove the browser and sandboxes, and the app becomes a generic chat
   client with a cron and a team. Mitigation: an Advanced pack, not deletion; make the core
   excellent.
2. **Onboarding bottleneck.** Hiding settings does not remove OAuth and key complexity, it
   moves the failure to first run. Mitigation: model connection is step one, with a fallback
   and an honest "no model" state.
3. **Lost global visibility.** Merging jobs into agents removes the "is anything running?"
   answer. Mitigation: one "Needs you" inbox and a roster dot. The existing status chips are
   already the right primitive.
4. **Context bloat.** A unified timeline of job runs can flood the context. Mitigation: job
   runs are summarized cards, expanded on demand; per-job threads with shared memory, not one
   giant thread.
5. **Serialization.** One agent, many jobs, one turn at a time: a slow turn blocks the
   schedule. Parallel delegation was the escape valve. Mitigation: per-agent queue, hard
   timeouts, skip-with-reason.
6. **Hidden coupling.** Jobs depend on approvals; memory depends on folders; the transcript
   depends on one runtime. Removing UI does not remove coupling, and deleting code can break
   resume. Mitigation: keep the seams, remove the surfaces.
7. **Data orphans.** `.pi-flows`, `.pi-js`, `.pi-py`, `.pi-skills`, MCP config. Mitigation:
   read-only compatibility or export; never delete user files.
8. **Trust erosion.** Fewer controls can feel like less control. Mitigation: keep the gate,
   show every tool call, make "always allow" per-tool rather than per-bot.
9. **The platform is still the bottleneck.** Doze, OEM killers, exact-alarm permission and
   battery exemption. A simpler app still misses runs. Mitigation: "last attempt / next
   attempt" honesty, a battery guide, a "run now" path. Do not promise exact time.
10. **Model dependency.** One default model is one outage, one price change, one deprecation.
    Mitigation: a visible fallback and a spend cap.

### Third-order effects

- **A simpler app is easier to copy.** The moat moves from feature count to reliability,
  memory and outcomes. That is a better moat, but it requires instrumentation and trust.
- **Fewer features means less usage signal.** You may cut something load-bearing. Measure
  first, and keep an Advanced path.
- **Fewer tools changes model behaviour** in non-obvious ways: it may overuse the shell, or
  hallucinate a tool. Tool descriptions are behaviour. Changes need evals, not vibes.
- **Keep the team metaphor honest.** Orchestration is core: teammates message and delegate to each
  other directly, and can add a teammate with `create_bot` when a job has no owner, so the roster
  really is a team rather than a list of independent specialists the person routes by hand. That
  was an explicit decision, not an accident of the old core prompt.
- **The persistent notification is a retention tax.** If jobs are the moat, the notification
  must earn its place: next run, outcome, stop. Otherwise move to periodic work and accept
  lateness.
- **If the core becomes too thin,** the app is a thin client over a rented model. The
  defensible assets are local files, memory, schedule and trust. Invest there.

### The failure mode to avoid: false simplicity

A minimal UI over a 50-tool runtime does not simplify the product; it hides it. The person
cannot predict what the agent will do, so they either over-approve or stop using it. The
simplification must reduce what the agent can do **by default**, not just what the screen
shows.

---

## 4. The target, side by side

| Today | Simplified |
|---|---|
| Team / Chat / Jobs | **Team / Agent** (done) |
| Jobs screen, home band, MORE entry | **"Next run" band + About → Jobs** (done) |
| Chat tab reopens the last bot | **The agent row opens the agent** (done) |
| MORE: 9 chat actions, 4 home actions | **3 each** (done) |
| Settings index + 9 sheets | **Model, Effort, Stay on, Advanced** (done) |
| 3 approval modes, default `full` | **3 modes, default `edits, not shell`** (done) |
| ~50 tools + MCP by default | **8 capabilities + bot-to-bot teamwork; Advanced pack off** (done) |
| Bot dialog: name, role, instructions, approval, CoS | **Name + job on create** (done) |
| 250 strings, ~20 surfaces | fewer surfaces, deeper core |

The bot dialog is a good example. It asks for a name, a role, instructions, an approval level
and a Chief of Staff flag
([BotSurface.kt](../app/src/main/java/dev/pi/mobile/chat/BotSurface.kt)). A person creating a
first teammate knows one thing: what they want it to do. Ask that. Put the rest on the agent's
About page.

---

## 5. What not to simplify

The trust layer is already defined in [the five truths](#the-five-truths) and [the vital 20%](#the-vital-20--eight-things). Simplifying it is how you get a disaster, not a product.

---

## 6. Sequence

**Phase 0 — Measure (1–2 weeks).** Setup completion, first successful turn, job success,
tool usage and failure, MORE taps, drop-off.

**Phase 1 — Collapse the places.** Merge Chat and Jobs into Agent. Remove the Chat tab and
the Jobs screen. Trim MORE. Make the roster the only home.

**Phase 2 — Fix the front door.** Model connect first. Create one agent by default. Default
approval to `edits, not shell`. A clear no-model state.

**Phase 3 — Collapse the tool surface.** One browser, one search, one runner, one memory, one
schedule. Eight core capabilities. Advanced pack. Prompt evals.

**Phase 4 — Delete and migrate.** Remove dead UI and tools. Keep data readable. Deepen tests
on the core eight.

Guardrails: no user data deletion; Advanced preserves power; one runtime; job success and
crash-free rate are the scoreboard.

---

## 7. One sentence

**One teammate, one timeline, one clock.**

If a screen, a tool or a setting cannot be explained by that sentence, it is the 80%.
