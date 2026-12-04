# Decisions

U = user decision (actual answer or explicit prompt text). A = agent choice (coordinator or delegated
agent); agent choices are bounded implementation decisions, not confirmed product scope, and are open to
the user's hands-on review on PR #3.

## User decisions

| ID | Time (UTC) | Decision | Source |
| --- | --- | --- | --- |
| U-01 | 2026-12-03T14:42Z | Reuse feat/weekly-planner-ui and update existing draft PR #3; new audit record; keep PR #3 draft; no new PR, no ready transition, no merge. | prompts/001.md |
| U-02 | 2026-12-03T14:42Z | Supersede the general Add that opens the editor with no category (D-24) with category-first creation. All six headers stay visible (makes P-02 confirmed). | prompts/001.md |
| U-03 | 2026-12-03T15:11Z | Editor week "Change" opens inline previous/next week buttons, one week per tap. | clarifications.md C1 |
| U-04 | 2026-12-03T15:11Z | "Reveal the task" means scroll only: the row becomes fully visible, not under the floating button; no highlight; screen-reader focus is not moved. | clarifications.md C2 |
| U-05 | 2026-12-03T15:11Z | No Compose UI-test dependency. Host state tests plus emulator walkthrough; PR #3 states that focus/scroll/semantics are verified manually only. | clarifications.md C3 |
| U-06 | 2026-12-03T15:11Z | Categories without a manual choice follow the default rule live (populated → expanded, empty → collapsed) as contents change. Manual choices are overridden only by expand-on-save/Show. | clarifications.md C4 |

## Agent decisions (from plans/001-draft.md, accepted by coordinator 2026-12-03T15:14Z)

| ID | Decision | Reason / evidence |
| --- | --- | --- |
| A-01 | Expansion overrides live in the WeeklyPlannerViewModel as `Map<WeekStart, Map<Category, Boolean>>` for the ViewModel's lifetime. Not rememberSaveable, not persisted. | Survives editor navigation and rotation (D-25), resets on a fresh launch/process death as the prompt requires; no schema change. rememberSaveable would restore expansion after process death while the selected week resets. |
| A-02 | Chooser sheet visibility and the editor's week-controls flag are part of UI state; the week-controls flag is not an unsaved change. | Testable in host tests; survives rotation. |
| A-03 | One-shot reveal and focus requests carry IDs and are acknowledged by callbacks, like the existing PlannerMessage id pattern. `SavedToWeek` gains the saved task's id and category. | Repeated failed saves still refocus; Show can expand/reveal the exact task. Requires the created task's id from `TaskCreated` (no TaskOperations change). |
| A-04 | Expand-on-save and expand-on-Show record a manual "expanded" choice for that week/category. | The prompt requires expansion even if the category was manually collapsed; recording it keeps later refreshes from undoing it. |
| A-05 | A pure shared row-model function builds the list rows (headers; task rows only for expanded groups) and locates a task's row index. Completed/total counts are derived from the latest loaded group lists. | One source for screen and tests; counts come from persisted state only. |
| A-06 | `startNewTask` requires a `Category`; `EditorFields.category` becomes non-null. The dropdown still shows a CATEGORY error for an unpredicted repository rejection. | No path can open a category-less new-task editor. |
| A-07 | Icons are about ten `ImageVector`s defined in shared code from Material icon path data (Apache-2.0, source comment), not a new dependency or the Compose resources plugin. Visual correctness is checked on the emulator. | The planner found no icons artifact on the classpath (material3 1.13.0 metadata lists none); adding one is a new dependency whose current publishing line was not verified. |
| A-08 | The week range and relative label move out of the fixed-height TopAppBar into a header that grows with text; display-only non-breaking spaces keep each date intact so wrapping happens only between the two dates. Range strings used by tests stay unchanged. | Avoid clipping and awkward wrapping at 200% text. |
| A-09 | Per-category "No tasks" rows are removed; collapsed categories render only their header. One week-level "Nothing planned…" line is kept for an empty week. | Removes the redundant per-category messages; the single week hint is retained as context and is open to user review. |
| A-10 | Count and expansion state are announced when the header receives focus (state description/label), not through a live region. | Meaningful announcement without repeated chatter on every refresh. |
| A-11 | Save and Cancel stay in the editor's top bar, which stays above the keyboard; checked at 200% text and in landscape. | The top bar is outside the IME-padded scroll area. |
| A-12 | Emulator installs use `adb -s emulator-5554 install -r` (or ANDROID_SERIAL), never a bare installDebug. | A personal phone is also connected and is not authorized for testing. |

