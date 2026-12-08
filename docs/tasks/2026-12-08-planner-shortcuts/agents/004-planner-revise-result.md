<!-- Saved by the coordinator verbatim from the agent's completion notification. HTML entities in the notification were decoded. -->
# Revised plan: planner, picker and subtask shortcuts (D004, revision of D001)

This revision replaces the D001 draft. It includes the user's answers and every accepted critic finding:
- **Q1 = C:** a custom Dayflow date calendar for the due, reminder and conflict dates, with no typed-date mode.
- **Q2 = (a):** the delete dialog stays as it is. Android shows the same words as body text where the prototype puts them in the title; this is recorded as a P-34 implementation default.

I did not implement anything.

**Code-map entries the critic could not read, now confirmed:**
- `TaskDetailScreen.kt`:
  - The screen signature at line 65 already has `onTick: (ChecklistItemId, Boolean) -> Unit`.
  - `SubtaskProgress` (lines 205-273) draws each row as a `toggleable` Row at least 48 dp high.
  - The page is a `verticalScroll` Column (line 114).
- `WeekPickerDialog.kt`:
  - It is a `ModalBottomSheet` (lines 83-179).
  - The selected-week line is at 121-131, the month arrows at 132-145, the headings at 147-153 and the grid at 154-164.
  - Day numbers come from `day.day.toString()` (line 240).
- `WeekChooserSheet.kt`:
  - It is a `ModalBottomSheet` (lines 42-117) whose arrows Row is at 91-109, disabled while `isBusy`.
  - It is used by `MoveChooser` (`DeadlineConflictDialog.kt:118`) and `ListDetailScreen.kt:181`.
- `App.kt`:
  - The editor is at 245 and the details page at 309, with `onTick = viewModel::setChecklistItemChecked` at 316.
  - Weekly is at 321, with `onPreviousWeek`/`onNextWeek` at 325-326 and `onSelectTab` at 351, 378 and 384.

**Other facts the revision relies on:**
- No test tags exist in `commonMain` today.
- Every past migration is an `AutoMigration` (`DayflowDatabase.kt:67-74`).
- `SwipeActionRow` is also used by `ListDetailScreen`.

## Goal

Implement the four groups of prototype interactions from `prompts/001.md`. Replace the Material3 date picker with a Dayflow month calendar. Keep the removed subtasks in the recoverable draft (Room v9). Deliver with tests, emulator evidence and updated docs, and keep shared code free of `android.*`/`dalvik.*`.

## Exclusions

- No Today screen, networking or accounts.
- No change to how task rows swipe: `SwipeActionRow.kt` keeps its thresholds, reveal and actions, and the file is not edited.
- No new swipe actions on Inbox, Review, History or Lists rows.
- Drags that start on these never change the week: Due today/Overdue overview rows, the category plus, show-all/show-fewer, the Overdue header, the due-failure row and pending task rows.
- No fling or velocity behaviour; every gesture is decided at release, one period at most.
- No typed-date entry.
- No change to the delete dialog, the reminder time picker (it keeps "OK") or the week picker's day digits.
- No change to the prototype and no merge.

## Gesture rules (shared by every surface)

- **Slop:** the platform touch slop (`viewConfiguration.touchSlop`). The prototype's 9 px is a P-34 note.
- **Direction once slop is crossed:** horizontal only when |dx| ≥ 1.5·|dy|.
- **At release** the angle is checked again: a step or toggle happens only if |dx| ≥ 1.5·|dy| still holds and the distance threshold is met (64 dp for weeks and months, 72 dp for subtasks).
- **Edge zone:** measured in window coordinates. A drag is ignored when its down lands within max(18 dp, `WindowInsets.systemGestures` side inset) of the window's left or right edge. It applies only to surfaces whose window spans the screen width: the Weekly header and panel, both bottom sheets and the details page. It does not apply to the date-calendar dialog, whose window is inset from the screen.
- **`periodSwipe` mechanism:**
  - Uses `awaitFirstDown(requireUnconsumed = false)`, so the down that `clickable` consumes does not count.
  - Watches moves in the Main pass, which reaches children first.
  - Before it claims, a **consumed position change** means a child (a `SwipeActionRow`, `LazyColumn` scrolling or `blocksPeriodSwipe`) owns the gesture, and it gives up until the pointer is released.
  - When slop is crossed horizontally it claims the drag and consumes every later move. Child taps then cancel through their Final-pass check.
  - On a vertical crossing:
    - with `consumeAnyDirection = true` (the header only), it consumes the crossing move, which cancels the range button or chevron tap, and then gives up;
    - otherwise (panel and sheets) it gives up without consuming, so scrolling still works.
  - Cancellation (pointer cancel, the system taking the gesture) does nothing.
