# Roadmap

Versions describe delivery order, not dates. P0 means required for that release, P1 means useful but deferrable, and P2 means an optional future candidate. Later releases should be reviewed against actual use before implementation.

| Version | P0 scope | P1 scope |
| --- | --- | --- |
| v1 — Weekly essentials | Weekly navigation; task creation/editing/deletion; title, category, optional notes; six fixed categories; completion/reopening; offline storage | None: keep the first release small |
| v2 — Planning basics | Inbox for unassigned tasks; optional day assignment and Today view; unfinished-task review/rescheduling; dedicated completion history | Manual backup and restore |
| v3 — Organization and routines | User-managed categories; basic daily/weekly recurrence | Projects/lists beyond categories; task priorities; search and filters; one reminder per task |
| v4 — Connected foundation | Account/authentication; NestJS and PostgreSQL; reliable offline-capable sync with conflict handling; local-data migration | None committed |
| v5 — MCP access | Authenticated task reading/search and creation/editing/completion; permissions and AI change history | Planning suggestions and progress summaries through an AI client |
| v6 — Web access | React client for existing planning features using the same account/backend | Keyboard shortcuts and bulk editing |
| v7 — Delegated work | Agent eligibility and acceptance criteria; claiming tasks; execution status/results; review and approval | Narrow Worca integration pilot, subject to capability verification |

The weekly view and basic manual movement between weeks already ship in v1. v2 extends planning with unscheduled tasks and optional days; it does not replace the weekly experience.

## Optional backlog

| Feature | Priority | Earliest consideration |
| --- | --- | --- |
| Goals and measurable progress | P2 | After v3 |
| Dedicated shopping lists | P2 | After v3; try ordinary categorized tasks first |
| Android widgets and share-to-Dayflow | P2 | After v3 |
| Calendar integration and time blocking | P2 | After v4 |
| iPhone app | P1 | v6 or later, unless a concrete need moves it earlier |
| Dependencies and automatic scheduling | P2 | After v7 |
| Collaboration/shared projects | P2 | Unscheduled |

## Dependencies and guardrails

- MCP and web depend on the connected foundation; preserve that order.
- Agent execution depends on authenticated MCP access and explicit review semantics.
- Worca may help develop any release. Connecting it to tasks stored in Dayflow is a separate v7 experiment.
- Keep shared mobile code portable from the beginning, but do not require iOS delivery for v1.
- Do not add later-release features to v1 as infrastructure prerequisites.
