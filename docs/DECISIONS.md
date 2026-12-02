# Decision log

Updated 2026-12-02. Confirmed decisions come from the project discussion. Proposed defaults are documentation recommendations and have not been separately approved.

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

## Proposed defaults for review

| ID | Default | Impact |
| --- | --- | --- |
| P-01 | Monday–Sunday weeks, based on the device's local date. | Determines weekly boundaries and labels. |
| P-02 | Display all six categories in their specified order. | Predictable grouping even when a category is empty. |
| P-03 | Incomplete tasks first; oldest-created first within completion groups. | Stable order without manual sorting controls. |
| P-05 | Confirm deletion; physically delete locally. | Simple v1 behavior without a trash screen. |
| P-06 | Prompt before discarding unsaved editor changes. | Avoid losing input accidentally. |
| P-07 | General Add requires category selection; category-specific Add preselects it. | Prevent unintended categorization. |
| P-08 | Use Room/SQLite and stable UUID task IDs. | Local persistence with a clear path to later migrations. |
| P-09 | Android application ID and namespace `app.dayflow`. | Changing the application ID later installs a separate app and leaves existing local data behind. Settle it before real use (implementation plan step 4). |
| P-10 | minSdk 26, targetSdk 36, compileSdk 37.1. | minSdk 26 provides `java.time` without desugaring. targetSdk matches the tested Android 16 device; raise it after testing on Android 17. Compose 1.13 requires compileSdk 37.1. |

These defaults make the specification concrete without adding user-facing features. Review them before implementing the affected behavior. No build, deployment or tool-integration capability is asserted by this decision log.
