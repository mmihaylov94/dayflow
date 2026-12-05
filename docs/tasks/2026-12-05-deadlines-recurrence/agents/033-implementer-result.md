Slice A is in, but the focused check could not complete in the real checkout. Test-source compilation fails in D035's in-progress `RecurrenceReviewRegressionTest.kt:137:39`: "Suspension functions can only be called within coroutine body". The local `fun assertHistoryKept` (line 128) calls the suspend `harness.seriesOf(after)` and needs to be marked `suspend`. That file is the test writer's, so I didn't fix it.

To check my change anyway, I copied `apps/mobile` to the scratchpad, made that one-word `suspend` fix in the copy only, and ran the same command there. All data tests passed, including both owner regressions. I've since deleted the copy.

**Files changed** (all under `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\`)
- `task\Task.kt`: `Occurrence.chainActiveAfter: Boolean = false`, with KDoc.
- `data\TaskSeriesEntity.kt`: `TaskWithSeries.chainActiveAfter` (column `series_chain_active_after`), and the series KDoc now states I-1.
- `data\TaskMapping.kt`: maps `chainActiveAfter`.
- `data\TaskDao.kt`:
  - **Join:** new subquery `series_chain_active_after`: another active piece of the chain starts on or before P and has no end or ends on or after P, excluding the row's own series.
  - **Added:** `findActivePiecesFrom(chainId, keepSeriesId, position)` and `deleteUnfinishedFrom(seriesId, date, keepRowId)`.
  - **Changed:** `deleteUnfinishedInSeries` gains `keepRowId`; `findCompletedInChainAfter` becomes `findCompletedInChainFrom` (dated on or after).
  - **Removed:** `findLaterPieces`, `findCompletedInSeries` and `findCompletedAfter`.
- `data\TaskRepository.kt`: `clearChainFrom`, `restart`, `GenerationRange`, `generate`, a P-bounded `adoptCompleted`; `endLaterPieces` is removed and the KDoc updated.
- `planner\EditorScope.kt`: `saveScopeChoice` returns FOLLOWING_ONLY when `!repeatsAfter && chainActiveAfter && edited.repeat != null`, documented as an agent UX default pending owner review (K-4).
- There was no "R-14 follow-up" wording in my files to remove (checked with grep before editing).
- No schema change: 2.json is byte-identical, hash `00082b7445d88d81d02f0982c07b7168`.

**`clearChainFrom(chainId, P, keepSeriesId, keepRowId, now)`** covers each active piece (until is null or on/after its anchor) other than `keepSeriesId` that has no end or ends on or after P:

| Piece | Its end becomes | Unfinished rows deleted |
| --- | --- | --- |
| Starts on or after P | anchor − 1 day (ended) | all, except `keepRowId` |
| Starts before P | P − 1 day (cut back) | those dated on or after P, except `keepRowId` |

Completed rows are never deleted. It returns the pieces as they were before. It is called by split, stop and delete-following (keep = own series S, row = X), and by re-enable (keep = the row's own series, per K-1).

**Re-enable** (`restart`, when the task already had a series S; D is its occurrence date):
1. P = max(D, S's start). Run `clearChainFrom(chain, P, S, X)`. G* is the greatest high-water mark among the cleared pieces.
2. Create the new series N: start P, anchor A, no end, high-water mark = `range.upper`. Move X to (N, A).
3. Adopt completed rows in the chain dated on or after P that are after A, on N's grid and within its end, one per date.
4. Generate the range with no catch-up floor.

A task with no previous series is unchanged: anchor, start and high-water mark are all A.

**K-2 bound** (`GenerationRange`, shared by split step 6 and re-enable):
- lower = max(A, P − 1 day)
- upper = max(lower, min(max(A, G*), E)), where E is the chain end for a split and none for re-enable
- With nothing cleared, upper = lower, so nothing is generated and the high-water mark is max(A, P − 1 day), as R-12 requires.

**Deviations, for your decision**
1. **Split adoption candidates:** split also uses the single P-bounded chain query (K-4 named it only for re-enable). Compared with "S after D plus cleared pieces", this also adopts completed history rows dated on or after P from pieces that ended earlier, when they fall on the new grid. That avoids a completed row and a newly generated unfinished row sharing a date.
2. **Split high-water mark:** it is now max(lower, …) instead of max(A, …). The two differ only in an edge case where the old value would sit below P − 1, which would let later generation fill dates before P.
3. **Split ignores ended pieces:** split now only clears and takes G* from active pieces. The old `findLaterPieces` also included pieces that had already ended.
4. **Extra confirmation in one edge case:** this follows the settled "ends on or after P" rule. Under K-1, the kept old series of a restarted row ends exactly at P, so that row reports `chainActiveAfter = true`. It only matters if the new piece is later stopped at that row and a repeat is added again. The editor would then ask for confirmation, and the old series would be cut back to P − 1 day, which deletes nothing.

**Focused check**
- **Real checkout,** from `c:\Users\mmiha\Programming\Dayflow\apps\mobile`: `./gradlew :composeApp:testAndroidHostTest --tests 'app.dayflow.data.*' --console=plain`. Exit 1 at `compileAndroidHostTest`, on the test-file error above. Main sources compiled. Log: `C:\Users\mmiha\AppData\Local\Temp\claude\s\240966519144\scratchpad\d033-data-tests.log`
- **Isolated copy:** same command, exit 0, BUILD SUCCESSFUL. 9 result files, 165 tests, 0 failures, 0 errors. Both `restartingAPreservedOccurrenceKeepsOneTaskPerDate` and `restartingAStoppedSeriesKeepsCompletedHistory` passed with the narrowed line 119. Log: `C:\Users\mmiha\AppData\Local\Temp\claude\s\240966519144\scratchpad\d033-data-tests-copy.log`
- The copy included D034's in-progress planner files and whatever the test writer had on disk then (`TaskSeriesChainTest.kt` changed at 00:06). The copy's 2.json matched the repo's.
- **Not run:** the data tests in the real checkout, all non-data tests, device tests and lint.

**Test changes needed (test writer)**
- Mark `assertHistoryKept` as `suspend` (`RecurrenceReviewRegressionTest.kt:128`).
- Nothing changes for tests that only use `Occurrence` (the new field defaults to false) or that use the `TaskDao` methods tests call (`findById`, `insert`, `observeByWeek`).
- Coverage worth adding for deviations 1 and 4: split adopting history from ended pieces, and `chainActiveAfter` on a restarted row.
