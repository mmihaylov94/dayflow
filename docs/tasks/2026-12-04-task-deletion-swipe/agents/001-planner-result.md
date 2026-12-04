# D001 draft plan: task deletion from the editor, swipe-to-delete and swipe-to-complete

## 1. Goal and exclusions

**Goal.** Let users delete a task in two ways: from the task editor, and by swiping a weekly row from right to left. Swiping from left to right completes a task. Every delete goes through one confirmation dialog. Storage confirms each change before the screen shows it, and a failure can be retried. The work reuses the existing repository and adds no dependencies.

**Excluded:**
- Undo, trash or restore (D-16).
- A "Task deleted" snackbar.
- Swipe-to-reopen. The checkbox still reopens.
- Swiping in the editor.
- Custom screen-reader actions for swipes. Delete stays reachable through the editor and completion through the checkbox.
- Right-to-left layout support. The app is English-only.
- Schema changes, new dependencies, a UI-test framework, and any other platform.

## 2. Current behaviour

- **Repository.** `deleteTask(id)` already exists and returns `TaskDeleted` or `TaskNotFound`. It is not part of the `TaskOperations` interface. `TaskRepository.kt:117-119`, `TaskOperations.kt:24-30`, `TaskResults.kt:12-29`.
- **Completing twice writes nothing.** The DAO only updates rows `WHERE completed_at IS NULL`, so completing a completed task returns `TaskUnchanged` without a write (D-17). `TaskDao.kt:49-51`.
- **Completion guard.** The ViewModel's `changeCompletion` blocks repeat calls with `pendingCompletion` and reports failures as `PlannerMessage.CompletionFailed`, which has Retry. `WeeklyPlannerViewModel.kt:296-313`.
- **Editor busy guard.** The editor blocks repeat saves with `isSaving`, uses a `FailureBanner` with Retry, and shows a discard `AlertDialog`. The `WeekField` is the last child of the editor's Column. `WeeklyPlannerViewModel.kt:153-220`, `TaskEditorScreen.kt:141-228`.
- **Task row.** It is a plain Row: a Checkbox plus a clickable Column, inside a LazyColumn keyed `task-{id}`. There is no gesture handling. `WeeklyPlannerScreen.kt:219-233, 333-364`.
- **Icons.** `PlannerIcons` has no trash or checkmark icon (P-12 copied path data). `PlannerIcons.kt`.
- **Test fake.** `FakeTaskOperations` has no delete operation. `testing/FakeTaskOperations.kt`.
- **Material3.** It is the JetBrains build at the `composeMultiplatform` 1.13.0 ref (`libs.versions.toml:29`). `SwipeToDismissBox` lives in Material3's shared code, so **no new dependency is needed**. The implementer still needs to check the exact API in the resolved version (`onDismiss` versus the deprecated `confirmValueChange`).
- **Docs that will become wrong:**
  - `V1_SPEC.md:47` ("confirmation naming the task")
  - `DECISIONS.md` D-16 and D-26
  - `DATA_MODEL.md:45`
  - `ARCHITECTURE.md:50`
  - `IMPLEMENTATION_PLAN.md:49`
  - `README.md:5` and `README.md:137`
  - `CLAUDE.md:5` ("task deletion UI is not")

## 3. Requirements and acceptance criteria

### Confirmed (prompts/001.md, binding)

**Editor**

