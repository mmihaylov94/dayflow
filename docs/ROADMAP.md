# Roadmap

Versions describe delivery order, not dates. P0 means required for that release, P1 means useful but deferrable, and P2 means an optional future candidate. Later releases should be reviewed against actual use before implementation.

| Version | P0 scope | P1 scope |
| --- | --- | --- |
| v1 — Weekly essentials | Weekly navigation; task creation/editing/deletion; title, category, optional notes; six fixed categories (user-managed since v2 §3, D-99); completion/reopening; offline storage | None: keep the first release small |
| v1.1: Trial readiness | Implemented (D-32, D-37 to D-73): compact one-row week header; optional deadlines with due labels and ordering; inline due overview on the current week; daily/weekly recurrence; Inbox for tasks without a week; unfinished-task review and rescheduling; completion history; one local reminder per task; adaptive and themed launcher icon with the native splash (schema v4); Lists, an owner-approved addition before the trial (D-42 to D-48, schema v5): standalone Lists and reusable Checklist templates, "Schedule as task" linked to one planner task, and import of task titles; then a second owner-approved pre-trial change (D-49 to D-58, schema v6): a bottom bar, a relative week label, Checklist templates attached to tasks as per-task checklists that complete the task, week-bounded deadlines and compact rows. Trips were removed. A third change (D-59 to D-69, schema v8), designed in the interactive prototype: Inbox, Weekly and Profile tabs with a Profile page, a week picker on every week with locale ranges, task details, an editor with More and inline subtasks, a recoverable editor draft, and Choose days and undated repeats (task audit [2026-12-07-task-flows](https://github.com/mmihaylov94/dayflow/tree/fa2cb1dfca34626ac69db0d066b44aa349f39076/docs/tasks/2026-12-07-task-flows); API 26 in en-GB and a v6 device upgrade checked; follow-up F001 checked on API 36 in en-US, en-GB and bg-BG; not yet run: API 32 and en-GB on Android 16); a fourth change (D-70 to D-73, schema v9): week, month and subtask swipes, the Dayflow date calendar and removable editor subtasks with Undo (task audit [2026-12-08-planner-shortcuts](https://github.com/mmihaylov94/dayflow/tree/fa2cb1dfca34626ac69db0d066b44aa349f39076/docs/tasks/2026-12-08-planner-shortcuts)). The pre-Lists items were host-tested and checked on Android 8.0 and 16 emulators; Lists and navigation/checklist verification is in their task audits ([2026-12-06-lists-checklists](https://github.com/mmihaylov94/dayflow/tree/fa2cb1dfca34626ac69db0d066b44aa349f39076/docs/tasks/2026-12-06-lists-checklists), [2026-12-06-navigation-task-checklists](https://github.com/mmihaylov94/dayflow/tree/fa2cb1dfca34626ac69db0d066b44aa349f39076/docs/tasks/2026-12-06-navigation-task-checklists)). [TalkBack walkthrough passed on 2026-12-11](ANDROID_UI_VERIFICATION.md#talkback-walkthrough). Remaining: owner review of the default copy, limits and Lists UI defaults (P-31), the navigation and checklist defaults (P-33), the task-flow defaults (P-34), and the grandfathering and reminder-shift choices (task decisions C-1, C-4) | None committed |
| [v2 - Weekly planning and goals](V2_SPEC.md) | Planned day and time, Backlog, priorities and sorting, bounded repeats, task and subtask actions, collapsible overview, managed categories, search and filters, persistent visibility, measurable goals and manual backup/restore. [Five Claude tasks](V2_TASKS.md). Status: section 1 (planned day and time, Backlog, priorities and sorting, bounded repeats) is implemented (D-76 to D-90, schema v10), pending owner review of agent defaults; section 2 (task and subtask actions, completion choice, collapsible overview) is implemented on the feature branch (D-91 to D-98, schema v11), pending owner review of the P-39 defaults; section 3 (managed categories, search and filters, persistent visibility and collapse) is implemented on the feature branch (D-99 to D-108, schema v12), pending owner review of the P-42 defaults; sections 4 and 5 are not started | None committed |
| v3 - Further organization | To review after v2 | Projects beyond categories |
| v4 — Connected foundation | Account/authentication; NestJS and PostgreSQL; reliable offline-capable sync with conflict handling; local-data migration | None committed |
| v5 — MCP access | Authenticated task reading/search and creation/editing/completion; permissions and AI change history | Planning suggestions and progress summaries through an AI client |
| v6 — Web access | React client for existing planning features using the same account/backend | Keyboard shortcuts and bulk editing |
| v7 — Delegated work | Agent eligibility and acceptance criteria; claiming tasks; execution status/results; review and approval | Narrow Worca integration pilot, subject to capability verification |

The weekly view and basic manual movement between weeks already ship in v1. v1.1 (D-32) is the milestone after v1. The owner plans a one-week trial of Dayflow once v1.1 is complete, so the trial follows the milestone and is not part of it. v1.1 was delivered in five parts: the header, deadlines, due overview and recurrence (schema v2) first, then Inbox, review, history, reminders and the icon and splash (schema v3, then v4 for a reminder fix), then Lists (schema v5), an owner-approved addition before the trial (D-42). Then navigation, task checklists and week-bounded deadlines (schema v6, D-49 to D-58), and the task flows from the interactive prototype (schema v8, D-59 to D-69), then the planner, picker and subtask shortcuts (schema v9, D-70 to D-73). The separate Today view was removed from the roadmap; due tasks show inline in the weekly planner. In v2 the existing due date becomes Planned day (implemented, D-80), and tasks and subtasks gain Clone, Delete, Convert and reordering (implemented on the feature branch, D-91 to D-98). Weekly remains home. The new scope supersedes the earlier v2 and v3 allocation (D-75).

## Optional backlog

| Feature | Priority | Earliest consideration |
| --- | --- | --- |
| Dedicated shopping lists | Resolved | Delivered in v1.1 as Lists (D-42). Sharing, prices, budgeting, pantry inventory and automatic shopping schedules remain unscheduled |
| Android widgets and share-to-Dayflow | P2 | After v3 |
| Calendar integration and time blocking | P2 | After v4 |
| iPhone app | P1 | v6 or later, unless a concrete need moves it earlier |
| Dependencies and automatic scheduling | P2 | After v7 |
| Collaboration/shared projects | P2 | Unscheduled |

## Dependencies and guardrails

- MCP and web depend on the connected foundation; preserve that order.
- Agent execution depends on authenticated MCP access and explicit review semantics.
- The proposed Worca integration with tasks stored in Dayflow belongs to the v7 experiment.
- Keep shared mobile code portable from the beginning, but do not require iOS delivery for v1.
- Do not add later-release features to v1 as infrastructure prerequisites.
