Repair round 1 is in: C-13 series chains fix R-1 to R-4, and R-5 is a KDoc fix. Main sources and `:androidApp` compile, `checkSharedSources` passes, and KSP regenerated `2.json` with `chain_id`. No test task ran, as instructed, so none of the new chain behaviour has been exercised yet; that waits for D016's regressions.

## Changed paths
In `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\`:
- `data\TaskSeriesEntity.kt`
- `data\TaskDao.kt`
- `data\TaskMapping.kt`
- `data\TaskRepository.kt`
- `data\DayflowDatabase.kt` (KDoc only, R-5)
- `task\Task.kt`
- `planner\EditorScope.kt`
- `planner\TaskEditorScreen.kt`

Plus the regenerated `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\schemas\app.dayflow.data.DayflowDatabase\2.json`. `1.json` is unchanged and `AutoMigration(1, 2)` stays.

## Interface and schema changes
- **`Occurrence`** (settled contract kept):
  ```kotlin
  data class Occurrence(val seriesId: SeriesId, val occurrenceDate: LocalDate, val rule: RepeatRule,
      val seriesUntil: LocalDate?, val chainContinues: Boolean = false)
  repeatsAfter = seriesUntil == null || nextOccurrenceDate(rule, occurrenceDate) <= seriesUntil || chainContinues
  ```
- **`task_series`:**
  - New column `chain_id TEXT NOT NULL`, placed after `id`.
  - New index `index_task_series_chain_id`.
  - New identity hash `b532fd967b7f9d033dc62b180aa200e1`.
  - The generated migration now creates that index too.
- **Join:** it adds `series_chain_continues`. That flag is true when another series in the same chain is anchored after the row's occurrence date and has not ended (its end date is empty or on or after its anchor). Rows with no series get 0.
- **New pure helper** in `EditorScope.kt`: `fun repeatRuleDate(occurrence: Occurrence?, initial: EditorFields, edited: EditorFields): LocalDate?`. It returns the occurrence date when the task repeats after this occurrence and the due date is unchanged in this edit; otherwise it returns the edited due date. The editor's rule text now uses it (R-4).
- **DAO additions** (internal):
  - `deleteUnfinishedInSeries`, `findCompletedInSeries`, `findLaterPieces`, `findChainEnd`;
  - `updateUntil` can now only move an end date earlier.
- `TaskOperations` is unchanged.

## Repository behaviour (C-13 as written)
- **Split:**
  1. Read the chain end E first.
  2. End the old series S the day before the occurrence date D, and delete its unfinished rows after D.
  3. End every later series in the chain (its end becomes the day before its anchor) and delete its unfinished rows.
  4. Create the new series N in the same chain, ending at E. Its anchor A is D when the due date is unchanged (the row keeps its own due date, R-4), otherwise the new due date.
  5. Generate N's dates in (max(A, D − 1), min(max(A, G*), E)], where G* is the highest generated-through date across S and the later series. N's generated-through becomes max(A, that upper bound).
- **Stop:** S ends at D, and later series are ended as above.
- **Delete "This and following":** S ends at D − 1, this row and S's later unfinished rows are deleted, and later series are ended.
- **Turning repeat back on:** the new series inherits the old series' chain when the task had one; otherwise it starts its own.
- **Create with repeat:** the series' chain is its own ID.

## Choices where C-13 was silent
1. **Tie in the chain end.** When two series share the greatest anchor, the one created last wins (ordered by `created_at DESC, rowid DESC`).
2. **End dates only move earlier.** `updateUntil` never extends an end. This keeps a stop in place if a kept completed row past S's end starts a "This and following".
3. **Completed rows moved into N.** They come from S's rows after D and from every later series. They are taken in date order and move only if they are after A, on or before E, on N's grid, and their date isn't already used. Other completed rows stay where they are as history.
4. **The new series' end date.** If E is before A, N ends before it starts and generates nothing. The moved row is then not recurring.
5. **Turning repeat back on generates nothing further** and leaves the new series open-ended. Completed rows of the ended chain on the same dates can therefore sit beside new occurrences, in different series. C-13 doesn't cover this.
6. **Rule text when the repeat is re-enabled.** On a task whose chain has ended, the rule text uses the due date, matching where the new series will anchor.

## Requested fake change (test writer)
- In `FakeTaskOperations`, the "This and following" split anchors the new synthetic series at the draft due date. To match R-4, it should anchor at `occurrence.occurrenceDate` when the draft due date equals the stored due date, keeping the row's own due date. Nothing else is needed: the fake stays row-level, and the `chainContinues = false` default keeps it compiling.

## Checks
- **Command:** `./gradlew :composeApp:checkSharedSources :composeApp:compileAndroidMain :androidApp:compileDebugKotlin --console=plain`, run from `c:\Users\mmiha\Programming\Dayflow\apps\mobile`.
- **Result:** exit 0, BUILD SUCCESSFUL in 50s. `checkSharedSources`, `kspAndroidMain` (schema export), `compileAndroidMain` and `androidApp:compileDebugKotlin` all ran, with no errors or warnings from main or app sources.
- **Log:** `C:\Users\mmiha\AppData\Local\Temp\claude\s\240966519144\scratchpad\d015-compile.log`
- **NOT RUN:** test compile and run, `build`/lint, and the emulator.
- **Git note:** `git status` shows `2.json` as staged-added (`A `). I didn't stage it; the file on disk does contain `chain_id`. Whoever stages for the commit should check that the staged copy is the regenerated one.

## Next action
Join with D016's regressions. Then one check runner runs the full host suite, the build and lint on this snapshot, followed by a re-review of the split, stop and delete paths.
