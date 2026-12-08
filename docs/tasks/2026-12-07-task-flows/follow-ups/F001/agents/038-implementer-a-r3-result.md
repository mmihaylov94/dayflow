R3 is in place: if only the reminder's time changes, its date now moves with the row and the new time is kept. Your example (Fri 11 Dec Daily row → Tue/Thu, This and following, 09:00 → 10:00) now saves as Tue 15 Dec 10:00, and Thu 17 Dec gets 10:00. The full host-test suite passes. Nothing is committed, and I left the docs and the a1 worktree alone.

## The rule
A private helper, `hasExplicitDate(entered, storedReminder)`, in `task/Recurrence.kt` decides whether the date was picked. Both `splitReminder` and `startReminder` use it:
- **The time** is always the one entered.
- **Explicit date** (no stored reminder, or a date different from the stored reminder's date): kept exactly as entered, as before.
- **Inherited date** (same date as stored, whether unchanged or only the time changed):
  - Undated split: moves by the days from D to S.
  - Dated split: moves k weeks with the deadline.
  - Undated start path: moves k weeks.
  - Dated start path: still always moves with the deadline.
  - In every case the entered time is applied.

No signatures changed. The editor, the repository and the fake already call these two functions, so all three follow the new rule. Which series template is used is unchanged: it still comes from the draft whenever the reminder changed, time included. So a time-only change gives the new series the moved reminder (offset 0 at 10:00), which is why Thu 17 gets 10:00.

## Changed expectations
None. `TaskSplitReminderTest.anExplicitReminderOnTheOldDayIsKeptAndMeasuredFromTheNewDay` did not need changing. Its stored row has no reminder, so under R3 the date is explicit and the test still holds as written. To keep a case with a stored reminder, I added a separate test where the stored row's reminder date is different (see below).

## Tests added
- **Pure (`SeriesStartTest`):**
  - `aSplitReminderWhoseTimeAloneChangedMovesItsDateAtTheNewTime`: undated D→S, dated k weeks, and a different date kept.
  - `aSeriesStartReminderWhoseTimeAloneChangedMovesItsDateAtTheNewTime`: the start path.
- **Repository (`TaskSplitReminderTest`):**
  - `aReminderWhoseTimeAloneChangedMovesWithTheRowAtTheNewTime`: the row gets Tue 15 10:00, Thu 17 gets 10:00, the alarms hold Tue 15 10:00 and not Fri 11 10:00, and the chain invariant holds.
  - `anOldDayPickedOverADifferentStoredDateIsKeptAndMeasuredFromTheNewDay`: the stored row has Thu 10 18:00 and the user picks Fri 11 09:00. That is kept, and Thu 17 gets Sun 13 09:00.
- **Editor (`WeeklyPlannerEditorMoreTest`):** `aReminderWhoseTimeAloneChangedMovesWithTheRowAtTheNewTime`: the editor saves without refusing and the row gets Tue 15 10:00.

## Test runs (in `apps/mobile`)
- **Affected classes:** exit 0, 121 tests, 0 failures. That covers `WeeklyPlannerEditorMoreTest`, `TaskSplitReminderTest`, `SeriesStartTest`, `TaskSeriesStartReminderTest`, `TaskWeekdayScheduleTest`, `TaskSeriesReminderTest`, `TaskSplitMovedRowTest`, `RecurrenceReviewRegressionTest` and `TaskOperationsParityTest`.
- **Full `./gradlew.bat :composeApp:testAndroidHostTest`, run once:** exit 0, 1684 tests, 0 failures, 0 skipped. I did not run `checkSharedSources` this round.

## Files changed (all under `C:/Users/mmiha/Programming/dayflow-task-flows/apps/mobile/composeApp/src/`)
- `commonMain/kotlin/app/dayflow/task/Recurrence.kt`: the rule, the helper and the KDoc on `startReminder`, `splitPlacement` and `splitReminder`.
- `commonMain/kotlin/app/dayflow/data/TaskRepository.kt` and `commonMain/kotlin/app/dayflow/planner/WeeklyPlannerViewModel.kt`: **comment-only edits, outside the ownership you gave me for this round.** I changed the `split` KDoc, one comment on the add-repeat path, and the `reminderFitsStorageBase` KDoc, because they still said that any changed reminder is kept as entered. No code in either file changed.
- `commonTest/kotlin/app/dayflow/task/SeriesStartTest.kt`
- `androidHostTest/kotlin/app/dayflow/data/TaskSplitReminderTest.kt`: the two tests above and an updated class KDoc.
- `commonTest/kotlin/app/dayflow/planner/WeeklyPlannerEditorMoreTest.kt`
