# Planner brief: task-flows (draft plan)

Task: `docs/tasks/2026-12-07-task-flows` on branch `feat/2026-12-07-task-flows`. Work in the worktree `C:/Users/mmiha/Programming/dayflow-task-flows` (repository root; the app is `apps/mobile`). You are read-only: return the plan in your reply; do not edit files.

## Inputs (read these, do not reload unrelated specifications)

- Exact request: `docs/tasks/2026-12-07-task-flows/prompts/001.md` (nine numbered flows plus acceptance and delivery). Every numbered requirement there is in scope.
- Target: `docs/DESIGN.md` → "Current design reference" (lines 3–30) and `docs/task-flow-prototype.html` (the phone canvas; the desktop rail, device frame, sample data, storage simulation and simulated permissions are prototype-only). The "Android implementation baseline" sections describe the shipped release and remain authoritative for behavior the new reference does not change.
- Coordinator's prototype walk: `docs/tasks/2026-12-07-task-flows/evidence/001-prototype-walk.md` and the screenshots under `evidence/prototype/` (412 dp width, en-US and en-GB). View the PNGs you need instead of re-deriving layout.
- Project rules: `AGENTS.md` (architecture: no `android.*`/`dalvik.*` in shared source sets; repository boundary; stable category IDs, no enum ordinals; non-destructive migrations; reminders in Android code), `docs/V1_SPEC.md`, `docs/DECISIONS.md`, `docs/DATA_MODEL.md`, `docs/ARCHITECTURE.md`, `docs/IMPLEMENTATION_PLAN.md` only as needed.
- Code: `apps/mobile/composeApp/src/{commonMain,androidMain,commonTest,androidHostTest,androidDeviceTest}` and `apps/mobile/androidApp`. Largest relevant files: `planner/WeeklyPlannerViewModel.kt`, `planner/TaskEditorScreen.kt`, `planner/WeeklyPlannerScreen.kt`, `planner/PlannerUiState.kt`, `planner/ChecklistEditorSection.kt`, `planner/PlannerText.kt`, `App.kt`, `data/TaskRepository.kt`, `data/TaskDao.kt`, the Room schema JSON files and migrations, and the existing week chooser, Inbox, Review, History and Lists screens.

## What to produce

A draft plan, concise but complete enough for implementers who have not read the request:

1. Goal and explicit exclusions (keep: offline, no accounts/networking, no Today screen, spoken TalkBack deferred).
2. A flow-by-flow gap table for the nine flows: what the current app already does (cite file:line), what changes, and what must be preserved. Be concrete about behavior that already works so it is not rewritten.
3. Acceptance criteria, numbered, each testable (host test, device test or manual device acceptance). Include the request's named scenarios: week 53/year rollover, the undated Mon/Wed/Fri series, the Friday "This and following" change preserving Monday and Wednesday, checklist completion/reopen including the last-item case, keyboard focus on create vs edit, draft recovery after process death, locale-aware ranges (en-US "Dec 7–13, 2026", en-GB "7–13 Dec 2026", month and year boundaries).
4. Data model and migration: whether Weekly → Choose days (multiple weekdays per week, independent occurrences with identity separate from the optional deadline), undated repeats, auto-checked item tracking for reopen, and the recoverable editor draft need schema changes. If so, specify schema v7 (or state why not), the migration preserving existing tasks, series and checklists, and the migration tests. Prefer the smallest model change that satisfies the requirements.
5. Locale-aware range formatting: the mechanism (shared code cannot import `android.*`; consider an expect/actual or injected formatter backed by `android.icu.text.DateIntervalFormat` or equivalent available from API 26), where it is used across the app, and how it is tested on the host.
6. Code map and work split: at most two implementers working concurrently plus one test writer, with disjoint file ownership and the shared interfaces that must be settled first. Order the slices so storage/domain changes land before UI that depends on them. Name which existing tests will need updating because behavior intentionally changes (for example the relative label, the profile menu becoming a page, the category order, checklist editor layout).
7. Verification plan using the configured command IDs in `kordrun.config.json` (`android-build`, `android-host-tests`, `android-shared-check`, `android-assemble-debug`, `android-install-debug`) and which verification rules apply, plus the Android device acceptance list (emulators available: `Pixel_8`, `Medium_Phone_API_36.1`, `Dayflow_API_26`, `Dayflow_API_32`): screenshots matched against the prototype at 412 dp, narrow width (360 dp), 200% text, dark theme, keyboard-open layouts.
8. Documentation to update so future work starts from the HTML prototype (DESIGN.md stays linked to it; V1_SPEC, DECISIONS with new decision IDs continuing after the current highest, DATA_MODEL, ARCHITECTURE if affected, README/AGENTS/CLAUDE scope lines).
9. Material clarification questions only: ones whose answer changes what gets built (for example the display-name fallback, exact range punctuation if the platform formatter differs from the request's examples, draft recovery scope). For each, give your recommended default so work can proceed if the owner accepts it. Keep the list short.
10. Risks (data loss, recurrence duplication, IME behavior) and how the plan contains them.

State any assumption you make. Keep the plan in one Markdown reply; mark the sections so it can be saved verbatim as plan revision 001.
