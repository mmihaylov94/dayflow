# Dayflow

Read and follow [AGENTS.md](AGENTS.md) for shared project guidance, scope, architecture and verification rules.

Start with [README.md](README.md) for documentation links. A minimal Android app scaffold exists in `apps/mobile`; build commands are in the README. The weekly planner UI (week navigation, grouped list, task editor, completion, task deletion and swipe actions) is implemented. So is milestone v1.1: compact header, deadlines, due overview and recurrence (schema v2) and, in the trial-readiness task, Inbox, review and rescheduling, completion history, one local reminder per task, and the launcher icon and native splash (schema v4). Host tests and emulator checks on Android 8.0 and 16 are recorded in the task audit; time-zone, DST and notification-denial behaviour is host-tested only, and spoken TalkBack is outstanding. Lists (standalone lists, shopping lists and checklists with reusable trips, scheduling an item as a task and importing task titles; schema v5) were added as an owner-approved pre-trial change (D-42 to D-48). Their verification is in the task audit, and their UI layout is an implementation default pending owner review (P-31). There is still no daily planning or Today screen, networking or accounts, and no list sharing, prices, budgeting, pantry inventory or automatic shopping schedules. Development orchestration is repository-local; the app has no dependency on Claude or Worca.

For Android UI/UX work, use the [design guide](docs/DESIGN.md) alongside the functional specification, following AGENTS.md. The approved redesign is implemented (device acceptance and outstanding checks are recorded in the task audit); the exploratory comparison is not the final layout.

For full development tasks, use the [Claude workflows](docs/CLAUDE_WORKFLOW.md): `/dayflow-task` for features or `/dayflow-bug` for diagnosis-first bug fixes. Start in a fresh extension conversation or through `node tools/workflow/start-task.mjs`. Supply `--branch <name>` to reuse a branch; omit it for a new one. Bug work uses `bug/` branches. Resume an existing task from its `docs/tasks/` record.

Follow the [execution protocol](docs/WORKFLOW_EXECUTION.md) to reuse same-task agents by their returned IDs, dispatch independent work in parallel, and send compact handoffs while retaining every prompt/result. Use new instances for new tasks and keep independent reviewers separate. The protocol bounds critique, avoids unchanged finalization and duplicate verification, routes UI tasks through the design guide, and reconciles open items at delivery.

Use the [audit recorder](docs/WORKFLOW_AUDIT_RECORDS.md) for timestamped records and generated status. Keep exact handoffs/results once, checkpoint at meaningful transitions, and compare content manifests before reusing prior checks. Workflow instructions and environment changes still need appropriate verification.

The seven `dayflow-*` agents have role-specific model/effort profiles. The task, bug, audit, test, commit, CI and UI-review skills are in `.claude/`. The coordinator keeps your selected model and effort. Do not substitute global skills with another project's branch or test rules.

The [CI guide](docs/CI.md) describes the required Android and Linux/Windows workflow tooling checks, triggers and report artifacts. Follow AGENTS.md for CI verification and manual acceptance boundaries.

Follow the [agent audit guide](docs/AGENT_AUDIT.md) to enable token capture, bind the actual session and export measurements. `/dayflow-audit --all` compares local capture; `--saved` compares saved task snapshots. Do not invent missing history or equate stopped agents with accepted work.
