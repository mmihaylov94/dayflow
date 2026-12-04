# Plan revision 003: task deletion and swipe actions (D005)

This revision applies all eight accepted critique findings (`decisions.md`, critique dispositions). Sections 1, 3 (editor and dialog styling), 6 and 8 are unchanged from D002, apart from the notes at the end. Below are the full replacement texts for the interface, the swipe row, the tests and the docs list, plus the final ownership table.

## 2. Binding interface (replaces D002 §2)

```kotlin
// data/TaskOperations.kt
suspend fun deleteTask(id: TaskId): DeleteTaskResult        // TaskRepository: add `override` only

// planner/PlannerUiState.kt
data class DeleteConfirmation(val taskId: TaskId, val title: String)
// WeeklyPlannerUiState +=
val deleteConfirmation: DeleteConfirmation?   // list dialog; null = hidden
val pendingDeletion: Set<TaskId>
fun isTaskPending(id: TaskId): Boolean = id in pendingCompletion || id in pendingDeletion   // row checkbox + gestures
// TaskEditorState +=
val isConfirmingDelete: Boolean
val isDeleting: Boolean
val deleteFailed: Boolean
val canDelete: Boolean get() = target is EditorTarget.Existing
// PlannerMessage +=
data class DeletionFailed(override val id: Long, val taskId: TaskId, val title: String) : PlannerMessage // action "Retry"

// planner/WeeklyPlannerViewModel.kt
fun requestDeleteFromEditor()   // no-op: New target, isSaving, isDeleting, isConfirmingDiscard
fun dismissEditorDelete()
fun confirmEditorDelete()       // requires isConfirmingDelete && !isSaving && !isDeleting; synchronously
                                //   isConfirmingDelete=false, isDeleting=true, deleteFailed=false; then deleteTask(target.id)
fun retryEditorDelete()         // requires deleteFailed && !isDeleting && !isSaving; deletes without re-asking (C3)
fun requestDelete(task: Task)   // no-op: editor open, dialog shown, id in pendingDeletion
fun dismissDelete()
fun confirmDelete()             // synchronously: clear dialog, add id to pendingDeletion; then deleteTask
fun completeBySwipe(task: Task) // shown task by id; completed/absent → no call; else changeCompletion(id, title, true)
```

**Changed rules (findings 2–4):**
- **Save versus delete retry.**
  - `save()` clears `deleteFailed` at the moment it sets `isSaving = true`. An invalid save attempt never starts, so it leaves `deleteFailed` alone.
  - `save()` is still ignored while `isDeleting`.
- **Retry from the list snackbar.** `onMessageAction(DeletionFailed)` clears the message, as every message action already does. It then does nothing if `editor != null` (an editor is open on any task) or if `taskId in pendingDeletion`. Otherwise it runs the list delete again without asking again.
- **Completion during a pending delete.** `changeCompletion` ignores IDs in `pendingDeletion`. This covers `setCompleted`, `completeBySwipe` and Retry from `CompletionFailed`.

**Unchanged from D002:**
- The outcome handling: editor success or `TaskNotFound` sets `editor = null` with the week untouched; list success removes the ID from `pendingDeletion`; list failure sets `DeletionFailed`.
- The `isDeleting` guards and `startEditing` ignoring IDs in `pendingDeletion`.
- The text constants and the `Delete`/`Check` icons.

## 3. UI contract (replaces D002 §3)

### Swipe row (finding 1)

`SwipeToDismissBox` is dropped. Its non-deprecated API settles the row at full width before calling back, and it applies velocity (evidence/001).

New implementer-owned file `planner/SwipeActionRow.kt` contains:

```kotlin
@Composable
internal fun SwipeActionRow(
    enabled: Boolean,
    onSwipeLeft: () -> Unit,    // physical right-to-left → delete request
    onSwipeRight: () -> Unit,   // physical left-to-right → complete
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
)
```

- **Structure.** A `Box` wraps the content. Row width in px comes from `onSizeChanged`. Offset is a `remember { Animatable(0f) }` with `updateBounds(-width, width)`. The content is placed with `Modifier.offset { IntOffset(offset.value.roundToInt(), 0) }`.
- **Gesture.**
  - `Modifier.draggable(orientation = Orientation.Horizontal, enabled = enabled, state = rememberDraggableState { delta -> scope.launch { offset.snapTo(offset.value + delta) } }, onDragStopped = { _ -> … })`.
  - `startDragImmediately` stays at its default (false), so taps reach the row's clickable and the Checkbox. Vertical drags pass through to the LazyColumn.
  - Starting a new drag (`snapTo`) cancels any return animation.
- **On drag stop.**
  - The velocity argument is ignored.
  - Read `v = offset.value`.
  - If `v <= -0.4 * width`, call `onSwipeLeft()`. If `v >= 0.4 * width`, call `onSwipeRight()`. Otherwise call neither.
  - Then always `offset.animateTo(0f)`.
  - The action is captured at release and called before the return animation, so a new drag that interrupts the animation can't lose it. The dialog opens while the row returns to rest, and the task stays in the list (T-01).
