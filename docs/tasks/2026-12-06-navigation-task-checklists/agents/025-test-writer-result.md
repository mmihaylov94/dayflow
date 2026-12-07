All five findings are covered, and every scoped run passed. No product defects turned up.

**Tests per finding**

- **F1 (deleted grandfathered task)**
  - In `androidHostTest/.../data/TaskDeadlineWeekRepositoryTest.kt` I added six tests:
    - a deleted grandfathered row saved with valid input returns `TaskNotFound` and writes nothing;
    - the same in both change scopes;
    - invalid input on a deleted row is still `TaskInputRejected`, with `TitleBlank` in the errors;
    - an existing grandfathered row still saves with its mismatch kept;
    - preconditions run before invalid input and before an out-of-week due date (series row to the Inbox, THIS_OCCURRENCE with a changed repeat).
  - In `commonTest/.../planner/WeeklyPlannerDeadlineConflictTest.kt`, one view-model test: saving a grandfathered task deleted elsewhere gives `SaveFailure.TASK_MISSING` and no `rejectedErrors`, so no Due date error.
  - In `FakeTaskOperations.editTask`, a missing row with valid input now returns `TaskNotFound`. Invalid input is still rejected.
  - In `TaskOperationsParityTest`, the new script steps "edit deleted, week mismatch" and "edit deleted, blank title" compare the fake with the repository.
- **F2 (move choices, completed-task tick)**
  - `FakeTaskOperations.moveTasks` now applies `SetTo` and `Clear` to every moving row, and an out-of-week `SetTo` on a row that already fits gives `DeadlineConflicts`.
  - `FakeTaskOperations.setChecklistItemChecked` no longer sets the completion flag on an already completed task.
  - Three repository tests in `TaskDeadlineWeekRepositoryTest.kt`:
    - `SetTo` on a fitting row applies the date and shifts the reminder;
    - `Clear` on a fitting row applies and keeps the reminder;
    - an out-of-week `SetTo` on a fitting row conflicts and writes nothing.
  - One repository test in `TaskChecklistRepositoryTest.kt`: ticking the last item of an already completed task (set up with raw SQL) does not flag the item and keeps the completion time.
  - `TaskOperationsParityTest` has new steps for set, clear and bad date on fitting rows, so the fake is now checked against the repository.
  - The view-model test `aChoiceFromRoundOneIsAppliedInRoundTwoToATaskThatNowFits` runs two rounds:
    - In round 1 the user picks "same weekday" for a and e, held at `moveGate`.
    - Meanwhile a loses its deadline and g gets an out-of-week one.
    - Round 2 lists only g. After Clear for g, a gets Wed 9 Dec from its round 1 choice, which is what the repository would produce.
- **F3 (reminder candidates)**
  - Four tests in `TaskReminderRepositoryTest.kt`:
    - candidates always have null `checklistProgress`;
    - a tick that leaves the task unfinished does not emit (a later sentinel change must be the next emission);
    - a completing tick emits a list without the task;
    - a reopening untick emits a list with the task again.
- **F4 and F5 (B's cases 1 to 7)**
  - `FakeTaskOperations` gained `checklistLoadFailures` and `checklistLoadGate` for checklist load failure and load-in-progress.
  - New tests in `WeeklyPlannerChecklistEditorTest.kt`:
    - F4, Save after a load failure in Notes mode, then in Checklist mode: nothing is written, `showValidation` is true, focus goes to `CHECKLIST` and `checklistLoadFailed` stays true.
    - F4, Try again reloads the checklist and Save then works, with the items kept.
    - F4, Save while still loading writes nothing and shows no error or focus request.
    - F5, `ChecklistTickFailed` is cleared on Back with no changes, Discard, Save, delete from the editor and opening another task from a reminder.
    - F5, a Save that posts `SavedToWeek` replaces the tick message.
    - F5, a tick that fails after the editor closed, or after another task opened, posts no message.
    - F5, `OpenedTaskMissing` survives `requestCloseEditor`.

**Commands and results**

All commands ran from `apps/mobile`, and both exited 0.

1. `./gradlew :composeApp:testAndroidHostTest --console=plain --tests` with the six classes below. It ran in 2m 28s with 0 failures, 0 errors and 0 skipped.

| Class | Tests |
| --- | --- |
| `TaskDeadlineWeekRepositoryTest` | 45 |
| `TaskReminderRepositoryTest` | 20 |
| `TaskChecklistRepositoryTest` | 44 |
| `TaskOperationsParityTest` | 1 |
| `WeeklyPlannerDeadlineConflictTest` | 21 |
| `WeeklyPlannerChecklistEditorTest` | 34 |

2. `./gradlew :composeApp:testAndroidHostTest --console=plain --tests 'app.dayflow.planner.*' --tests 'app.dayflow.lists.*' --tests 'app.dayflow.testing.*'`. I ran this because the shared fake changed. It ran in 18s with 602 tests across 38 classes and 0 failures, 0 errors and 0 skipped.

No full build and no device commands were run. Compile warnings ("needs opt-in" for `ExperimentalCoroutinesApi`) appear in other existing test files, and the build still succeeded. Results are in `apps/mobile/composeApp/build/test-results/testAndroidHostTest/`, and the console log is `C:\Users\mmiha\AppData\Local\Temp\claude\s\185798516308\scratchpad\scoped1.txt`.

**Product defects:** none. Every new repository and view-model test passed against the repaired code.

**Remaining gaps**

- I did not reverse the product fixes to show the new tests fail on the old code, because that would mutate the shared checkout while other agents may use it.
- The Try again row in the editor (F4) and the snackbar host (F5) are UI-only. Only the view-model contract is tested. No device test covers them, since device commands were out of scope.
- A tick on an already completed task cannot happen through the public API. The repository test uses raw SQL, and the fake mirrors it without a parity step.
- Because the fake now applies choices to fitting rows, any other view-model test that expected the old behaviour would have failed. The 602 planner, lists and testing tests passed. The rest of the suite needs the coordinator's full build.

**Files changed** (all under `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\`):
- `commonTest\kotlin\app\dayflow\testing\FakeTaskOperations.kt`
- `commonTest\kotlin\app\dayflow\planner\WeeklyPlannerDeadlineConflictTest.kt`
- `commonTest\kotlin\app\dayflow\planner\WeeklyPlannerChecklistEditorTest.kt`
- `androidHostTest\kotlin\app\dayflow\data\TaskDeadlineWeekRepositoryTest.kt`
- `androidHostTest\kotlin\app\dayflow\data\TaskReminderRepositoryTest.kt`
- `androidHostTest\kotlin\app\dayflow\data\TaskChecklistRepositoryTest.kt`
- `androidHostTest\kotlin\app\dayflow\data\TaskOperationsParityTest.kt`
