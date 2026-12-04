This is a read-only draft. I edited no files and ran no commands. Every `old_text` below is unique in its file. I checked each behavior claim against the current code in `SwipeActionRow.kt`, `DeleteConfirmationDialog.kt`, `TaskEditorScreen.kt`, `WeeklyPlannerViewModel.kt`, `PlannerUiState.kt` and `TaskOperations.kt`.

Placeholders used:
- `<VERIFIED_DATE>`
- `<ENVIRONMENT>`
- `<HOST_TEST_COUNT>`
- `<ROBOLECTRIC_COUNT>`
- `<LINT_WARNINGS>`

Emulator acceptance is written as pending throughout.

## 1. `c:\Users\mmiha\Programming\Dayflow\docs\V1_SPEC.md`

**1a. Swipe bullet in the weekly screen section**

old_text:
```
- A week with no tasks remains usable and offers a clear Add task action.
```
new_text:
```
- **Confirmed (D-30):** swiping a task row from right to left asks to delete it; swiping from left to right completes an incomplete task with no dialog, and leaves a completed task completed (the checkbox still reopens). Only the position at release counts: the row must be dragged past 40% of its width, and speed is ignored, so a short flick does nothing. The row always slides back to rest, and a delete request leaves the task listed until storage confirms. While the drag is under way, a trash icon (right) or a checkmark (left) appears behind the row. Swipes and the checkbox are off while that task has a completion or deletion in progress. **Proposed default (P-15):** the reveal and gesture details.
- A week with no tasks remains usable and offers a clear Add task action.
```

**1b. Editor delete button**

old_text:
```
Editing a task retains its ID, creation time and completion state unless the user explicitly changes completion. Moving it to another week removes it from the old week's view and places it in the new one.
```
new_text:
```
Editing a task retains its ID, creation time and completion state unless the user explicitly changes completion. Moving it to another week removes it from the old week's view and places it in the new one.

**Confirmed (D-30):** the editor of an existing task ends with a red trash button labelled "Delete task", directly below the Week field; a new task has none. It is disabled while a save or delete runs. Confirming deletes the original stored task, whatever the fields now hold, and saves nothing. The editor closes to the viewed week only after storage confirms.
```

**1c. Replace the line 47 requirement** (and record that it supersedes naming the task)

old_text:
```
- Future UI: deletion requires confirmation naming the task. Cancel preserves it; confirmation removes it.
```
new_text:
```
- **Confirmed (D-30):** deleting always asks first, from the editor's trash button or a right-to-left row swipe, with one dialog. It reads exactly "Are you sure you want to delete?", with a Cancel button and a filled Delete button. It does not name the task, which supersedes the earlier requirement to name it. Cancel, Back or tapping outside preserves the task, and in the editor every unsaved edit; confirming removes it. v1 has no undo.
- A failed delete keeps the task and shows an error with Retry, which deletes again without asking again.
```
The existing line 48 ("If a storage operation fails...") stays.

**1d. AC-09**

old_text:
```
| AC-09 | Canceling deletion preserves the task; confirming deletion removes it after restart as well. |
```
new_text:
```
| AC-09 | From the editor's trash button and from a right-to-left row swipe, the dialog reads "Are you sure you want to delete?". Canceling (Cancel, Back or tapping outside) preserves the task, and in the editor every unsaved edit. Confirming removes the task, the counts update, and it stays gone after restart. A failed delete keeps the task and offers Retry. |
```

**1e. Add AC-16**

old_text:
```
After a save into the viewed week, or Show after saving to another week, the task's category is expanded and the task is fully visible. |
```
new_text:
```
After a save into the viewed week, or Show after saving to another week, the task's category is expanded and the task is fully visible. |
| AC-16 | Releasing a row dragged right to left past 40% of its width opens the delete dialog, the row returns to rest and the task stays listed until deleting succeeds. Dragging left to right past 40% completes an incomplete task with no dialog, and a completed task stays completed. A shorter drag, even a fast flick, does nothing. Vertical scrolling, tapping a row and tapping the checkbox still work. |
```

