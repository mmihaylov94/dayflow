G1 is fixed. On a "This and following" split, the reminder window is now measured only from where the split puts the row, never from the draft's unmoved deadline. All 8 failing G1 regressions pass and no test file was edited. The full run had one failure, in a test my change does not touch: it passed when I reran its class. Nothing is committed.

**The rule as implemented**
- A split here means "This and following" with a repeat on a recurring task. When it takes the series template from the draft (the reminder changed in this save), there is one window check: `splitPlacement`, then `splitReminder`, then within ±6 days of `SplitPlacement.reminderBase`. That base is the deadline moved k weeks, or the new slot S when undated. The draft-deadline check `draftReminderFitsTemplate` is skipped for splits. The explicit date and time are kept as entered, as before.
- **Editor refusal:** `OUTSIDE_WINDOW` when the draft has a deadline, `OUTSIDE_OCCURRENCE_WINDOW` when undated. More opens, Reminder is focused and nothing is written.
- **Repository and fake:** their entry checks skip the draft-deadline check for splits. `split` already measured the placed reminder from `reminderBase` before its first write (`pieceTemplate`, then `updateUntil`), and the fake checks it before storing anything. So a refusal still throws `IllegalArgumentException` with nothing written.
- Create, add repeat, restart, This occurrence, inherited and undated cases are unchanged.

**Files changed** (under `C:/Users/mmiha/Programming/dayflow-task-flows/apps/mobile/composeApp/src/`)
- `commonMain/kotlin/app/dayflow/task/Reminder.kt`: a new small shared helper, `splitsRecurringSeries(stored, draft, scope)`, so the editor, repository and fake all decide "is this a split" the same way. Two KDocs updated.
- `commonMain/kotlin/app/dayflow/planner/WeeklyPlannerViewModel.kt`: `startSave` skips the deadline check for splits and picks the refusal error as above. `reminderFitsStorageBase` uses the helper for its split branch. KDoc updated.
- `commonMain/kotlin/app/dayflow/data/TaskRepository.kt`: `requireTemplateInWindow` exempts splits. KDoc updated.
- `commonTest/kotlin/app/dayflow/testing/FakeTaskOperations.kt`: the same exemption, so the fake agrees with the repository.

**Test results** (from `apps/mobile`)
- **Targeted classes:** exit 0, 136 tests, 0 failures.
  - WeeklyPlannerRepositoryIntegrationTest 9
  - TaskSplitReminderTest 15
  - WeeklyPlannerEditorMoreTest 20
  - TaskSeriesStartReminderTest 4
  - SeriesStartTest 27
  - WeeklyPlannerRecurrenceTest 36
  - WeeklyPlannerReminderTest 25
- **Full `:composeApp:testAndroidHostTest`:** exit 1, 1709 tests, 1 failure.
  - The failure is `TaskReminderRepositoryTest.aReminderSurvivesReopeningTheDatabase`: "Cannot perform this operation because the connection pool has been closed". It is a one-off task reopened from the database and does not go through the split path.
  - Rerunning that class alone gave 20 of 20 passing. This looks like the same database-reopen timing problem the test writer reported (SQLITE_BUSY on reopen), but I have not proven that.
  - I did not repeat the full run.

**Not edited (outside my files)**
- Two KDocs still describe the old order of checks and are worth updating: `task/Task.kt` lines 148–150 (the `TaskDraft` preconditions) and `data/TaskOperations.kt` line 43.
- No test looked wrong.