## Plan critique dispositions (reviews/001-plan-critique.md) — coordinator, 2026-12-03T15:30Z

| ID | Severity | Disposition | Reason / evidence |
| --- | --- | --- | --- |
| PC-1 | should-fix | Accept. A-04 is superseded by A-13. | Recording "expanded" leaves an untouched category expanded after its only task moves away, contradicting U-06 ("becoming empty collapses"). Clearing the recorded choice still overrides a manual collapse because the category then holds the task. |
| PC-2 | should-fix | Accept. | Six icon+label rows may exceed landscape height at 200% text; the sheet content must scroll and be checked in that mode. |
| PC-3 | should-fix | Accept. | The prompt asks to check portrait, landscape, light/dark and 200% text; the worst cases (cross-year range at 200% in portrait) must be listed explicitly, plus rotation with the discard dialog open. |
| PC-4 | should-fix | Accept. | Reveal is only demonstrated when the target starts offscreen; U-05 makes the emulator the only scroll evidence. |
| PC-5 | should-fix | Accept. | With a non-null category and the real repository accepting catalog ids, a CATEGORY rejection cannot be produced on the device; host test plus code review only, stated as a limitation. |
| PC-6 | should-fix | Accept, modified. | Order restored with owners. Modification: the coordinator runs a first emulator walkthrough after the test-writer stage, so UI defects join the same repair round as review findings; after fixes, the affected walkthrough steps are re-run on the final APK and the evidence is tied to that content. Keeps within the two-repair-round bound. |
| PC-7 | should-fix | Accept. | Concrete rule: no extra top padding on headers; header row is the 48dp touch height; nothing between consecutive collapsed headers except an optional divider. |
| PC-8 | optional | Accept. | The rewritten general-Add test keeps its state assertions and adds week-controls-closed and no-focus-request assertions. |
| PC-9 | optional | Accept. | The Room integration test is the only check of the asynchronous emission race for reveal; two assertions extend existing tests (test writer). |
| PC-10 | optional | Accept. | heading() on category headers and the week range, and describeWeekRange content description, must be preserved. |
| PC-11 | optional | Accept, modified. | The week range gets its own full-width line (not shared with the arrows); the editor week row uses the same display variant and lets Change wrap. Letting the header scroll with the list is a fallback only if the emulator shows too little list space in landscape at 200%. |
| PC-12 | optional | Accept. | Icon SVG path strings pasted verbatim into the common addPathNodes/PathParser API, with source and version in a comment, reduce transcription risk. |
| PC-13 | optional | Accept. | Every adb command uses -s emulator-5554; evidence under ignored .dayflow/ (confirmed in .gitignore); empty-week check uses an unused week, never clearing app data; D-15's stale P-02 sentence updated; A-09 listed as an open review point in PR #3. |

## Agent decisions added after critique

| ID | Decision | Reason / evidence |
| --- | --- | --- |
| A-14 | (Coordinator, 2026-12-03T16:57Z.) The first emulator walkthrough runs concurrently with the test-writer stage, using a copy of the implementer's debug APK. The test writer owns test files only and runs host tests only (no assemble/build), so the product code under test is frozen; the product-source hash is recorded with the evidence. A product defect reported by the test writer leads to re-running the affected steps after the fix. | Saves elapsed time after the user asked about duration (prompts/002–003) without weakening evidence; no two Gradle writers. |
| A-13 | (Supersedes A-04.) A save into the viewed week, and the "Saved to…" Show action, remove the destination week/category's recorded choice instead of recording "expanded". | The category then contains the task, so the default rule expands it; a later move of that task away collapses it again (U-06). PC-1. |

## Code review dispositions (reviews/002-code-review.md) — coordinator, 2026-12-03T20:12Z

Walkthrough findings F-1..F-5 are in verification.md V-02.