## 2. `c:\Users\mmiha\Programming\Dayflow\docs\DECISIONS.md`

**2a. Header date**

old_text:
```
Updated 2026-12-03. Confirmed decisions
```
new_text:
```
Updated 2026-12-04. Confirmed decisions
```

**2b. D-16**

old_text:
```
Deletion physically removes the local row. The confirmation dialog belongs to the future UI (was P-05). | Simple v1 behavior without a trash screen. |
```
new_text:
```
Deletion physically removes the local row. The confirmation and its two entry points are specified in D-30 (was P-05). | Simple v1 behavior without a trash screen. |
```

**2c. D-26**

old_text:
```
(observe, create, edit, complete, reopen)
```
new_text:
```
(observe, create, edit, complete, reopen, delete)
```

**2d. Add D-30 after D-29**

old_text:
```
Every failed attempt asks again, even for the same field. | The error must be visible even when the field is scrolled offscreen, for example a blank title while notes are focused. Confirmed by the user on 2026-12-03. |
```
new_text:
```
Every failed attempt asks again, even for the same field. | The error must be visible even when the field is scrolled offscreen, for example a blank title while notes are focused. Confirmed by the user on 2026-12-03. |
| D-30 | Task deletion UI. A task can be deleted from its editor (red trash button labelled "Delete task", directly below the Week field, existing tasks only) or by swiping its weekly row from right to left. Both show one dialog with exactly "Are you sure you want to delete?", a Cancel text button and a filled primary Delete button; it does not name the task, which supersedes the earlier "naming the task" requirement. In the list, a swipe past the threshold makes the row slide back to rest first and then opens the dialog, and the task stays listed until storage confirms. Cancel, Back or tapping outside keeps the task and, in the editor, every unsaved edit. An editor delete removes the original stored task and saves nothing. "Red" is the theme error colour (`MaterialTheme.colorScheme.error`) for both trash icons. A left-to-right swipe completes an incomplete task with no dialog. Deletion stays physical, with no undo or trash (D-16). | Deleting needs a deliberate, uniform confirmation, and a still-visible row keeps the action understandable. The dialog text, the snap-back-then-dialog behavior, the filled primary Delete button and the error colour were answered by the user on 2026-12-04. Confirmed by the user on 2026-12-04. |
```

**2e. Add P-15 after P-14**

old_text:
```
Keeps one hint for an empty week without repeating it per category. |
```
new_text:
```
Keeps one hint for an empty week without repeating it per category. |
| P-15 | Agent choices for D-30. **C1:** the swipe reveal is a neutral `surfaceVariant` background with only the active direction's icon: the trash (error colour) at the right edge, the checkmark (primary colour) at the left edge; both are decorative. **C2:** a small custom draggable row (`SwipeActionRow`) rather than Material's `SwipeToDismissBox`, which settles the row off-screen before calling back and applies fling velocity. Only the position at release counts, past 40% of the row width; velocity is ignored and the row always returns to rest. **C3:** Retry after a failed delete deletes again without asking again, because the user already confirmed: a banner in the editor ("Couldn't delete the task. Your changes are still here."), a snackbar in the list. The list Retry does nothing while an editor is open. **C4:** a task that is already gone counts as deleted: the editor closes with no error. **C5:** swiping a completed task left to right shows the checkmark and returns to rest with no storage call. **C6:** while a task's completion or delete is in flight, its swipes and checkbox are off, and a task whose delete is pending cannot be opened for editing. **C7:** the editor's trash button is start-aligned right after the Week field and disabled while a save or delete runs. **C8:** directions are physical (right-to-left deletes, left-to-right completes); the app only uses a left-to-right layout. | Keeps swipes and deletion small and predictable without new dependencies, and avoids a swipe that fires from speed alone. **Known limit:** with gesture navigation, a drag that starts at either screen edge may trigger the system Back gesture instead; shared code cannot exclude those edges. |
```

