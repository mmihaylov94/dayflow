<!-- Saved by the coordinator verbatim from the agent's completion notification (its transcript output file was empty). HTML entities in the notification were decoded. -->
# Plan: planner, picker and subtask shortcuts (D001, W-planner)

Task `docs/tasks/2026-12-08-planner-shortcuts`, branch `feat/2026-12-08-planner-shortcuts`. I did not implement anything.

I had no shell, so I could not run `git diff d36d052 aa575f3`. Instead I read the relevant parts of the committed `docs/task-flow-prototype.html` directly: `tabs()` 307-315, `detail()` 328-344, the subtask functions 373-397, `checkItem` 238-246, `draftCache`/`begin`/`endDraft` 202-217, `calendarMonthHeader`/`weekCalendar`/`calendarGrid` 613-650, `flowSheet` 678-711, the month/week arrow handler 809-818, the gesture code 857-945 and the Weekly tab handler 971-974. The coordinator's summary matches what I read.

## Findings that change the brief's expectations

1. **This needs a Room schema change (v8 to v9).** The editor draft is stored in Room, not in a serialised blob: `EditorDraftEntity` in `editor_draft` plus `EditorDraftItemEntity` in `editor_draft_items` (`data/EditorDraftEntities.kt`). For Undo to work after draft recovery, the list of removed subtasks has to survive process death. Only a new table or new columns can hold it; nothing in the current schema can carry each row's undo order and original position. My proposal is an additive table `editor_draft_removed_items`, with migration 8 to 9, the exported `schemas/.../9.json` and a migration test. `EditorDraft` also gains one field. **No task, checklist or list table changes.**
2. **Restoring the checked state needs no new storage.** Saving a checklist "inserts new ids unchecked, deletes missing ids and updates only the title and position of existing ones" (`TaskChecklist.kt`). The editor reads the checked state from `storedChecklist` by ID (`TaskEditorState.isItemChecked`). So a removed stored subtask is only deleted when the user saves. If Undo restores the same `ChecklistDraftItem` (same ID), it shows its stored checked state again. A removal only needs to keep `{item, index}`.
3. **The date calendars are not custom on Android.** `DueDatePickerDialog` (`TaskEditorScreen.kt:1218`) wraps Material3 `DatePicker`. It is used for the due date, the reminder date and the move-conflict date (`DeadlineConflictDialog.kt:132`). It already swipes between months, but:
   - Its months are limited by `yearRange` (1900 to 2100). The week bound only limits which dates can be selected (`weekSelectableDates`), so browsing and the arrows are not limited to the bound's months as they are in the prototype.
   - I can't confirm from here that one fast fling moves exactly one month; its snap fling may skip months.

   Both points affect the requirements "honor deadline bounds incl. weeks spanning two months or years" and "one gesture, exactly one period". This is Question 1.
4. **The delete confirmation already uses the prototype's words.** Android shows `DELETE_CONFIRM_MESSAGE = "Are you sure you want to delete?"`, but as the AlertDialog's body text with no title (`DeleteConfirmationDialog.kt:33-35`). The prototype puts the same words in the title and has no body. Only the slot differs. This is Question 2.
5. **Things that already exist:**
   - Returning from another tab keeps the viewed week (AC-79, `selectTab`).
   - Tapping the date range opens the picker (`openWeekPicker`).
   - Task-row swipes are in `SwipeActionRow` (release-based, 40% of width).
   - `showCurrentWeek()` exists but is `internal` and nothing in the UI calls it.
   - Subtask ticks on the details page go through `setChecklistItemChecked(id, checked)`, and storage decides whether the parent completes or reopens.

## Goal

Implement the four groups of prototype interactions from `prompts/001.md` in the Android app, with tests, emulator evidence and updated docs. Shared code must stay free of `android.*`/`dalvik.*` imports.

## Exclusions

