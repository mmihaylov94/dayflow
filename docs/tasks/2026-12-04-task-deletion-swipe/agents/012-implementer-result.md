All four accepted findings (1, 2, 4 and 6) are fixed and production compiles. I did not run any test tasks.

## Changed files
All under `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\`:
- `SwipeActionRow.kt` (F1, F6)
- `WeeklyPlannerViewModel.kt` (F2, F4)
- `PlannerUiState.kt` (only the `pendingDeletion` comment, updated for its longer lifetime)

## F1: a cancelled drag never fires an action
- The row now uses `pointerInput(enabled) { if (!enabled) return; detectHorizontalDragGestures(...) }` instead of `Modifier.draggable`.
  - **Release:** reads the position, calls the swipe action if it is past 40% of the row width, then animates back to 0.
  - **Cancel:** only animates back to 0.
  - **Drag movement:** calls `change.consume()` and applies the movement immediately, as before.
- I checked the resolved 1.13.0 sources:
  - In `DragGestureDetector.kt`, `detectHorizontalDragGestures` calls `onDragCancel` when the drag is cancelled, including when another handler takes the pointer.
  - In `SuspendingPointerInputFilter.kt`, a system pointer cancel arrives as a lift that is already marked consumed. That takes the cancel path, not the release path.
  - The API is not deprecated.
- The swipe callbacks go through `rememberUpdatedState`, because the gesture only restarts when `enabled` changes.
- Kept unchanged: speed ignored, the 40% threshold, always returning to rest, the reveal, the default touch slop (taps, the checkbox and vertical scrolling behave as before), and the disabled behaviour.

## F2: deleted rows stay locked until the list drops them
- A new private ViewModel field, `deletedAwaitingListUpdate: Set<TaskId>`, holds IDs that are in `pendingDeletion` and whose storage delete has already returned. IDs still waiting for storage are never in it.
- A new private `keepPendingUntilListDrops(id)` runs after `deleteTask` returns (`TaskDeleted` or `TaskNotFound`), from both the list and the editor. The editor closes first.
  - If the shown list still contains the task, the ID goes into `deletedAwaitingListUpdate` and into `pendingDeletion`. For an editor delete, this is when the ID first enters `pendingDeletion`.
  - Otherwise the ID is removed from both sets straight away.
- Each list update that is actually applied in `observe()` removes, from both sets, the waiting IDs it no longer contains. IDs whose delete is still running are never removed, even if the week changes.
- Failure paths are unchanged:
  - **List:** the ID is removed from `pendingDeletion` and `DeletionFailed` is shown.
  - **Editor:** `isDeleting = false`, `deleteFailed = true`, and the editor's ID was never added.
- One small behaviour change: if the ViewModel is cancelled while a list delete is running, the ID is no longer removed. The old `finally` did that; the ViewModel is gone by then anyway.
- A new private `shownTask(id)` does the lookup and is now also used by `completeBySwipe`.

## F4 and F6
- **F4:** `requestDelete` now does nothing while `uiState.isTaskPending(task.id)`, which covers a pending completion as well as a pending delete.
- **F6:** the row content uses `absoluteOffset { ... }`, so swipe directions stay physical in right-to-left layouts too.

## Deviations
- F1 is the plan deviation already recorded in `decisions.md`. Nothing else deviates.
- The "UNDISPATCHED drag-delta" entry in `decisions.md` still applies, now inside `onHorizontalDrag`.

## Checks
- Ran `./gradlew.bat :composeApp:compileAndroidMain :composeApp:checkSharedSources --console=plain` from `c:\Users\mmiha\Programming\Dayflow\apps\mobile`: BUILD SUCCESSFUL in 12s, with no compiler warnings.
- Not run: host tests, the full `build`/lint, and the emulator. Because the gesture handling changed, the emulator swipe checks from `evidence/003-emulator-snapshot1.md` need repeating. Those are the swipe directions, short and fast flicks, vertical scrolling, row and checkbox taps, the screen-edge Back gesture, and any checkbox flicker after a delete.
