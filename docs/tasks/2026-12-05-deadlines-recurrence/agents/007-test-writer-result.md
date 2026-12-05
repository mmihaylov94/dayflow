Both parts are written and nothing was run. The pure tests are in `commonTest` and adapted to J1 and C-4..C-9. The Robolectric tests are in `androidHostTest`. Paths are under `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\`. I wrote no product, Gradle, schema or ViewModel code, and did not touch `FakeTaskOperations` (the implementer's version is the working copy). The ViewModel tests and the device-harness string updates are not written, as instructed.

## Files written

**`commonTest/kotlin/app/dayflow/`**
| File | Cases | Notes |
| --- | --- | --- |
| `task/RecurrenceTest.kt` | 21 | Moved unchanged. |
| `task/DayBoundaryTest.kt` | 8 | Moved unchanged. |
| `task/OccurrenceTest.kt` | 5 | New. It tests `repeatsAfter` and `isRecurring` under C-7: the rule's next grid date against `seriesUntil`, daily versus weekly, and the year boundary. |
| `planner/EditorScopeTest.kt` | 20 | Rewritten for C-6 and C-7. Whitespace-only edits give NONE. A whitespace change inside a value still prompts. A repeat change plus a whitespace edit gives FOLLOWING_ONLY. A weekly series ending before its next date gives NONE, and one ending on it still prompts. |
| `planner/DueLabelTest.kt` | 10 | Moved unchanged; it already matches C-4. |
| `task/TaskOrderingDueDateTest.kt` | 10 | Added a C-5 case: completed tasks ignore their deadline. I kept it separate from `TaskOrderingTest` rather than merging. |

**`androidHostTest/kotlin/app/dayflow/data/`**
| File | Cases | Design items |
| --- | --- | --- |
| `RecurrenceTestSupport.kt` | helper | A `RepositoryHarness` (real file-backed DB, `TestClock`, swappable id factory, `reopen()`, `tasks()`, `taskOn()`, and a raw `task_series` reader). |
| `TaskMigrationTest.kt` | 5 | Item 1. It builds a real v1 file from the `1.json` SQL and checks all fields, ordering, no deadline or series, no wipe, user_version 2, and that a recurring task works after reopen. It does not assume how the migration is written. |
| `TaskDeadlineRepositoryTest.kt` | 16 | Items 2 and 3, plus C-8. It covers the due field, week and due being independent, the cross-week due query, and the repeat precondition running before not-found and validation. |
| `TaskOccurrenceGenerationTest.kt` | 25 | Items 3 to 7, 14 and C-9. It covers create, AC-27, the 28 Mar 2027 weekly series under a London default zone, idempotence, deleted rows staying deleted, catch-up, and the no-write checks. |
| `TaskSeriesOperationsTest.kt` | 24 | Items 7 to 13. It covers deletes by scope, "This occurrence" edits, stop, the Saturday-to-Sunday split, splits from an overdue occurrence, U-2, the weekly-to-daily split, and one-off to recurring. |
| `TaskStoragePersistenceTest.kt` (edited) | 0 new | `databaseAtUnknownVersionIsNotWiped` now uses user_version 99. 2 is now a valid version, so the old value would no longer fail to open. |

## Assumptions about code not yet written
- **Table and column names** come from plan 001. The test support reads `task_series(id, repeat_rule, anchor_date, until_date, generated_through)` by raw SQL, and `repeat_rule` is stored as `"weekly"` or `"daily"`. `RecurrenceTestSupport.kt` is the only place to fix if they differ.
- **The invalidation-tracker write check** assumes the tables are named `tasks` and `task_series`, and Room 2.8.5's `invalidationTracker.createFlow(..., emitInitialState = false)`. It waits about 1 s of real time per check and has a positive control, so a missed invalidation fails the control and does not pass silently. The no-write tests need `observeUnfinishedDueThrough` and `prepareOccurrences` to be implemented, since both are `TODO()` today.
- **Generated rows** get their ids from the repository's `newTaskId` lambda, inside the transaction. The rollback tests inject a failing id factory, so they need that to hold.
- **`prepareOccurrences`** gives new rows `createdAt` and `updatedAt` equal to the repository clock.
- **Task week:** the first occurrence keeps the draft's week. Generated rows get `WeekStart.containing(date)`.
- **Stop:** the stop edit sets `until_date` to the edited occurrence's date, and a split sets the old series to the day before.
- **Split:** the new series has `generated_through = max(A, G)`, where A is the new anchor and G the old high-water mark.
- **Split row identity:** the edited row keeps its id after a split.

## Suspected defects and questions
- `Occurrence.repeatsAfter` in `Task.kt` is still the J1 form, `seriesUntil > occurrenceDate`. `OccurrenceTest` and several `EditorScopeTest` and repository cases will fail until the implementer applies C-7.
- `saveScopeChoice` in `EditorScope.kt` still compares raw strings (no C-6 trimming yet). The whitespace-only case will fail until it is fixed.
- The deletion of the old series' later unfinished rows during a split and the id-factory-in-transaction assumption are only exercised by `aFailedSplitLeavesTheOldSeriesAndRowsExactlyAsTheyWere` and `aFailedGenerationStoresNothingAndTheNextCallGeneratesEverything`. If the implementer draws ids outside the transaction, those two will report a defect in the test premise and not in the product.

## Next action
Wait for the implementer's step 2 and 3 report (J2a). Then I will reconcile table and column names, the `repeatsAfter` and `saveScopeChoice` changes, and any signature drift. After that I will write the ViewModel tests, update the device harness, and run the suites in the verification slot.
