Follow-up F001 on task docs/tasks/2026-12-07-task-flows (PR #23). You are W-impl-C, resumed (you made the m1 change
that writes no draft until a stored checklist loads). Read follow-ups/F001/prompt.md (finding 2), plan.md section FU2
and follow-ups/F001/agents/030-test-writer-repro-result.md (FU2 part).

Worktree: C:/Users/mmiha/Programming/dayflow-task-flows-a1, branch wip/task-flows-a1, at W-impl-A's FU1 commit
2791f00 (on top of 928cbbd with the failing regressions). You are the only Gradle runner there. Commit on
wip/task-flows-a1 (never push) and report the SHA. W-impl-B is changing date formatting and the recurrence chips in
the main task worktree, including TaskEditorScreen.kt; keep your edits to that file minimal (report any you need,
with the exact lines).

Assignment, FU2: no silent draft loss while an existing task's checklist is pending or failed. Use the preferred
approach in plan.md:
- `currentDraft()` no longer returns null for an existing task whose checklist has not loaded. It writes the fields
  it has and marks the checklist as unknown, for example `EditorDraft.checklistPending = true` with no items. Never
  write an unknown checklist as an empty list.
- Storage: a `checklist_pending` column (INTEGER NOT NULL DEFAULT 0) on `editor_draft`. That table exists only in this
  PR's unreleased schema v7, so add it to v7: regenerate schemas/.../7.json through the build and keep the 6→7
  AutoMigration. No version 8. TaskMigrationV7Test and the Room draft store tests must stay green; add a round-trip
  case for the flag.
- Restore: a pending draft restores its title, notes and other fields over the stored task. The subtask rows come from
  the stored checklist when it loads (original item IDs, order and checked states via storedChecklist). A restored
  draft that has items keeps them (aRestoredEditKeepsItsOwnSubtasksOverTheStoredChecklist).
- While the checklist is unknown (loading or failed): the subtask inputs and the Notes/Subtasks mode switch are not
  editable, Save stays held ("Try again", with Save waiting), and Retry reloads. After a successful load the next
  draft write is complete (no pending flag).
- Discard and Back clear the draft and leave the stored task and items untouched.
- Update the KDoc on currentDraft, observeChecklist and the draft types.

Ownership: apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/planner/WeeklyPlannerViewModel.kt (draft and
checklist code only; A's reminderFitsStorageBase change is already in), PlannerUiState.kt (editor checklist state),
data/EditorDraftStore.kt, data/EditorDraftEntities.kt, the draft DAO/Room store, schemas/app.dayflow.data.DayflowDatabase/7.json,
ChecklistEditorSection.kt, the commonTest FakeEditorDraftStore, and draft tests (WeeklyPlannerDraftTest,
RoomEditorDraftStoreTest, TaskMigrationV7Test only if the schema assertion needs the new column).

Acceptance: all nine FU2 tests in WeeklyPlannerDraftTest pass unweakened (delayed load, flush, restart, failed load
with restart, retry, Save held in both states, Discard in both states), and the rest of WeeklyPlannerDraftTest stays
green. Run `./gradlew.bat :composeApp:testAndroidHostTest` and `:composeApp:checkSharedSources` once in your
worktree. Report the design, files changed, schema diff summary, test counts and the commit SHA.
