The FU1 and FU2 regressions are written, and 15 of them fail on the current code for the reasons in the findings. I could reproduce both findings. Nothing is committed and no production code changed.

I ran `./gradlew.bat :composeApp:testAndroidHostTest --tests app.dayflow.planner.WeeklyPlannerEditorMoreTest --tests app.dayflow.planner.WeeklyPlannerDraftTest --tests app.dayflow.data.TaskSplitReminderTest` from `apps/mobile`. It exited 1 with 53 tests, 15 failed. The 38 others are existing tests plus 7 new controls that pass.

## Files changed
- `apps/mobile/composeApp/src/commonTest/kotlin/app/dayflow/planner/WeeklyPlannerEditorMoreTest.kt`: replaced `aSplitThatMovesTheRowAWeekMeasuresTheReminderMovedWithIt` with five tests.
- `apps/mobile/composeApp/src/commonTest/kotlin/app/dayflow/planner/WeeklyPlannerDraftTest.kt`: replaced the two m1 tests with nine behavioural tests. They use only the fake draft store's `stored` and the restored editor, with no new production API.
- `apps/mobile/composeApp/src/androidHostTest/kotlin/app/dayflow/data/TaskSplitReminderTest.kt`: new, seven tests on the Room harness.

## FU1: fail (7 of 13)
| Test | Result | Failure |
|---|---|---|
| EditorMore `anExplicitlyPickedReminderOnTheRowsNewDayIsSavedAsEntered` | FAIL | "saved, not refused as outside the occurrence window": the editor is still open |
| EditorMore `anExplicitReminderThatReplacesADifferentStoredOneIsSavedAsEntered` | FAIL | "saved": the editor is still open |
| EditorMore `anExplicitlyPickedReminderOnTheOldDayStaysThereInsteadOfMovingAWeek` | FAIL | expected `2026-12-11T09:00`, was `2026-12-18T09:00` |
| EditorMore `anInheritedReminderMovesWithTheUndatedRowToItsNewDay` | FAIL | expected `2026-12-15T09:00`, was `2026-12-18T09:00` |
| EditorMore `anExplicitReminderOutsideTheWindowMeasuredFromTheNewDayIsStillRefusedWithNothingWritten` | pass (control) | |
| Repo `anExplicitReminderOnTheNewDayIsPersisted` (stored row has no reminder) | FAIL | `IllegalArgumentException` "reminder must be within 6 days…", thrown from `TaskRepository.kt:369` |
| Repo `anExplicitReminderReplacingADifferentStoredOneIsPersisted` | FAIL | the same exception |
| Repo `theNextOccurrenceAfterAnExplicitReminderGetsItsOwnDayAt0900` (Thu 17 Dec 09:00) | FAIL | the same exception during the split |
| Repo `anExplicitReminderOnTheOldDayIsKeptAndMeasuredFromTheNewDay` (Fri 11 Dec 09:00 kept, Thu 17 Dec gets Sun 13 Dec) | FAIL | expected `2026-12-11T09:00`, was `2026-12-18T09:00` |
| Repo `anInheritedReminderMovesWithTheUndatedRowToItsNewDay` | FAIL | expected `2026-12-15T09:00`, was `2026-12-18T09:00` |
| Repo `theNextOccurrenceAfterAnInheritedReminderGetsItsOwnDayAt0900` | pass (control) | Thu 17 Dec already gets Thu 17 Dec 09:00 |
| Repo `anExplicitReminderOutsideTheWindowOfTheNewDayIsRefusedWritingNothing` (Wed 23 Dec 09:00) | pass (control) | The raw snapshot is unchanged. |

The repository tests also assert that the reconciler candidates (`reminderCandidates()`) hold Tue 15 Dec 09:00. They stop before that assertion on the current code. The harness does not expose the scheduler itself, so I did not assert an alarm time beyond the candidates.

3c, the dated inherited case moving k weeks, is covered by the existing `TaskWeekdayScheduleTest.aDatedFridayChangeToTueThuMovesTheRowWithItsDeadlineAndReminder`. I referenced it and did not duplicate it.

## FU2: fail (6 of 9)
| Test | Result | Failure |
|---|---|---|
| `aTitleChangeWhileTheChecklistIsLoadingIsWrittenAfterTheDebounce` | FAIL | expected "Weekly shop", was null |
| `aTitleChangeWhileTheChecklistIsLoadingIsWrittenByAFlush` | FAIL | expected "Weekly shop", was null |
| `aRestartWhileTheChecklistWasLoadingRestoresTheTitleThenTheStoredItemsAndSaveKeepsThem` | FAIL | "the draft was written, so the editor is restored": no editor after the restart |
| `aTitleChangeAfterTheChecklistFailedToLoadIsRecoveredAfterARestartAndSaveKeepsTheItems` | FAIL | expected "Weekly shop", was null |
| `discardWhileTheChecklistIsLoadingClearsTheDraftAndLeavesTheTaskAndItemsIntact` | FAIL | "there is a draft to discard": null |
| `discardAfterAFailedLoadClearsTheDraftAndLeavesTheTaskAndItemsIntact` | FAIL | the same, null |
| `retryAfterAFailedLoadLoadsTheItemsAndTheNextDraftCarriesThem` | pass (control) | |
| `saveWhileTheChecklistIsLoadingPerformsNoWrite` | pass (control) | |
| `saveAfterAFailedLoadPerformsNoWrite` | pass (control) | |

All nine use a stored checklist with a non-alphabetical order (m5, b2, e7, a1) and two ticked items, one of them ticked by completion. The restart and failed-restart tests check the restored rows' IDs, order, titles and checked states. After Save they check that `tasks.checklistOf` equals the seeded list exactly.

## Not reproduced, or not yet exercised
- **FU1 fake:** the tests fail first at the editor pre-check (a refusal) or at the shifted value. The later assertions in each test have not run on any code.
- **FU1 fake, after the fix:** `FakeTaskOperations` mirrors the buggy rule. At about lines 414, 656–681 and 695 it moves every reminder by k weeks and applies the window check to the moved value. After the production fix, the four EditorMore tests that expect a saved value will still fail on the fake until it is aligned. That is a commonTest fake change I did not make, since it is outside this brief.
- **FU2 restart tests:** the parts after the first failing assertion have not run, namely the restored rows, the ticked states and the Save integrity. The coordinator can only confirm them once a fix exists.
- **Ownership:** all three finding reproductions match the review text. FU2's silent loss itself, from the old m1 tests, depends on the fix design. The tests state the required behaviour (title recovered, stored items restored on load, Save and Discard safe) and not the fix's mechanism.
