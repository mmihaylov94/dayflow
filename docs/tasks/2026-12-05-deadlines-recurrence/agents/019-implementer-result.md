All four repairs (R-7 to R-10) are in, and the assigned compile check passed. No tests were run, as the brief asked.

**Changed files**
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\data\TaskSeriesEntity.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\data\TaskDao.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\data\TaskRepository.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeeklyPlannerScreen.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\schemas\app.dayflow.data.DayflowDatabase\2.json` (regenerated)

**Schema**
- `task_series` has a new `start_date TEXT NOT NULL` column, after `anchor_date`. `AutoMigration(1, 2)` is unchanged.
- The new identity hash is `00082b7445d88d81d02f0982c07b7168` (it was `b532fd967b7f9d033dc62b180aa200e1`).
- The generated migration (`build/generated/ksp/android/androidMain/kotlin/app/dayflow/data/DayflowDatabase_AutoMigration_1_2_Impl.kt`) creates `task_series` with `start_date` and the `chain_id` index. The column can be NOT NULL without a default because the migration creates the table rather than altering it.
- The DAO change matches the test-writer contract: `RecurrenceTestSupport.kt` already reads `start_date`.

**Behaviour**
- **R-7 (chain position):**
  - A created or converted series starts at its anchor.
  - A split piece starts at the split occurrence's position, max(D, S's start).
  - The "chain continues" check is now `later.start_date > MAX(tasks.occurrence_date, task_series.start_date)` and still requires the later piece to be active.
  - `findLaterPieces` compares `start_date > :position`. Stop, delete-following and split all pass the position max(D, S's start).
  - Later pieces are still ended with until = anchor − 1, so they generate nothing.
- **R-8:** `findChainEnd` only looks at active pieces (until is null or on/after the anchor), takes the greatest `start_date`, and breaks ties by `created_at` then `rowid`. It returns null when no piece is active.
- **R-9:** I moved split step 5 into a helper, `adoptCompleted(series, rows)`. It reads the rule, anchor and until from the new series and moves rows that are after the anchor, on or before the until date and on the grid, one per date with the earliest row winning.
  - Split calls it with the same rows as before.
  - Re-enabling a repeat on an occurrence that already had a series calls it with that chain's completed rows after the new anchor. These come from a new DAO query, `findCompletedInChainAfter(chainId, date)`, which joins on `chain_id`. It runs after the task itself has moved to the new anchor, so the task is not picked up again.
- **R-10:** a new `KeepAtTopEffect` runs after each successful composition, before the new rows are laid out.
  - When the first row key changes and the list was at the top (index 0, offset 0), it calls `listState.requestScrollToItem(0)`. This public API, available since Compose foundation 1.7, overrides the usual behaviour of keeping the old first row in place.
  - A list the user has scrolled is left alone.
  - It does not fight the reveal: the reveal waits a frame and only scrolls if the saved task's row is not fully visible.
  - Growth below an existing first row needs no handling, because the anchored first row stays at index 0.

**Choices left open**
1. **Split start in an edge case:** I set a split piece's start to max(D, S's start), not D alone. The two differ only when you re-split a task whose earlier split moved it to an anchor before its piece's start. Using D alone there would place the new piece before its predecessor and drop the "continues" flag on that predecessor's rows between the two dates. Please confirm this reading of "D for split pieces".
2. **Which rows R-9 moves:** I took "that chain's completed rows" to mean completed rows in every piece of the chain dated after the new anchor. The converted series still has no end date (unchanged).
3. **Possible duplicates (outside R-9):** if a piece was stopped at task X, it still counts as active. Re-enabling a repeat on X with an anchor before X can then regenerate dates where that piece has *unfinished* rows between the anchor and X, giving duplicates. R-9 only covers completed rows, so I made no change; I'm raising it for triage.

**Check**
- Command, from `c:\Users\mmiha\Programming\Dayflow\apps\mobile`: `./gradlew :composeApp:checkSharedSources :composeApp:compileAndroidMain :androidApp:compileDebugKotlin --console=plain`
- Result: exit 0, BUILD SUCCESSFUL in 40s, no Kotlin warnings.
- Log: `C:\Users\mmiha\AppData\Local\Temp\claude\s\240966519144\scratchpad\d019-compile.log`

**Not run:** host and device tests, test-source compilation, and anything on a device or emulator (acceptance is ongoing and I didn't touch it). R-10 needs a check on the emulator. No fake changes are needed, because `TaskOperations` did not change.
