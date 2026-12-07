# Implementer A brief (D008): slice A1, storage and domain

Slice 0 is accepted and frozen (F0, `decisions/002-f0-contract-freeze.md`, commit 77309b3). Contract changes now go through me; if you need one, stop and report it.

**Work in a different worktree from now on:** `C:/Users/mmiha/Programming/dayflow-task-flows-a1`, branch `wip/task-flows-a1` (local only, created from 77309b3). Implementer B works in parallel on B1 in `C:/Users/mmiha/Programming/dayflow-task-flows`. **Do not edit files in that worktree.** Separate worktrees let each of you run Gradle. Do not commit, push or switch branches. I merge your worktree at the join.

## Scope: row "A1" of section G in `agents/005-planner-result.md`

The rules are in plan revision 001 section 4, revision 002 section 2, and revision 003 sections A, B, C and J. Later revisions win.
- **Schema v7** (`DayflowDatabase` version 7):
  - `task_series.weekdays TEXT NULL` (ISO day numbers, e.g. "1,3,5").
  - `task_series.due_offset_days INTEGER NULL` (NULL = undated series).
  - The `editor_draft` / `editor_draft_items` tables per section C.
  - AutoMigration 6→7 with a spec that sets `due_offset_days = 0` on existing rows so existing series keep their deadline behaviour. Export `schemas/.../7.json`.
  - Migration fixture or test proving that v6 tasks, series, checklists, completions, reminders and list links survive.
- **Domain** (`task/Recurrence.kt` and related):
  - Weekday schedules, with `stepDays` / `nextOccurrenceDate` / `repeatsAfter` schedule-aware.
  - The pure `seriesStart` helper keeping F (generation floor), S (edited row slot) and B (offset base) separate per section A.
  - Undated generation (no deadline, out of the due overview by construction).
  - Generated deadlines clamped to min(occ+offset, Sunday) and never before the occurrence.
  - WEEKLY keeps the v6 rules.
- **Splits** per section B (Once per week dated = v6; Daily/WEEKDAYS: F = first new slot on or after max(D, W'.monday); no today floor). The until-before-D and delete-after-D steps stay unchanged, so Monday and Wednesday survive a Friday change.
- **Repository:**
  - Use `today` in create, edit and re-enable.
  - Remove the temporary preconditions (WEEKDAYS write, repeat-needs-dueDate) in `TaskRepository.requireDraftPreconditions` and `FakeTaskOperations`, the `stepDays` WEEKDAYS throw, and the `onGrid` WEEKDAYS `error`.
  - A repeat without a week must be rejected.
  - `TaskMapping` reads weekdays and the offset.
  - Each occurrence keeps an independent checklist copy and its own completion and reminder timing, as for v6 occurrences.
- **`RoomEditorDraftStore`** implementing the frozen `EditorDraftStore`:
  - A store mutex.
  - One row (id = 1) plus items in order.
  - `clear` deletes both.
  - Add a `FakeEditorDraftStore` in commonTest/testing.
- **Wiring:** `DayflowApplication.kt` and `androidMain/.../AndroidTaskStorage.kt` construct and expose the draft store. B2 passes it into `App` later. Do not touch `App.kt` or any `planner/` file.

## Ownership

`task/` (except `task/Category.kt` and `task/WeekStart.kt`), `data/`, `androidMain/.../data/`, `DayflowApplication.kt`, `composeApp/schemas/`, commonTest `testing/FakeTaskOperations.kt` + new `FakeEditorDraftStore.kt`, plus host tests under `androidHostTest/.../data/` and commonTest `task/` that your changes break or that cover your new rules. You may add focused tests for the series start, weekday generation, migration and draft store. The test writer extends them later. **Not yours:** anything under `planner/`, `lists/`, `App.kt`, `androidApp/`, device tests.

## Changed expectations

Revision 003 section B predicts that Daily tests whose series start in a past or current week will change. For every existing test assertion you change, list the test name, the old expectation, the new one and the rule (A/B section) that requires it. Never weaken an assertion just to pass.

## Checks (in your worktree, `apps/mobile`)

1. `./gradlew.bat :composeApp:testAndroidHostTest`
2. `./gradlew.bat :composeApp:checkSharedSources`
3. `./gradlew.bat build` once at the end (schema export and consistency)

Report exact commands, exit status and failures. All three must pass before you return. B is running Gradle at the same time in the other worktree, so expect slower builds.

## Return

- Changed files with a reason each.
- The `seriesStart` signature, the schema v7 DDL summary and the migration evidence.
- The changed-expectation list.
- Check results.
- Deviations from the plan.
- Notes for B2: how to obtain the draft store; any behaviour the editor must respect, such as rejection messages.