## 3. `c:\Users\mmiha\Programming\Dayflow\docs\DATA_MODEL.md`

old_text:
```
Deletion physically removes the row. Confirmation is future UI.
```
new_text:
```
Deletion physically removes the row. The UI asks for confirmation first (D-30).
```

## 4. `c:\Users\mmiha\Programming\Dayflow\docs\ARCHITECTURE.md`

**4a. Status line (line 3)**

old_text:
```
completion) are implemented (updated 2026-12-03). Task deletion UI is not implemented yet. The planner flows changed by the 2026-12-03 refinements were exercised on an Android 16 emulator; a full acceptance-criteria walkthrough and screen-reader checks are still pending.
```
new_text:
```
completion) are implemented, as are task deletion (editor button, swipe-to-delete) and swipe-to-complete (updated 2026-12-04). The planner flows changed by the 2026-12-03 refinements were exercised on an Android 16 emulator; the deletion and swipe flows have not been run on a device or emulator yet, and a full acceptance-criteria walkthrough and screen-reader checks are still pending.
```

**4b. Line 50**

old_text:
```
(observe, create, edit, complete, reopen), a test seam
```
new_text:
```
(observe, create, edit, complete, reopen, delete), a test seam
```

**4c. Line 54: add a deletion bullet after the Editor bullet**

old_text:
```
Completion is never shown optimistically.
```
new_text:
```
Completion is never shown optimistically.
- **Deletion and swipes.** The editor adds `isConfirmingDelete`, `isDeleting` and `deleteFailed`, and `canDelete` is true only for an existing task. `isDeleting` is treated like `isSaving`: inputs are read-only and Cancel, Back and Save do nothing. Confirming deletes the editor's original task ID without saving; success, or a task that is already gone, closes the editor with the selected week untouched, and a failure keeps the editor and offers Retry. The list adds `deleteConfirmation` (the dialog) and `pendingDeletion`; `isTaskPending(id)` is true while a completion or delete is in flight and turns off that row's checkbox and swipes. A deleted row leaves through the normal week emission, never optimistically, and a failure sets `PlannerMessage.DeletionFailed` with Retry. `SwipeActionRow` is a small `draggable` row with an `Animatable` offset: only the release position counts (40% of the width), it calls `requestDelete` (right to left) or `completeBySwipe` (left to right) and always returns to rest. `DeleteConfirmationDialog` is shared by both screens.
```

**4d. Optional source layout (line 68–69)**

old_text:
```
category sheet, task editor,
```
new_text:
```
category sheet, task editor, swipe row, delete dialog,
```

## 5. `c:\Users\mmiha\Programming\Dayflow\docs\IMPLEMENTATION_PLAN.md`

**5a. Status line (line 3)**

old_text:
```
Task deletion UI, a full acceptance-criteria walkthrough and screen-reader checks remain.
```
new_text:
```
Task deletion (editor button and swipe-to-delete with one confirmation) and swipe-to-complete were implemented on 2026-12-04 and verified on the JVM host on <VERIFIED_DATE>; their emulator acceptance, a full acceptance-criteria walkthrough and screen-reader checks remain.
```
Use "verified" only if the checks pass. Otherwise write "implemented ... checks pending".

**5b. Step 3 status line**

old_text:
```
Status: **in progress** (2026-12-03).
```
new_text:
```
Status: **in progress** (updated 2026-12-04).
```

**5c. Add deletion bullets and update Remaining**

