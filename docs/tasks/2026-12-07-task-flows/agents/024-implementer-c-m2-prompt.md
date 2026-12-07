Follow-up m2: A's fix is now on `feat/2026-12-07-task-flows` as commit 389abfa, cherry-picked from 9065462. It adds this to `task/Recurrence.kt`, which you may read but not edit:

```kotlin
data class SplitPlacement(val anchor: LocalDate, val slot: LocalDate, val weekShift: Int, val reminderBase: LocalDate)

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

`reminderBase` is the row's deadline after the k-week move, or `slot` when the draft is undated. A's guidance for the pre-check:
- The window is ±6 days.
- Check `reminderTemplateFor(placement.reminderBase, reminder moved by placement.weekShift weeks)`, and only when the reminder changed in this save.
- When it did not change, the repository keeps the old template.
- The full KDoc is in the source, and A's report is `agents/021-implementer-a-result.md`.

Change the ViewModel's "This and following" reminder pre-check (`WeeklyPlannerViewModel.kt`, about lines 1150–1168 at c8db9f3) to use `splitPlacement`. Its result must then match the repository for every split. Add host tests for these two cases:
- The reviewer's case: an undated Daily row for Mon 30 Nov, moved to the week of 7 Dec. Only its reminder changes, to Fri 11 Dec 09:00, with "This and following". The editor must refuse it with a reminder-window error, not a storage error.
- A matching case the editor must accept.

Then run `./gradlew.bat :composeApp:testAndroidHostTest :composeApp:checkSharedSources` in the main worktree; you are the only runner. Commit with a plain message and no attribution lines, and do not push. Report the commit, the changed files, any changed expectations and the check results.
