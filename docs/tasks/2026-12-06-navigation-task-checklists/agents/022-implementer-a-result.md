Both findings are fixed in `C:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\data\TaskRepository.kt`. Nothing was run, as instructed: no Gradle and no tests. I checked the edits by reading the code only.

**Finding 1: Save on a deleted task (lines 288–292 doc, 317–325 code)**
- Inside the save transaction, a missing row now returns `TaskNotFound(id)` straight away. The week rule never runs for it.
- Why: the week rule needs the stored row. Without it, a grandfathered task looked like a new one and came back as `DueOutsideWeek`. In your scenario (task deleted while its editor is open, then Save), the result is now `TaskNotFound`.
- The edit preconditions now run unconditionally on the found row; the behaviour is the same as before.
- The input-only rejection path (lines 311–316) is unchanged. A missing task with invalid input (for example a blank title) is still `TaskInputRejected`. Because that path has no stored row, a week-rule error can also appear in its list.
- The KDoc now says a missing task with valid input gives `TaskNotFound`.

**Finding 3: reminder reconciliation on a tick (lines 164–182)**
- I took the smaller option: a new private helper sets `checklistProgress` to null on reminder candidates. Both `reminderCandidates()` and `observeReminderCandidates()` use it.
- `TaskDao` is unchanged. The query still re-runs after a tick, but the list comes out equal, so nothing is emitted and reconciliation doesn't re-run. A plain tick doesn't touch the task row, so nothing else in the list changes.
- A tick that completes or reopens a task changes `completed_at`. The task then leaves or rejoins the candidates and the flow emits as before, so reminder cancellation on completion is unchanged.
- Nothing in androidMain reads `checklistProgress`.

**Interface changes:** none. Only a private helper was added.

**Risks the test writer should cover:**
1. The deleted-task scenario: create a grandfathered row (week 30 Nov, due 7 Dec), delete it, then edit it with valid input and the same week and due. Expect `TaskNotFound` and no rows written.
2. A deleted task with invalid input still returns `TaskInputRejected`, and its errors may include `DueOutsideWeek`.
3. For an existing task, preconditions still come before validation (C-8), for example a series row moved to the Inbox with an outside-week due date.
4. `observeReminderCandidates()` emits nothing after a tick that leaves the task unfinished. It does emit after a tick that completes the task (the task drops out) and after an untick that reopens it (the task comes back).
5. Reminder candidates always have null `checklistProgress`, so planner rows must keep reading progress from `observeWeek` and the other observers, never from reminder candidates. A parity check between the fake and the repository on reminder candidates, if one exists, should expect null.