old_text:
```
- **Remaining.** Deletion confirmation UI (AC-09, and the delete part of AC-10). A walkthrough of every acceptance criterion
```
new_text:
```
- **Done (deletion, 2026-12-04).** The editor's "Delete task" button and a right-to-left row swipe, both behind one confirmation dialog (D-30); a left-to-right swipe completes a task (AC-16). `deleteTask` joined `TaskOperations` (D-26). A row leaves only when storage confirms, and a failed delete offers Retry. Agent choices open to review: P-15.
- **Verified (deletion).** On <VERIFIED_DATE> on <ENVIRONMENT>: `checkSharedSources`, `testAndroidHostTest` (<HOST_TEST_COUNT> tests, 0 failures, including <ROBOLECTRIC_COUNT> Robolectric tests, one of which deletes from the list and from the editor and checks both stay gone after reopening the database) and `build` (lint included, <LINT_WARNINGS> warnings) passed.
- **Not verified (deletion).** The swipe gestures, the dialog, the trash button's label and colour, deletion surviving a restart offline and the Back-gesture edge limit (P-15) have not been run on an emulator or device. `SwipeActionRow` and the dialog have no unit tests. Failure and Retry paths are host-tested only. TalkBack has not been used on the new controls; swipes have no screen-reader action, and the editor's button and the checkbox are the accessible routes.
- **Remaining.** Emulator acceptance of deletion and the swipe gestures (AC-09, AC-16 and the delete part of AC-10). A walkthrough of every acceptance criterion
```

## 6. `c:\Users\mmiha\Programming\Dayflow\README.md`

**6a. Line 5**

old_text:
```
a task editor and completion); task deletion UI is not. The planner's refined flows were exercised on an Android 16 emulator on 2026-12-03, but a full acceptance-criteria walkthrough and screen-reader checks are still pending.
```
new_text:
```
a task editor, completion, deletion and swipe actions). The planner's refined flows were exercised on an Android 16 emulator on 2026-12-03, but the deletion and swipe flows, a full acceptance-criteria walkthrough and screen-reader checks are still pending.
```

**6b. Line 137**

old_text:
```
Cancel or Back asks before discarding unsaved changes. Deleting tasks is not available yet.
```
new_text:
```
Cancel or Back asks before discarding unsaved changes. To delete a task, tap the red trash button under the week in its editor, or swipe its row from right to left; both ask "Are you sure you want to delete?" and deleting cannot be undone. Swipe a row from left to right to complete it. A swipe counts only when dragged past 40% of the row width. With gesture navigation, a drag that starts at the very edge of the screen may go Back instead.
```

## 7. `c:\Users\mmiha\Programming\Dayflow\CLAUDE.md`

old_text:
```
The first weekly planner UI (week navigation, grouped list, task editor, completion) is implemented; task deletion UI is not.
```
new_text:
```
The first weekly planner UI (week navigation, grouped list, task editor, completion, task deletion and swipe actions) is implemented.
```

## Outside the listed scope

- **`README.md` line 86** says `build` "was last verified on 2026-12-03 ... (239 host tests, 0 failures; lint passed with the two expected warnings)". The count will be stale if the new checks pass. If the coordinator wants it refreshed, replace `2026-12-03` with `<VERIFIED_DATE>` and `239 host tests` with `<HOST_TEST_COUNT> host tests`, and keep the lint wording only if the warnings are still the two known ones. I did not include it as a patch because it is a verified claim.
- **`docs/PRODUCT_SPEC.md` line 19 (FR-03) and `docs/ROADMAP.md` line 7** say deletion is a v1 feature. Both stay accurate and need no change.
- **`AGENTS.md`** has no deletion or swipe claims, so there is nothing to alter there.

## Remaining ambiguity

- **Edge-Back limit.** It comes from the plan's risk analysis and is not confirmed on a device. P-15 states it as a known limit, which is accurate only if the emulator pass does not contradict it.
- **Phrasing of "verified on the JVM host" in 5a.** Keep it only if the checks pass.
- **List-delete outcome.** In the list path, a task that is already gone (`TaskNotFound`) is treated as deleted with no message, as in the editor. P-15 C4 says this in general terms, so the code is the only precise source.

(Coordinator note: the runtime displayed `<` and `>` as HTML entities in the notification; they are restored here as literal angle brackets. No other change.)
