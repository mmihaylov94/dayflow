**Gate: not closed.** My original findings 1–5 are fixed for the scenarios I reported, and the snapshot 002 checks are green (D017: build exit 0, 581 host tests with 0 failures, lint 0 errors). But the repair introduced two new must-fix holes in how series pieces are ordered and ended, and implementer choice 5 leaves a duplicate. All three are reachable through normal editor actions, and none is covered by the new tests.

## Original findings

1. **Fixed** for the reported scenarios. A split now inherits the chain end, and later pieces are ended (`TaskRepository.kt:301-318`). Covered by `seriesWideEditAfterASplitLeavesOneRowPerDate`, `seriesWideEditAfterASplitDoesNotGrowOnLaterPrepares`, `renamingAfterAStopKeepsTheStop` and `theStopSurvivesASplitFromTheOccurrenceBeforeItAndAReopen`. New findings N1 and N2 still reach this area.
2. **Fixed** for the reported scenario. An occurrence before a split boundary now still repeats (`chainContinues`), and "This and following" reaches later pieces. Covered by `anOccurrenceBeforeASplitBoundaryStillRepeats`, `stoppingBeforeASplitBoundaryEndsTheLaterPieceToo`, `deletingThisAndFollowingBeforeABoundaryReachesTheLaterPiece` and `reEnablingARepeatAfterAStopContinuesWithoutOverlap`. N1(b) still reaches this area.
3. **Fixed.** The lower bound is now `max(A, D − 1)` (line 309): no backlog and no same-series overlap. Covered by the three back-move tests.
4. **Fixed.** The new series anchors at the occurrence date when the due date is unchanged (line 307). The editor's rule text uses `repeatRuleDate` (`EditorScope.kt:46-51`, `TaskEditorScreen.kt:373`). Covered by both moved-due rename tests and the new `EditorScopeTest` cases.
5. **Fixed.** The KDoc at `DayflowDatabase.kt:17-21` now describes the rebuild accurately.

## New must-fix findings

**N1. Pieces are ordered by grid anchor, but R-3/R-4 allow an anchor before the split date (A < D).** The affected queries are `TaskDao.kt:16-21` (the `chainContinues` subquery), `:157-161` (`findLaterPieces`) and `:167-173` (`findChainEnd`).
- **(a) A rename silently ends the schedule.**
  - Weekly series anchored Sat 5 Dec. Change 19 Dec to Fri 4 Dec with "This and following", so the new piece N is anchored 4 Dec.
  - Then rename N's 25 Dec occurrence with "This and following".
  - `findChainEnd` picks the old series, because its 5 Dec anchor is the greatest, and returns its end date of 18 Dec.
  - The newest piece therefore ends before it starts: 1 Jan and 8 Jan are deleted, nothing is regenerated, and the series stops.
- **(b) Duplicates forever after a daily back-move.**
  - Daily series. Change 10 Dec to 8 Dec with "This and following", so N is anchored 8 Dec.
  - The old series' 9 Dec row now opens with Repeat set to None, because N's 8 Dec anchor is not after 9 Dec. Choosing Daily creates an open-ended piece from 9 Dec, which duplicates N every day from 10 Dec.
  - The old series' 8 Dec row is recurring, but its later pieces exclude N (8 Dec is not after 8 Dec). A stop there leaves N running. A rename there creates an open-ended piece from 8 Dec that duplicates N forever.
- **Smallest fix:** store each piece's chain position in a new column, `task_series.start_date`.
  - It is D for split pieces and the anchor for created or converted pieces. v2 is unreleased, so 2.json can be regenerated.
  - Treat an occurrence's position as `max(occurrence_date, its series' start_date)`.
  - Use `start_date` instead of `anchor_date` in the three queries above.
  - Add regression tests for (a) and (b), each followed by a further prepare.

**N2. The chain end can be read from an ended piece, which partially undoes a stop.** `TaskDao.kt:167-173`.
- **Scenario:** in the weekly fixture, rename 2 Jan with "This and following", stop at 12 Dec (this ends the 2 Jan piece with an end date of 1 Jan), then rename 5 Dec with "This and following".
- The chain end is taken from the ended piece (1 Jan) instead of the stop (12 Dec), so 19 Dec and 26 Dec are regenerated after the stop.
- **Smallest fix:** add `AND (until_date IS NULL OR until_date >= anchor_date)` to `findChainEnd`. An active piece always exists when a split is allowed, so a null result can't be mistaken for an open chain.
- **Test:** the scenario above. After a further prepare, nothing should exist after 12 Dec except completed rows.

**N3 (implementer choice 5). Re-enabling a repeat duplicates a completed future occurrence.** `TaskRepository.kt:253-261`.
- **Scenario:** complete 2 Jan early, stop at 19 Dec, then set Weekly again on 19 Dec. The next prepare adds an unfinished 2 Jan row beside the completed one.
- This is the system generating a second occurrence for a date. It differs from the R-6 case, where the user explicitly moved a row onto that date. It also contradicts "never create duplicates" and the completed-row handling a split already does (step 5).
- **Smallest fix:** in the conversion branch, when the task had a series, move the chain's completed rows that are after the anchor and on the new grid into the new series, one per date, reusing the loop at lines 322-330.
- **Test:** the scenario above. After a prepare, 2 Jan has exactly one row, still completed.

Implementer choices 1, 2, 4 and 6 are acceptable as implemented.

## Remaining evidence gaps
- Device and emulator acceptance by dayflow-ui-review has not run. That includes:
  - the in-place v1 to v2 upgrade (it must use the final APK, since 2.json changed and N1 would change it again);
  - the `HeaderSemanticsAcceptanceTest` device run;
  - the time-zone change scenario;
  - the screens at 100% and 200% text.
- CI has not run. Spoken TalkBack stays deferred.

## Next action
Repair round 2 (the last): fix N1–N3 with the regression tests above, then rerun the D017 route. I will re-review only the chain queries, `split` and the conversion branch.
