# Dayflow development guidance

## Source of truth

Read README.md, docs/PRODUCT_SPEC.md and docs/V1_SPEC.md before implementation. Consult docs/DECISIONS.md to distinguish confirmed scope from proposed defaults. The user's latest explicit direction takes precedence; update affected documentation when scope changes.

For Android UI/UX work, also read the relevant sections of [docs/DESIGN.md](docs/DESIGN.md). Its "Current design reference" and the interactive prototype [docs/task-flow-prototype.html](docs/task-flow-prototype.html) are the design source for Android (D-59): use the prototype's phone canvas for layout, copy, states and interactions, and design changes there first. The rest of the guide is the earlier baseline and the implementation defaults, identified separately. Check its implementation status: a planned redesign is not delivered behavior. Historical comparison previews are exploratory; the written guide and confirmed decisions govern the selected design.

## Scope

Build only the active release: v1, an offline Android weekly planner, plus milestone v1.1 ([roadmap](docs/ROADMAP.md), D-32, D-37 to D-73), which adds a compact week header, optional deadlines, an inline due overview, daily/weekly recurrence, an Inbox (named Backlog since v2 section 1) for tasks without a week, unfinished-task review with rescheduling, completion history, one local reminder per task, the launcher icon and native splash, and Lists (an owner-approved pre-trial addition, D-42 to D-48): standalone Lists, Checklist templates used inside tasks, scheduling a list item as one linked task, and importing task titles into a list. A second owner-approved pre-trial change (D-49 to D-58) added a bottom bar, a relative week label, per-task checklists, week-bounded deadlines and compact rows. A third (D-59 to D-69, schema v8, designed in the interactive prototype) makes the bar Inbox, Weekly and Profile, with a Profile page whose Categories, Profile settings and Log out are disabled (no account screens); opens a month week picker from the date range on every week; adds task details; restructures the editor (More, inline subtasks, templates on create only); keeps a recoverable editor draft in local storage; and adds Daily, Once per week and Choose days repeats that need a week but not a deadline. A fourth (D-70 to D-73, schema v9, from the approved prototype) adds week, month and subtask swipe shortcuts, a Dayflow date calendar in place of the Material3 date picker, and removable editor subtasks with Undo kept in the recoverable draft. A fifth (D-76 to D-90, schema v10, from [V2_SPEC](docs/V2_SPEC.md) section 1, designed first in the prototype) replaces the deadline with an optional planned day and an optional time on it, renames Inbox to Backlog, adds High/Medium/Low priority, orders tasks by planned day, priority and time with unfinished before completed, hides invalid Today and Tomorrow shortcuts, and lets Daily, Once per week and Choose days end on a date or after N occurrences. A sixth (D-91 to D-98, schema v11, from [V2_SPEC](docs/V2_SPEC.md) section 2, designed first in the prototype) adds long-press Clone and Delete menus on task rows (Weekly, Backlog and the overview) and on saved-task subtasks, cloning into an unsaved editor, atomic Convert subtask to task, drag-handle subtask reordering with Move up and Move down, a "Complete open subtasks too?" choice on every manual completion path (revising D-53), and a fully collapsible Planned today overview with the standard row swipes and holds. A seventh (D-99 to D-108, schema v12, from [V2_SPEC](docs/V2_SPEC.md) section 3, designed first in the prototype) replaces the fixed categories with a stored, user-managed catalog (Profile → Categories: create, rename, reorder, delete with required reassignment; the six defaults are seeded once), adds offline Search over titles, notes and subtasks with category, priority, status, scheduling and planned-day filters, a stored Show completed toggle on Weekly and the Backlog, and category collapse stored by category ID and shared across weeks. Sections 4 and 5 of V2_SPEC (goals, backup and restore) stay excluded until their tasks. A time sends no notification; the reminder stays separate. Do not add a daily planning or Today screen, account screens, networking, MCP, web, agent execution, or list sharing, prices, budgeting, pantry inventory or automatic shopping schedules.

## Architecture

- Keep shared UI and business logic free of Android-specific imports. The `checkSharedSources` build task rejects `android.*` and `dalvik.*` references in shared source sets. It does not catch `java.*` or Android-only `androidx` APIs, so review those too.
- Keep persistence behind a repository; screen code must not directly access database tables.
- Use stable task and category IDs. Do not persist category enum ordinals.
- Treat assigned weeks as calendar dates and audit timestamps as instants.
- Preserve user data through schema changes; do not use destructive migration as a normal upgrade strategy.
- Keep reminder scheduling, alarms, notifications and permissions in Android code (`composeApp/src/androidMain/.../reminder` and `androidApp`); shared code holds only the pure planning rules and the access contract.
- Format week ranges only through `WeekRangeFormat` (an Android ICU implementation supplied once by `App`, with no English fallback in production), and keep the recoverable editor draft behind `EditorDraftStore` (D-62, D-66).
- Introduce only abstractions and dependencies needed for the current behavior.

## Verification and documentation

Use docs/V1_SPEC.md acceptance criteria and docs/IMPLEMENTATION_PLAN.md verification guidance. Run relevant checks and report what actually ran, including limitations. Keep README setup instructions aligned with the real build. The Android app lives in `apps/mobile`; its verified build commands are in the README.

Pull requests targeting `main` require **Android checks** on the current source commit. The build and Room schema check run on draft PRs and every new source commit. Exercise UI changes on an emulator or authorized device using the [Android UI verification procedure](docs/ANDROID_UI_VERIFICATION.md). See the [CI guide](docs/CI.md).

Update scope, model and architecture documents alongside changes that affect them. Report what actually ran and distinguish planned behavior from delivered features.

## Development tasks

Use the user-level Kordrun plugin for all full tasks. Start features with `/kordrun:task`, bugs with `/kordrun:bug` and review corrections with `/kordrun:follow-up` for the existing task. The plugin reads [kordrun.config.json](kordrun.config.json). The [Kordrun guide](https://github.com/mmihaylov94/kordrun/blob/main/docs/USER_WORKFLOWS.md) covers installation and operation.

An explicit full workflow invocation authorizes its verified task-branch commit, push and PR to `main` unless the task sets a narrower boundary. Ordinary coding or review requests require separate authorization to publish. Merge only with explicit user approval.