- **Reveal.**
  - When `offset != 0`, a `surfaceVariant` background (`matchParentSize`) sits behind the content.
  - Offset below 0 shows the trash icon (`colorScheme.error`) at `Alignment.CenterEnd`. Offset above 0 shows the checkmark (`colorScheme.primary`) at `Alignment.CenterStart`.
  - The icons are decorative: `contentDescription = null`.
- **Disabled.** When `enabled` turns false, the drag is off and a `LaunchedEffect(enabled)` animates the offset back to 0.
- **Directions (updates C8).** Directions are physical (left and right). The app only uses left-to-right layout, so "end" means the right edge.
- **Tests.** This composable has no unit tests. It is checked on the emulator only (§6 steps 4–7).

### Using the row

`WeeklyPlannerScreen.kt` wraps `TaskRow` in `SwipeActionRow(enabled = !state.isTaskPending(id), onSwipeLeft = { onRequestDelete(task) }, onSwipeRight = { onCompleteBySwipe(task) })`. The `TaskRow` Checkbox is enabled when `!state.isTaskPending(id)` (finding 4). It used to check `pendingCompletion` only.

### Dialog (finding 6)

New implementer-owned file `planner/DeleteConfirmationDialog.kt` contains `@Composable internal fun DeleteConfirmationDialog(onConfirm: () -> Unit, onDismiss: () -> Unit)`.
- An `AlertDialog` whose only content is the `text` slot with `DELETE_CONFIRM_MESSAGE`.
- `confirmButton` is a filled `Button("Delete")`. `dismissButton` is a `TextButton("Cancel")`.
- `onDismissRequest` calls `onDismiss`.
- Both screens use it.

### Editor trash button (finding 7)

`IconButton(onClick = onRequestDelete, enabled = editable, colors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.error))`, containing `Icon(PlannerIcons.Delete, contentDescription = PlannerText.DELETE_TASK_LABEL)` with no tint of its own, so the disabled state dims it. Placement and the failure banner are unchanged from D002.

### Wiring

`App.kt` passes these callbacks:
- Editor: `requestDeleteFromEditor`, `dismissEditorDelete`, `confirmEditorDelete`, `retryEditorDelete`.
- Weekly screen: `requestDelete`, `dismissDelete`, `confirmDelete`, `completeBySwipe`.

## 4. Final file ownership

| Role | Files |
|---|---|
| Implementer | `commonMain/kotlin/app/dayflow/`: `data/TaskOperations.kt`, `data/TaskRepository.kt`, `planner/PlannerUiState.kt`, `planner/WeeklyPlannerViewModel.kt`, `planner/PlannerText.kt`, `planner/PlannerIcons.kt`, `planner/TaskEditorScreen.kt`, `planner/WeeklyPlannerScreen.kt`, **new** `planner/SwipeActionRow.kt`, **new** `planner/DeleteConfirmationDialog.kt`, `App.kt` |
| Test writer (can run in parallel) | `commonTest/kotlin/app/dayflow/testing/FakeTaskOperations.kt`, **new** `commonTest/kotlin/app/dayflow/planner/WeeklyPlannerDeletionTest.kt`, `commonTest/.../planner/WeeklyPlannerCompletionTest.kt`, `commonTest/.../planner/PlannerTextTest.kt`, `androidHostTest/kotlin/app/dayflow/planner/WeeklyPlannerRepositoryIntegrationTest.kt` |
| Docs (after review) | the files in §7 |

**Join:** both sides are finished and match the §2 interface, including `isTaskPending`. The fake contract is unchanged from D002.

## 5. Tests (replaces D002 §5)

**`WeeklyPlannerDeletionTest`, editor path:**
1. `canDelete` is true only for an existing task.
2. Request then dismiss keeps the editor and its edited title, notes and week; `deleteCalls == 0`.
3. Confirm with a blank title and a moved week deletes the original ID once and makes no `editTask` call.
4. With a gated delete, the editor stays open with `isDeleting` true. `requestCloseEditor`, `save` and `updateTitle` change nothing.
5. After the gate: `editor == null`, `selectedWeek` is unchanged and the task is gone.
6. Repeated confirms while gated give 1 call.
7. A failure keeps the editor, the edits and the task with `deleteFailed` true. `retryEditorDelete` then deletes (2 calls total) and closes the editor.
8. `retryEditorDelete` does nothing when `deleteFailed` is false.
9. Delete is ignored while saving, and Save is ignored while deleting.
10. `TaskNotFound` closes the editor with no error.
11. **New (finding 2):** after a failed delete, a valid gated save clears `deleteFailed` as it starts. A `retryEditorDelete` during that save leaves `deleteCalls == 1`. When the gate opens, the save completes normally.