- No Today screen, networking or accounts, and no changes to categories or lists beyond what is listed here.
- No change to how task rows swipe (thresholds, reveal or actions) and no new swipe actions on Inbox, Review, History or Lists rows.
- Overview rows on Weekly (Due today and Overdue) get no swipe. A drag that starts on them, on the category plus button, or on the Overdue or "show due" controls never changes the week (prototype `swipeSurface`).
- No fling or velocity behaviour. Every gesture is decided at release, one period at most.
- No change to the delete dialog unless Question 2 says otherwise.
- No changes to the prototype file (it is already committed in aa575f3) and no merge.

## Acceptance criteria

These are proposed as V1_SPEC **AC-TF45 to AC-TF60**. "Slop" means the platform touch slop. A drag counts as horizontal only when |dx| ≥ 1.5·|dy| at the moment slop is crossed. A drag that starts within 18 dp of either side of the screen is ignored, because that edge belongs to system Back.

**Weekly planner**
- **AC-TF45.** A drag that starts on the date header (including its arrows and the range button), a category heading, or open planner space (empty area, empty-week text, loading or failure body) changes the week at release when |dx| ≥ 64 dp. Swiping left shows the next week and swiping right the previous one. One gesture moves exactly one week.
- **AC-TF46.** These drags change nothing:
  - a drag shorter than 64 dp;
  - a vertical drag, or a diagonal one with |dx| < 1.5|dy| (vertical scrolling still works);
  - a cancelled drag (pointer cancel, system Back taking over, the window losing focus);
  - a drag that starts in the 18 dp edge zone.
- **AC-TF47.** A drag that has crossed slop never also counts as a tap. A cancelled or short header drag does not open the picker, and a drag on a category heading does not toggle it.
- **AC-TF48.** A drag that starts on a task row is decided once and stays with the row. At ≥40% of the row width it completes or reopens (right) or asks to delete (left), exactly as today. It never also changes the week, at any distance.
- **AC-TF49.** Tapping the active Weekly tab while viewing another week shows the current week. Its accessible name is then "Weekly, return to current week". On the current week the tap does nothing. With an editor, the details page or a dialog open it is ignored, as today. Coming back to Weekly from Inbox or Profile keeps the viewed week (AC-79 is unchanged).
- **AC-TF50.** Every week change (arrow, swipe, tab, picker) announces the new range politely.

