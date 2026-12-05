**Outcome:** findings 1 and 3 are fixed and verified. Finding 2 is fixed in the source, but the scroll itself still needs the emulator. Finding 4 now depends on the emulator record that V-4 asks for. The repair introduced no new must-fix, and I close the source gate on the condition that the emulator results pass.

I reviewed snapshot `a5d6fb32…a2cd`. The delta from 009 changes only the five files listed. D042 reports the same fingerprint before and after its run: 635 host tests with 0 failed and 0 skipped, `TaskSeriesChainTest` 50/50, `RecurrenceReviewRegressionTest` 2/2. Lint shows 0 errors and the same 2 known warnings, and the schemas are byte-identical.

## Per finding

**1. Reopened history row duplicated by generation (V-1): fixed.**
- **The query** (`c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\data\TaskDao.kt:194-208`): `findAdoptableInChainFrom` now selects rows in the chain dated on or after P that are either completed, or unfinished and dated after their own series' last date. That is the filter I proposed.
- **Adoption** (`c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\data\TaskRepository.kt:432-444`):
  - `adoptFromChain` relinks a candidate only when it is after the new anchor, on the new grid and within the new piece's end.
  - Only one row moves per date, and a completed row goes first.
  - It uses `updateSeriesLink` only, so the row keeps its id, edits and completion state.
  - Split (step 5) and restart (step 3) both call it before generating.
- **Scenario A, traced:** in the second split, S1 (ended Dec 5) is skipped by `clearChainFrom`. But the reopened Dec 8 row is past S1's end, so it becomes a candidate and is relinked to the new piece. Generation's insert-or-ignore then skips Dec 8.
- **Scenario B, traced:** the reopened Dec 12 row sits past the kept S1's end (Dec 10), so it is relinked to the new series. Prepare skips Dec 12.
- **Off-grid stray row:** it stays in S1, and the weekly piece never generates on Dec 12.
- **No unintended candidates:** the only unfinished rows the new filter adds are true stray rows.
  - Rows still inside their own series' range at or after P were already deleted by the callers (`deleteUnfinishedAfter` and `clearChainFrom`).
  - X is excluded because `taken` already holds the new anchor.
  - The old function and query names no longer appear anywhere in the sources.
- **Tests:** the three new tests (`TaskSeriesChainTest.kt:1034-1127`) assert full lists of due dates, the stray row's id, title, unfinished state and series, repeated prepares, a reopen and the chain checker. Before this repair, A and B would each have produced a duplicate.

**2. "Show fewer" scroll hid the preview (V-2): fixed in the source; emulator check pending.**
- `revealCollapsedDueToday` (`c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeeklyPlannerScreen.kt:497-514`) works like this:
  - If the toggle is already fully visible, it leaves the list alone.
  - Otherwise it scrolls the "Due today" heading to the top, waits a frame, and checks again.
  - If the toggle is still not fully visible, it scrolls the toggle to the top.
  - If there is no heading, it falls back to scrolling to the toggle.
- This matches V-2. The trade-off D040 noted, two scroll animations in a row when the section doesn't fit, is acceptable. The emulator check at 200% text will show how it looks.
- `isFullyVisible` is factored out and `revealItem` behaves as before. An interrupted animation ends the launched coroutine with a normal cancellation, so it can't crash.

**3. Debug `println` calls (V-3): fixed.**
- There is no `println` left under `androidHostTest/.../data`. The printed values now sit in assertion messages (`RecurrenceReviewRegressionTest.kt:69` and `:127-131`).
- Every owner assertion and every K-1 field check is unchanged.

**4. Device-harness check replaced by the emulator (V-4): pending evidence.** No code changed for this. It is closed once the emulator evidence explicitly records three things:
- overview rows show no "Due today" subtitle;
- category rows still show "Due today";
- Overdue rows keep their dated labels.

## New must-fix
None.

One remaining edge is acceptable for a stated reason. A stray row that falls on a date already taken by the new anchor stays in its old series. So if the user moves "This and following" onto the date of a reopened stray row, two unfinished rows can share that date. This is the same class as the accepted R-6 case (an explicit move onto an occupied date). It is not new in this repair, and nothing is lost.

## Gate verdict (source)
There are no blocking findings in the reviewed scope, so I close the source gate on the condition that the emulator results pass. The gate covers only what I could check in the source, not anything observed on a device. Please send me the emulator results so I can assess them.

## Remaining evidence gaps
1. **Emulator, on this snapshot's APK:**
   - the V-2 scroll at 200% text or with 10+ tasks due today, including the case where the section doesn't fit;
   - the V-4 label record;
   - overview collapse and expand, and completing tasks while expanded;
   - en-US and en-GB pickers in both flows (Monday first, US month-first and UK day-first entry, pick/save/reopen keeps the date, rotation);
   - the re-enable prompt and both bug sequences, including after a force-stop.
2. **CI:** the three required checks haven't run on the final PR head.
3. **Older Android:** `-u-fw-mon` on API 26–33 isn't verified on a device (the K-6 limitation, to be reported).
4. **Spoken TalkBack:** deferred.
