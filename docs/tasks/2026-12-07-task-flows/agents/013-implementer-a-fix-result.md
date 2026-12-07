# Deviation 5 fixed: a split row now moves to its new week

I applied your rejection of deviation 5. When a split's edited row lands on a slot S in a later week, because no new slot is left in the draft's week, the row now moves by those k whole weeks. Its deadline and reminder move with it, the same way `planNewSeries` relocates a row on create. Both checks pass.

## Check results (run in `apps/mobile`)

| Command | Exit | Result |
|---|---|---|
| `./gradlew.bat :composeApp:testAndroidHostTest` | 0 | 1466 tests, 0 failures, 0 skipped. The 2 new tests account for the rise from 1464. |
| `./gradlew.bat :composeApp:checkSharedSources` | 0 | BUILD SUCCESSFUL |

On the first run the two new tests failed because of an assertion bug in the tests, not in the code. They compared the earlier rows as domain `Task` objects, and those also carry their series' end date (`seriesUntil`), which the split correctly changes to Thu 10. They now compare every stored column of the earlier `tasks` rows instead, and pass. As you said, I did not rerun `build`; the schema is unchanged.

## Changed files

**`commonMain/.../data/TaskRepository.kt`**
- `planSplit` now also returns `weekShift`. It is the number of whole weeks from the draft's week to S's week, when S falls after the draft's week. It is 0 when the save changes neither the schedule, the week nor the deadline (accepted deviation 4).
- `split` applies `details.shiftedByWeeks(k)` to:
  - the row: week, deadline and reminder
  - the new piece: title, notes, checklist template and deadline offset
  - the reminder template base, which is the moved deadline, or S when undated
- Whether the reminder changed is still judged on the draft as entered, before any move. So a reminder that only moves with the row is not treated as a change, and the old template is kept.
- Rows before D are untouched. The old piece still ends the day before D and keeps everything before it.
- KDoc updated.

**`commonTest/.../testing/FakeTaskOperations.kt`**
- `splitPlacement` computes the same k, and the existing `placedInSeries` applies it.

**`androidHostTest/.../data/TaskWeekdayScheduleTest.kt`**
- One changed assertion (next section).
- Two new tests, both built on one helper that creates Mon/Wed/Fri on Mon 7 Dec, completes Monday, and changes Friday to Tue/Thu with "This and following" on Fri 11.
- Each test checks that:
  - the row is on Tue 15 in the week of 14 Dec
  - every stored column of the Monday and Wednesday rows is unchanged
  - occurrences through 27 Dec are exactly 7, 9, 15, 17, 22 and 24 Dec, each in its own week
  - the chain invariant holds
- `anUndatedFridayChangeToTueThuMovesTheRowToNextWeek`: no deadline or reminder anywhere.
- `aDatedFridayChangeToTueThuMovesTheRowWithItsDeadlineAndReminder`:
  - the row is due Fri 18 (was Fri 11), with its reminder on 17 Dec 18:00 (was 10 Dec 18:00)
  - later rows are due 18, 23 and 25 Dec, because the offset is +1 from Thursday
  - their reminders are 17, 22 and 24 Dec at 18:00
  - Monday and Wednesday keep their deadlines of 7 and 9 Dec

## Changed expectation

| Test | Old | New | Rule |
|---|---|---|---|
| `TaskWeekdayScheduleTest.aFridayThisAndFollowingChangeKeepsMondayAndWednesday` | `split.weekStart` = week of 7 Dec (k = 0) | week of 14 Dec | Decision 003 item 5 (create rule applied to splits) |

No other existing expectations changed. All the expectations listed in my previous report still hold.