- **`blocksPeriodSwipe`:** consumes the moves of a horizontal drag once slop is crossed and does nothing else. Vertical drags still scroll.
- **Pending task rows:** the `WeeklyPlannerScreen` call site adds `Modifier.blocksPeriodSwipe()` to the `SwipeActionRow` modifier only while `isPending`. While the row is enabled it is not added, so it can never win a slop race against the row's own detector.

## Acceptance criteria (proposed V1_SPEC AC-TF45 to AC-TF61)

**Weekly planner**
- **AC-TF45.** A drag that starts on the date header (its arrows and range button included), a category heading, the Due today heading or open panel space (the empty-week text, empty area, loading or failure body) changes the week at release when |dx| ≥ 64 dp and |dx| ≥ 1.5·|dy|. Swiping left shows the next week and swiping right the previous one. One gesture moves exactly one week.
- **AC-TF46.** These drags change nothing:
  - a drag shorter than 64 dp;
  - a vertical or diagonal drag (the list still scrolls);
  - an L-shaped drag that ends mostly vertical;
  - a cancelled drag;
  - a drag that starts in the edge zone.
- **AC-TF47.** A drag that crosses slop on the header, in any direction, never opens the picker or moves a week through a chevron. A horizontal drag on a category heading never toggles it.
- **AC-TF48.** A drag that starts on a task row belongs to the row. At ≥40% of the row width it completes or reopens (right) or asks to delete (left), exactly as today. It never changes the week, at any distance, **including while the row has a write pending**. A drag on an overview row, the category plus, show-all/show-fewer, the Overdue header or the due-failure row never changes the week.
- **AC-TF49.** Tapping the active Weekly tab on another week shows the current week. Its accessible name is then "Weekly, return to current week". On the current week the tap does nothing. With an editor, the details page or a dialog open it is ignored, as today. Returning from Inbox or Profile keeps the viewed week (AC-79).
- **AC-TF50.** Every week change (arrow, swipe, tab, picker) is announced politely as the range.

**Pickers**
- **AC-TF51.** In the week picker (browse and editor), a swipe of ≥64 dp on the month area changes the month: left goes to the next month, right to the previous one. The selected week does not change. Only "Show week" or "Use week" applies it.
- **AC-TF52.** In the date calendar, one swipe or one arrow tap moves exactly one month and keeps the selected date. When bounded to a week, the arrows and swipes reach only the month or months that week touches: both months when it spans two, and December plus January when it spans a year end (for example 28 Dec 2026 to 3 Jan 2027). Beyond them the arrow is disabled and a swipe does nothing. The reminder calendar is unbounded.
- **AC-TF53.** In the compact choosers (Inbox Schedule, Review Move, Lists Schedule), a swipe of ≥64 dp on the chooser's week row moves the chosen week by exactly one. Nothing applies until Move or Schedule. Swipes are ignored while a move is running.
- **AC-TF54.** While any picker, sheet or dialog is open, the planner behind it never changes week.
- **AC-TF61.** The date calendar:
  - Title: "Choose a due date" or "Choose the reminder date", unchanged.
  - The selected date is shown as the locale's full date, followed by the locale month title between the previous-month and next-month arrows.
  - Monday-first weekday headings from `rememberWeekdayNames().short`, and a grid of day buttons at least 48 dp high.
  - Day numbers use the locale's digits, and each day is named by its spoken full date, with role Button and a selected state.
  - Days outside the bound are disabled and the leading blanks are empty.
  - Buttons: Cancel, plus **"Use date"** for due and conflict dates or **"Next"** for the reminder date.
  - Back or tapping outside cancels.
  - The selection and the displayed month survive rotation.
  - There is no typed-date mode.