| # | Requirement | Testable criterion | V1_SPEC |
|---|---|---|---|
| R1 | Red trash icon button directly below the Week field, labelled "Delete task". Hidden when creating a task. | `editor.canDelete` is true only for an existing task. On the emulator it sits right under the Week field, is red, and has the label "Delete task". | AC-09, AC-13 |
| R2 | The dialog shows exactly "Are you sure you want to delete?" with "Cancel" and "Delete". No task title. | A `PlannerText` constant test pins the exact text. Emulator check of the dialog. | supersedes V1_SPEC:47 |
| R3 | The Delete button uses the primary theme colour. The trash icon is red. | Emulator check in light and dark theme. | — |
| R4 | Cancel, Back or dismissing the dialog keeps the editor open with all unsaved edits. | Host test: edit, request delete, dismiss. The editor fields are unchanged and nothing was deleted. | AC-09 |
| R5 | Confirming deletes the **original** task ID even if the draft is invalid or changed. The editor returns to the viewed week only after storage confirms. | Host test: blank title and moved week, then confirm. `deleteTask(originalId)` is called once, `editTask` is never called, and the editor stays open until the storage gate completes. `selectedWeek` is unchanged. | AC-09 |

**Weekly list**

| # | Requirement | Testable criterion | V1_SPEC |
|---|---|---|---|
| R6 | A right-to-left swipe opens the same dialog. The task stays visible until deletion succeeds. On cancel, the row returns to rest. | Host test: `requestDelete` sets the dialog state and the task is still listed. Emulator checks the gesture. | AC-09 |
| R7 | A left-to-right swipe on an incomplete task completes it with no dialog. On a completed task it stays completed. The checkbox still reopens. | Host tests: one `completeTask` call; zero calls on a completed task; reopening through the checkbox works. | AC-07 |
| R8 | The drag reveals a red trash icon or a checkmark. A short or abandoned drag snaps back. Vertical scroll, tapping the row and tapping the checkbox still work. | Emulator only. No UI-test dependency exists. | — |
| R9 | No duplicate writes from repeated gestures or confirm taps. | Host tests: repeated confirm or swipe while a call is pending gives exactly one call. | AC-11 analogue |
| R10 | A storage failure keeps the task, reports the error and allows retry. | Host tests for the editor path and the list path. | V1_SPEC:48 |
| R11 | Category counts, ordering and empty states come from stored data. | Host test: deleting the only task shows the empty-week row and the header reads 0/0. | AC-14 |
| R12 | Persistence after an offline restart. | Robolectric reopen test plus an emulator restart in airplane mode. | AC-09, AC-10 |
| R13 | The v1 spec records that the exact message supersedes "name the task". | Doc diff. | — |

### Reasonable implementation choices (not user-approved; record as P-15 if not answered)

- **C1.** Use `colorScheme.error` for "red" and keep the reveal background neutral (`surfaceVariant`). Show only the icon for the active direction: trash (error colour) at the right edge, checkmark (primary colour) at the left edge.
- **C2.** Use Material3 `SwipeToDismissBox` with both directions enabled. Set the positional threshold to about 40% of the row width.
- **C3.** Retry after a failure deletes again **without asking again**, because the user already confirmed. In the editor this is a banner ("Couldn't delete the task. Your changes are still here." with Retry). In the list it is a snackbar ("Couldn't delete "{title}"." with Retry).
- **C4.** A `TaskNotFound` result counts as deleted: close the editor with no error. The user's intent is already met.
- **C5.** On a completed task, the left-to-right gesture still shows the checkmark and snaps back. The ViewModel makes no repository call. The repository would also do nothing, but skipping the call avoids briefly disabling the checkbox.
- **C6.** While a task's delete is pending in the list, tapping its row does not open the editor and its swipes are turned off.
- **C7.** The trash icon is start-aligned in the editor Column right after `WeekField`. It is disabled while a save or delete is running.
- **C8.** Swipe directions are end-to-start and start-to-end. These match physical right-to-left and left-to-right because the app only uses left-to-right layout.

## 4. Questions for the user

Each question has a recommended default and its consequences.

**Q1. Where does the row sit while the swipe-delete dialog is open?**
- **A (recommended):** When the drag passes the threshold and is released, the row animates back to rest and the dialog opens. The task stays fully visible. Cancel leaves it at rest. This is the simplest option and fits "keep the task visible".
- **B:** The row stays partly swiped, with the trash visible, until the dialog closes. This needs a custom `AnchoredDraggableState` with a middle anchor instead of `SwipeToDismissBox`. That means more code and more gesture risk, though still no new dependency.