**`WeeklyPlannerDeletionTest`, list path:**
12. `requestDelete` opens the dialog with 0 calls and the task still listed.
13. Dismiss keeps the task.
14. Confirm leaves the task listed and pending while gated, then removes it.
15. Repeated requests and confirms while pending give 1 call.
16. A failure sets `DeletionFailed` with Retry and keeps the task; `onMessageAction` deletes.
17. `requestDelete` is ignored while the editor is open.
18. `startEditing` is ignored for a task whose delete is pending.
19. Deleting the only task shows the `EmptyWeek` row and the header reads 0/0.
20. `selectedWeek` and the expansion choices stay unchanged throughout.
21. **New (finding 3):**
    - A list delete fails, then `startEditing` opens any task, then `onMessageAction(DeletionFailed)`. Result: `deleteCalls == 1`, the task is still listed and the editor is still open.
    - A list delete of A fails with message M1, then A is requested and confirmed again with a gate (pending), then `onMessageAction(M1)`. Result: `deleteCalls == 2`, not 3.
22. **New (finding 4):** a gated `confirmDelete` puts the task in `pendingDeletion` and `isTaskPending(id)` is true. `setCompleted(task, true)` and `completeBySwipe(task)` then leave `completeCalls == 0`. A queued `CompletionFailed` retry for the same task also makes no call.

**`WeeklyPlannerCompletionTest`:**
- `completeBySwipe` on an incomplete task makes 1 call and the task shows as completed.
- On a completed task: `completeCalls == 0`, `reopenCalls == 0`, the task stays completed and there is no message.
- Repeated swipes while pending give 1 call.
- The checkbox reopens the task after a swipe-complete.
- A swipe failure sets `CompletionFailed` with Retry.
- `isTaskPending(id)` is true while a completion is pending.

**`PlannerTextTest`:** the exact strings "Are you sure you want to delete?", "Delete task", "Cancel" and "Delete", plus `DELETE_FAILED`, `messageText(DeletionFailed)`, and `messageAction(DeletionFailed) == "Retry"`.

**Robolectric integration test:** a list delete and an editor delete against the real repository; after the database is reopened, neither task comes back.

**Not unit-tested:** `SwipeActionRow`, `DeleteConfirmationDialog` and the trash button's appearance. These are emulator only.

**Commands:** `.\gradlew.bat :composeApp:testAndroidHostTest --tests 'app.dayflow.planner.*'`, then `.\gradlew.bat build` (lint warnings stay at the 2 known ones), then "Android checks" on the final PR head.

## 7. Docs (replaces D002 §7)

- **`V1_SPEC.md`:**
  - Weekly screen: add the swipes, position-based only, triggering at 40% of row width.
  - Editor: add the delete button.
  - Replace line 47 with the exact message, saying it supersedes naming the task.
  - Extend AC-09.
  - Add AC-16 for the swipes.
- **`DECISIONS.md`:**
  - Add D-30: confirmed by the user on 2026-12-04, covering prompts/001.md plus T-01, T-02 and T-03.
  - D-16: point to D-30.
  - D-26: add delete.
  - Add P-15 for C1 (background and checkmark only), C2 (now a custom draggable row, velocity ignored, 40% threshold, always returns to rest), C3–C7, C8 (physical directions, left-to-right layout only), and the known limit with the system Back edge gesture at both edges.
- **`DATA_MODEL.md:45`:** confirmation is implemented (D-30).
- **`ARCHITECTURE.md:3`** (critic finding 5): bring the status statement in line.
- **`ARCHITECTURE.md:50`:** add `deleteTask` to the `TaskOperations` list.
- **`ARCHITECTURE.md:54`:** add the deletion state (`deleteConfirmation`, `pendingDeletion`, `isDeleting`, `isTaskPending`) and `SwipeActionRow`.
- **`IMPLEMENTATION_PLAN.md:3`** (critic finding 5): bring the status statement in line.
- **`IMPLEMENTATION_PLAN.md` step 3:** record only what was actually verified.
- **`README.md:5`, `README.md:137`** and **`CLAUDE.md:5`** (T-04).

## Unchanged from D002

- **§1:** user answers, now recorded as T-01 to T-03.
- **§3:** editor placement and the failure banner. The dialog styling is now the shared file above.
- **§6 emulator steps.** The checks below are clarifications to the pass criteria, not new steps:
  - Step 6: a fast flick shorter than 40% of the row width must not trigger an action.
  - Step 7: drags starting at either screen edge may trigger system Back. That is the known limit (finding 8), not a failure.
- **§8 risks.** Risks 1 and 2 are resolved by the custom row; risks 3–6 remain.

## Remaining risks for review

1. **Drag delta handling.** `snapTo` inside `scope.launch` per drag delta can, in principle, apply deltas out of order under heavy load. This is the common Compose pattern and the effect is cosmetic. The alternative is a `mutableFloatStateOf` offset during the drag, handed to an `Animatable` on release, at the implementer's discretion within the same contract.
2. **Action fires before the row returns.** The action runs at release, before the return animation finishes, so the dialog scrim appears while the row is still sliding back. That fits T-01, since the task stays in the list, but the timing should be confirmed on the emulator.
3. **Gesture conflict near the Checkbox.** The checkbox is inside the draggable area. After touch slop a horizontal drag wins, so a sloppy diagonal tap could start a swipe instead of toggling. Emulator step 7 covers this.