**Task details**
- **AC-TF55.** A right swipe of ≥72 dp on a subtask row (with |dx| ≥ 1.5·|dy| at release) toggles it through the same `setChecklistItemChecked` path as a tap. A "Check" or "Reopen" hint is revealed while dragging.
  - Left, short, vertical and cancelled drags do nothing.
  - A row with a pending tick ignores both swipe and tap.
  - Storage decides the parent's state: checking the last unchecked subtask completes the task, and reopening one reopens it.
  - The announcement is "{title} checked" or "{title} unchecked", plus ". Task completed" or ". Task reopened" when the parent's state changed.

**Task editor**
- **AC-TF56.** Every subtask row except the trailing "Add subtask" field has a trash icon button. The touch target is 48 dp and the name is "Remove subtask {title}", or "Remove subtask {n}" when the title is blank.
- **AC-TF57.**
  - **Effect:** removal changes only the editor's subtask list, and only once the checklist has loaded (`isChecklistLoaded`).
  - **Bar:** a "Subtask removed" bar with Undo shows while the removal list is not empty, the mode is Subtasks and the checklist has loaded. It is driven by state, not a timer, and announced politely.
  - **Focus afterwards:** the next row's trash button, otherwise the previous row's, otherwise Undo. The focus move waits one frame.
- **AC-TF58.**
  - **Restoring:** Undo restores the latest removal at its original index (limited to the current number of rows), with the same ID, title and template source.
  - **Order:** repeated Undo restores earlier removals in reverse order.
  - **Focus and announcement:** focus goes to the restored row's trash button, and the announcement is "{title or Subtask n} restored".
  - **Back to the opened state:** if removing and undoing returns the subtasks to how they were opened, Cancel closes the editor without asking.
- **AC-TF59.** The removal list is part of the recoverable draft and survives the process being killed.
  - After restore, Undo restores position, ID and template source.
  - The checked state comes back **only while the stored item still exists**, because it is read from `storedChecklist`. If the row was deleted elsewhere, it comes back as a new unchecked item.
  - Save commits the removals, and recurring tasks keep the scope prompt.
  - Discard, after the prompt, leaves the saved checklist unchanged.
  - Every way of closing the editor clears the list.
  - A save failure keeps both the removals and the list.
  - A draft whose checklist is still loading stores no removals.
- **AC-TF60.** The trailing field still turns typed text into a row and keeps focus, caret and IME composition. Next on a subtask row moves to the next row's text field, never to a trash button. Next on the last subtask row goes to the trailing field. Next on the trailing field behaves as today (no `KeyboardActions`; the default next focus).

## Custom date calendar sub-plan

- **Where the state lives:** locally in the dialog, like today. `rememberSaveable` holds the selected date and the displayed month as ISO strings. The ViewModel API is unchanged: `pickDate`, `dismissDatePicker`, `pickConflictDate` and `dismissConflictDatePicker`. The calendar is never part of the draft (as today).
- **Container:** keep Material3 `DatePickerDialog` as a plain dialog container with confirm and dismiss slots. Its content becomes the Dayflow calendar. This keeps the dialog window (so the existing `isDialog()` matchers still work) and the stacking over `WeekChooserSheet` unchanged.
- **Pure helpers** in new `planner/DateCalendar.kt`; these are what the host tests cover:
  ```kotlin
  internal fun browsableMonths(bounds: WeekStart?): ClosedRange<YearMonth>?   // null = unbounded; else bounds.date.yearMonth..bounds.endDate.yearMonth
  internal fun canStepMonth(month: YearMonth, step: Int, bounds: WeekStart?): Boolean  // step ±1; drives arrow enabled state and swipes
  internal fun stepMonth(month: YearMonth, step: Int, bounds: WeekStart?): YearMonth   // unchanged when !canStepMonth
  internal fun calendarMonthCells(month: YearMonth): List<LocalDate?>   // Monday-first; null leading/trailing blanks; length % 7 == 0
  internal fun isSelectableDay(date: LocalDate, bounds: WeekStart?): Boolean  // bounds == null || bounds.contains(date)
  ```