**Q2. How should the Delete button be styled?**
- **A (recommended):** A filled `Button` in the primary colour, with Cancel as a `TextButton`. Delete is visibly the primary action.
- **B:** A `TextButton` with primary-colour text. That is already the default, so Delete and Cancel would look the same.

**Q3. What counts as "red"?**
- **A (recommended):** The theme's `colorScheme.error`. It is #B3261E in light mode but pale #F2B8B5 in dark mode, and it keeps contrast in both.
- **B:** A fixed red. It is the same in both themes but may contrast poorly on dark surfaces.

## 5. Implementation steps and file ownership

### Agreed interface (both roles code against this)

```kotlin
// TaskOperations
suspend fun deleteTask(id: TaskId): DeleteTaskResult   // TaskRepository adds `override`

// WeeklyPlannerUiState (new fields)
val deleteConfirmation: DeleteConfirmation?   // list-swipe dialog; null = hidden
val pendingDeletion: Set<TaskId>
data class DeleteConfirmation(val taskId: TaskId, val title: String)

// TaskEditorState (new fields)
val isConfirmingDelete: Boolean
val isDeleting: Boolean
val deleteFailed: Boolean
val canDelete: Boolean get() = target is EditorTarget.Existing

// PlannerMessage
data class DeletionFailed(override val id: Long, val taskId: TaskId, val title: String) : PlannerMessage  // action: Retry

// ViewModel
fun requestDeleteFromEditor()  // ignored for New, while saving/deleting, or during the discard prompt
fun dismissEditorDelete()
fun confirmEditorDelete()      // clears the dialog, sets isDeleting synchronously, then deleteTask(target.id)
fun retryEditorDelete()        // only when deleteFailed
fun requestDelete(task: Task)  // swipe; ignored if editor open, dialog shown, or id pending
fun dismissDelete()
fun confirmDelete()            // clears the dialog, adds to pendingDeletion synchronously, then deleteTask
fun completeBySwipe(task: Task)  // looks up the shown task by id; completed means no-op; else changeCompletion(id, title, true)
// onMessageAction(DeletionFailed) re-runs the list delete
// startEditing ignores ids in pendingDeletion
```

**Busy state in the editor.** Treat `isDeleting` like `isSaving`: fields become read-only and Save, Cancel, Back and Change are ignored. `save()` is also ignored while `isDeleting`. When the delete succeeds (or returns `TaskNotFound`), set `editor = null` with `selectedWeek` untouched and no reveal. When it fails, set `isDeleting = false` and `deleteFailed = true`, and keep `fields` as they are.

### Steps

1. **Interface and fake (unblocks tests).** Add `deleteTask` to `TaskOperations` and `override` to `TaskRepository`. Add `deleteTask` to the fake with `deleteCalls`, `deletedIds`, `deleteGate` and `deleteFailures`. A successful delete removes the task from `store`; a missing one returns `TaskNotFound`.
2. **State and ViewModel.** Implement the interface above in `PlannerUiState.kt` and `WeeklyPlannerViewModel.kt`.
3. **Text and icons.**
   - Text: `DELETE_TASK_LABEL = "Delete task"`, `DELETE_CONFIRM_MESSAGE = "Are you sure you want to delete?"`, `DELETE = "Delete"`, `DELETE_FAILED`, plus the `DeletionFailed` message text and action.
   - Icons: `Delete` and `Check` in `PlannerIcons`, with path data copied verbatim from the same Android Studio Material Icons bundle and a source and version comment (P-12).
