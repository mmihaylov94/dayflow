# D002 final plan (implementation contract): task deletion and swipe actions

This revision only lists what changed since D001 (`agents/001-planner-result.md`), plus the parts that are binding. Anything not mentioned here stays as in D001.

## 1. Changes from D001

- **Q1 answered: snap back, then dialog.** Requirement R6 now reads: when a right-to-left swipe passes the threshold and is released, the row goes back to rest, the confirmation dialog opens, and the task stays fully visible. Cancelling leaves it at rest. `SwipeToDismissBox` is accepted. The custom-row option is dropped and comes back only as the risk 1 fallback below.
- **Q2 answered: filled Delete button.** In R3, Delete is a filled Material3 `Button` with default colours (primary background). Cancel is a `TextButton`.
- **Q3 answered: red means the theme's error colour.** In R1 and R8, both trash icons (the editor button and the swipe reveal) are tinted with `MaterialTheme.colorScheme.error`. Choice C1 shrinks to the neutral `surfaceVariant` reveal background and the primary-coloured checkmark.
- **Docs scope.** Updating `CLAUDE.md:5` and the README deletion statements is now confirmed in scope.
- **P-15.** C1 (reveal background and checkmark colour only), C2, C3, C4, C5, C6, C7 and C8 stay agent choices and get recorded as P-15. I found no reason to change any of them.
- **Q1–Q3** become confirmed decisions inside the new D-30.

## 2. Binding interface

This is the D001 section 5 interface, unchanged. It is restated because both the implementer and the test writer code against it.

```kotlin
// data/TaskOperations.kt
suspend fun deleteTask(id: TaskId): DeleteTaskResult        // TaskRepository: add `override` only

// planner/PlannerUiState.kt
data class DeleteConfirmation(val taskId: TaskId, val title: String)
// WeeklyPlannerUiState += 
val deleteConfirmation: DeleteConfirmation?   // list dialog; null = hidden
val pendingDeletion: Set<TaskId>
// TaskEditorState +=
val isConfirmingDelete: Boolean
val isDeleting: Boolean
val deleteFailed: Boolean
val canDelete: Boolean get() = target is EditorTarget.Existing
// PlannerMessage +=
data class DeletionFailed(override val id: Long, val taskId: TaskId, val title: String) : PlannerMessage // action "Retry"

// planner/WeeklyPlannerViewModel.kt
fun requestDeleteFromEditor()  // no-op: New target, isSaving, isDeleting, isConfirmingDiscard
fun dismissEditorDelete()
fun confirmEditorDelete()      // synchronously: isConfirmingDelete=false, isDeleting=true, deleteFailed=false; then deleteTask(target.id)
fun retryEditorDelete()        // only when deleteFailed && !isDeleting; deletes without re-asking (C3)
fun requestDelete(task: Task)  // no-op: editor open, dialog shown, id in pendingDeletion
fun dismissDelete()
fun confirmDelete()            // synchronously: clear dialog, add id to pendingDeletion; then deleteTask
fun completeBySwipe(task: Task) // looks up shown task by id; completed/absent → no call; else changeCompletion(id, title, true)
```

**What each outcome does:**
- **Editor delete succeeds**, or returns `TaskNotFound` (C4): `editor = null`. `selectedWeek`, `pendingReveal` and `message` stay unchanged.
- **Editor delete throws:** set `isDeleting = false` and `deleteFailed = true`. `fields` stay untouched.
- **List delete succeeds** (or returns `TaskNotFound`): remove the ID from `pendingDeletion`. The row disappears through the normal list update.
- **List delete throws:** remove the ID from `pendingDeletion` and set `message = DeletionFailed(…)`. `onMessageAction(DeletionFailed)` runs the delete again without asking again.

**While `isDeleting`:**
- `save()`, field updates, `showWeekControls()`, `requestCloseEditor()` and `confirmDiscard()` do nothing.
- `startEditing` does nothing for IDs in `pendingDeletion` (C6).

