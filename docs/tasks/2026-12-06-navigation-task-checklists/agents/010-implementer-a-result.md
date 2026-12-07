## D007/D010 report (W-impl-a): data steps 3.1 to 3.3

**Outcome:** Steps 3.1–3.3 are written, and commonMain compiles with KSP. Room exported `6.json`. The data host tests were NOT RUN: the host-test source set doesn't compile because of peers' in-progress files (listed below). I stopped after 3.3.

**Changed files** (under `C:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\`):
- New: `src\commonMain\kotlin\app\dayflow\data\TaskChecklistEntities.kt`, `src\commonMain\kotlin\app\dayflow\data\TaskChecklistDao.kt`, `schemas\app.dayflow.data.DayflowDatabase\6.json`
- Edited, under `src\commonMain\kotlin\app\dayflow\data\`: `TaskEntity.kt`, `TaskSeriesEntity.kt`, `TaskDao.kt`, `TaskMapping.kt`, `DayflowDatabase.kt`, `TaskRepository.kt`
- `AndroidTaskStorage.kt` and `build.gradle.kts` are unchanged.

**Commands and results** (run from `apps/mobile`, after checking that no other Gradle client was running):
- `./gradlew :composeApp:compileAndroidMain`: the first run failed only in B's files (`App.kt`, `planner/WeeklyPlannerScreen.kt`). KSP still generated `6.json` and `AutoMigration_5_6_Impl`. The rerun after B settled was BUILD SUCCESSFUL.
- `./gradlew :composeApp:testAndroidHostTest --tests 'app.dayflow.data.*'` failed at `compileAndroidHostTest`. The errors are only in test-writer files:
  - several planner tests use B's removed API (`PlannerShortcut`, `openInbox`, `returnToWeek`, `showsDueLabel`);
  - `ListsRowsTest` and `ListsViewModelTest` don't match the new import counts;
  - `FakeTaskOperations.kt:376` has a return-type mismatch.
  - No data test and nothing I changed is involved.

**Interface changes** (all internal to `data`; no `TaskOperations` change):
- `TaskDao.updateDetails(…, contentMode: String, updatedAt)` and `updateDetailsInSeries(…, contentMode: String, …)` each take a new parameter.
- New in `TaskDao`: `touch(id, updatedAt): Int` and `updateWeekAndDeadline(id, weekStart, dueDate, reminderAt, updatedAt): Int`.
- `TaskWithSeries` gains `checklistDone: Int` and `checklistTotal: Int`. `TaskEntity` and `TaskSeriesEntity` gain `contentMode: String = "notes"`.
- New in `TaskMapping.kt`: `TaskEntity.toTask(…, checklistDone = 0, checklistTotal = 0)`, `TaskEntity.contentMode()` and `TaskChecklistItemEntity.toChecklistItem()`.
- New on the database: `DayflowDatabase.taskChecklistDao()` and the `Migration5To6Spec` class.
- No test calls the changed DAO methods.

**Room findings:**
1. **No `@DeleteTable` needed.** KSP succeeded with both trip entities still listed, and `6.json` contains `checklist_trips` and `checklist_trip_items`. The generated 5 to 6 migration only adds two columns (`ADD COLUMN content_mode … DEFAULT 'notes'`) and creates the two new tables and their indexes.
2. **`onPostMigrate` runs inside the migration transaction.** The generated `migrate()` ends with `callback.onPostMigrate(connection)`. In room-runtime 2.8.5, `RoomConnectionManager.configureDatabase` (lines 114–128) runs the migration path inside `BEGIN EXCLUSIVE TRANSACTION` and rolls back on failure. The `setDriver` path reaches it through `DriverWrapper.open`, so no manual `Migration(5, 6)` is needed.

**Behaviour and deviations:**
- **Create:** `createTask` runs as one transaction: series row, series items, task row, then task items. Duplicate item ids abort, and it returns the row read back.
- **Validation:** create and edit report input and draft errors together, sorted by field. Notes are validated only in Notes mode. In `editTask`, a draft error on a missing task returns `TaskInputRejected` rather than `TaskNotFound`.
- **`moveTasks`:**
  - A move to the Inbox ignores the deadline choices.
  - A choice is applied to any task that changes week, even one that has no conflict.
  - `Clear` on a series row counts as a conflict.
- **Ticks:** a tick or untick clears the completion flag. It writes only the item row, not the task's `updated_at`.
- **Gaps left for 3.4/3.5:**
  - Generated occurrences take the series' content mode, but the series items aren't copied into them yet.
  - `changesSeries` ignores checklist changes.
  - The split path takes the draft's content mode.
- **Parity:** the fake validates notes even in Checklist mode; the repository doesn't. The parity tests will flag this.

**Next action:** once the test writer's host-test compile is fixed, run the data host tests, then resume at step 3.4 (`TaskCompletionWriter`).
