Six pure commonTest files are prepared under `.dayflow/prepared-tests/` (63 cases). Nothing was run, and no Gradle command was issued. I wrote nothing outside `.dayflow/prepared-tests/`.

## Prepared files
Paths are under `c:\Users\mmiha\Programming\Dayflow\.dayflow\prepared-tests\commonTest\kotlin\app\dayflow\`. All use `kotlin.test` and `kotlinx.datetime`, in the style of `TaskOrderingTest` and `WeekLabelsTest`.

| File | Cases | Covers |
| --- | --- | --- |
| `task\RecurrenceTest.kt` | 21 | See below. |
| `task\DayBoundaryTest.kt` | 8 | See below. |
| `planner\EditorScopeTest.kt` | 15 | See below. |
| `task\TaskOrderingDueDateTest.kt` | 9 | See below. |
| `planner\DueLabelTest.kt` | 10 | See below. |

- **RecurrenceTest**
  - `occurrenceDates`: the anchor is included when `after < anchor`, `after` is exclusive, `through` is inclusive, `after` need not be on the grid, nothing is returned before the anchor, and empty ranges return nothing.
  - Daily across a year boundary and a leap day. Weekly keeps the Saturday weekday.
  - Sat 26 Dec 2026 gives Sat 2 Jan 2027, which lands in the week of 28 Dec.
  - A weekly series across 28 Mar 2027 keeps exactly one occurrence per Saturday.
  - `catchUpFloor`, including that the first generated date is today − 6, and a weekly series absent for a month catches up only one date.
  - `generationThrough`: current, future and past selected weeks, the year boundary, and the 366-day cap at its inclusive boundary.
- **DayBoundaryTest**
  - Zone injection with UTC, Asia/Kolkata and Pacific/Honolulu, plus sub-second precision.
  - At exactly midnight the wait is 24h, not zero.
  - London 28 Mar 2027 from 00:30 gives 22h30m, and London 25 Oct 2026 gives 24h30m.
  - Santiago on 6 Sep 2026 gives 12h from 12:00 local, resolving to the first valid instant at 04:00Z.
  - A half-hour walk across the London DST day ends at exactly two distinct midnights.
- **EditorScopeTest**
  - `saveScopeChoice`:
    - NONE for no change, a week-only change, no occurrence, and a stopped series.
    - FOLLOWING_ONLY for a repeat change, which wins over other changes.
    - BOTH for each of title, category, notes and due date, including combined with a week change.
  - `initialRepeat`, `deleteScopeChoice` and `Task.isRecurring`, across the `seriesUntil` null, after, equal and before cases.
- **TaskOrderingDueDateTest**
  - Dated, then undated, then completed.
  - Earliest deadline first.
  - Equal-date ties by `createdAt`, then id.
  - A completed overdue task sorts with the completed.
  - Completed tasks are ordered by `createdAt`, then id.
  - Completing and reopening, category-first order, and independence from input order.
- **DueLabelTest**
  - "Due today" and "Due Fri 11 Dec", with all seven weekday names and no day padding.
  - "Overdue · 4 Dec" using U+00B7.
  - The year is added only when it differs from today's year, including across New Year.
  - A completed task never shows "Overdue", and completion does not change current or future labels.

## Design list for after integration

**Robolectric repository** (`androidHostTest/data`, reusing `TestDatabases`, `FlowRecorder` and `awaitMatching`)
1. **Migration, mandatory.** Build a v1 file from `1.json` with raw SQL and `user_version=1`. Seed three tasks: completed, notes absent and notes present. Open with `buildDayflowDatabase` and check every field is equal and `due_date`, `series_id` and `occurrence_date` are null. Also check that Room validates the schema and that tasks reached through the new join still load. Check that the existing `databaseAtUnknownVersionIsNotWiped` test still makes sense at v2.
2. **Cross-week due query.** Next week's task due today is in `observeUnfinishedDueThrough(today)` and not in this week's `observeWeek`. Completed tasks are excluded. Order is dueDate, createdAt, id.
3. **Create with repeat.** Writes one series and one row with `generated_through == anchor` and no extra rows. A repeat without a due date throws `IllegalArgumentException` and writes nothing. One-off to recurring writes exactly one row.
4. **Week placement.** A weekly series anchored Sat 26 Dec 2026, prepared with today = 27 Dec, puts one row in the week of 28 Dec due 2 Jan. Add the 28 Mar 2027 series, and run one case under a different default `TimeZone`.
5. **Idempotence.**
   - `prepareOccurrences` run twice, or two concurrent calls, adds no rows.
   - Completing, reopening and retrying a save add no rows.
   - With nothing to generate, a `FlowRecorder` on `observeWeek` sees no re-emission (F-9).
6. **Catch-up (U-1).** A series absent for a month gets only the last 7 days. Rows stored before the absence are kept. Dates between are never back-filled.
7. **Deletes.**
   - A deleted occurrence is not regenerated.
   - "This and following" delete sets `until` to the day before, removes later unfinished rows, and keeps completed ones.
8. **Stop** (repeat set to None, "This and following"). `until` equals this date, the row is kept with `repeatsAfter == false`, later unfinished rows are gone, and completed and earlier rows are kept.
9. **Split Saturday to Sunday (F-1, AC-28).** There is exactly one row for this occurrence, with the new series and `occurrence_date` set to Sunday. Every later generated row is a Sunday. Earlier unfinished rows older than 7 days are kept.
10. **Split from three weeks overdue (F-2).** Every unfinished date down to the old `generated_through` is present, with no gap before today − 6.
11. **Rename-only split with a later occurrence completed early.** There is one row on that date and it is still completed. There is never a duplicate series and date.
12. **U-2.** A split replaces a later unfinished row that was edited individually. It keeps a completed one.
13. **Scope rules.**
    - "This occurrence" edit changes only that row and leaves `occurrence_date` alone.
    - "This occurrence" with a changed repeat on a recurring task throws before any write.
    - Scope is ignored for a task that does not repeat and for a stopped series.
    - A "This and following" edit with no change returns `TaskUnchanged` and writes nothing.
14. **Persistence.** Series state survives closing and reopening the database. A failure inside a transaction rolls back, with nothing half-written.
15. **Integration** (`WeeklyPlannerRepositoryIntegrationTest`). Create a weekly task, then browse to the next week once and again after relaunch, and see exactly one row.

**ViewModel (fake)** (`commonTest/planner`)
1. A successful recurring create, split or one-off-to-recurring records one `prepareOccurrences(today, through)` call after the save, with `through` from `generationThrough`. A non-recurring save records none (F-3). It also runs at start-up, on `selectWeek` including the range tap on the current week, and on `onDateMayHaveChanged`.
2. A failing `prepareOccurrences` (`prepareFailures`) still gives a loaded week and due list. The next navigation records a new call (F-4). `prepareGate` shows the week does not wait for generation.
3. Midnight (F-6). `TestClock` at 23:59:30 is advanced to 00:00:00 and then `advanceTimeBy(30.seconds)`. `today`, the overview, the labels and the return icon update, and the timer restarts. A time-zone change restarts it too. If nothing changed, only `prepare()` and the timer restart run.
4. The selected week follows the new current week only when no editor, dialog or category sheet is open. A browsed non-current week stays. No task's week or deadline changes.
5. Overview: hidden on other weeks, "Due today" shows at most 3 rows plus "Show all N", and "Overdue" starts collapsed. Empty sections are hidden. The expansion flags reset when the date changes. Completing from the overview makes one call and updates both lists. A `Failed` state is recovered by `retryDueOverview`.
6. Scope prompts follow `saveScopeChoice`:
   - NONE saves with `THIS_OCCURRENCE` and no prompt.
   - BOTH shows both scopes.
   - FOLLOWING_ONLY shows only "This and following".
   - `chooseSaveScope` and `dismissScopePrompt` work.
   - `editScopes` records the chosen scope.
7. Deletes use `deleteScopeChoice`. `confirmDelete(scope)` and `confirmEditorDelete(scope)` pass the scope through, recorded in `deleteScopes`. A non-recurring task keeps the original dialog.
8. A stopped occurrence opens with Repeat as None and saves with no prompt (F-5). An occurrence of a continuing series opens with its rule.
9. Editor: a week change keeps the due date and the reverse. Repeat with no due date opens the picker, and cancelling leaves Repeat at None. Clear is disabled while a repeat is set. Editing from the overview with no week change closes quietly and keeps the browsed week.
10. "Saved to…" (F-8):
    - An overview edit with no week change is quiet.
    - A move to a non-browsed week shows it.
    - A new task saved to another week shows it.
    - An edit moved into the browsed week reveals the task with no message.
11. Device harness (`androidDeviceTest`): on the current week the range has no click semantics and its name is "{range}, current week". Away from it, the name carries "Return to current week". Update the changed header and dialog strings.

## Contract ambiguities
1. **`formatDueLabel`**
   - **Types and wording:** the signature is assumed to be `(LocalDate, LocalDate, Boolean): String` and the year format to be a trailing " 2027". I assumed ordinary spaces around the U+00B7 and no NBSP, unlike `formatWeekRangeForDisplay`.
   - **Completed past-due task:** the plan only says it is never "Overdue". I assert "Due Fri 4 Dec" for a completed past-due task, and that exact text is my assumption.
2. **D4 for completed tasks.** It is unclear whether completed tasks order by due date or only by `createdAt`, then id. I assert only the latter, and only for equal or absent due dates.
3. **Precedence in `saveScopeChoice`.** When a repeat change comes with other changes, I assumed FOLLOWING_ONLY. Please confirm. Also, the comparison is on raw strings: a trailing-space title edit would trigger a prompt even if validation trims it to the same value. I assert only that a case-only title change counts as a change.
4. **`repeatsAfter` on a split series.** After a split, `until = splitDate − 1`. An earlier occurrence of the old series, such as the one a week before, still reports `repeatsAfter == true`. Its next grid date belongs to the new series. The editor would then show Repeat and offer scopes. A completed later row that is off the new grid stays in the old series with `until` before its date. Please confirm this is acceptable.
5. **Error order in `editTask` and `createTask`.** The plan does not say whether the `IllegalArgumentException` preconditions come before `TaskNotFound` or `TaskInputRejected`. I assume a precondition comes first. Say so if it is not so.
6. **`prepareOccurrences` when `through` is below `generated_through`.** I assume it writes nothing. The plan states this only through the qualify condition.

## Next action
Wait for the implementer's J1 report. Then I will diff the prepared files against the real signatures, especially `formatDueLabel`, the `Task`, `Occurrence` and `EditorFields` constructors, and the `TaskOrdering.kt` comparator. I will move them into `commonTest/**`, merge the due-date ordering cases into `TaskOrderingTest` if preferred, and add the Robolectric and ViewModel tests above.