- **Swipes go through the same rule as the arrows:** `periodSwipe(edgeZone = false)` calls `onStep`, which applies `stepMonth` only when `canStepMonth` is true.
- **Monday-first:** `calendarMonthCells` is always Monday-first, with headings from `rememberWeekdayNames().short`. This replaces `rememberMondayFirstCalendarLocale`.
- **Locale digits:** add `fun dayOfMonth(date: LocalDate): String = date.day.toString()` to `TaskDateFormat` as a **default method**, so the test fakes still compile. The Android ICU implementation overrides it with the locale's digits. Labels use `TaskDateFormat.fullDate`, and the month title uses `WeekRangeFormat.monthTitle`.
- **Confirm labels:** "Use date" (due and conflict) and "Next" (reminder date), from prototype line 697.
  - Evidence that nothing else changes: `PlannerText.OK` is used in production only by the date picker (`TaskEditorScreen.kt:1242`) and the time picker (`ReminderTimePickerDialog.kt:41`, which stays "OK").
  - Only the device tests that press the date picker's OK change: `MondayFirstDatePickerAcceptanceTest` 146/173/219 and `EditorFocusAcceptanceTest` 242.
- **Call sites:** `TaskEditorScreen.kt:513` passes `confirmText` by purpose (Due gives "Use date", Reminder gives "Next"). `DeadlineConflictDialog.kt:132` passes "Use date". New signature:
  ```kotlin
  internal fun DueDatePickerDialog(initial: LocalDate, title: String, confirmText: String, onPick: (LocalDate) -> Unit, onDismiss: () -> Unit, bounds: WeekStart? = null)
  ```
- **What gets removed:**
  - `datePickerStateSaver` and `weekSelectableDates` (`TaskEditorScreen.kt:1263-1283`);
  - `CalendarLocale.kt` and `androidMain/.../CalendarLocale.android.kt`;
  - `datePickerMillis`/`dateFromPickerMillis` (`WeekLabels.kt:131` and their pair).
- **Tests replaced:**
  - `MondayFirstDatePickerAcceptanceTest` becomes new `DateCalendarAcceptanceTest`.
  - The `datePickerMillis` cases in `WeekHeaderLabelsTest` (around lines 119-153) are deleted.
  - `EditorFocusAcceptanceTest:242/244` uses the new labels.

## Code map (production; paths under `apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/`)

**New files**
- `planner/PlannerGestures.kt`: the pure rules, `Modifier.periodSwipe`, `Modifier.blocksPeriodSwipe` and `Modifier.subtaskSwipe`, plus the constants `WeekSwipeThreshold = 64.dp`, `SubtaskSwipeThreshold = 72.dp` and `SwipeEdgeZone = 18.dp`.
- `planner/PlannerTestTags.kt`: the agreed tags.
- `planner/DateCalendar.kt`: the pure helpers and the `DateCalendar` composable.

**`planner/WeeklyPlannerScreen.kt`**
- `WeekHeader` (251): `periodSwipe(consumeAnyDirection = true)` and tag `weekHeader`.
- The panel `Box` (181-211): `periodSwipe` and tag `plannerPanel`.
- `blocksPeriodSwipe` on:
  - `DueItem` (438);
  - `DueTodayToggle` (448);
  - `OverdueHeader` (661);
  - `DueFailedRow` (699);
  - the plus `IconButton` in `CategoryHeader` (around 624);
  - the pending-only `SwipeActionRow` modifier (417-422).
