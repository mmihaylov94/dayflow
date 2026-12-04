# Decision log

Updated 2026-12-03. Confirmed decisions come from the project discussion. Proposed defaults are documentation recommendations and have not been separately approved.

## Confirmed

| ID | Decision | Reason |
| --- | --- | --- |
| D-01 | Weekly planning is the main experience. | Only a minority of tasks are day-specific. |
| D-02 | v1 requires title, category and optional notes. | Keep capture and organization small and useful. |
| D-03 | Use the six named fixed categories in v1. | Categorization is essential; category management can follow later. |
| D-04 | Support completion/reopening, task editing/deletion and weekly navigation. | Complete the basic weekly task workflow. |
| D-05 | Store v1 data offline on Android without an account. | Avoid connected-system scope in the first release. |
| D-06 | Keep day prefixes as ordinary text in v1. | No dedicated daily scheduling feature is needed yet. |
| D-07 | Defer original daily-planner features and backup/restore to v2. | Retain the roadmap while starting smaller. |
| D-08 | Use Kotlin Multiplatform / Compose Multiplatform, initially Android only. | Retain a path to future iPhone delivery. |
| D-09 | Retain NestJS/TypeScript, PostgreSQL, MCP and React for later releases. | Support connected and AI-assisted workflows later. |
| D-10 | Treat Worca development orchestration separately from app integration. | The development experiment must not expand the v1 product. |
| D-11 | Title maximum 200 and notes maximum 10,000 Unicode code points, inclusive (was P-04). The title is counted after trimming outer whitespace; nonblank notes are counted as stored; blank notes are absent. Validation lives in shared code. | Simple, consistent limits enforced in one place. A visible symbol can be several code points (a family emoji counts 7), so a future UI counter must reuse the shared count. |
| D-12 | Titles keep internal whitespace, including line breaks and tabs; only outer whitespace is trimmed. | Pasted titles stay as entered; no hidden rewriting. |
| D-13 | Weeks run Monday–Sunday. The current week comes from the device's local date, through an injected clock and timezone (was P-01). | Predictable week boundaries and deterministic tests. |
| D-14 | The assigned week is a calendar date: its Monday, stored as ISO-8601 text (`yyyy-MM-dd`). Changing the timezone or clock never moves a task. Every v1 task has a week; unscheduled tasks are outside v1. There is no automatic rollover. | A task stays where the user put it, regardless of travel or clock changes. |
| D-15 | Task order within a week: catalog category order, then incomplete before complete, then `createdAt` ascending, then task ID (was P-03). Showing all six category headings, including empty ones, is confirmed in D-28. | Stable order without manual sorting controls, defined once in shared code (`TaskDisplayOrder`). |
| D-16 | Deletion physically removes the local row. The confirmation dialog belongs to the future UI (was P-05). | Simple v1 behavior without a trash screen. |
| D-17 | Timestamps are UTC instants stored as epoch milliseconds. `completedAt` is the completion source of truth. Completing a completed task, reopening an incomplete task and saving an unchanged edit are no-ops that do not touch `updatedAt`. | `updatedAt` reflects real changes only; a returned task equals the same task read later. |
| D-18 | Local storage uses Room Multiplatform 2.8.5 with SQLite through `AndroidSQLiteDriver`; Android initialization lives in Android code. Task IDs are stable UUIDs (was P-08). Room 3 was considered and deferred. | Room 2.8.5 is the mature 2.x line and builds on the pinned toolchain. The design uses only APIs Room 3 also has, so a later switch is mostly renaming. The framework driver adds no native libraries. |
| D-19 | `WeekStart` can only be built through Monday normalization. | A non-Monday week start cannot exist, so storage needs no runtime week validation. |
| D-20 | Editing saves title, category, notes and week atomically. Moving a task is a separate focused operation. | One editor save is one update; focused operations cannot overwrite unrelated fields. |
| D-21 | The repository creates a new task and ID on every create call. The future UI prevents duplicate submissions (AC-11). | Keeps the repository simple; duplicate-tap protection belongs where the taps happen. |
| D-22 | Real-database tests run on the JVM host under Robolectric, test-only, pinned to SDK 36. | Room 2.8.5's Android builder needs a `Context`; Robolectric is the smallest supported way to run the production database code without adding a JVM target. |
| D-23 | Prompt before discarding unsaved editor changes; no prompt when nothing changed (was P-06). | Avoid losing input accidentally; confirmed by the user in this run. |
| D-24 | **Superseded by D-27.** The general Add requires an explicit category; a category's Add preselects it (was P-07). | Prevent unintended categorization; confirmed by the user in this run. |
| D-25 | Screen state lives in a shared ViewModel from JetBrains `lifecycle-viewmodel-compose` 2.9.6; it survives configuration changes, not process death. | The editor and the selected week must survive rotation; confirmed by the user in this run. |
| D-26 | The UI depends on a `TaskOperations` interface (observe, create, edit, complete, reopen) that `TaskRepository` implements; tests use fakes. | Save-failure and duplicate-save behaviour must be testable without a database; confirmed by the user in this run. |
| D-27 | Category-first creation (supersedes D-24). The plus-only "Add task" button opens a sheet listing the six categories in catalog order, each with an icon and name. Choosing one opens the editor with that category and the viewed week; dismissing the sheet creates nothing. Each category header keeps its own plus button, which opens the editor with that category without changing the header's expansion. The editor never opens without a category. | Every new task starts categorized, in one tap more than before; confirmed by the user on 2026-12-03. |
| D-28 | The weekly list always shows all six category headers in catalog order (was P-02). Each header shows completed/total for that week ("3/6" means three of six completed), also when collapsed, counted from stored tasks. A category without a manual choice is collapsed when empty and expanded when it has tasks, and follows that rule live as its contents change. A header toggle records a manual choice per week; choices last for the app session only (kept through the editor and rotation, reset on a fresh launch, never stored, no schema change). A save into the viewed week, and the Show action of "Saved to…", clear the destination category's recorded choice, so it expands because it holds the task, then scroll the task fully into view above the Add button. The reveal only scrolls: no highlight, and screen-reader focus does not move. A manual toggle cancels a reveal that has not happened yet. | Empty categories take little space while the full structure stays visible. Clearing the choice instead of recording "expanded" lets the category collapse again if its only task later moves away. Confirmed by the user on 2026-12-03. |
| D-29 | A failed save brings the first invalid field into view and focuses it, checking title, then category, then notes. Entered content is kept and each field shows its own error. Every failed attempt asks again, even for the same field. | The error must be visible even when the field is scrolled offscreen, for example a blank title while notes are focused. Confirmed by the user on 2026-12-03. |