| ID | Severity | Disposition | Reason / evidence |
| --- | --- | --- | --- |
| CR-1 | should-fix | Accept. | An interrupted bring-into-view leaves the focus request unacknowledged, so a later recomposition (rotation, theme change) steals focus back to the field. Fix as RevealEffect does: catch the cancellation, keep coroutine cancellation intact, then acknowledge; acknowledging must not cancel a scroll in progress. |
| CR-2 | should-fix | Accept, complete fix (A-15). Resolves F-1. | The arrow row moves when the relative label line appears/disappears or the range changes line count at large text; a repeated tap can miss. Moving the arrow row above the range removes both causes without adding height (F-4). |
| CR-3 | optional | Accept. Resolves F-3. | Keep plan 5.1 arrow labels; the week heading's description includes the relative label and the visible subtitle is removed from semantics, so "Next week" is spoken once, on the heading. |
| CR-4 | optional | Accept. Resolves F-2. | Cheap: mark the current category in the menu with selected semantics and a visible text emphasis (no extra icon). |
| CR-5 | optional | Accept. | A manual toggle clears a pending reveal (the user has taken over), removing the late jump; one clearing condition added to plan 003 item 2, with a host test. |
| CR-6 | optional | Defer: documented limitation in PR #3. | Snackbar-overlap is rare (save into the viewed week while an older message is still shown); measuring the real FAB/snackbar position needs layout plumbing. |
| CR-7 | optional | Accept. | Adapted tests lost the "change a new task's category" path: integration test starts in a different category and selects Personal Development again; one commonTest checks a changed category → unsaved change, discard prompt, saved category. |
| CR-8 | optional | Accept. | Write the no-break spaces as   escapes in WeekLabels.kt and WeekLabelsTest.kt so they cannot be normalised invisibly. |
| CR-9 | optional | Accept for the docs stage. | Record the copied Apache-2.0 Material icon path data next to the icon decision (P-12/A-07); no code change. |
| CR-gap-1 | evidence gap | Closed by coordinator, 2026-12-03T20:10Z. | `ExposedDropdownMenuBox`, `ExposedDropdownMenuAnchorType`, `Modifier.menuAnchor`, `ModalBottomSheet`, `rememberBottomSheetState` and `rememberModalBottomSheetState` are all in `commonMain/` of the org.jetbrains.compose.material3:material3:1.13.0 sources jar (Gradle cache), so they are shared API. |
| F-4 | walkthrough | Document for the user's hands-on review. | The pinned header follows A-08/PC-11; the PC-11 fallback (header scrolls with the list) is a structural choice better made after review. A-15 adds no height. |
| F-5 | walkthrough | Document. | Landscape + keyboard + 200% text leaves less height than the field needs. |
| R-focus-timing | open risk | Document as unverified timing. | CR-1 covers the interruption case; keyboard-animation timing was fine in V-02 but is not proven. |
| R-change-swap | open risk | Reject the optional focus move; document as unverified with TalkBack. | Moving focus when Change is replaced cannot be verified here (V-02 TalkBack NOT VERIFIED) and risks focus stealing on rotation. |

## Agent decisions added in review and repair

| ID | Decision | Reason / evidence |
| --- | --- | --- |
| A-15 | (Coordinator, 2026-12-03T20:12Z; revises PC-11's placement.) The week header order becomes: arrow row (previous, "This week", next) first, then the full-width week range heading, then the relative label. The range keeps its own full-width line, `heading()` and `describeWeekRange`. | CR-2/F-1: the arrows stay at a fixed position whatever the range wraps to or whether a relative label exists, with no reserved blank line (F-4). Open to the user's review. |
| A-17 | (Coordinator, 2026-12-03T21:02Z.) The coordinator updated the KDoc comment on `pendingReveal` (PlannerUiState.kt:29) to name the CR-5 clearing condition; comment only. Plan 003 item 2's clearing conditions are extended by CR-5 (manual toggle) through this record, not by rewriting the plan. | Reported by the repair implementer as outside its ownership; no behaviour change, covered by the V-04 re-run. |
| A-18 | (Coordinator, 2026-12-04, after the docs stage.) Comment-only updates of decision IDs reported by the docs updater: TaskGrouping.kt:8 P-02 → "D-28, was P-02"; PlannerUiState.kt:63 names D-27. The pre-existing stale P-06 reference (WeeklyPlannerViewModel.kt:202, D-23 since before this task) is left as out of scope. Docs-stage additions accepted: P-14 (A-09's empty-week line as a proposed default) and the README lines 5 and 67 corrections. | Keeps code comments consistent with docs/DECISIONS.md; no behaviour change; covered by the final V-06 re-run. |
| A-16 | (Coordinator, 2026-12-03T20:12Z.) Repair round 1 is one dayflow-implementer that owns the product fixes and the test changes the review asked for (CR-5 test, CR-7 tests, CR-8 escapes). | The test changes are small and coupled to the fixes; one Gradle writer; the test writer's mutation-checked suite is unchanged apart from these additions. The final evidence is re-run by the coordinator. |