- `WeekRange` (299): `liveRegion = Polite`.
- New parameters `onSwipeWeek: (Boolean) -> Unit` and the tab flag.

**Other screens**
- `planner/BottomBar.kt` (19): parameter `weeklyReturnsToCurrentWeek: Boolean = false` changes the Weekly item's name.
- `planner/WeekPickerDialog.kt`: a Column with `periodSwipe` and tag `pickerMonthArea` around lines 121-164, calling `onPreviousMonth`/`onNextMonth`.
- `planner/WeekChooserSheet.kt`: the arrows Row (91-109) gets `periodSwipe(enabled = !isBusy)` and tag `chooserWeekArea`.
- `planner/TaskDetailScreen.kt`:
  - In `SubtaskProgress` (247-271), each row gets `subtaskSwipe(enabled = !isPending)` with the Check/Reopen hint (`PlannerIcons.Check`/`Reopen`) and tag `subtaskSwipe:{id}`.
  - A polite live region for `tickAnnouncement`, plus a parameter `onTickAnnounced: (Long) -> Unit`.
- `planner/ChecklistEditorSection.kt` (121-288):
  - a trash `IconButton` on rows that are not the trailing one, tagged `subtaskRemove:{id}`;
  - one `FocusRequester` per row;
  - `KeyboardActions(onNext)` on subtask rows only;
  - consumes `subtaskFocusRequest` for the trash targets.
- `planner/TaskEditorScreen.kt`:
  - the state-driven Undo bar above the footer, with tag `subtaskUndo` and a live region;
  - consumes the Undo focus target;
  - wires up the new actions;
  - the two `DueDatePickerDialog` changes (lines 513 and 1218).
- `planner/DeadlineConflictDialog.kt` (132): `confirmText = USE_DATE`.

**State and ViewModel**
- `planner/WeeklyPlannerViewModel.kt`:
  - `selectTab` (200) and new `swipeToWeek`;
  - `removeSubtask`, `undoSubtaskRemoval`, `acknowledgeSubtaskFocus` and `acknowledgeTickAnnouncement`;
  - `setChecklistItemChecked` (839) sets `tickAnnouncement` by comparing `isCompleted` before and after;
  - `currentDraft` (2313) writes `removedItems = if (checklistPending) emptyList() else editor.removedSubtasks`;
  - `applyDraft` (2395-2430) restores the list;
  - `withEditorClosed` (2194) and every editor open start with an empty list;
  - check `observeChecklist` (1999): a stored checklist that emits again must not put removed rows back or clear the list.
- `planner/PlannerUiState.kt`: the new state fields and the derived getter (interface block below).

**Wiring, text and date formats**
- `App.kt`: pass the new parameters at 245, 309 and 321-351.
- `planner/PlannerText.kt`: new strings
  - `SUBTASK_REMOVED`, `UNDO`, `USE_DATE` ("Use date"), `NEXT` ("Next");
  - `WEEKLY_RETURN_TO_CURRENT` ("Weekly, return to current week");
  - `SWIPE_CHECK` ("Check"), `SWIPE_REOPEN` ("Reopen");
  - `removeSubtaskLabel(title, number)`, `subtaskRestored(title, number)`, `tickAnnouncement(title, checked, parentCompleted)`.
- `planner/TaskDateFormat.kt` gets the default `dayOfMonth`, and `androidMain/.../planner/TaskDateFormat.android.kt` overrides it with ICU.

