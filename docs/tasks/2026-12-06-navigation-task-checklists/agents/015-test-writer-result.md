The D009 tests are all written, but nothing has been compiled or run, because no Gradle was allowed. Compile errors are still possible, especially in the host tests.

**Done this round**
- **`FakeTaskOperations.kt`:** fixed the return-type mismatch near line 376. Create and edit now share one `rejection(...)` path. Notes are validated only in Notes mode, through a `notesToValidate(draft)` helper that passes null in Checklist mode, to match the repository.
- **`ListImportTest.kt`:** rewritten for the section 10 counts and precedence (AC-103). It now asserts `added + skippedAlreadyOnList + skippedRepeatedInSelection + missing == selected` on every import.
  - Worked example: Bread already on the list, selecting Bread, Eggs, Eggs, Milk and a deleted task gives 1 already, 1 repeated, 1 missing.
  - Precedence: two selected Eggs with Eggs already on the list count as 2 already and 0 repeated.
  - The empty-import constructor call now uses the four-field `ItemsImported`.
- **`ListLinkedTaskTest.kt`:** 11 U-1 cases added (AC-92).
  - Checking a linked checklist task ticks and flags the outstanding items and completes the task.
  - Unchecking reopens it and unticks only the flagged items.
  - Check then uncheck restores the task as it was.
  - The last tick and an untick are reflected in the linked item.
  - Check or uncheck changes nothing when the task is already in that state.
  - An empty checklist task just completes.
  - I5 reopens a task when a save adds an item.
  - A failed check (a trigger refuses completion) writes nothing and the retry succeeds.
  - The state survives a restart.
  - The detail flow follows the task.
- **`ChecklistCompletionReminderTest.kt`:** new, with the reconciler (AC-91).
  - The last tick cancels the alarm and the record and adds one History entry.
  - It also cancels a showing notification.
  - An untick brings back a future reminder, but a reminder whose time has passed never fires.
  - A task with no reminder schedules nothing.
  - An I5 save brings the reminder back.
  - A linked-item check and uncheck on a real `ListRepository` behaves the same as the checklist does.
  - I added `val database` to `ReminderHarness` in `ReminderReconcilerTest.kt`.
- **`TaskChecklistRecurrenceTest.kt`:** new (AC-89).
  - Covers the four series-creation points, checklist-only "This and following", a split after a due-only change, a split discarding ticks made in advance, and "This occurrence".
  - Also covers generation idempotence, a moved occurrence, and the no-orphans check after every delete path.
  - I fixed its helper signatures and the stop/delete expectations.

**Files from earlier rounds, with ACs**
- `commonTest/.../task/DeadlineRuleTest.kt`: the deadline rule, grandfathering and `shiftedReminder`.
- `androidHostTest/.../data/`:
  - `TaskMigrationV6Test.kt` for AC-86.
  - `TaskDeadlineWeekRepositoryTest.kt` for AC-95, 98, 99, 100, 101 and 109.
  - `TaskChecklistRepositoryTest.kt` for AC-87, 88 and 90, plus I3 and I5.
  - `TaskDeadlineRepositoryTest.kt`, rewritten.
  - Amendments to `TaskMoveReviewRepositoryTest.kt`, `TaskInboxRepositoryTest.kt`, `TaskOperationsParityTest.kt`, `TaskMigrationTest.kt`, `TaskMigrationV3Test.kt`, `TaskMigrationV4Test.kt`, `ListMigrationV5Test.kt`, `ListTestSupport.kt` and `TrialReadinessTestSupport.kt`.
- `FakeListOperations.kt`, edited.

**Assumptions the integrated code must satisfy**
- Moving a series task with `DeadlineChoice.Clear` returns a conflict.
- Stopping a series with "This and following" leaves the stopped row as a one-off and deletes later unfinished rows.
- A split deletes unfinished future rows along with their items.
- `ListRepository(database, clock)` is visible from the reminder test package.
- A linked check or uncheck on a checklist task goes through the same planners as the planner's checkbox.
- `ChecklistDraftItem` source ids are stored as plain text, with no foreign keys.

**Gaps**
- The existing tests were not audited for fixtures that break the week-bounded deadline rule. These files are unchecked: `TaskReminderRepositoryTest`, `TaskSeriesChainTest`, `TaskSeriesOperationsTest`, `TaskSeriesReminderTest`, `RecurrenceReviewRegressionTest`, `TaskOccurrenceGenerationTest`, `TaskRepositoryTest`, `TaskStoragePersistenceTest`, `TaskReopenedAtRepositoryTest`, `TaskHistoryRepositoryTest`, `ListRepositoryTest`, `ListPersistenceTest`, `ReminderReconcilerTest`, `ReminderAlarmReceiverTest` and `WorkedExampleIntegrationTest`. The commonTest view-model tests are also unchecked. The first compile or run should show which of these need a valid week and due-date pair, an Inbox task, or `insertLegacyRow`.
- The optional pure planner test (`planCompletion`, `planTick`, `planReopen`) was not written.
- No view-model, UI or device tests were written, as assigned.

**Suspected product defects:** none found.

**Next action:** a compile-only pass, then the full host test run. After that, the next assignment covers the planner and view-model test updates for implementer B's renames, and the fixture audit above.
