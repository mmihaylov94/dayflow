# Test writer brief (D015): storage and recurrence tests for slice A1

Next assignment for you, separate from your B1 work. **Work in the worktree `C:/Users/mmiha/Programming/dayflow-task-flows-a1`** (branch `wip/task-flows-a1`, local only, at commit e9f8900, which holds the A1 code). A new implementer is changing `planner/` in the main worktree right now; do not touch that worktree. Do not commit, push or switch branches. I copy your test files into the task branch afterwards.

## Context
- A1's reports: `agents/011-implementer-a-result.md` and `agents/013-implementer-a-fix-result.md`; dispositions in `decisions/003-a1-deviation-dispositions.md`. Read these task records from the main worktree path `C:/Users/mmiha/Programming/dayflow-task-flows/docs/tasks/2026-12-07-task-flows/`.
- Acceptance criteria:
  - Revision 001 section 3 (`agents/002-planner-result.md`): AC-TF27 to AC-TF35.
  - Revision 003 section E (`agents/005-planner-result.md`): AC-TF28b to AC-TF28e, AC-TF30a, AC-TF33 and AC-TF23a for the store.
- A1 already added `SeriesStartTest`, `TaskWeekdayScheduleTest`, `TaskMigrationV7Test` and `RoomEditorDraftStoreTest`, plus three `TaskMappingTest` cases. Read them first and add only what is missing.

## Goal
Use fixed clocks and the existing `RepositoryHarness` / `RecurrenceTestSupport` conventions to cover:
1. **AC-TF28 / 28b–e, exactly as specified:** the undated Mon/Wed/Fri week of 7 Dec (three rows, `due_date` null, independent completion and checklist copies, absent from the due and Overdue queries); clock Thu 10 Dec; clock Sat 12 Dec relocation; dated Choose-days offsets and clamping; restart on a stopped Wednesday; kept past deadline.
2. **AC-TF29:** revisiting, `prepareOccurrences` again, a recreated repository and browsing ahead add exactly three rows per week, never duplicates.
3. **AC-TF30 / 30a:** the Friday This-and-following change (title-only and Tue/Thu), stopping on Friday (Repeat None) keeps Mon and Wed (including unfinished Wed), and the WEEKLY v6 re-anchor stays unchanged.
4. **AC-TF32:** re-enable does not relink completed history.
5. **AC-TF33:** Once per week undated gives one row per week; Daily dated and undated.
6. **AC-TF34:** an undated series with a reminder offsets each occurrence from its own date, and `ReminderReconcilerTest` schedules them; a dated series keeps the offset from the deadline.
7. **AC-TF23a store part:** concurrent `save`/`clear` are serialised in `RoomEditorDraftStore`, and items round-trip in order. Add only what is missing.

If a test reveals a product defect, do not change production code. Report it with the failing test, the expected and actual behaviour, and the file and line.

## Ownership
Test files under `androidHostTest/.../data/` and `commonTest/.../task/` in the a1 worktree, plus new helpers in `RecurrenceTestSupport.kt` if needed. No production code; no `planner/` files.

## Checks (in the a1 worktree, `apps/mobile`; the other worktree's Gradle run is independent)
1. `./gradlew.bat :composeApp:testAndroidHostTest`
2. `./gradlew.bat :composeApp:checkSharedSources`

Report exact commands, exit status and per-class counts for the classes you touched.

## Return
- New and changed test files, with the ACs each covers.
- Check results.
- Defects found.
- Gaps left on purpose.
