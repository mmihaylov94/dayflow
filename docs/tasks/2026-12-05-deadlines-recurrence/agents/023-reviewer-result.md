**Gate: not closed for the reviewed scope.** D018 findings N1, N2 and N3 and R-11 are fixed and covered by tests, and snapshot 003's checks are green (D022: build exit 0, 594 host tests with 0 failures, 36 `TaskSeriesChainTest` tests passing, lint 0 errors, 2.json unchanged by the build). One residual must-fix remains, and so does one non-blocking timing gap in R-10. Both fixes are small. Since repair rounds are exhausted, the coordinator has to decide whether to fix them or accept them for the owner.

## D018 findings
- **N1 (R-7): fixed.** Each piece now has a chain position (`start_date`). It is used in the `chainContinues` subquery (`TaskDao.kt:20`), in `findLaterPieces` (`:163`) and when ordering `findChainEnd` (`:176`). The repository passes the occurrence's position, `positionOf` (`TaskRepository.kt:354, 368`). The tests are `renamingAfterAWeeklyMoveBackKeepsTheNewestPieceRunning`, `aDailyMoveBackLeavesTheOldNinthOfDecemberRepeatingWithScopes`, `stoppingTheOldEighthAfterADailyMoveBackEndsTheNewPieceToo` and `renamingTheOldEighthAfterADailyMoveBackLeavesOneRowPerDate`.
- **N2 (R-8): fixed.** The chain end is now read only from active pieces (`TaskDao.kt:175`). The tests are `aStopSurvivesARenameAfterALaterPieceWasEnded` and `aStopWithNoCompletedRowsSurvivesTheSameRename`.
- **N3 (R-9): fixed.** `adoptCompleted` is shared by split and re-enable (`TaskRepository.kt:265, 341-351`). The tests are `reEnablingARepeatDoesNotDuplicateACompletedFutureOccurrence` and `aCompletedRowOnADailyGridStaysOnceWhenRepeatIsReEnabled`.
- **R-11: fixed for its scenario.** When a task that had a series gets a repeat again, the new series' high-water mark is `max(A, D − 1)` (`TaskRepository.kt:261`). The test is `reEnablingADailyRepeatMovedEarlierGeneratesNothingBeforeTheOldDate`. A follow-up edit still fails; see N4.

## Residual must-fix

**N4. Two places still use the row's occurrence date or anchor instead of its chain position.** The position is `max(D, its series' start)`, and it can be later than the occurrence date after a due date was moved earlier.
- **(a) Indefinite duplicates.** `TaskRepository.kt:259-262` starts a re-enabled series at its anchor.
  - Daily series from 5 Dec, stopped at 10 Dec. Daily is set again on 10 Dec with the due date moved to 8 Dec (R-11's own scenario), so the new piece starts 8 Dec.
  - The old 9 Dec occurrence still repeats. A later "This and following" on it looks for pieces starting after 9 Dec, so it misses the new piece.
  - A stop there leaves the new piece running. A rename there creates a second open-ended piece from 9 Dec, which duplicates every day from 10 Dec indefinitely.
- **(b) Bounded duplicates.** The lower bound at `TaskRepository.kt:314` uses D instead of the position.
  - After moving 10 Dec to 8 Dec with "This and following", rename that moved row with "This and following".
  - D is now 8 Dec, so 9 Dec is regenerated beside the old piece's 9 Dec row.
- **Smallest fix:**
  - At line 314, use `maxOf(anchor, old.positionOf(date).dayBefore())`.
  - In the re-enable branch, set `startDate = P` and `generatedThrough = maxOf(anchor, P.dayBefore())`, where P is computed from the stored series via `positionOf`.
  - The existing tests stay valid, because P equals D in their scenarios.
- **Tests to add:** (a) and (b), each followed by a further prepare.
- **If it is accepted instead**, the reason would be: it needs a due date moved earlier followed by a later "This and following" edit on an occurrence between the two dates; the duplicates are visible and can be removed by deleting a piece. This still conflicts with "never create duplicates", so I don't recommend accepting it.

## R-10 assessment

R-10 is implemented correctly for the common order of events: the weekly screen returns without the overview, then it appears. One gap remains, which is should-fix but not blocking.

`KeepAtTopEffect` (`WeeklyPlannerScreen.kt:411-422`) records the first row key in `remember`, so the record is reset whenever the weekly screen re-enters composition after the editor. The overview can already be present at that point, either because the due list updates in the same frame the editor closes, or because midnight passed while editing. In that case no change is detected, the list keeps the old first category as its anchor, and the overview is again scrolled out of view.

**Suggested fix:** compare against the last laid-out first key, `listState.layoutInfo.visibleItemsInfo.firstOrNull()?.key`, or keep the record next to `listState` in `App`. Emulator evidence on snapshot 003 decides whether the observed path is fixed.

## Optional
- R-9 adoption on re-enable picks completed rows dated after the anchor. When the anchor is earlier than D, that relinks earlier history rows in (A, D) into the new piece. It does no visible harm. Limiting it to rows at or after the position would keep that history where it was.

## Remaining evidence gaps
- Emulator runs on the snapshot-003 APK are in progress:
  - the in-place v1 to v2 upgrade (2.json changed again, so it must use this APK);
  - R-10 at the top of the list;
  - many due tasks at 100% and 200% text;
  - `HeaderSemanticsAcceptanceTest`.
- CI has not run. Spoken TalkBack stays deferred.

## Next action
Decide on N4: the two one-line fixes plus two tests, then the D022 route rerun and a confirmation of the R-10 emulator result. If N4 is fixed and the emulator confirms R-10, my gate closes for the reviewed scope.
