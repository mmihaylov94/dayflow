# R1 repaired: commit `aa9937b` on `wip/task-flows-a1`

A "This and following" save that keeps a moved row's week now leaves the row on its occurrence date D. It no longer recreates D in the past week or takes over another date in its current week. The commit sits on 85ff4ac with a plain message and no attribution lines. One expectation differs from your wording; see the Choose days row below.

## Check results (run in `apps/mobile`)

`./gradlew.bat :composeApp:testAndroidHostTest :composeApp:checkSharedSources` exited 0 ("BUILD SUCCESSFUL in 4m 8s"). The JUnit XML shows 1628 tests, 0 failures, 0 skipped.

## The fix

The change is in `splitPlacement` (`task/Recurrence.kt`), so the repository, the fake and C's ViewModel pre-check all get it. It applies when the save keeps the row's week and that week is not D's week:
- **Slot:** S = D if D is a slot of the new schedule, otherwise F (the first slot on or after D). This holds whether or not the deadline changed.
- **No relocation:** k = 0.
- **Deadline:** the row keeps the deadline as entered, which is also the reminder base.

Every other branch is unchanged: same-week rows, saves that change the week, and the Friday → Tue/Thu relocation.

## Changed expectations

| Test | Old | New |
|---|---|---|
| `TaskSplitMovedRowTest.changingADatedChooseDaysRowMovedByReviewToTueThuKeepsTheSlotsAfterIt` | The row takes Tue 8 (occurrence 8 Dec, due 8 Dec). All rows are due on their own day. | The row goes to occurrence Tue 1 Dec, keeps its week and the deadline Tue 8. Tue 8 is generated as its own row, so two rows are due on 8 Dec. All other rows are due on their own day. The occurrence dates (1, 3, 8, 10 Dec) are unchanged. |
| `SeriesStartTest.aScheduleChangeOfAMovedRowFloorsAtItsOccurrenceDateAndNeverRelocates`, dated case | `SplitPlacement(anchor 1 Dec, slot 8 Dec, k 0, base 8 Dec)` | `SplitPlacement(anchor 1 Dec, slot 1 Dec, k 0, base 8 Dec)` |

The Choose days row does not stay on D, as your message said it would. In that test D is Mon 30 Nov and the new schedule is Tue/Thu, so D is not a slot, and R1's own rule ("D if a slot, else F") puts the row on F = Tue 1. The "row stays on D" case, where D is a slot, is covered by the new Choose days test below.

## Changed files

- `apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/task/Recurrence.kt`: the new branch in `splitPlacement` and its KDoc.
- `apps/mobile/composeApp/src/commonTest/kotlin/app/dayflow/task/SeriesStartTest.kt`:
  - the expectation above;
  - new `aMovedRowWhoseDeadlineChangesStaysOnItsOccurrenceDate`, covering Daily Wed 2 with deadline 9 → 10 (slot Wed 2, base Thu 10) and Choose days Mon/Wed/Fri → Mon/Thu (slot Mon 30 Nov, base Thu 10).
- `apps/mobile/composeApp/src/androidHostTest/kotlin/app/dayflow/data/TaskSplitMovedRowTest.kt`:
  - the Choose days expectation above.
  - `renamingAnUndatedDailyRowMovedByReviewKeepsEveryLaterDay` (the undated rename-only case) now also asserts there is no second Wed 2 row.
  - New `changingTheDeadlineOfADailyRowMovedByReviewKeepsItOnItsOccurrenceDate` (clock Mon 7). It asserts that:
    - the row stays on occurrence Wed 2 with deadline Thu 10;
    - there is no second Wed 2 row;
    - Thu 10 is its own unfinished generated row, due Thu 10;
    - occurrences run from 30 Nov to 13 Dec with none missing;
    - no `(series_id, occurrence_date)` is duplicated;
    - the chain invariant holds.
  - New `aDatedChooseDaysRowMovedByReviewWhoseDateIsASlotStaysOnIt`. Mon/Wed/Fri Mon 30 Nov is moved to the week of 7 Dec with deadline Tue 8, then changed to Mon/Thu with deadline Thu 10. The row stays on Mon 30 Nov with deadline Thu 10, and Thu 3, Mon 7 and Thu 10 are generated, each due on its own day. It makes the same duplicate and invariant checks.