**Text constants:** `DELETE_TASK_LABEL = "Delete task"`, `DELETE_CONFIRM_MESSAGE = "Are you sure you want to delete?"`, `DELETE = "Delete"`, `CANCEL` (existing), `DELETE_FAILED = "Couldn't delete the task. Your changes are still here."`, and `messageText(DeletionFailed) = "Couldn't delete “{shortTitle}”."`.

**Icons:** `PlannerIcons.Delete` and `PlannerIcons.Check`. Path data must be copied verbatim from the same Android Studio Material Icons bundle, with a source and version comment, as P-12 requires.

## 3. UI contract

- **Editor.**
  - When `canDelete`, add an `IconButton` as the next Column child after `WeekField`, start-aligned (C7).
  - It shows the trash icon, tinted `colorScheme.error`, with content description "Delete task". It is disabled while saving or deleting.
  - The existing `editable` flag becomes `!(isSaving || isDeleting)`.
  - The delete-failure banner reuses the `FailureBanner` styling and its Retry calls `retryEditorDelete()`.
- **Dialog** (one private composable, used by both screens).
  - An `AlertDialog` whose only content is `DELETE_CONFIRM_MESSAGE` in the `text` slot. There is no title and no other text.
  - `confirmButton` is a filled `Button("Delete")`. `dismissButton` is a `TextButton("Cancel")`.
  - `onDismissRequest` (Back or tapping outside) does the same as Cancel.
- **Swipe row.**
  - Wrap `TaskRow` in `SwipeToDismissBox` with both directions enabled.
  - The positional threshold is 40% of the row width (C2).
  - Gestures are off while the task's completion or deletion is pending.
  - When the gesture reaches end-to-start, call `requestDelete(task)` and return the row to rest. When it reaches start-to-end, call `completeBySwipe(task)` and return the row to rest.
  - The background is `surfaceVariant` and shows only the icon for the current direction: trash (`error`) at the end edge, checkmark (`primary`) at the start edge.
  - Use the non-deprecated API of the resolved Material3 version. Whichever API is used, the row must never settle off-screen.
- **Wiring.** `App.kt` passes the new callbacks to both screens.

## 4. Ownership and join

| Role | Files |
|---|---|
| Implementer | `commonMain`: `data/TaskOperations.kt`, `data/TaskRepository.kt`, `planner/PlannerUiState.kt`, `planner/WeeklyPlannerViewModel.kt`, `planner/PlannerText.kt`, `planner/PlannerIcons.kt`, `planner/TaskEditorScreen.kt`, `planner/WeeklyPlannerScreen.kt`, `App.kt` |
| Test writer (can run in parallel) | `commonTest/.../testing/FakeTaskOperations.kt`, new `commonTest/.../planner/WeeklyPlannerDeletionTest.kt`, additions to `WeeklyPlannerCompletionTest.kt` and `PlannerTextTest.kt`, additions to `androidHostTest/.../planner/WeeklyPlannerRepositoryIntegrationTest.kt` |
| Docs (after review) | the files in section 7 |

- **Fake contract:** `deleteTask` increments `deleteCalls`, appends to `deletedIds`, waits on `deleteGate`, throws the next queued `deleteFailures` entry, then removes the task from the store (`TaskDeleted`) or returns `TaskNotFound`.
- **Join:** both sides are finished and match the interface above. The tests won't compile until both land.

## 5. Tests (all must pass)

These are the D001 section 6 tests, plus the checks the user's answers add.

- **`WeeklyPlannerDeletionTest`, editor path**, everything from D001 plus:
  - Confirming a delete with a gated fake: `isDeleting` is true and `requestCloseEditor`, `save` and `updateTitle` change nothing.
  - `retryEditorDelete` does nothing when `deleteFailed` is false.
