The host tests are green. The final full run of `:composeApp:testAndroidHostTest` ran 1302 tests with 0 failures, 0 errors and 0 skipped. Both `:composeApp:compileAndroidHostTest` and `:composeApp:compileAndroidDeviceTest` succeed. I found no suspected product defects, so there is nothing for Implementer A or B.

**Command, from `apps/mobile`:** `./gradlew :composeApp:testAndroidHostTest --continue`
- Totals come from `composeApp/build/test-results/testAndroidHostTest/*.xml`.
- The first full run had 1299 tests and 44 failures. I fixed those and reran the affected classes once (742 tests, 2 failures), then ran the full suite again for the final result.
- I did not record the OS, JDK or SDK versions or the before-and-after fingerprints, so this run is not formal verification evidence. Write access was open to me the whole time.

**Compile fixes**
- **Deleted:** `commonTest/.../planner/PlannerRowsShortcutsTest.kt`. I unstaged the deletion again, so the index is untouched.
- **Renames applied across the planner and Lists tests:**
  - `returnToWeek()` is now `navigateBack()`.
  - `openInbox()` is now `selectTab(PlannerTab.Inbox)`.
  - `showsDueLabel` assertions now use `dateStyle()` and `RowDateStyle`.
  - `ListsMessage.Imported` now takes the five-argument form, and `skippedDuplicates` is now `alreadyOnList`.
  - Tests that asserted on the removed shortcut chips were removed or reworked: Lists chip text and icons, plus the Review shortcut-hidden test, which now checks that the Review opens empty.

**Failures from the first full run**
- **(a) Test bugs, 33 of the 44:**
  - 20 `SQLITE_CANTOPEN` failures. Robolectric builds a temp directory name from the class and test name, so any `Class_method` name over about 104 characters exceeds the Windows path limit. I renamed 20 of my own tests to 100 characters or fewer. This is a latent trap for any new test with a long name.
  - `theRepositoryHasNoMoveTaskMethod`: the JVM mangles method names that take a value class, so the check now accepts `moveTasks-…`.
  - `ListLinkedTaskTest`, the I5 case: the reopen correctly unticks the item the completion ticked, so I fixed the fixture and expectation.
  - `TaskChecklistRecurrenceTest.aThisOccurrenceEditChangesOnlyThatRowNotTheTemplate`: `drop(1)` removes Bread, so the expectation was wrong.
  - Import snackbar text (`ListsRowsTest`, `ListsViewModelTest`): updated to the section 10 wording, with added cases for repeated and missing counts.
  - `WeekHeaderLabelsTest`: rewritten for AC-83 ("Current week", "Next week", "Previous week", plus the return action).
- **(b) Fixtures that broke the week-bounded rule:**
  - `TaskOccurrenceGenerationTest`, `TaskReminderRepositoryTest`, `TaskReopenedAtRepositoryTest` (now passes `SetTo`), `TaskSeriesChainTest` and `TaskSeriesOperationsTest` (two cases).
  - `TaskSeriesReminderTest`: this move now passes `SetTo(12-29)` and expects the reminder to shift with the deadline.
  - Planner tests: `WeeklyPlannerInboxTest`, `WeeklyPlannerReviewTest`, `WeeklyPlannerReminderTest` and `WeeklyPlannerRecurrenceTest` (four cases).
  - `WorkedExampleIntegrationTest`: the story now captures with a due date of 2 Dec. The move into this week clears the deadline, so the notification text is the category.
- **Behaviour changes where I changed the test's expected behaviour:**
  - `TaskSeriesOperationsTest`: the old "week-only change with This and following" case can no longer exist. It is now a rejection test expecting `DueOutsideWeek`, with nothing written.
  - `WeeklyPlannerRecurrenceTest`: the week-only edit is now asserted as blocked. The `setDueToday`/`setDueTomorrow` test is split into an in-week case and an outside-the-week no-op case.
- **(c) Suspected product defects:** none.

**Other changes:** `ListImportTest` (counts and precedence), `ListLinkedTaskTest` (11 U-1 cases) and `ChecklistCompletionReminderTest` were done earlier in this session. I also exposed `database` on `ReminderHarness` in `ReminderReconcilerTest.kt`.

**Next action:** write the new view-model, UI and device tests, the optional planner tests and the `TaskMappingTest`/`TaskInputValidationTest` amendments. Keep `Class_method` names at 100 characters or fewer.