**Model and draft storage**
- `task/TaskChecklist.kt`: `RemovedSubtask`.
- `data/EditorDraftStore.kt`: `EditorDraft.removedItems`. The `init` check adds `!checklistPending || removedItems.isEmpty()`.
- `data/EditorDraftEntities.kt`: new `EditorDraftRemovedItemEntity`, table `editor_draft_removed_items`, with columns `item_id` (TEXT, primary key), `stack_position` (INT, not null), `original_index` (INT, not null), `title` (TEXT, not null), `source_list_id` (TEXT, nullable) and `source_item_id` (TEXT, nullable).
- `data/EditorDraftDao.kt`: insert, read in `stack_position` order, and delete-all.
- `data/RoomEditorDraftStore.kt`: save, load and clear include the table in the same transaction. `toDraftOrNull(items)` (line 91) becomes `toDraftOrNull(items, removed)`.
- `data/DayflowDatabase.kt`: `version = 9`, the new entity, `AutoMigration(from = 8, to = 9)` (CREATE TABLE only), and the KDoc schema note.
- New `composeApp/schemas/.../9.json`; `8.json` is **unchanged**.

## Agreed interfaces

```kotlin
// planner/PlannerGestures.kt (internal)
enum class DragAxis { Undecided, Horizontal, Vertical }
fun classifyDrag(dx: Float, dy: Float, slop: Float): DragAxis            // Undecided if max(|dx|,|dy|) < slop; Horizontal if |dx| >= 1.5f*|dy|; else Vertical
fun periodSwipeStep(dx: Float, dy: Float, threshold: Float): Int          // 0 if |dx| < 1.5f*|dy| or |dx| < threshold; +1 next (dx < 0), -1 previous (dx > 0)
fun subtaskSwipeToggles(dx: Float, dy: Float, threshold: Float): Boolean // dx >= threshold && |dx| >= 1.5f*|dy|
fun startsInEdgeZone(xInWindow: Float, windowWidth: Float, leftZone: Float, rightZone: Float): Boolean
  // leftZone/rightZone = max(18.dp, systemGestures side inset) in px
fun Modifier.periodSwipe(enabled: Boolean = true, consumeAnyDirection: Boolean = false, edgeZone: Boolean = true, onStep: (Int) -> Unit): Modifier
fun Modifier.blocksPeriodSwipe(): Modifier
fun Modifier.subtaskSwipe(enabled: Boolean, onOffset: (Float) -> Unit, onToggle: () -> Unit): Modifier

// planner/DateCalendar.kt: see the sub-plan (browsableMonths, canStepMonth, stepMonth, calendarMonthCells, isSelectableDay)

// planner/PlannerTestTags.kt
object PlannerTestTags {
    const val WEEK_HEADER = "weekHeader"; const val PLANNER_PANEL = "plannerPanel"
    const val PICKER_MONTH_AREA = "pickerMonthArea"; const val CHOOSER_WEEK_AREA = "chooserWeekArea"
    const val DATE_CALENDAR = "dateCalendar"; const val SUBTASK_UNDO = "subtaskUndo"
    fun subtaskSwipe(id: ChecklistItemId) = "subtaskSwipe:${id.value}"
    fun subtaskRemove(id: ChecklistItemId) = "subtaskRemove:${id.value}"
    fun dateDay(date: LocalDate) = "dateDay:$date"
}

// task/TaskChecklist.kt
data class RemovedSubtask(val item: ChecklistDraftItem, val index: Int)

// WeeklyPlannerViewModel
fun selectTab(tab: PlannerTab)              // Week while on Week and selectedWeek != currentWeek -> current week; existing guards
fun swipeToWeek(next: Boolean)              // ignored off Weekly or with editor/detail/weekPicker/deleteConfirmation/category sheet/weekChooser
fun removeSubtask(id: ChecklistItemId)      // ignored: isBusy, !isChecklistLoaded, trailing id, unknown id
fun undoSubtaskRemoval()                    // ignored: isBusy, !isChecklistLoaded, empty; index coerced to subtasks.size
fun acknowledgeSubtaskFocus(id: Long)
fun acknowledgeTickAnnouncement(id: Long)

// PlannerUiState
TaskEditorState.removedSubtasks: List<RemovedSubtask>          // last = latest
TaskEditorState.showsSubtaskUndo: Boolean                       // getter: removedSubtasks.isNotEmpty() && isChecklistLoaded && contentMode == CHECKLIST
TaskEditorState.subtaskFocusRequest: SubtaskFocusRequest?
data class SubtaskFocusRequest(val id: Long, val target: SubtaskFocusTarget, val restoredTitle: String? = null)
sealed interface SubtaskFocusTarget { data class RemoveButton(val itemId: ChecklistItemId) : SubtaskFocusTarget; data object Undo : SubtaskFocusTarget }
TaskDetailState.tickAnnouncement: TickAnnouncement?
data class TickAnnouncement(val id: Long, val title: String, val checked: Boolean, val parentCompleted: Boolean?)  // null = parent unchanged
WeeklyPlannerUiState.weeklyTabReturnsToCurrentWeek: Boolean     // getter: destination == Week && selectedWeek != currentWeek

// data
EditorDraft.removedItems: List<RemovedSubtask> = emptyList()    // init: !checklistPending || removedItems.isEmpty()
TaskDateFormat.dayOfMonth(date: LocalDate): String              // default date.day.toString(); ICU override on Android
DueDatePickerDialog(initial, title, confirmText, onPick, onDismiss, bounds = null)
```

