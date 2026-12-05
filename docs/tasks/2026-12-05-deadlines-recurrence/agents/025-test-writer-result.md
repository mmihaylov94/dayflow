D025 is written: the R-12 regressions for N4(a) and N4(b) are in `TaskSeriesChainTest`. I ran nothing, so none of it has been compiled. `TaskSeriesChainTest` now has 40 tests, 4 of them new. The only file touched is `apps/mobile/composeApp/src/androidHostTest/kotlin/app/dayflow/data/TaskSeriesChainTest.kt`. `RecurrenceTestSupport.kt` is unchanged, since `SeriesRow` already has `startDate`. Test names are about 80 characters or less including the class name.

## New tests

A shared helper `reEnabledEarlier()` sets up the N4(a) scenario. It runs the daily fixture (5 to 20 Dec), stops at 10 Dec, sets Daily again on the 10 Dec row with due 8 Dec, then prepares through 20 Dec.

- **`aReEnabledSeriesStartsAtTheOccurrencePositionNotItsAnchor`**
  - The re-enabled series has anchor `2026-12-08` and start `2026-12-10`.
  - The dates are 5, 6, 7, 8, 8 and 9 Dec, then each of 10 to 20 Dec once.
- **`stoppingOldNinthAfterReEnableMovedEarlierEndsTheNewPiece`**
  - The old 9 Dec row is recurring. Stopping it with "This and following" leaves every row due on or before 9 Dec.
  - The 9 Dec row keeps its id, has exactly one row on that date, and is no longer recurring.
  - Two further prepares add nothing.
- **`renamingOldNinthAfterReEnableMovedEarlierLeavesOneRowPerDate`**
  - Renaming the old 9 Dec row leaves exactly one row per date from 9 Dec, with every title renamed.
  - Further prepares reach 22 and then 24 Dec with no duplicates.
- **`renamingMovedRowAfterADailyMoveBackLeavesOneRowPerDate`** (N4(b))
  - Move 10 Dec to 8 Dec with "This and following", then rename the moved row the same way.
  - The dates stay 5, 6, 7, 8, 8, 9, then 10 to 20 Dec once each.
  - The old 9 Dec row keeps its title, and rows from 10 Dec are renamed.
  - The second split piece starts at `2026-12-10`.
  - Further prepares add only 21, 22 and 23 Dec.

The stop test asserts nothing about the R-6 moved row, because it is expected to be deleted when the new piece ends. The rename tests assert one row per date only from 9 Dec onward.

## Assumptions to reconcile

- **Start date:** R-12's position, P = max(D, the series' start), also sets the start of a split piece. For the moved row in N4(b), P is 10 Dec (max of 8 Dec and the piece's 10 Dec start), so the new piece starts 10 Dec. If the implementer keeps `max(D, old start)` for the split's own `start_date` and uses P only for the lower bound, this still holds.
- **Re-enable start date:** it is P, which is the old row's position, 10 Dec, not the anchor 8 Dec. The optional start-date assertion is included in the first test.
- **Moved 8 Dec row:** in N4(a)'s stop and rename, the moved 8 Dec row in the re-enabled piece may be deleted when that piece is ended. I left that unasserted.
- **N4(b) rename:** the old piece, with the moved row at position 10 Dec, ends before its anchor and its 10 to 20 Dec rows are regenerated, so the totals stay the same as before the rename.

## R-13

The `KeepAtTopEffect` re-entry case has no host seam. It depends on `LazyListState` and recomposition in `WeeklyPlannerScreen.kt`, so it needs a Compose UI test or the emulator. I added no test for it.

I'm waiting to be resumed for the integrated run, with fresh fingerprints and the schema comparison.
