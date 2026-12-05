**Outcome:** No blocking findings in the reviewed scope. R-12 is fixed, and the host tests on snapshot 004 back it up. R-13 is fixed in the source, but its device check is still running, so I can't close the gate for R-13 until I've seen that result.

I reviewed the snapshot with fingerprint `23c55047…c44f`. The delta from 003 changes exactly three paths: `TaskRepository.kt`, `WeeklyPlannerScreen.kt` and `TaskSeriesChainTest.kt`. D026 reports the same fingerprint before and after its run, so the snapshot didn't move during verification.

## Per item

**1. N4 (R-12): fixed.**
- **Re-enable branch** (`c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\data\TaskRepository.kt:255-277`):
  - The position P is now taken from the stored series (`oldSeries.positionOf(date)`).
  - The new series stores `startDate = P` and `generatedThrough = max(A, P − 1)`. Without an old series, both are still the anchor. This matches R-12(a).
- **Split** (`TaskRepository.kt:325-335`): the lower bound is `max(anchor, position.dayBefore())`, and the new piece starts at the same P. This matches R-12(b).
- **Scenario (a), traced by hand:**
  - After the re-enable, the new piece S2 has anchor 8 Dec, start 10 Dec and a high-water mark of 9 Dec.
  - Stopping the old 9 Dec row now finds S2 through `findLaterPieces` (start 10 > 9) and ends it.
  - Under the snapshot-003 code, S2 started on 8 Dec, so it was missed and its rows from 10 Dec stayed.
- **Scenario (b), traced by hand:**
  - When the moved row (on 8 Dec, in a piece that starts 10 Dec) is renamed with "This and following", the lower bound is now max(8, 9) = 9. Generation covers (9, 20], so no second 9 Dec row is created.
  - Under the snapshot-003 code the lower bound was 8, which regenerated 9 Dec next to the old one.
  - I also traced re-enabling that moved row after stopping it. Before R-12 this would have duplicated 9 Dec; now it doesn't.
- **Tests** (`c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidHostTest\kotlin\app\dayflow\data\TaskSeriesChainTest.kt:714-800`):
  - The four new tests assert the stored start date, every due date, one row per date, row ids and titles, and that repeated prepares change nothing.
  - (a) and (b) would each fail against the 003 logic.
  - D026 reports 598 host tests with 0 failed and 0 skipped, including all 40 `TaskSeriesChainTest` tests. No assertion was weakened.
- **D024 note** (re-enabling with a later due date, A > D, stores start = P, which is earlier than A): consistent with how split pieces work. Generation still starts after A. Accepted.
- **KDoc:** the comments on the re-enable branch, split steps 3 and 6, and `newSeries` match the code.

**2. R-10 re-entry gap (R-13): fixed in the source; device check pending.**
- **New `KeepAtTopEffect`** (`c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeeklyPlannerScreen.kt:412-420`):
  - The remembered key is gone. The new first key is compared with the first key of the list's last layout, taken from `listState.layoutInfo`.
  - The list state is hoisted in `App.kt:41` and survives the editor, so an overview that appears while the editor is open, or in the same frame it closes, is now caught. Previously the remembered key was re-seeded on re-entry.
- **Same-screen path:** R-10's original case, with the overview appearing while the weekly screen is showing, behaves as before.
- **Edge cases:**
  - The `laidOutFirstKey != null` guard means nothing happens before the first layout, so the first launch and a restored list are unaffected.
  - Calling it again before the next layout is harmless because it is idempotent.
  - A scrolled list is left alone.
  - `revealItem` waits a frame before measuring, so a reveal still runs after the scroll to the top.
- **Not checked by me:** the claim that `LazyListState` keeps its last layout after the `LazyColumn` leaves composition rests on the implementer reading the Compose foundation 1.13.0 source. I didn't verify it. The emulator check covers it.

**3. R-14 (adoption range on re-enable): acceptable for now.**
- **What it does:** completed rows dated between A and P are relinked to the new series. They stay completed and their dates don't change.
- **No duplicates or lost rows:** the new series never generates on or before P − 1, and its later splits use a lower bound of at least P − 1.
- **Later splits are unaffected:** I traced splitting the old series at an earlier date. The relinked row ends up adopted the same way as if it had stayed in the old series.
- **Net effect:** only which series a past completed row belongs to differs. Nothing visible changes.

## New must-fix
None.

## Gate verdict
- **R-12:** closed.
- **R-13:** the source review is clean, but the gate stays conditional until the snapshot-004 emulator re-entry result arrives and I've assessed it. R-13 was accepted as should-fix. If the device check fails, that needs an owner decision, because no further repair round is planned.

## Remaining evidence gaps
1. **R-13 re-entry on the snapshot-004 APK:** still running. There is no host-test seam for it, so this device check is the only evidence.
2. **R-10 same-screen path:** observed only on the snapshot-003 APK. Since `WeeklyPlannerScreen.kt` changed in 004, it should be watched again on the 004 APK. This can be part of the same emulator run.
3. **Device evidence from snapshot 003 that I'd keep:**
   - The in-place upgrade still applies: the schema is unchanged (2.json hash `00082b74…7168` is byte-identical), and `TaskRepository.kt` changes don't touch migration.
   - `HeaderSemanticsAcceptanceTest` 3/3 still applies: the only screen change is the scroll effect, which doesn't affect header semantics.
4. **Still outstanding:** CI hasn't run, and TalkBack is deferred.