4. **Editor UI.**
   - Add a trash `IconButton` after `WeekField` when `canDelete`, tinted with the error colour and disabled while busy.
   - Add a delete `AlertDialog` with only the message. Delete is the confirm button and Cancel the dismiss button. `onDismissRequest` dismisses it, which also handles Back.
   - Show the delete-failure banner with Retry.
   - Base `editable` on `!(isSaving || isDeleting)`.
5. **Weekly UI.**
   - Wrap `TaskRow` in `SwipeToDismissBox`, keyed by row so its state is remembered per task.
   - When the gesture settles end-to-start, call `requestDelete(task)` and snap the row back to rest. When it settles start-to-end, call `completeBySwipe(task)` and snap back.
   - Turn gestures off while the task's completion or delete is pending.
   - Show the same dialog as the editor when `deleteConfirmation != null`. Factor out one shared private `DeleteConfirmationDialog` composable that both screens use.
6. **Wiring in `App.kt`.** Connect the new callbacks to the screens.
7. **Docs** (section 6), after review.

### Ownership (disjoint, at most two writers)

- **Implementer:** all `commonMain` files: `data/TaskOperations.kt`, `data/TaskRepository.kt`, `planner/PlannerUiState.kt`, `planner/WeeklyPlannerViewModel.kt`, `planner/PlannerText.kt`, `planner/PlannerIcons.kt`, `planner/TaskEditorScreen.kt`, `planner/WeeklyPlannerScreen.kt`, `App.kt`.
- **Test writer** (can start in parallel against the agreed interface):
  - `commonTest/.../testing/FakeTaskOperations.kt`
  - new `commonTest/.../planner/WeeklyPlannerDeletionTest.kt`
  - additions to `WeeklyPlannerCompletionTest.kt` and `PlannerTextTest.kt`
  - additions to `androidHostTest/.../planner/WeeklyPlannerRepositoryIntegrationTest.kt`
- **Join condition:** both are done and the interface matches. Tests won't compile until both sides land, because the fake has to implement the new interface method.
- **Documentation:** a later role, after review.

## 6. Verification, docs, risks and rollback

### Host tests (`commonTest`, with the fake)

`WeeklyPlannerDeletionTest`:
- **Editor path:**
  - `canDelete` is true only for an existing task.
  - Request then dismiss keeps the editor and its edited title, notes and week, with 0 delete calls.
  - Confirm with a blank title and moved week deletes the original ID once, makes no edit call, keeps the editor open while gated, closes it afterwards, leaves `selectedWeek` unchanged and removes the task from the list.
  - Repeated confirm while gated gives 1 call.
  - Field edits, Save and close are ignored while deleting.
  - A failure keeps the editor, the edits and the task; `retryEditorDelete` then deletes (2 calls).
  - Delete is ignored while saving, and Save is ignored while deleting.
  - `TaskNotFound` closes the editor without an error.
- **List path:**
  - `requestDelete` opens the dialog with 0 calls and the task still listed.
  - Dismiss keeps the task.
  - Confirm shows the task as pending, still listed, until the gate completes; then it is removed.
  - Repeated request or confirm gives 1 call.
  - A failure produces `DeletionFailed` with Retry and keeps the task; `onMessageAction` deletes.
  - `requestDelete` is ignored while the editor is open.
  - `startEditing` is ignored while that task's delete is pending.
  - Deleting the only task shows `EmptyWeek` and the header reads 0/0.

`WeeklyPlannerCompletionTest` additions:
- `completeBySwipe` on an incomplete task gives 1 call.
- On a completed task it gives 0 complete calls, 0 reopen calls, the task stays completed and no message appears.
- Repeated swipes while pending give 1 call.
- The checkbox reopens after a swipe-complete.
- A swipe failure produces `CompletionFailed` with Retry.

`PlannerTextTest` additions:
- The exact confirmation text, "Delete task", "Cancel"/"Delete", and the `DeletionFailed` text and action.

Robolectric (`WeeklyPlannerRepositoryIntegrationTest`):
- One test against the real repository: confirm a list delete and an editor delete, then reopen the database. Both tasks stay gone.