**Pickers**
- **AC-TF51.** In the week picker (browse "Choose week" and the editor's "Choose week"), a swipe of ≥64 dp on the month area changes the month: left goes to the next month, right to the previous one. The selected week does not change. Only "Show week" or "Use week" applies it, and Cancel, Back or tapping outside keeps the original week.
- **AC-TF52.** In the date calendars (due, reminder, conflict), one swipe moves exactly one month in the same directions and keeps the selected date. When the calendar is bounded to a week, swiping and the arrows reach only the months that week touches. A week spanning two months reaches both. A week spanning two years (for example 28 Dec 2026 to 3 Jan 2027) reaches December and January. Beyond those months the arrow is disabled and a swipe does nothing. The unbounded reminder calendar has no limit. Nothing applies before the confirm button. (This criterion depends on Question 1.)
- **AC-TF53.** In the compact choosers (Inbox Schedule, Review "Move N to…", Lists "Schedule in week"), a swipe of ≥64 dp moves the chosen week by exactly one week. Nothing moves until Move or Schedule. While a move is running, swipes are ignored.
- **AC-TF54.** While any picker, sheet or dialog is open, the Weekly planner behind it never changes week, whatever the gesture.

**Task details**
- **AC-TF55.** Swiping a subtask row right by ≥72 dp toggles it through the same path as tapping. While dragging, a "Check" or "Reopen" hint is revealed. Shorter, left, vertical and cancelled drags do nothing, and a row with a pending tick ignores both swipe and tap. Checking the last unchecked subtask completes the task, and reopening any subtask reopens it, both decided by storage as today. The announcement is "{title} checked" or "{title} unchecked", plus ". Task completed" or ". Task reopened" when the task's state changed.

**Task editor**
- **AC-TF56.** Every subtask row except the trailing empty "Add subtask" field has a trash icon button. The touch target is 48 dp and the accessible name is "Remove subtask {title}", or "Remove subtask {n}" when the title is blank. The trailing field has no trash button.
- **AC-TF57.** Removing a subtask takes it out of the editor's subtask list only; nothing is stored. A "Subtask removed" bar with Undo appears. It is driven by state, not a timer, and shows while the removal list is not empty and the content mode is Subtasks. After a removal, focus moves to the next row's trash button, otherwise the previous row's, otherwise Undo.
- **AC-TF58.** Undo restores the latest removal at its original position (limited to the current number of rows), with the same ID, title, template source and, for stored items, the same checked state. Repeated Undo restores earlier removals one at a time in reverse order. The announcement is "{title} restored". If removing and undoing returns the subtasks to their opened state, Cancel closes the editor without asking to discard.
- **AC-TF59.** The removal list is part of the recoverable draft. After the process is killed and the draft restored, the bar and Undo still work and restore position, ID and checked state. Save commits the removals: stored items that were removed are deleted, and recurring tasks keep the existing scope prompt. Discard, after the confirmation prompt, leaves the saved checklist exactly as it was. Closing the editor in any way clears the removal list. A save failure keeps both the removals and the list.
- **AC-TF60.** The trailing "Add subtask" field still turns typed text into a new row and keeps focus, caret and IME composition. Enter or Next on any row moves to the **next row's text field**, never to a trash button. Next on the last subtask row goes to the trailing field. While a stored checklist is still loading, rows cannot be removed. A draft whose checklist is still loading holds no removals.

## Code map

All paths are under `apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/` unless stated otherwise.

**New `planner/PlannerGestures.kt`.** This holds the gesture rules as pure functions plus one Compose modifier:
- `classifyDrag`, `periodSwipeStep`, `startsInEdgeZone` and `subtaskSwipeToggles`, with signatures below.
- Constants `WeekSwipeThreshold = 64.dp`, `SubtaskSwipeThreshold = 72.dp`, `SwipeEdgeZone = 18.dp`.
- `Modifier.periodSwipe(enabled: Boolean, onStep: (Int) -> Unit)`, built on `awaitEachGesture`. It ignores pointers that start in the edge zone. It gives up for the whole gesture if a child consumes first; children handle events before parents in the Main pass, so `SwipeActionRow` and `LazyColumn` scrolling win. After slop it claims a horizontal drag and consumes every later change, which also cancels child taps. Its single step is decided at release, and a cancel does nothing.

**`planner/WeeklyPlannerScreen.kt`**
- `WeekHeader` (line 251): add `periodSwipe` to the header surface.
- `WeeklyPlannerScreen` (line 114): add it to the panel `Box` around `LoadedBody`/`LoadingBody`/`FailedBody` (lines 181-211), so category headings and open space qualify.
- `WeekRange` (line 299): polite live-region semantics so changes are announced.
- Add a new parameter `onSwipeWeek: (next: Boolean) -> Unit`.
- `SwipeActionRow.kt`: **unchanged**.

**`planner/BottomBar.kt`.** `PlannerBottomBar(selected, onSelectTab, weeklyReturnsToCurrentWeek: Boolean = false)` changes the Weekly item's accessible name.

**`planner/WeeklyPlannerViewModel.kt`**
- `selectTab` (line 200): on Weekly, when the viewed week is not the current week and no editor, details page or dialog is open, call `showCurrentWeek()`.
- New `swipeToWeek(next)`.
- New `removeSubtask` and `undoSubtaskRemoval`.
- `setChecklistItemChecked` (line 839): set the announcement.
- `currentDraft` (line 2283) and `applyDraft` (line 2370): carry `removedItems`.
- `withEditorClosed` (line 2194): drop the removal list with the editor.
- `startEditing`, `openEditorFor` and `openEditor`: start with an empty list.
- Check `observeChecklist` (line 1999). A stored checklist that emits again must not put removed rows back or wipe the removal list.

**`planner/PlannerUiState.kt`**
- `TaskEditorState`: add `removedSubtasks` and `showsSubtaskUndo`.
- `TaskDetailState`: add `tickAnnouncement`.
- `WeeklyPlannerUiState`: add `weeklyTabReturnsToCurrentWeek`.

**`planner/ChecklistEditorSection.kt`**
- `SubtaskRows` (line 121) and `SubtaskRow` (line 190): a trash `IconButton` on rows that are not the trailing one.
- One `FocusRequester` per row, with `KeyboardActions(onNext = { next row's field.requestFocus() })`.
- Focus moves after removal and after Undo.

**`planner/TaskEditorScreen.kt`**
- The "Subtask removed / Undo" bar, driven by state, above the footer.
- Wire up the new actions (around line 179 and the actions object).
- `DueDatePickerDialog` (line 1218), depending on Question 1.

**`planner/TaskDetailScreen.kt`**
- `SubtaskProgress` (line 205): wrap each row (lines 250-270) in a right-only swipe track with the Check/Reopen hint, calling `onTick(item.id, !isChecked)`.
- A polite live region for `tickAnnouncement`.

**Week picker and compact chooser**
- `planner/WeekPickerDialog.kt` (line 83): `periodSwipe` on the month area (the selected-week line, the month row and the grid) calling `onPreviousMonth`/`onNextMonth`.
- `planner/WeekChooserSheet.kt` (line 42): `periodSwipe(enabled = !isBusy)` calling `onPreviousWeek`/`onNextWeek`. This covers `MoveChooser` (Inbox and Review) and `lists/ui/ListDetailScreen.kt:181` with no change to their call sites.

**`App.kt`.** Pass `onSwipeWeek`, the Weekly tab flag, `onRemoveSubtask`, `onUndoSubtaskRemoval` and the tick-announcement acknowledgement (around lines 245, 309, 321, 351, 378 and 384).

**`planner/PlannerText.kt`.** New strings: `SUBTASK_REMOVED`, `UNDO` (if missing), `removeSubtaskLabel(title, number)`, `subtaskRestored(title)`, `WEEKLY_RETURN_TO_CURRENT`, `SWIPE_CHECK`, `SWIPE_REOPEN`, and `tickAnnouncement(title, checked, parentCompleted)`.

**`task/TaskChecklist.kt`.** `data class RemovedSubtask(val item: ChecklistDraftItem, val index: Int)`.

**Draft storage**
- `data/EditorDraftStore.kt`: `EditorDraft.removedItems: List<RemovedSubtask> = emptyList()`. The `init` check adds that a draft whose checklist is still loading holds no removals.
- `data/EditorDraftEntities.kt`: new `EditorDraftRemovedItemEntity`, table `editor_draft_removed_items`, with columns `item_id` (TEXT, primary key), `stack_position` (INT), `original_index` (INT), `title` (TEXT), `source_list_id` (TEXT, nullable) and `source_item_id` (TEXT, nullable).
- `data/EditorDraftDao.kt`: insert, read and delete-all for that table.
- `data/RoomEditorDraftStore.kt`: save, load and clear include it in the same transaction.
- `data/DayflowDatabase.kt`: version 9, the entity and migration 8 to 9 (CREATE TABLE only), with the KDoc schema notes.
- `composeApp/schemas/.../9.json` is generated by the build.

## Ownership (one implementer, one test writer, no overlapping files)

- **Implementer:** every production file in the code map, plus the generated `9.json`.
- **Test writer, new files:**
  - `src/commonTest/.../planner/PlannerGesturesTest.kt`
  - `src/commonTest/.../planner/WeeklyPlannerShortcutsTest.kt`
  - `src/androidHostTest/.../data/TaskMigrationV9Test.kt`
  - a Room draft-store round-trip test for removed items (extend the existing host test if there is one, otherwise new `RoomEditorDraftRemovedItemsTest.kt`)
  - `src/androidDeviceTest/.../acceptance/PlannerShortcutsAcceptanceTest.kt`
- **Test writer, existing tests that need updating:** the fake `EditorDraftStore` in the commonTest helpers, and any existing test that breaks (for example `WeeklyPlannerNavigationTest` for the Weekly-tab behaviour, `SubtaskImeAcceptanceTest`, `WeekPickerSemanticsAcceptanceTest`, and `MondayFirstDatePickerAcceptanceTest` if Question 1 is answered C).
- The implementer edits no test files, and the test writer edits no production files.

**Agreed interfaces the tests will call:**
```kotlin
// planner/PlannerGestures.kt (internal)
enum class DragAxis { Undecided, Horizontal, Vertical }
fun classifyDrag(dx: Float, dy: Float, slop: Float): DragAxis      // Undecided if max(|dx|,|dy|) < slop; Horizontal if |dx| >= 1.5f*|dy|
fun periodSwipeStep(dx: Float, threshold: Float): Int               // +1 next (dx <= -threshold), -1 previous (dx >= threshold), else 0
fun startsInEdgeZone(x: Float, width: Float, edge: Float): Boolean
fun subtaskSwipeToggles(dx: Float, threshold: Float): Boolean       // dx >= threshold

// WeeklyPlannerViewModel
fun selectTab(tab: PlannerTab)                 // Week on Week with selected != current -> current week
fun swipeToWeek(next: Boolean)                 // ignored off Weekly or with editor/detail/weekPicker/deleteConfirmation/category sheet/weekChooser open
fun removeSubtask(id: ChecklistItemId)         // ignored: busy, checklist unknown, trailing id, unknown id
fun undoSubtaskRemoval()                       // pops latest; index coerced to subtasks.size; no-op when empty
fun acknowledgeTickAnnouncement(id: Long)

// State
TaskEditorState.removedSubtasks: List<RemovedSubtask>   // last = latest
TaskEditorState.showsSubtaskUndo: Boolean               // removedSubtasks.isNotEmpty() && contentMode == CHECKLIST
TaskDetailState.tickAnnouncement: TickAnnouncement?     // data class TickAnnouncement(val id: Long, val title: String, val checked: Boolean, val parentCompleted: Boolean?)  null = parent unchanged
WeeklyPlannerUiState.weeklyTabReturnsToCurrentWeek: Boolean
EditorDraft.removedItems: List<RemovedSubtask>
```

## Checks

The coordinator should run these, using the commands in the README and docs/CI.md:

1. Host tests for the shared and Android host test sets, plus `checkSharedSources`.
2. The Room schema consistency check, including the migration test from v8 to v9.
3. The full mobile build.
4. `androidDeviceTest` on a Pixel_8 emulator with API 36, running `PlannerShortcutsAcceptanceTest` and the existing acceptance suite. Gestures are scripted with `performTouchInput { swipe… }` covering:
   - short, vertical, diagonal and edge-start drags;
   - a cancelled header drag that must not open the picker;
   - a task-row swipe at 40% versus week-swipe distances;
   - the picker at the month boundary;
   - the 72 dp subtask swipe;
   - trash, Undo and IME Next.

   Also run the gesture tests on API 26 if that emulator is available.
5. Manual device acceptance through normal entry points, per `.claude/skills/dayflow-ui-review/SKILL.md`:
   - Swipe weeks on the header, a category heading and empty space; swipe a task row both ways; tap the Weekly tab on a distant week; go Inbox to Weekly and check the week is kept.
   - Week picker month swipes, then Cancel versus Show week.
   - A due-date calendar bounded to a week spanning two months and one spanning two years.
   - Inbox Schedule and Review Move one-week swipes, applied only on Move.
   - Details: swipe the last unchecked subtask, then reopen one.
   - Editor: remove two subtasks, one of them checked; Undo twice; remove again, force-stop the app, reopen and Undo; Save and check details; repeat with Discard and check the saved checklist is unchanged.
6. Spoken TalkBack stays outstanding, as in earlier tasks. Report it honestly.

## Docs to update (documentation phase)

- **V1_SPEC:** AC-TF45 to AC-TF60.
- **DESIGN.md:** the Swipe row and the Complete/Delete feedback table (lines 169-171), plus the "Current design reference".
- **DECISIONS:** proposed new entries:
  - **D-70:** one drag decided once from where it starts; week swipe on header, headings and open space at 64 dp; edge zone; Weekly tab returns to the current week.
  - **D-71:** picker swipes go one period through the enabled arrow and apply only on confirm; bounded calendars limited to the bound's months.
  - **D-72:** right swipe toggles a subtask on the details page, same path as a tap.
  - **D-73:** editor subtask removal with a state-driven Undo, kept in the draft; schema v9.
- **P-34:** implementation defaults (platform slop instead of 9 px, where the bar sits, how live regions announce).
- The data-model or architecture doc that records schema v8 and the draft tables.
- README and the schema mentions in CLAUDE.md and AGENTS.md.

## Risks and uncertainty

- **Competing gestures:** the week swipe must give way to `SwipeActionRow` and `LazyColumn`. The plan relies on children consuming events first in Compose, and device tests have to prove it.
- **Bottom sheet drags:** a horizontal swipe inside a `ModalBottomSheet` must not drag the sheet. This is expected but needs checking on a device.
- **Material3 fling (only if Question 1 is answered A):** whether one fling moves exactly one month is unverified.
- **Checklist re-emission:** if the stored checklist emits again while the user is editing (`observeChecklist`), it could put removed rows back. The implementer must check this, and the tests must cover it.

## Questions

1. **Date calendar (due, reminder, conflict).**
   - **A.** Keep Material3 `DatePicker` and limit `yearRange` to the bound's years. Months outside the bound can still be browsed but nothing there can be selected. One-month-per-gesture is unverified. This is lower cost but may fail AC-TF52 and the "exactly one period" requirement.
   - **B.** Custom month grid only for bounded calendars, Material3 for the reminder date. Behaviour is inconsistent between the two.
   - **C.** Replace the grid in `DueDatePickerDialog` with a Dayflow month calendar built like `WeekPickerDialog`: Monday-first, ICU month title through `WeekRangeFormat.monthTitle`, arrows disabled outside the bound's months, `periodSwipe`. The text date-entry mode is dropped, and `MondayFirstDatePickerAcceptanceTest` must be replaced.
   - **Recommended: C.** It matches the prototype's `calendarGrid`/`calendarMonthHeader` and both explicit requirements. It is larger, so the API 26 and locale checks from D-69 (en-US, en-GB, bg-BG) apply again.
2. **Delete dialog.** The words already match; only the slot differs (body on Android, title in the prototype). Options: (a) leave it and record the slot as a P-34 difference, or (b) move the words to the title with no body. **Recommended: (a)**, because it is outside the user's numbered list.

Relevant files:
- c:\Users\mmiha\Programming\Dayflow\docs\tasks\2026-12-08-planner-shortcuts\prompts\001.md
- c:\Users\mmiha\Programming\Dayflow\docs\task-flow-prototype.html
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeeklyPlannerViewModel.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeeklyPlannerScreen.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\SwipeActionRow.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeekPickerDialog.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeekChooserSheet.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\TaskEditorScreen.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\ChecklistEditorSection.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\TaskDetailScreen.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\DeleteConfirmationDialog.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\data\EditorDraftStore.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\data\EditorDraftEntities.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\task\TaskChecklist.kt