- **`WeeklyPlannerDeletionTest`, list path**, everything from D001. Also: `requestDelete` and `confirmDelete` leave `selectedWeek` and the expansion choices unchanged.
- **`WeeklyPlannerCompletionTest`**, everything from D001. Completing a completed task by swipe means `completeCalls == 0`, `reopenCalls == 0`, the task is still completed and there is no message.
- **`PlannerTextTest`:** the exact strings above, and that `messageAction(DeletionFailed)` returns "Retry".
- **Robolectric integration test:** a list delete and an editor delete against the real repository; after the database is reopened, neither task comes back.
- **Commands:** `.\gradlew.bat :composeApp:testAndroidHostTest --tests 'app.dayflow.planner.*'`, then `.\gradlew.bat build` (lint warnings stay at the 2 known ones), then "Android checks" on the final PR head.

## 6. Emulator acceptance

Same steps as D001 section 6, with these concrete pass checks:

- **Step 3, colours.** In both light and dark theme, Delete is a filled button in the primary colour and Cancel is plain text. Both trash icons use the error colour: strong red in light theme, paler red in dark theme.
- **Step 4, swipe delete.** After a full right-to-left swipe the row is back at rest and the title is readable behind the dialog. The row never leaves the screen. Cancel, Back and tapping outside each leave the task in place.
- **Unchanged:** steps 1, 2 and 5–10, including the quick-flick and screen-edge checks and the offline restart.
- **Not testable on a device:** failure paths are host-tested only. Report that limit.

## 7. Docs

These are the D001 docs, now confirmed in scope.

- **`V1_SPEC.md`:**
  - Weekly screen: add the swipes.
  - Editor: add the delete button.
  - Replace line 47 with the exact message, saying it supersedes naming the task.
  - Extend AC-09.
  - Add AC-16 for the swipes.
- **`DECISIONS.md`:**
  - Add D-30: confirmed by the user on 2026-12-04, covering prompts/001.md plus Q1–Q3.
  - D-16: point to D-30.
  - D-26: add delete.
  - Add P-15 for C1 (background and checkmark only) and C2–C8.
- **`DATA_MODEL.md:45`** and **`ARCHITECTURE.md:50, 54`.**
- **`IMPLEMENTATION_PLAN.md` step 3:** record only what was actually verified.
- **`README.md:5`, `README.md:137`** and **`CLAUDE.md:5`.**

## 8. Risks for the critic

1. **Snap-back mechanics.** With the non-deprecated `SwipeToDismissBox` API, the state may reach the dismissed value, sliding the row fully off-screen, before the callback runs and the row is reset. That would briefly break "task stays visible". The critic should check whether the resolved Material3 version allows stopping at the threshold without settling off-screen. The fallback is the custom `AnchoredDraggableState` row from Foundation, with no new dependency.
2. **Fast short flicks.** The built-in speed threshold can't be configured, so a fast short flick may trigger an action. The short-drag rule may then fail on the emulator, with the same fallback as above.
3. **C3: retry without asking again.** The user has already confirmed once, but the critic should check this is acceptable for a delete that can't be undone.
4. **C4: `TaskNotFound` counts as success.** No error is shown.
5. **System Back gesture.** A left-to-right swipe starting at the screen edge collides with the system Back gesture. Gesture exclusion is Android-only, so this is recorded as a known limit.
6. **No automated UI tests.** Gesture behaviour, colours and placement are checked on the emulator only, because there is deliberately no UI-test dependency.

Relevant paths:
- `c:\Users\mmiha\Programming\Dayflow\docs\tasks\2026-12-04-task-deletion-swipe\clarifications.md`
- `c:\Users\mmiha\Programming\Dayflow\docs\tasks\2026-12-04-task-deletion-swipe\prompts\001.md`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeeklyPlannerViewModel.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeeklyPlannerScreen.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\TaskEditorScreen.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\data\TaskOperations.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonTest\kotlin\app\dayflow\testing\FakeTaskOperations.kt`
