V-1 is fixed. The focused data run passed with the test writer's scenario A and B tests included: exit 0, 170 tests, 0 failures, 0 errors.

**Files changed** (both under `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\data\`)
- `TaskDao.kt`: `findCompletedInChainFrom` is renamed to `findAdoptableInChainFrom(chainId, date)`, since the old name no longer fits. Its filter is the reviewer's: rows in the chain dated on or after P that are either completed, or unfinished and dated after their own series' last date.
- `TaskRepository.kt`: `adoptCompleted` is renamed to `adoptFromChain` and uses the new query. The split (step 5) and restart (step 3) KDoc now mention the stray rows.

No schema change. `task/**` and `EditorScope.kt` are untouched.

**Behaviour**
- Split and restart now also relink stray rows: unfinished rows sitting after their own series' last date, which a reopen leaves behind. A stray row moves only if it is:
  - dated on or after P,
  - after the new piece's anchor,
  - on the new piece's grid,
  - within the new piece's end,
  - on a date not already taken.

  It moves with `updateSeriesLink` only, so it keeps its id, edits and completion state. Generation's insert-or-ignore then skips that date.
- When two candidates share a date, a completed row now moves first; before, the earlier row in query order won. A stray row on a date already taken stays where it is.
- Off-grid stray rows stay in their old series. The new piece never generates on an off-grid date, so they cannot be duplicated.
- Unfinished rows inside their own series' range are still not candidates; at or after P the callers have already deleted them, or moved X.
- The I-1 wording in the class and `TaskSeriesEntity` KDoc stays as stated, as V-1 decides. I didn't change it.

**Check**
- Command, from `c:\Users\mmiha\Programming\Dayflow\apps\mobile`: `./gradlew :composeApp:testAndroidHostTest --tests 'app.dayflow.data.*' --console=plain`
- Result: exit 0, BUILD SUCCESSFUL in 2m 51s, across 9 data result files.
- Log: `C:\Users\mmiha\AppData\Local\Temp\claude\s\240966519144\scratchpad\d039-data-tests.log`
- The run used `TaskSeriesChainTest.kt` as of 00:37. These V-1 tests ran and passed:
  - `splitBackToDailyAfterReopeningAHistoryRowKeepsOneRowPerDate` (scenario A)
  - `restartingAfterReopeningARowPastTheStopKeepsOneRowPerDate` (scenario B)
  - `anOffGridStrayRowStaysInItsOldSeriesAndNothingIsGeneratedOnIt`
  - `anOccurrenceBeforeTheBoundaryStillRepeatsAfterAReopen`
  - `theStopSurvivesASplitFromTheOccurrenceBeforeItAndAReopen`
- Both tests in `RecurrenceReviewRegressionTest` passed too.
- **Not run:** non-data host tests, device tests, lint and any device work.

**For the test writer**
- A stray row on a date already taken (by a completed row, or by the anchor) stays in its old series. A test should expect it there, not deleted.
- Tests that call the DAO directly need the new name `findAdoptableInChainFrom`. No test calls it today.