## Ownership (one implementer, one test writer, no overlapping files)

- **Implementer:** every production file in the code map, the deletions listed in the calendar sub-plan, and the generated `9.json`. No test files.
- **Test writer, new files:**
  - `commonTest/.../planner/PlannerGesturesTest.kt`: classify, step and toggle including L-shaped drags, and the edge zone.
  - `commonTest/.../planner/DateCalendarTest.kt`: browsable months for a single month, a month boundary and a year boundary; stepping at the limits; cells for Monday-first months, February in a leap year and months starting on a Sunday.
  - `commonTest/.../planner/WeeklyPlannerShortcutsTest.kt`, covering:
    - the Weekly tab and its derived flag;
    - `swipeToWeek` guards;
    - remove and undo (index, ID, repeats, Cancel without a prompt);
    - the removal guard on `isChecklistLoaded` for a restored draft;
    - `currentDraft` with a pending checklist storing no removals;
    - a draft round trip through the fake store;
    - Save and Discard;
    - focus requests;
    - `tickAnnouncement`;
    - a stored checklist emitting again while removals are pending.
  - `androidHostTest/.../data/TaskMigrationV9Test.kt`.
  - `androidDeviceTest/.../acceptance/PlannerShortcutsAcceptanceTest.kt`.
  - `androidDeviceTest/.../acceptance/DateCalendarAcceptanceTest.kt`, replacing `MondayFirstDatePickerAcceptanceTest.kt`, which is deleted.
- **Test writer, updated files:**
  - the commonTest fake `EditorDraftStore`;
  - `RoomEditorDraftStoreTest.kt` and `TaskMigrationV8Test.kt` if they assert the latest version or the old signature;
  - `WeekHeaderLabelsTest.kt` (drop the `datePickerMillis` cases);
  - `EditorFocusAcceptanceTest.kt` (the new labels);
  - `SubtaskImeAcceptanceTest.kt` (Next skips the trash buttons);
  - `WeeklyPlannerNavigationTest.kt` and `WeekPickerSemanticsAcceptanceTest.kt` if they break.
  - `EnglishTaskDateFormat`/`TaggingTaskDateFormat` need no change because `dayOfMonth` has a default.

## Checks (coordinator)

Use the commands in the README and docs/CI.md.

