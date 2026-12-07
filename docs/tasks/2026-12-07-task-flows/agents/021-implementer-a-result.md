# M1 and m2 repaired: commit `9065462` on `wip/task-flows-a1`

M1 is fixed: a "This and following" edit of a row that Review moved to a later week no longer loses the unfinished occurrences between its date and that week. For m2, split placement is now one pure function, `splitPlacement` in `task/Recurrence.kt`, which the repository and the fake both use. Both checks pass, and the commit sits on c8db9f3 with a plain message and no attribution lines.

## Check results (run in `apps/mobile`)

| Command | Exit | Result |
|---|---|---|
| `./gradlew.bat :composeApp:testAndroidHostTest` | 0 | 1610 tests, 0 failures, 0 skipped (includes the B1/B2 suites from c8db9f3) |
| `./gradlew.bat :composeApp:checkSharedSources` | 0 | BUILD SUCCESSFUL |

## Changed test expectations

None. All existing tests pass unchanged, including the Friday change, the week-shift case, the same-week cases and `renamingADailyOccurrenceWithAMovedDueDateLosesNoOccurrence`.

## The new function (m2), exact signature and KDoc

```kotlin
/**
 * Where a "This and following" split with a repeat puts the edited row ([splitPlacement]).
 * - [anchor] (A, or F for a day-based schedule) is the new piece's grid anchor.
 * - [slot] (S) is the edited row's new occurrence date.
 * - [weekShift] (k) is the number of whole weeks the row's week, deadline and reminder move forward.
 * - [reminderBase] is the date the series reminder template is measured from: the row's deadline after the k-week
 *   move, or [slot] when the draft is undated.
 */
data class SplitPlacement(val anchor: LocalDate, val slot: LocalDate, val weekShift: Int, val reminderBase: LocalDate)

/**
 * Where a "This and following" split of the occurrence on [occurrenceDate] (D) puts the edited row, from the stored row
 * ([storedSchedule], [storedWeek], [storedDeadline]) and the draft ([schedule], [week] (W'), [deadline]). Plan revision
 * 003 section B with decisions 003 and 004; the today floor never applies. Pure, so the repository and the editor's
 * reminder pre-check agree.
 *
 * - **Once per week:** the v6 rule. A = S = D when the deadline is unchanged or removed, else the new deadline; k = 0.
 * - **Daily and Choose days, week not changed by this save** (W' = [storedWeek], decision 004 M1): F is the first slot
 *   of [schedule] on or after D, whichever week the row was moved to earlier, so no unfinished slot after D is lost.
 * - **Week changed by this save:** F is the first slot on or after max(D, W'.monday), or on or after W'.monday when W'
 *   is earlier than D's week (decision 003 item 3).
 * - **S:** D when the save changes neither the schedule, the week nor the deadline (R-4, decision 003 item 4); F when W'
 *   is D's week; otherwise the deadline when it is a slot on or after F, else F.
 * - **k:** when S falls after W' because no slot of [schedule] is left in the row's week (for example Fri changed to
 *   Tue/Thu on a Friday), the whole weeks from W' to S's week (decision 003 item 5), but only when W' is D's week or the
 *   save changed the week. A row moved to another week earlier is never relocated because of that move; k = 0 then.
 */
fun splitPlacement(
    occurrenceDate: LocalDate,
    storedSchedule: RepeatSchedule,
    storedWeek: WeekStart?,
    storedDeadline: LocalDate?,
    schedule: RepeatSchedule,
    week: WeekStart,
    deadline: LocalDate?,
): SplitPlacement
```

For C's ViewModel pre-check: the reminder window is ±6 days. Check `reminderTemplateFor(placement.reminderBase, reminder moved by placement.weekShift weeks)`, and only when the reminder changed in this save. When it did not change, the repository keeps the old template.

## Behaviour change (M1)

- **When the save keeps the row's week** (`week == stored.weekStart`):
  - F is the first slot of the new schedule on or after D, wherever the row was moved earlier.
  - Generation starts at D + 1, as in v6.
  - The row is never relocated because of its earlier move.
- **When the save changes the week:** the decision 003 rules still apply (the earlier-week floor and the forward floor).
- **The k-week relocation** still applies when no slot of the new schedule is left in the row's week, provided the row is in D's week or this save changed the week. That covers the Friday → Tue/Thu case.

## Changed files

- `apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/task/Recurrence.kt`: adds `SplitPlacement` and `splitPlacement`.
- `apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/data/TaskRepository.kt`:
  - `planSplit` now delegates to `splitPlacement`, and the private `SplitPlan` class is gone.
  - `split` takes its reminder template base from `reminderBase`.
  - KDoc updated; unused imports removed.
- `apps/mobile/composeApp/src/commonTest/kotlin/app/dayflow/testing/FakeTaskOperations.kt`: the fake's split placement, renamed `placeSplit`, now calls the shared function.
- `apps/mobile/composeApp/src/commonTest/kotlin/app/dayflow/task/SeriesStartTest.kt`: five new pure tests:
  - Review-moved rename, dated and undated
  - schedule change on a moved row, dated and undated, with no relocation
  - Friday → Tue/Thu, k = 1, with the reminder base moved with the deadline
  - week-changing saves, forward and earlier
  - Once per week
- `apps/mobile/composeApp/src/androidHostTest/kotlin/app/dayflow/data/TaskSplitMovedRowTest.kt` (new). Clock Mon 7 Dec, series created Mon 30 Nov, the row moved with Review's `moveTasks`, so each case has a gap of at least one day between D and the row's week:
  - Daily undated: Wed 2 is renamed; Thu 3 to Sun 13 are all kept and renamed.
  - Daily dated: Wed 2 is moved with a 9 Dec deadline and renamed; it keeps its deadline, and every other row is due on its own day.
  - Choose days undated: Mon 30 Nov is renamed; Wed 2 and Fri 4 survive.
  - Choose days dated: Mon 30 Nov is changed to Tue/Thu; anchor Tue 1, row on Tue 8; Dec 1, 3, 8 and 10 present.
  - Daily changed to Mondays only: the row goes to Mon 7 in its own week.
  - Every case asserts that no unfinished slot after D is lost, that no `(series_id, occurrence_date)` is duplicated (raw `GROUP BY ... HAVING COUNT(*) > 1`), that each occurrence date has one row, and that the chain invariant holds.

## Limitation

When the save does not change the week, unfinished rows after D that the user had also moved into another week are still deleted and regenerated in their own weeks. Their dates are kept, but their moved state is lost. That is the v6 behaviour, and the explicit week-change case was accepted as M1-b.
