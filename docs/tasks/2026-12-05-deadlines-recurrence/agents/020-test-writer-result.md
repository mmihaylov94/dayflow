**D020: regressions for R-7, R-8 and R-9 are written. I ran nothing, so none of this has been compiled or run.**

## Files

- **`RecurrenceTestSupport.kt`** (`apps/mobile/composeApp/src/androidHostTest/kotlin/app/dayflow/data/`): `SeriesRow` gains `startDate`, and the raw SELECT now ends `chain_id, start_date`.
- **`TaskSeriesChainTest.kt`** (same folder): 12 new tests, 35 in the class. I added imports for `EditorFields`, `ScopeChoice`, `deleteScopeChoice` and `saveScopeChoice`. Test names are 80 characters or less including the class name.
- **`moveThisAndFollowing(due, to)`** and **`fieldsOf(task)`:** two new helpers in the class.
- **`commonTest` and `androidDeviceTest`:** no changes.

## Tests added

- **N1(a):** `renamingAfterAWeeklyMoveBackKeepsTheNewestPieceRunning`.
  - Move 19 Dec to Fri 4 Dec, then rename 25 Dec.
  - The Fridays 4 Dec, 25 Dec, 1 Jan and 8 Jan are present, with 5 and 12 Dec kept.
  - Two further prepares add 15 and 22 Jan exactly once.
- **N1(b), daily move 10 Dec to 8 Dec:**
  - `aDailyMoveBackLeavesTheOldNinthOfDecemberRepeatingWithScopes`: the old 9 Dec row has `chainContinues`, is recurring, shows Daily, and offers both scopes for delete and save. It is still recurring after a reopen.
  - `stoppingTheOldEighthAfterADailyMoveBackEndsTheNewPieceToo`: nothing exists after 8 Dec, including after a further prepare.
  - `renamingTheOldEighthAfterADailyMoveBackLeavesOneRowPerDate`: the dates are exactly 5 to 20 Dec, and still one per date after two further prepares to 22 Dec.
- **N2:** `aStopSurvivesARenameAfterALaterPieceWasEnded` and `aStopWithNoCompletedRowsSurvivesTheSameRename`.
  - Rename 2 Jan, stop at 12 Dec, rename 5 Dec, then prepare to 1 Mar.
  - Only 5 and 12 Dec remain.
  - In the completed-row variant, 9 Jan is completed before the stop and stays, and is the only row after 12 Dec.
- **N3:**
  - `reEnablingARepeatDoesNotDuplicateACompletedFutureOccurrence`: complete 2 Jan, stop at 19 Dec, re-enable Weekly on 19 Dec, then prepare. 2 Jan has one row, with the same id and completion time, and a second prepare changes nothing.
  - `aCompletedRowOnADailyGridStaysOnceWhenRepeatIsReEnabled`: the same with Daily.
- **`start_date`:**
  - `aCreatedSeriesStartsAtItsAnchor` covers both create and one-off conversion.
  - `aSplitPieceStartsAtTheSplitDateWhateverItsAnchor` checks anchor 4 Dec with start 19 Dec, and anchor 13 Dec with start 12 Dec, after a reopen too.
  - `aSplitWithTheDueDateUnchangedStartsAndAnchorsAtTheSplitDate` and `aResumedSeriesStartsAtItsAnchor` cover the remaining cases.

## Assumptions to reconcile at the join

- **Moved row on a stop:** stopping from the old 8 Dec row ends the new piece with its unfinished rows deleted, per C-13. That may include the moved row due 8 Dec. The stop test therefore only asserts that every row is due on or before 8 Dec, not whether the moved row survives.
- **Moved row on a rename:** the rename test expects exactly one row per date, 5 to 20 Dec. That means the moved row's 8 Dec slot is replaced, not duplicated. This follows the reviewer's "one row per date from 8 Dec", but it is the assertion most likely to need correcting.
- **Active pieces:** I assumed the chain end is read from active pieces ordered by `start_date`, and that a later piece N is active when its end is null or on or after its anchor. By that definition the old series stays active while an ended `start_date`-later piece does not.
- **Completed rows on re-enable:** they move into the new series when they are after the anchor and on its grid.
- **Sequential splits:** a second split of the old series' 12 Dec, run after the 19 Dec to 4 Dec move, deletes the earlier piece's unfinished rows, including its moved 4 Dec row. I did not assert that row's fate.
- **Unchanged from before:**
  - A conversion generates nothing beyond its anchor, so the following `prepare` fills the rest.
  - No product signatures changed.

## R-10 list scroll

There is no host or `commonTest` seam for R-10. The behaviour lives in `LazyListState` handling in `WeeklyPlannerScreen.kt` and `App.kt`, so it needs a Compose UI test or the emulator. I added no test for it. `HeaderSemanticsAcceptanceTest` is in `androidDeviceTest` and has never run on a device; a scroll test would be an emulator job, not a host one.

## Next action

Wait to be resumed for the integrated run. Then I will reconcile, run the full D017 route with fresh fingerprints and the schema comparison, and report any product defect with test, assertion, expected and actual.