1. Host tests, plus `checkSharedSources`.
2. The Room schema consistency check, including `TaskMigrationV9Test`, with `8.json` unchanged.
3. The full mobile build.
4. `androidDeviceTest` on a Pixel_8 emulator with API 36: the new suites plus the existing acceptance suite. `PlannerShortcutsAcceptanceTest` scripts:
   - **Week swipes:** on the header, a category heading and open space; short, vertical and L-shaped drags.
   - **Header drags:** a **vertical header drag** that must not open the picker.
   - **Cancelled drags:** `down/moveBy/cancel()` in `performTouchInput`.
   - **Edge starts:** a drag starting within the edge zone.
   - **Task rows:** a swipe at 40% versus the week distance.
   - **Rows that must not change the week:** a **pending-row drag** (a delayed fake write) and an **overview-row drag**.
   - **Weekly tab:** the tap and its name.
   - **Week picker:** a month swipe that **starts on the week-number column**, then Cancel versus Show week.
   - **Compact chooser:** a swipe, then Move.
   - **Details:** the 72 dp subtask swipe completing and reopening the parent.
   - **Editor:** trash; Undo twice; IME Next.
5. `DateCalendarAcceptanceTest`, in en-US and en-GB on API 36 and API 26:
   - Monday-first headings;
   - bounded days enabled or disabled;
   - arrows and swipes bounded for weeks spanning two months and two years, including a swipe **starting on the Sunday column**;
   - "Use date"/"Next";
   - rotation.

   Also check bg-BG manually on API 36.
6. Manual acceptance through normal entry points, per `.claude/skills/dayflow-ui-review/SKILL.md`:
   - the Weekly flows;
   - the editor's due date in a week spanning a year end;
   - Inbox Schedule leading to a conflict, then "Use date";
   - a reminder date, then "Next", then the time;
   - details swipes;
   - editor: remove a checked stored subtask and a new one, force-stop the app, reopen and Undo, then Save; repeat with Discard and confirm the saved checklist is unchanged.
7. Spoken TalkBack stays outstanding; report it honestly.

## Docs (documentation phase)

- **V1_SPEC:** AC-TF45 to AC-TF61.
- **DESIGN.md:** the Swipe row and the feedback table (lines 169-171), and the "Current design reference", which now covers the date calendar.
- **DECISIONS:** proposed new entries:
  - **D-70:** gesture assignment and blockers; week swipe at 64 dp; window edge zone; Weekly tab returns to the current week.
  - **D-71:** picker swipes; the Dayflow date calendar replaces Material3 (no typed entry; "Use date"/"Next"; bounded to the months the week touches).
  - **D-72:** subtask swipe on the details page.
  - **D-73:** editor subtask removal with a state-driven Undo, kept in the draft; schema v9.
- **P-34:**
  - the delete dialog's body-versus-title difference (Q2);
  - platform slop instead of 9 px;
  - where the Undo bar sits;
  - the week picker keeps Latin day digits.
- The data-model doc that records v8.
- README, and the schema mentions in CLAUDE.md and AGENTS.md.

## Remaining risks

- **Pointer behaviour needs device proof:** the pointer-pass behaviour (Main-pass order, Final-pass tap cancellation, `LazyColumn` slop cancelling when a parent consumes) is how Compose foundation behaves, not code in this repo. The device checks above have to prove it.
- **System gesture insets:** `WindowInsets.systemGestures` should be available from common code. If it isn't, use a fixed 18 dp and record it in P-34.
- **Checklist re-emission while removals are pending** must be checked in `observeChecklist`; the test is listed above.

I have no new questions.

Relevant files:
- c:\Users\mmiha\Programming\Dayflow\docs\tasks\2026-12-08-planner-shortcuts\agents\004-planner-revise-prompt.md
- c:\Users\mmiha\Programming\Dayflow\docs\tasks\2026-12-08-planner-shortcuts\agents\003-critic-result.md
- c:\Users\mmiha\Programming\Dayflow\docs\tasks\2026-12-08-planner-shortcuts\decisions\001-critique-dispositions.md
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeeklyPlannerScreen.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\TaskEditorScreen.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\DeadlineConflictDialog.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeekPickerDialog.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeekChooserSheet.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\TaskDetailScreen.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\App.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\data\DayflowDatabase.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidDeviceTest\kotlin\app\dayflow\acceptance\MondayFirstDatePickerAcceptanceTest.kt