## Proposed defaults for review

| ID | Default | Impact |
| --- | --- | --- |
| P-09 | Android application ID and namespace `app.dayflow`. | Changing the application ID later installs a separate app and leaves existing local data behind. Settle it before real use (implementation plan step 4). |
| P-10 | minSdk 26, targetSdk 36, compileSdk 37.1. | minSdk 26 provides `java.time` without desugaring. targetSdk matches the tested Android 16 device; raise it after testing on Android 17. Compose 1.13 requires compileSdk 37.1. |
| P-11 | Manual expansion choices (D-28) live in the shared ViewModel for its lifetime, not in saved instance state. | They survive the editor and rotation and reset on a fresh launch or process death, as D-28 requires. Saved state would restore them after process death while the selected week resets to the current week. |
| P-12 | Planner icons are about ten `ImageVector`s in shared code (`PlannerIcons`), built from Google Material Icons path data copied verbatim (Apache License 2.0, filled 24 dp set from Android Studio's bundled assets; the source and version are noted next to each icon). Compose's common path parser reads them, so no icon library is added. | No new dependency. The repository now contains copied Apache-2.0 path data, so the source comment must stay with it. Replacing them with an icon library later only touches that file. |
| P-13 | The weekly header puts the arrow row (previous, "This week", next) first, then the week range on its own full-width line, then the relative label ("Current week", "Next week", "Last week"). The header stays pinned above the list. | The arrows stay in the same place in every week, whatever the range wraps to. In landscape at 200% text the pinned header leaves about three list rows; letting it scroll with the list is the alternative. |
| P-14 | A week without tasks shows one "Nothing planned for this week yet." line above the six collapsed headers; categories have no empty-state rows of their own. | Keeps one hint for an empty week without repeating it per category. |

These defaults make the specification concrete without adding user-facing features. Review them before implementing the affected behavior. No build, deployment or tool-integration capability is asserted by this decision log.