### Commands (from `apps/mobile`)

- `.\gradlew.bat :composeApp:testAndroidHostTest --tests 'app.dayflow.planner.*'`
- then `.\gradlew.bat build`, which covers lint, `checkSharedSources` and all host tests
- then PR CI "Android checks" on the final head

### Emulator acceptance (disposable tasks such as "ZZ delete 1…5")

1. **Editor placement.** Trash is under Week, red, and has the label "Delete task" (check with a uiautomator dump or TalkBack). It does not appear in the new-task editor.
2. **Cancel keeps edits.** Edit the title to blank, change the notes, tap trash. Check the exact text. Cancel keeps the edits; so do Back and tapping outside the dialog. Then confirm: the editor returns to the viewed week, the task is gone and the counts update.
3. **Colours.** Check the dialog and trash colours in light and dark theme.
4. **Swipe delete.** Swipe right to left: the red trash appears during the drag and the dialog opens past the threshold. The row stays visible; Cancel leaves it at rest; confirming removes it.
5. **Swipe complete.** Swipe left to right on an incomplete task: the checkmark appears and the task completes with no dialog. Repeat on the completed task: it stays completed. The checkbox reopens it.
6. **Short drags.** Short and abandoned drags in both directions do nothing. Also try a quick short flick (see risk 1).
7. **Other gestures.** Vertical scroll over many rows, including diagonal drags, row tap to edit, checkbox tap. Start swipes away from the screen edges and also check what happens at the edges (see risk 2).
8. **Rotation.** The dialog survives rotation.
9. **Offline persistence.** In airplane mode, delete, force-stop, relaunch: the task is still gone.
10. **Failure paths.** These cannot be triggered on a device. Report them as host-tested only.

### Docs to update

- **V1_SPEC:**
  - Weekly screen: add the swipe gestures.
  - Editor: add the delete button.
  - Replace line 47 with the exact message, noting it supersedes naming the task.
  - Extend AC-09 to both entry points and to keeping edits on cancel.
  - Add AC-16 for the swipe gestures (directions, short drag, scroll, tap and checkbox unaffected).
- **DECISIONS:**
  - Add D-30, confirmed by the user on 2026-12-04 through prompts/001.md.
  - D-16: point to D-30 instead of "future UI".
  - D-26: add delete to the interface list.
  - Add P-15 for any of C1–C8 or Q1–Q3 that are not answered.
- **DATA_MODEL:45** and **ARCHITECTURE:50, 54:** add `TaskOperations.deleteTask` and the deletion state.
- **IMPLEMENTATION_PLAN step 3:** mark it done and record what was actually verified.
- **README:5, 137** and **CLAUDE.md:5:** remove "not available / is not". CLAUDE.md is a project instruction file, so the coordinator should confirm that editing it is in scope.

### Risks

1. **Fast short flicks.** `SwipeToDismissBox` has a built-in speed threshold that can't be configured, so a fast short flick could trigger an action. If that fails the short-drag check on the emulator, fall back to a custom row built on Foundation's `AnchoredDraggableState`, which has a configurable speed threshold. Still no new dependency.
2. **Android edge Back gesture.** With gesture navigation, a left-to-right swipe that starts at the screen edge triggers system Back. Android-only gesture exclusion can't be used in shared code. Record this as a known limit.
3. **Deprecated API.** `confirmValueChange` is deprecated in recent Material3. Use the non-deprecated API and keep the lint warning baseline at two.
4. **Late emission.** Storage can confirm a delete before Room emits the updated list. Removing the row relies on the emission, which is correct; the host test with a storage gate covers it.

### Rollback

- The change adds UI and one interface method. There is no schema change, migration or data-format change.
- Reverting the commits restores the old behaviour.
- Deleted rows can't be recovered (D-16), so device checks must use disposable tasks only.
