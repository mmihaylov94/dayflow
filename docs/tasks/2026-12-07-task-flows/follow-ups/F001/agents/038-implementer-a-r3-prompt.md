F001 review repair R3 for W-impl-A (resumed). Read follow-ups/F001/decisions/001-review-dispositions.md (R3) and the
review follow-ups/F001/agents/035-code-reviewer-f001-result.md (the "changing only the time" minor).

Refine the explicit/inherited reminder rule in `splitReminder` and `startReminder` (task/Recurrence.kt):
- The reminder's **date** is explicit only when it differs from the stored reminder's date. The **time** is always taken
  as entered.
- Explicit date: kept as entered, as now.
- Same date as stored (unchanged, or only the time changed): the date is inherited and moves as an inherited reminder
  does now. Undated split: by the days D→S. Dated: k weeks with the deadline. Undated start path: as the inherited case
  there. The new time is applied.
- No stored reminder: explicit, as now.
Example: Fri 11 Dec Daily row → Tue/Thu, This and following, reminder changed only from 09:00 to 10:00 → Tue 15 Dec
10:00; Thu 17 Dec 10:00.

Worktree: C:/Users/mmiha/Programming/dayflow-task-flows, branch feat/2026-12-07-task-flows at 62112c5 (uncommitted docs
changes from W-docs are present; leave docs alone). You are the only Gradle runner here. Do not commit. W-impl-C is
adding a schema v8 migration in the a1 worktree (DayflowDatabase.kt, schemas, migration tests); do not touch those.

Ownership: task/Recurrence.kt; callers only if the signature must change (TaskRepository.kt, the ViewModel's
reminderFitsStorageBase, FakeTaskOperations); tests: SeriesStartTest, TaskSplitReminderTest,
TaskSeriesStartReminderTest, WeeklyPlannerEditorMoreTest. Change
`TaskSplitReminderTest.anExplicitReminderOnTheOldDayIsKeptAndMeasuredFromTheNewDay` only as far as R3 requires: an
unchanged date with an unchanged time is inherited and was never explicit. Add tests for the time-only change in the
editor and the repository (split), and a pure test for the start path. Keep an explicit-old-date case by giving the
stored row a different reminder date. Update the KDoc.

Run the affected classes, then `./gradlew.bat :composeApp:testAndroidHostTest` once. Report the rule, files, test
counts and any changed expectation (old → new, with the reason).
