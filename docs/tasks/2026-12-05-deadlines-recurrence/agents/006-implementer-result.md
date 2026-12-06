D006 (steps 2–3 plus the remaining pure items) is implemented. Main sources compile, `checkSharedSources` passes, and Room exported `2.json`. No test task ran, as instructed, so none of the repository behaviour has been exercised yet. That comes at J2a.

## Migration: AutoMigration(1, 2)
- I declared `autoMigrations = [AutoMigration(from = 1, to = 2)]` on `DayflowDatabase` at version 2. The Room 2.8.5 KMP/KSP setup supports it: KSP generated the migration class from the committed `1.json` and the new `2.json`, so the two can't drift apart.
- Room applies auto-migrations without builder registration, so `buildDayflowDatabase` is unchanged apart from its KDoc. There is still no destructive fallback.
- **Worth knowing:** Room's generated SQL rebuilds `tasks` rather than adding columns with `ALTER TABLE`. It creates `_new_tasks`, copies all 8 v1 columns into it, drops `tasks`, renames, then recreates the three indexes. It also creates `task_series`. Room runs this in one transaction, so it keeps every row, but it is a full table copy. The mandatory v1-fixture test (`TaskMigrationTest`) is the proof. If you'd prefer a plain `ALTER TABLE` migration, I can hand-write one matching `2.json`. The generated SQL is in `composeApp/build/generated/ksp/android/androidMain/kotlin/app/dayflow/data/DayflowDatabase_AutoMigration_1_2_Impl.kt`.
- `1.json` is unchanged. `2.json` has identity hash `d2f32ccb72f908d54441fd467c173d94`, with indexes `index_tasks_week_start`, `index_tasks_due_date` and UNIQUE `index_tasks_series_id_occurrence_date`.

## Changed paths (D006)
- New: `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\data\TaskSeriesEntity.kt` (`TaskSeriesEntity` and the join result `TaskWithSeries`)
- New: `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\schemas\app.dayflow.data.DayflowDatabase\2.json`
- Modified in `commonMain\kotlin\app\dayflow\`:
  - `data\TaskEntity.kt`: `dueDate`, `seriesId`, `occurrenceDate`, all defaulting to null, plus the indexes.
  - `data\TaskDao.kt`: reads go through the LEFT JOIN; due query; insert-or-ignore; series statements.
  - `data\DayflowDatabase.kt`
  - `data\TaskMapping.kt`: `TaskEntity.toTask(repeatRule = null, seriesUntil = null)`, `TaskWithSeries.toTask()`, `LocalDate.toStorage()`. A broken series link throws `IllegalStateException`.
  - `data\TaskRepository.kt`: full implementation.
  - `task\Task.kt`: C-7 `repeatsAfter`.
  - `task\Recurrence.kt`: adds internal `nextOccurrenceDate` and `isOccurrenceDate`.
  - `task\TaskOrdering.kt`: D4 and C-5, plus a new `TaskDueOrder`.
  - `planner\EditorScope.kt`: C-6 normalization.
  - `planner\WeekLabels.kt`: `formatDueLabel`.
  - `planner\PlannerText.kt`: `DUE_TODAY`, `dueOn()`, `overdueSince()`.
- Modified: `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidMain\kotlin\app\dayflow\data\AndroidTaskStorage.kt` (KDoc only)

## Interface deviations
- **`TaskOperations`:** none. It is exactly the J1 version.
- **New public symbols:**
  - `val TaskDueOrder: Comparator<Task>`: dueDate, then createdAt, then id.
  - `fun formatDueLabel(due: LocalDate, today: LocalDate, completed: Boolean): String`
  - `PlannerText.DUE_TODAY`, `PlannerText.dueOn(date: String)`, `PlannerText.overdueSince(date: String)`
- **`TaskRepository` constructor:** unchanged, `(database, clock, newTaskId = …)`. Series IDs come from `SeriesId.random()` and can't be injected. Tests construct it as `TaskRepository(db, clock) { … }`, and a new last parameter would capture that trailing lambda.

## Repository behaviour choices to check in tests
- **Error order in `editTask` (C-8):**
  1. The "repeat needs a due date" check runs first.
  2. If input is invalid, the row is read (no write) so that a "This occurrence changed the repeat" violation throws before `TaskInputRejected`.
  3. Otherwise one immediate transaction reads the row, returns `TaskNotFound`, checks the repeat rule, then writes.
  - Invalid input can therefore now trigger a storage read.
- **Stop, split and one-off-to-recurring** always return `TaskUpdated`. "This and following" with nothing series-wide changed only updates the row, as accepted.
- **Split:** later completed rows move to the new series only if they fall on its grid strictly after the new anchor. A completed row on the anchor date itself stays in the old series, which avoids a unique-index clash with the row being moved.
- **Moved completed rows** keep their `updated_at`. Generation does not touch the series' `updated_at`; stop, split and delete do.
- **`deleteTask`** now reads the row inside a transaction first, so deleting a corrupt row throws.

## Requested fake changes (test writer owns `FakeTaskOperations`)
1. **C-8 order in `editTask`:** the fake checks the "This occurrence changed the repeat" rule after the scripted rejection, validation and lookup. To match the repository, check it as soon as the stored row exists, before `scriptedRejections` and validation.
2. **Due order (optional):** use `TaskDueOrder` in `observeUnfinishedDueThrough` instead of the local comparator. The order is the same, but it would then come from one shared definition.

## Checks
- **Command:** `./gradlew :composeApp:checkSharedSources :composeApp:compileAndroidMain --console=plain`, run from `c:\Users\mmiha\Programming\Dayflow\apps\mobile`.
- **Result:** exit 0, BUILD SUCCESSFUL in 23s. Tasks run: `checkSharedSources`, `kspAndroidMain`, `copyRoomSchemas`, `compileAndroidMain`. No `e:` or `w:` lines from main sources.
- **Log:** `C:\Users\mmiha\AppData\Local\Temp\claude\s\240966519144\scratchpad\d006-compile.log`
- **NOT RUN (per assignment):**
  - all test tasks, so commonTest, androidHostTest and androidDeviceTest weren't compiled;
  - `:androidApp` compile;
  - `build` and lint.

## Next action
Join J2a with the test writer's report. Then a single check runner should run `:composeApp:testAndroidHostTest` on the stable tree, with the migration, series and generation tests first. Steps 4–5 (ViewModel, UI, platform hook) come in my next assignment.
