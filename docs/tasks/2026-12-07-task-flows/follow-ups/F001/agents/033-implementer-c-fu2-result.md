FU2 is done. All nine FU2 tests in `WeeklyPlannerDraftTest` now pass without changes, and the full host suite and `checkSharedSources` are green. The commit is **`5e19142`** on `wip/task-flows-a1`, on top of A's `2791f00`. Not pushed, no attribution lines.

**Design**
- **Drafts while the checklist is unknown:** `currentDraft()` no longer returns null when an existing task's checklist is loading or failed to load. It writes every other field and marks the checklist pending, with an empty item list.
  - "Unknown" is a new `TaskEditorState.isChecklistUnknown`: an existing task, checklist not loaded, and no restored draft supplied the rows.
  - `EditorDraft.checklistPending` (default false) carries the mark. Its `init` rejects a pending draft that has items or is not an edit, so an unknown checklist can never be stored as empty.
- **Restore:** a pending draft restores its title, notes and other fields at once and starts loading the stored checklist.
  - When the checklist loads, the subtask rows take the stored item IDs, order and checked states.
  - A new `TaskEditorState.subtasksFromDraft` marks the other case, a restored draft that held its own rows. Those rows are kept, so `aRestoredEditKeepsItsOwnSubtasksOverTheStoredChecklist` still passes. Such a draft is also written with its rows, not as pending, while its load is still running.
- **While unknown:**
  - The subtask rows can't be edited.
  - Save stays held as before ("Try again before saving." after a failure).
  - Retry reloads.
  - `selectContentMode` is now ignored, and the Notes/Subtasks choice is disabled in the UI.
- **After a successful load:** the first load schedules a draft write, and that draft is complete (not pending). Later updates still don't reschedule, as in R4.
- **Discard and Back:** unchanged. They clear the draft and leave the stored task and items alone.
- The KDoc on `currentDraft`, `observeChecklist`, `applyDraft`, `selectContentMode`, the draft types, the editor state and `SubtaskRows`/`ContentModeChoice` is updated.

**The one edit in `TaskEditorScreen.kt`** (line 369; W-impl-B needs to carry it over):
- before: `ContentModeChoice(fields.contentMode, editable, actions.onSelectContentMode)`
- after: `ContentModeChoice(fields.contentMode, editable && editor.isChecklistLoaded, actions.onSelectContentMode)`

**Schema:** v7 stays version 7, regenerated through the build, and the 6→7 AutoMigration is unchanged. No version 8.
- `editor_draft` gains `` `checklist_pending` INTEGER NOT NULL DEFAULT 0 ``, both in `createSql` and as a field entry.
- The identity hash changes from `cb7f832b…` to `91c3c18e…`.

**Files changed** (under `C:/Users/mmiha/Programming/dayflow-task-flows-a1/apps/mobile/composeApp/`)
- `schemas/app.dayflow.data.DayflowDatabase/7.json`
- `src/commonMain/kotlin/app/dayflow/data/EditorDraftStore.kt`
- `src/commonMain/kotlin/app/dayflow/data/EditorDraftEntities.kt`
- `src/commonMain/kotlin/app/dayflow/data/RoomEditorDraftStore.kt`
- `src/commonMain/kotlin/app/dayflow/planner/WeeklyPlannerViewModel.kt` (draft and checklist code only)
- `src/commonMain/kotlin/app/dayflow/planner/PlannerUiState.kt`
- `src/commonMain/kotlin/app/dayflow/planner/ChecklistEditorSection.kt` (KDoc only)
- `src/commonMain/kotlin/app/dayflow/planner/TaskEditorScreen.kt` (the one line above)
- `src/androidHostTest/kotlin/app/dayflow/data/RoomEditorDraftStoreTest.kt`, two new tests:
  - a pending draft round-trips with the flag stored as 1 and no item rows, and a complete draft then replaces it;
  - a pending row given items out of band loads as no draft.
- `src/androidHostTest/kotlin/app/dayflow/data/TaskMigrationV7Test.kt`: the 7.json check also requires `checklist_pending`.

`FakeEditorDraftStore` needed no change, since it stores the draft object whole.

**Changed expectations:** none weakened. The only edit to an existing test is the extra column name in the `TaskMigrationV7Test` schema check.

**Checks** (in the a1 worktree)
- `./gradlew.bat :composeApp:testAndroidHostTest :composeApp:checkSharedSources`: BUILD SUCCESSFUL, 1657 tests, 0 failures, 0 errors, 0 skipped.
  - `WeeklyPlannerDraftTest` 34/34, including all nine FU2 tests and `aRestoredEditKeepsItsOwnSubtasksOverTheStoredChecklist`.
  - `RoomEditorDraftStoreTest` 9/9 and `TaskMigrationV7Test` 5/5.
- `checkSharedSources` came back UP-TO-DATE in that run, so I reran it alone with `--rerun`: BUILD SUCCESSFUL.

**Gaps**
- **Behaviour not covered by tests:** the disabled Notes/Subtasks choice while loading has no host test. For W-test's finishing pass.
- **Not checked yet:**
  - No device or manual restart check.
  - No migration run from a v6 database on a device.
- **Behaviour change:** opening an existing checklist task now writes a pending draft straight away, at the usual debounce. Before, nothing was written until the items loaded.
