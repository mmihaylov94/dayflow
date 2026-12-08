I've implemented FU1 and committed it as **2791f00** on `wip/task-flows-a1`, on top of 928cbbd; nothing is pushed. All FU1 tests now pass, and the full host-test run shows only the 6 known FU2 failures. One part of the brief is not applied: on create, a dated reminder still moves with its deadline, because applying the rule there would break a test you listed as must-stay-green. That needs your decision.

## The rule as implemented

There are two pure functions in `task/Recurrence.kt`. The repository, the ViewModel pre-check and the fake all call them.

**`splitReminder(placement, occurrenceDate, deadline, reminder, storedReminder)`**, for "This and following" splits:
- **Explicit** (the draft's reminder, rounded to the minute, differs from the stored one): it is kept exactly as entered and never moved by k weeks. The series template is measured from `reminderBase` (the moved deadline, or S when undated). If it falls outside that window, the editor shows `OUTSIDE_OCCURRENCE_WINDOW` and the repository refuses the save with nothing written.
- **Inherited, dated:** it moves k weeks with the deadline, as before.
- **Inherited, undated:** it moves by the days from D to S. This also applies when k = 0 but S differs from D. The new series keeps the old series' template, as before.
- In `split`, `Details.shiftedByWeeks(k)` is replaced by `Details.placed(k, reminder)`. The week and deadline still move by k.

**`startReminder(weekShift, deadline, reminder, storedReminder)`**, for creating a series, adding a repeat and restarting one:
- Dated: it moves k weeks with the deadline, whether or not it changed.
- Undated and explicit (always the case on create): it is kept as entered and measured from S.
- Undated and inherited: it moves k weeks, as before.

In `reminderFitsStorageBase`, the split branch now uses `splitReminder` against `reminderBase`. The undated non-split branch places the reminder with `startReminder` before measuring it from the slot.

## The other paths
- **Add repeat (~697) and restart (~854): affected, rule applied.** Before, an undated reminder picked in the same save was moved k weeks. The editor accepted it, then storage threw, so the user saw a storage error. There is a new test for each, plus a control showing an unchanged undated reminder still moves k weeks.
- **Create (~262), undated: affected, rule applied.** Same defect: the editor checked the reminder unmoved against S, while storage moved it. There is a new test.
- **Create, dated: not applied, needs your decision.** "Every reminder is explicit" would keep the reminder in `onSaturdayADatedRowMovesAWeekWithItsDeadlineAndReminder`. That test expects Thu 10 18:00 to move to Thu 17 18:00 with the deadline Fri 18. Kept as entered, it is 8 days before the deadline, so the create would be refused. Here the editor and storage already agree. So I kept "dated moves with the deadline" on all three start paths and documented it in the KDoc.
- One side effect in the editor: adding a repeat or restarting with an unchanged undated reminder is now checked after it moves k weeks, which matches storage. Before, the editor could refuse a save that storage would accept. There is no ViewModel-level test for this; it is covered by the pure tests and the repository control test.

## Fake
`FakeTaskOperations` now calls the shared functions instead of its own copy of the old rule. Its `Placement` carries the placed reminder and `reminderBase`. The window check now covers dated drafts against the moved deadline, as the repository does. `TaskOperationsParityTest` passes.

## Tests (run in `apps/mobile`)
- **Targeted run** of the classes named in the acceptance criteria, plus the new class and `TaskOperationsParityTest`: 114 tests, 0 failures. That includes `WeeklyPlannerEditorMoreTest` (12), `TaskSplitReminderTest` (7), `TaskWeekdayScheduleTest` (21, including `aDatedFridayChangeToTueThuMovesTheRowWithItsDeadlineAndReminder`), `TaskSeriesReminderTest` (35), `TaskSplitMovedRowTest` (7), `RecurrenceReviewRegressionTest` (2), `SeriesStartTest` (25) and `TaskSeriesStartReminderTest` (4).
- **Full `./gradlew.bat :composeApp:testAndroidHostTest`, run once:** exit 1, 1655 tests, 6 failed. All 6 are the known FU2 `WeeklyPlannerDraftTest` failures, not mine.
- **`:composeApp:checkSharedSources`:** exit 0.
- No existing test expectation was changed or weakened, including in `WeeklyPlannerEditorMoreTest`.
- I did not run the 3 new create, add-repeat and restart tests against the old code. From the code, they would have hit the old "within 6 days" exception (Tue 15 moved to Tue 22, which is 7 days from S).

## Files changed
- `C:/Users/mmiha/Programming/dayflow-task-flows-a1/apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/task/Recurrence.kt`: `splitReminder`, `startReminder`, and the KDoc on `SeriesStart`, `SplitPlacement` and `splitPlacement`.
- `C:/Users/mmiha/Programming/dayflow-task-flows-a1/apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/data/TaskRepository.kt`: create, add repeat, restart and split, plus the KDoc on `createTask`, `NewSeriesPlan`, `split`, `restart` and `pieceTemplate`.
- `C:/Users/mmiha/Programming/dayflow-task-flows-a1/apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/planner/WeeklyPlannerViewModel.kt`: `reminderFitsStorageBase` and its KDoc, plus two imports. The call site is unchanged.
- `C:/Users/mmiha/Programming/dayflow-task-flows-a1/apps/mobile/composeApp/src/commonTest/kotlin/app/dayflow/testing/FakeTaskOperations.kt`
- `C:/Users/mmiha/Programming/dayflow-task-flows-a1/apps/mobile/composeApp/src/commonTest/kotlin/app/dayflow/task/SeriesStartTest.kt`: 3 new pure tests.
- `C:/Users/mmiha/Programming/dayflow-task-flows-a1/apps/mobile/composeApp/src/androidHostTest/kotlin/app/dayflow/data/TaskSeriesStartReminderTest.kt`: new, 4 tests.

The ViewModel draft code W-impl-C will take over is untouched.
