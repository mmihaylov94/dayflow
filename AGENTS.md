# Dayflow development guidance

## Source of truth

Read README.md, docs/PRODUCT_SPEC.md and docs/V1_SPEC.md before implementation. Consult docs/DECISIONS.md to distinguish confirmed scope from proposed defaults. The user's latest explicit direction takes precedence; update affected documentation when scope changes.

For Android UI/UX work, also read the relevant sections of [docs/DESIGN.md](docs/DESIGN.md). It defines the approved visual target, with implementation defaults identified separately. Check its implementation status: a planned redesign is not delivered behavior. Historical comparison previews are exploratory; the written guide and confirmed decisions govern the selected design.

## Scope

Build only the active release: v1, an offline Android weekly planner with fixed categories, plus milestone v1.1 ([roadmap](docs/ROADMAP.md), D-32, D-37 to D-48), which adds a compact week header, optional deadlines, an inline due overview, daily/weekly recurrence, an Inbox for tasks without a week, unfinished-task review with rescheduling, completion history, one local reminder per task, the launcher icon and native splash, and Lists (an owner-approved pre-trial addition, D-42 to D-48): standalone lists, shopping lists and checklists with reusable trips, scheduling a list item as one linked task, and importing task titles into a list. Do not add a daily planning or Today screen, account screens, networking, MCP, web, category management, agent execution, or list sharing, prices, budgeting, pantry inventory or automatic shopping schedules. Worca is development tooling, not an app runtime dependency.

## Architecture

- Keep shared UI and business logic free of Android-specific imports. The `checkSharedSources` build task rejects `android.*` and `dalvik.*` references in shared source sets. It does not catch `java.*` or Android-only `androidx` APIs, so review those too.
- Keep persistence behind a repository; screen code must not directly access database tables.
- Use stable task and category IDs. Do not persist category enum ordinals.
- Treat assigned weeks as calendar dates and audit timestamps as instants.
- Preserve user data through schema changes; do not use destructive migration as a normal upgrade strategy.
- Keep reminder scheduling, alarms, notifications and permissions in Android code (`composeApp/src/androidMain/.../reminder` and `androidApp`); shared code holds only the pure planning rules and the access contract.
- Introduce only abstractions and dependencies needed for the current behavior.

## Verification and documentation

Use docs/V1_SPEC.md acceptance criteria and docs/IMPLEMENTATION_PLAN.md verification guidance. Run relevant checks and report what actually ran, including limitations. Keep README setup instructions aligned with the real build. The Android app lives in `apps/mobile`; its verified build commands are in the README.

For PRs targeting `main`, [CI](docs/CI.md) checks the source head with the full mobile build, Room schema consistency, and workflow tooling tests/validation on Linux and Windows. The active `main` ruleset requires all three checks: preserve `Android checks`, `Workflow tooling checks (Linux)` and `Workflow tooling checks (Windows)`. Run on drafts and every new source commit; description/readiness changes do not trigger CI. Inspect results for the current PR head. If retargeting to `main` leaves checks missing, reopen the PR or push its next commit. Hosted CI does not replace required device/manual acceptance. Workflow files and required merge rules are separate settings.

Update scope, model and architecture documents alongside changes that affect them. Do not report proposed or unimplemented behavior as delivered. Keep this guide and CLAUDE.md consistent by maintaining shared guidance here.

## Development orchestration

Start explicitly requested full tasks with `/kordrun:task` or `/kordrun:bug` from the user-level Kordrun plugin, which reads the root `kordrun.config.json`; see [Claude workflows](docs/CLAUDE_WORKFLOW.md) for installation and the required version. The repository-local `/dayflow-*` skills and `tools/workflow/start-task.mjs` remain only to finish in-flight historical tasks. Project Claude settings install no hooks; lifecycle capture comes from the Kordrun plugin hook after a session is bound to its task (earlier events are not captured). A `kordrun.config.json` change is a workflow tooling change. Feature work uses independent planning, critique, implementation, test writing, review and documentation. Bug work confirms reproduction and root cause, preferably with a failing regression, before a short fix plan; it keeps independent implementation, testing, review and documentation without a routine feature-planning cycle. Start every new task with a fresh conversation and audit under `docs/tasks/`; preserve prompts, actual clarification answers, evidence, plans and decisions.

Follow the [execution protocol](docs/WORKFLOW_EXECUTION.md): resume role agents within a task, use compact delta handoffs, and overlap independent work with explicit ownership. Allow at most three active agents (two implementers maximum). Freeze non-audit writes for parallel checks, code review and read-only doc drafting; join results before fixes or doc application. Preserve every dispatch/resume and exact brief/result in the audit. Keep critique/review independent and existing diagnosis, verification and delivery gates. Use the [audit recorder](docs/WORKFLOW_AUDIT_RECORDS.md) for machine-timestamped dispatch/results and generated status; checkpoint at phase transitions, interruptions and delivery. Keep one exact prompt/result pair per call and link it from other records. Reuse scoped verification only after reviewing the manifest delta and environment; instruction changes are not automatically prose-only. Consolidate documentation feedback and apply an exact reviewed prose patch after readers join without another reasoning pass. Follow the protocol's bounded critique and unchanged-plan shortcut, select one justified verification route per stable snapshot, and explicitly reconcile delivery open items. UI tasks carry relevant design requirements through planning, implementation and visual review; tooling tasks do not load unrelated design context.

An explicit `--branch` reuses that branch or creates it if missing; without it, create a new feature branch or `bug/` branch for bug work. Never infer reuse from the current checkout. Use the workflow's launcher or runtime for branch checks (for historical tasks, extension entry uses `start-task.mjs --no-launch`). Resume existing tasks by record without changing their recorded branch. Respect each agent's configured model/effort and report known overrides. Bind the actual Claude session to the task before delegation and export the [agent audit](docs/AGENT_AUDIT.md) before delivery. Record observed tokens, timing and profiles with coverage limits; never infer cumulative usage from a final-request token count.

An explicit full workflow invocation authorizes its verified task-branch commit, push and PR to `main`, unless the task sets a narrower boundary. Reuse the branch's open PR and return it to draft before publishing new work; readiness requires checks for the updated head. Ordinary coding or review requests do not grant publication permission by themselves. Never merge automatically. Keep required checks tied to current content and the current PR head; report missing verification honestly. Worca remains historical development tooling, not an app dependency. Do not deploy or send unrelated external messages.
