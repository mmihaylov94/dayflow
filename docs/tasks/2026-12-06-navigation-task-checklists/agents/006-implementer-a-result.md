I've landed J1 and J1b. The whole `composeApp` module compiles: main, commonTest, androidHostTest and androidDeviceTest. One host test fails. It encodes the import counting that plan 003 section 10 replaces, and I left it failing rather than change its expectation.

**Checks** (run once on the final content, after normalising line endings, from `apps/mobile`):
- `./gradlew :composeApp:compileAndroidHostTest :composeApp:compileAndroidDeviceTest :composeApp:checkSharedSources :composeApp:testAndroidHostTest --continue`
  - The two compile tasks (which include main) and `checkSharedSources` all passed.
  - `testAndroidHostTest`: 1153 tests in 73 suites, 1 failure, 0 errors, 0 skipped.
  - The failure is `ListImportTest.titlesAlreadyOnTheListAreSkippedAndCounted`: "Bread and Eggs, each counted once expected:<2> but was:<3>". The test counts distinct titles; section 10 counts selected tasks, and that file is on the test writer's Rewritten list.
- `./gradlew :composeApp:compileAndroidMain --rerun` showed no warnings in the new code; the only one is an existing deprecation in `WeekChooserSheet.kt`.
- Not run: lint, the full `gradlew build`, device tests.

**Deviations from plan 003 section 13:**
- **No bridge:** because J1 and J1b landed together, the temporary `moveTasksResolving` and the default bodies never existed. I added minimal implementations to `TaskRepository` and the fakes instead:
  - `observeTaskChecklist` returns an empty checklist, or null when the task is missing.
  - `setChecklistItemChecked` returns `ChecklistItemNotFound`, which is accurate because no checklist items are stored yet.
  - In the repository, `observeChecklistTemplates` reads real Checklist-kind lists; the fake returns an empty list.
- **Stubs and early behaviour:**
  - `moveTasks` accepts `deadlines` but ignores them and never returns `DeadlineConflicts`. The week rule and reminder shift are step 3.2.
  - `validateTaskDraft` already applies the checklist-item title rule and the deadline rule with grandfathering, but nothing calls it yet.
  - The other pure functions (`planCompletion`, `planTick`, `planReopen`, `shiftedReminder`, `deadlineFitsWeek`) are fully implemented.
- **Types the plan left open:**
  - `ChecklistTemplate.items` is a `List<TemplateItem(id: ListItemId, title)>`, taken from plan 002.
  - Source ids on checklist items are `String?`, so `task/` does not depend on `lists/`.
  - `ChecklistDraftItem` source ids default to null.
- **Import counts:** `ItemsImported` has no defaults. `ListRepository` and the fake already classify each task as already on the list, repeated in the selection, or added, with the section 10 precedence.
- **`deleteList`** no longer touches trip rows (C-2).

**Room/KSP:** schema version stays 5 and `5.json` is unchanged. `ChecklistTripEntity` and `ChecklistTripItemEntity` are still in `@Database`, but no DAO method uses them. `ListSummaryRow` dropped `trip_phase` and I added `ListDao.findLists()`. KSP ran without errors. Whether v6 needs `@DeleteTable` still has to be checked when the v6 work starts.

**(a) Owned J1/J1b files** (under `composeApp/src/commonMain/kotlin/app/dayflow/`):
- New: `task/TaskChecklist.kt`, `task/DeadlineRule.kt`
- Changed:
  - `task/Task.kt`, `task/TaskResults.kt`, `task/TaskInputValidation.kt`
  - `data/TaskOperations.kt`, `data/TaskRepository.kt` (`moveTask` deleted)
  - `data/ListOperations.kt`, `data/ListRepository.kt`, `data/ListDao.kt`, `data/ListMapping.kt`, `data/ListEntities.kt`
  - `lists/ListModels.kt`, `lists/ListResults.kt`

**(b) Compile-only fixes in other owners' files:**
- **commonMain:**
  - Deleted `lists/ui/TripScreen.kt`.
  - Removed trip code from `lists/ui/ListsViewModel.kt`, `ListsUiState.kt`, `ListsText.kt`, `ListsRows.kt`, `ListDialogs.kt`, `ListDetailScreen.kt` and `ListsOverviewScreen.kt`.
  - Placeholder branches in `planner/PlannerText.kt` (existing copy), `planner/TaskEditorScreen.kt` (new fields focus Notes) and `planner/WeeklyPlannerViewModel.kt` (`DeadlineConflicts` just closes the chooser).
- **commonTest:** `testing/FakeTaskOperations.kt`, `testing/FakeListOperations.kt`, `lists/ui/ListsRowsTest.kt`, `lists/ui/ListsViewModelTest.kt`.
- **androidHostTest:**
  - Deleted `data/ListTripRepositoryTest.kt`.
  - Trip cases trimmed in `ListRepositoryTest`, `ListPersistenceTest`, `ListOperationsParityTest` and `ListTestSupport`.
  - Kinds changed in `ListImportTest` and `ListLinkedTaskTest`.
  - `moveTask` callers switched to `moveTasks` in `TaskRepositoryTest` and `TaskStoragePersistenceTest`.
  - `TasksMoved` wrapping in `TaskMoveReviewRepositoryTest`, `TaskInboxRepositoryTest`, `TaskOperationsParityTest` and `TaskReopenedAtRepositoryTest`.

**Next action:** hand ownership back. The test writer should update `ListImportTest` for the section 10 counts. I then continue with data step 3.1 (v6 entities, migration spec, `6.json`).
