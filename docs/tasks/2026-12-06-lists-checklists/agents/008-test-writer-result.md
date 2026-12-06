**Outcome:** all D007 deliverables that don't depend on B's `lists/ui/*` are written. Nothing was compiled or run, because Gradle is off while A and B write. Two files are left, `ListsRowsTest` and `ListsViewModelTest`.

**Files**
- **commonTest**
  - `testing/FakeListOperations.kt`: mirrors the contract. It reads the linked tasks through a `FakeTaskOperations`, takes gates through `gate(op)` and failures through `failNext(op, error)`, and has `seedList()`.
  - `lists/ListValidationTest.kt`
  - `planner/WeeklyPlannerListsTest.kt`: the Lists chip, `openTaskInPlace` and `showTaskInWeek`.
  - `planner/PlannerRowsShortcutsTest.kt` (edited): the shortcut row now ends with Lists.
- **androidHostTest `data/`**
  - `ListTestSupport.kt`: a `ListHarness` and raw table dumps.
  - New suites: `ListRepositoryTest`, `ListTripRepositoryTest`, `ListLinkedTaskTest`, `ListImportTest`, `ListPersistenceTest`, `ListMigrationV5Test`, `ListOperationsParityTest`.
  - `TaskMigrationV3Test` (edited): the newer-version sentinel is now 6, and it asserts Room's "from 6 to 5" missing-migration `IllegalStateException`, not just a failure, plus the unchanged row count.
  - `TaskMigrationTest`, `TaskMigrationV3Test` and `TaskMigrationV4Test` (edited): the `user_version` assertions are 4L → 5L, and each gets one test that the v1, v2 or v3 upgrade creates the four empty list tables.
  - No other hard-coded "current + 1" exists in the host suites.

**AC coverage**
- AC-57: `WeeklyPlannerListsTest`, `PlannerRowsShortcutsTest`.
- AC-58, 59, 61: `ListRepositoryTest`, `ListValidationTest`.
- AC-60: no-task-change checks in `ListRepositoryTest` and `ListImportTest`.
- AC-62 to 65: `ListLinkedTaskTest`, which covers sequential and concurrent duplicate scheduling, both directions of linked deletion, the dangling-link read, and a checked item being scheduled.
- AC-66 to 70: `ListTripRepositoryTest`, including skip clearing bought and buying a skipped row failing with no write.
- AC-71: `ListImportTest`, including the originals' full-column snapshot, all-or-nothing import and case-sensitive matching.
- AC-68, 76: `ListPersistenceTest`, mid-shopping across reopen, a second connection standing in for a kill, and the groceries scenario.
- AC-73: `ListMigrationV5Test`, a v4 fixture with a series, completed rows, reminders, `reopened_at` and Inbox tasks, plus the downgrade check.
- Fake against repository: `ListOperationsParityTest`.
- AC-72, 75, 77, and the UI side of AC-62, 63 and 65: not covered yet (B-dependent). AC-74 is not host-testable here.

**Remaining, blocked on B**
- `lists/ui/ListsRowsTest.kt`: the import grouping, the Completed marker and "Already on the list".
- `lists/ui/ListsViewModelTest.kt`: `AlreadyScheduled` closing the flow and posting the open-task request, `reset()` clearing every dialog while keeping data, the duplicate-tap guards, and the wording.
- The `ListsViewModel`, `ListsRows` and `ListsText` I read looked complete but may still change.

**Suspected defects and spec gaps**
- None confirmed. I found no divergence between A's code and the contract.
- AC-65 says "the next write to that item clears the stored link". A's code clears it only on `setItemChecked(true)` and `scheduleItem` (A's deviation 4). `editItem`, `moveItem` and `setItemChecked(false)` leave it. My tests cover only the two paths that clear. Please confirm that is the intended reading.
- The fake keeps no last state for a linked task deleted through the task fake. Only the repository tests prove that behaviour, and the class KDoc says so.
- The default-scope `editTask` and `deleteTask` calls in `ListLinkedTaskTest` assume the interface defaults.

**Next:** once B joins, I write the two UI test files, then run the checks as the single runner.
