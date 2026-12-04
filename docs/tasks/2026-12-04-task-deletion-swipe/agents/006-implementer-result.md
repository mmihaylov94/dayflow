The production side of plan 003 is in place in all my owned files, and production compilation passes. I did not run any test tasks, as instructed.

## Changed files
All under `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\`:
- `data\TaskOperations.kt`: adds `suspend fun deleteTask(id: TaskId): DeleteTaskResult`.
- `data\TaskRepository.kt`: `deleteTask` now has `override`; nothing else changed.
- `planner\PlannerUiState.kt`: adds `DeleteConfirmation`, `deleteConfirmation`, `pendingDeletion`, `isTaskPending(id)`, the three editor delete flags, `canDelete` and `PlannerMessage.DeletionFailed`.
- `planner\WeeklyPlannerViewModel.kt`: adds the eight §2 functions and the changed rules (save clears `deleteFailed` and is ignored while deleting; list Retry is skipped while an editor is open or the delete is pending; completion is ignored during a pending delete; `startEditing` ignores pending deletes). The busy guards now cover deleting as well as saving.
- `planner\PlannerText.kt`: the exact strings, plus the `DeletionFailed` message text and its "Retry" action.
- `planner\PlannerIcons.kt`: `Check` (v18) and `Delete` (v17). I copied the path data exactly from `images/material/icons/materialicons/{check,delete}/baseline_*_24.xml` inside `C:\Program Files\Android\Android Studio\plugins\android\lib\android.jar` (Android Studio 2026.2.2). The versions come from that bundle's `icons_metadata.txt`. The existing `add` icon matches the same bundle, so it is the source the file already cites.
- `planner\TaskEditorScreen.kt`: the trash `IconButton` after `WeekField`, using the specified error-coloured button colours; the delete dialog; the delete-failure banner; and `editable = !(isSaving || isDeleting)`.
- `planner\WeeklyPlannerScreen.kt`: each `TaskRow` is wrapped in `SwipeActionRow`, the checkbox and swipes are off while `isTaskPending`, and the list dialog is added.
- `planner\SwipeActionRow.kt` (new) and `planner\DeleteConfirmationDialog.kt` (new): both follow the §3 signatures exactly.
- `App.kt`: wires all eight callbacks.

## Deviations from the contract
1. **Defaults on the two new list-state fields.** `deleteConfirmation` and `pendingDeletion` default to `null` and `emptySet()`, and the ViewModel still sets both explicitly. Without defaults, `commonTest\...\planner\PlannerRowsTest.kt` would stop compiling, and neither writer owns that file. The editor's new fields have no defaults, matching the existing style.
2. **Drag deltas apply immediately.** The contract's `scope.launch { snapTo }` becomes `scope.launch(start = CoroutineStart.UNDISPATCHED) { ... }`. In Foundation 1.13.0, the drag loop handles queued drag events and the release in one pass, then calls `onDragStopped` immediately (Draggable.kt lines 351 and 523–541). With a normal launch, a delta still waiting after release could cancel the return animation and leave the row stuck partly swiped. The plan allows the implementer to choose how deltas are handled.
3. **Additions the contract didn't spell out:**
   - The sliding content has a background in the screen's background colour, the same colour as the Scaffold. Without it, the grey reveal layer would show through the row text.
   - The row's direction is read through `derivedStateOf`, so dragging doesn't redraw the row every frame.
   - No action fires before the row width is known.
   - The editor's `FailureBanner` now takes text and an optional Retry, so the save banner and the delete banner share it. The save banner looks and behaves as before.

## Checks
From `c:\Users\mmiha\Programming\Dayflow\apps\mobile`:
- `./gradlew.bat :composeApp:compileAndroidMain :composeApp:checkSharedSources --console=plain` passed (BUILD SUCCESSFUL in 37s), with no compiler warnings and no `android.*`/`dalvik.*` references in shared code.
- Not run: test tasks, the full `build`, lint, and the `androidApp` module. `App`'s signature did not change, so `androidApp` should be unaffected.
- A read-only search shows the test writer's `WeeklyPlannerDeletionTest.kt` uses the same §2 names; I did not compile it.

## Risks for emulator verification
1. **Re-grabbing a row while it slides back.** The first drag event cancels the return animation and has to wait for it to stop. A second event in that moment can drop the first, so a few pixels may be lost. If the finger lifts during that brief window, the action check can read a slightly old position. This is cosmetic only, and the row still returns to rest.
2. **Cancelled drags.** Foundation calls `onDragStopped` with zero velocity for a cancelled drag as well as a finished one. A drag cancelled past 40% (for example, the system taking the gesture) will still fire its action. The ViewModel's duplicate guards limit the effect.
3. **Dialog timing.** The action fires on release, so the dialog scrim appears while the row is still sliding back. Please confirm this looks right.
4. **Checkbox and diagonal drags.** The checkbox sits inside the draggable area. Once a drag passes touch slop, horizontal movement wins, so a sloppy diagonal tap could start a swipe instead of toggling. Please also check that vertical scrolling over rows still works.
5. **Screen edges.** With gesture navigation, a drag starting at either screen edge may trigger system Back. This is the known limit from finding 8.
6. **Delete removes the row only on Room's update.** After storage confirms, the task leaves `pendingDeletion` before the list update arrives. The row can briefly become enabled again before it disappears.
