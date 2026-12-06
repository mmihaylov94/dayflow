D041 is written. I ran nothing, so none of it has been compiled or run.

## Changed files
Both are under `apps/mobile/composeApp/src/androidHostTest/kotlin/app/dayflow/data/`.

**`RecurrenceReviewRegressionTest.kt` (V-3)**
- All four `println` calls are gone. The values they printed now sit in assertion messages:
  - the stray 8 Dec row's editor repeat is in the `chainActiveAfter` assertion message;
  - the 8 Dec series id before and after, and its `completedAt`, are in the editor-repeat assertion message in `assertHistoryKept`.
- No owner assertion changed.

**`TaskSeriesChainTest.kt` (V-1)**
- **Helper:** `editTitleOf(due, title)` makes an individual "This occurrence" title edit.
- **`splitBackToDailyAfterReopeningAHistoryRowKeepsOneRowPerDate` (scenario A):**
  - Steps: daily from 5 Dec. Give 8 Dec an individual title, then complete it. Split 6 Dec and following to weekly, reopen 8 Dec, then split 6 Dec and following back to daily.
  - Assertions after a prepare through 20 Dec: exactly one row per date from 5 to 20 Dec, and the 8 Dec row keeps its id and title, is unfinished, and now belongs to the new piece's series.
  - It also asserts no growth after prepare runs through 27 Dec (twice), and after a reopen plus a further prepare. The chain checker runs after each step and at the end.
- **`restartingAfterReopeningARowPastTheStopKeepsOneRowPerDate` (scenario B):**
  - Steps: daily from 5 Dec. Give 12 Dec an individual title, then complete it. Stop at 10 Dec, reopen 12 Dec, then set Daily again on the 10 Dec row.
  - The pre-restart state is asserted as 5 to 10 Dec plus the stray 12 Dec.
  - After the restart there is one row per date from 5 to 20 Dec. The 12 Dec row keeps its id and title, is unfinished, and joins the new piece's series.
  - It also asserts no growth after repeated prepares and a reopen, and the chain checker passes.
- **`anOffGridStrayRowStaysInItsOldSeriesAndNothingIsGeneratedOnIt`:**
  - Same setup as B, but weekly from Thursday 10 Dec. Saturday 12 Dec is off that grid.
  - The dates are 5 to 10 Dec, then 12, 17 and 24 Dec (9 rows).
  - The 12 Dec row keeps its id, title and its original series id. It stays a single row after a prepare and a reopen.

## Assumptions to reconcile at the join
- **Relinking:** V-1 relinks stray unfinished rows into the new piece when they are on its grid and at or after P. So scenarios A and B expect the stray row's series to equal the new piece's series, and the off-grid case expects the old series.
- **Split timing:** I assert split results only after a `prepare`, not right after the edit, because whether the split itself generates up to the old high-water mark depends on how G* is computed.
- **Tolerated generation:** if the split or restart generates up to the old high-water mark, no assertion breaks.
- **Reopen:** I use `repository.reopenTask(id)`.
- **Individual edits:** the title edit happens before the row is completed, while it is still recurring and the edit is a plain "This occurrence" change.
