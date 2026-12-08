<!-- Saved by the coordinator verbatim from the agent's completion notification. HTML entities in the notification were decoded. -->
Seven of the findings below need plan changes before the implementer and test writer start in parallel. The biggest gap is that the plan's main gesture mechanism (children consume the drag first, so the parent gives way) cannot keep week swipes off the rows and controls the plan itself excludes. I stopped at the turn limit without reading `TaskDetailScreen.kt`, `WeekPickerDialog.kt`, `WeekChooserSheet.kt` or `App.kt`. The pointer-event points (findings 1, 2 and 5) rely on how Compose foundation behaves, not on code in this repo, so they need a device check.

## Blocker

**1. Some drags the plan excludes would still change the week.** The plan relies on children consuming the drag before the parent sees it (plan line 77). But several surfaces under the panel's `periodSwipe` never consume a horizontal drag:
- The Due today and Overdue rows (`WeeklyPlannerScreen.kt:438-447`) are bare `TaskRow`s with no `SwipeActionRow`. A horizontal drag on them would change the week. That contradicts the plan's exclusion (plan line 33) and the prototype, where `swipeSurface` treats them as tap-only surfaces (`task-flow-prototype.html:865`).
- The same applies to the category plus `IconButton` (`:624`), the show-all-due `TextButton` (`:448`), `OverdueHeader` (`:661`) and `DueFailedRow` (`:699`).
- A task row with a write pending gets `SwipeActionRow(enabled = false)` (`:418`). Its `pointerInput` then returns immediately (`SwipeActionRow.kt:77-78`), so the drag falls through and changes the week. That breaks AC-TF48 ("never also changes the week, at any distance").

**Correction:** add an explicit opt-out to `PlannerGestures.kt` and to the agreed interface. For example, a `Modifier.blocksPeriodSwipe()` that consumes horizontal moves after slop in the Main pass. Apply it to the overview rows, the plus button, Overdue, show-due and the due-failure row. Either change `SwipeActionRow` so it still blocks while disabled, or wrap it. The plan's line "`SwipeActionRow.kt`: unchanged" no longer holds. Add device tests for a drag on an overview row and on a pending row.

## Major

**2. "Gives up if a child consumes first" would abandon most drags.** `clickable` and tap detection consume the *down* event. Read literally, the rule makes `periodSwipe` give up on every drag that starts on the range button (`WeeklyPlannerScreen.kt:313`), the chevrons (`:273`, `:282`), a category heading (`:588`) or a task-row body (`:750`).
- **Correction:** state that `periodSwipe` uses `awaitFirstDown(requireUnconsumed = false)`, and treats only consumed *position changes* as a child claiming the drag.

**3. The week-change decision ignores vertical movement at release.** The prototype checks the drag's angle again at release (`task-flow-prototype.html:922`). The plan's `periodSwipeStep(dx, threshold)` and `subtaskSwipeToggles(dx, threshold)` take no `dy`. So an L-shaped drag (64 dp sideways, then far down) would change the week on Android but not in the prototype. The test writer and implementer would code different behaviour.
- **Correction:** use `periodSwipeStep(dx, dy, threshold)` and `subtaskSwipeToggles(dx, dy, threshold)`, returning 0 or false when `|dx| < 1.5·|dy|`.

**4. The 18 dp edge zone is measured from the wrong edge.** The prototype measures it from the device edges for every surface, dialogs included (`:885-886`). `startsInEdgeZone(x, width, edge)` implies the surface's own edges. In the week picker's month area or a subtask row, that would wrongly ignore drags that start near the grid edges (week-number column, Sunday column). The panel also has side inset padding (`WeeklyPlannerScreen.kt:185`), so its edges are not the screen's.
- **Correction:** measure in window coordinates, or use the actual system gesture insets (`WindowInsets.systemGestures`). Apply the zone only to full-width surfaces and say so in the interface.

**5. AC-TF47 cannot be met as designed for vertical drags on the header.** The header has nothing that scrolls. On a vertical drag the modifier gives up, and the range button's tap still fires on release (`:313`). A parent cannot cancel a child's tap once the finger lifts. The prototype suppresses the click for a drag in any direction (`:895`).
- **Correction:** on the header only, consume the move that crosses slop in either direction. Do not do this on the panel, where it would cancel `LazyColumn` scrolling. Otherwise, narrow AC-TF47 to horizontal drags.

**6. The custom date calendar (Q1 = C) has no plan.** The code map still says "`DueDatePickerDialog` (line 1218), depending on Question 1" (plan line 111). Unresolved:
- Where the displayed month and selected date live: local saved state, like today's saver (`TaskEditorScreen.kt:1263-1275`), or the ViewModel, like `WeekPickerState`.
- No pure helper for the months a week spans (for example `browsableMonths(bounds)`). Host tests need it for the cross-month and cross-year cases.
- The confirm label: today's "OK" (`:1242`) versus the prototype's "Use date" / "Next" (`task-flow-prototype.html:697`).
- Both call sites: `TaskEditorScreen.kt:513` and `DeadlineConflictDialog.kt:132`.
- Keeping Monday-first and locale digits, which `rememberMondayFirstCalendarLocale` handles today.
- **Correction:** add a short sub-plan with these decisions and a test-facing helper before work is dispatched.

**7. The removal guard is inconsistent, and the gap can crash the app.** The interface says `removeSubtask` is ignored while the checklist is "unknown". AC-TF60 says rows cannot be removed while it is "still loading". These differ for a restored draft: there `subtasksFromDraft` is true and `isChecklistLoaded` is false (`PlannerUiState.kt:501-502`, `WeeklyPlannerViewModel.kt:2436`). `updateSubtask` already checks `!isChecklistLoaded` (`:765`). The crash risk: if removals ever coexist with a pending checklist, the new `EditorDraft` check throws inside `currentDraft()`. That call sits outside the try in `writeDraft` (`:2228`), so the coroutine fails.
- **Correction:** guard `removeSubtask` on `isChecklistLoaded`. Have `currentDraft()` (`:2313`) write empty removals whenever it writes `checklistPending`. Add a host test for that case.

**8. Parallel device tests have nothing to target.** The header Surface, the panel's open space, the picker's month area and the subtask swipe track have no agreed test tags or semantics. The Undo bar has no node name beyond its text.
- **Correction:** add tags to the agreed interface (for example `weekHeader`, `plannerPanel`, `pickerMonthArea`, `subtaskSwipe:{id}`, `subtaskUndo`).

## Minor

- **Focus after remove or Undo crosses two composables.** The trash buttons are in `ChecklistEditorSection` and the Undo bar is in `TaskEditorScreen`. Define a one-shot focus request in state (like `FieldFocusRequest`), or a local holder, and wait a frame before requesting focus on the newly shown bar.
- **Migration wording.** Write `AutoMigration(from = 8, to = 9)` to match `DayflowDatabase.kt:67-75`. Version 8 is merged, so `8.json` stays unchanged. `toDraftOrNull(items)` (`RoomEditorDraftStore.kt:91`) changes signature, and the existing `RoomEditorDraftStoreTest.kt` / `TaskMigrationV8Test.kt` may need updating by the test writer.
- **Undo after recovery depends on the stored row.** The checked state is restored only while the stored item still exists, because it is read from `storedChecklist` (`PlannerUiState.kt:511-512`). If that row is gone, Undo brings it back as an unchecked new item. State this in AC-TF59.
- **Trailing-row Next is unspecified.** AC-TF60 does not say what Next on the trailing field does. Today it falls to the next focusable control, since there are no `KeyboardActions` (`ChecklistEditorSection.kt:251`). Keep that and say so.
- **Overengineering.** `weeklyTabReturnsToCurrentWeek` can be derived from Weekly being shown and `selectedWeek != currentWeek`; a getter is enough.
- **Verification gaps.** Add to the checks: a pending-row drag, an overview-row drag, a vertical header drag, a picker swipe starting near the grid edge, and a cancelled drag using `cancel()` in `performTouchInput`.

Files referenced:
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeeklyPlannerScreen.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\SwipeActionRow.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeeklyPlannerViewModel.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\PlannerUiState.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\ChecklistEditorSection.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\TaskEditorScreen.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\DeadlineConflictDialog.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\data\EditorDraftStore.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\data\RoomEditorDraftStore.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\data\DayflowDatabase.kt
- c:\Users\mmiha\Programming\Dayflow\docs\task-flow-prototype.html
