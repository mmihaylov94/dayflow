<!-- Saved by the coordinator verbatim from the agent's completion notification. -->
I've fixed all three accepted findings and the two nits, in production code only. The shared-source check, the debug build and the host tests all pass (1819 tests, 0 failures). None of the repairs has been checked on a device yet.

**Checks** (one run from `apps/mobile`: `./gradlew.bat :composeApp:checkSharedSources --rerun :androidApp:assembleDebug :composeApp:testAndroidHostTest --continue`):
- **Shared-source check:** passed, forced to rerun.
- **Debug build:** passed.
- **Host tests:** 111 suites, 1819 tests, 0 failures, 0 skipped. The result files were written at 11:21, at the end of this run.
- **Schemas:** `8.json` is unchanged; `9.json` is still the only new schema file.

**What changed**
1. **Minor 1, trailing-field Next.**
   - The trash buttons and Undo can now take focus in touch mode only while focus is being moved to them, and only until focus leaves them. That is what keeps IME Next on the trailing field from landing on them. The rest of the time they behave like ordinary buttons, so keyboard, D-pad and TalkBack still reach them.
   - If the button doesn't take focus within a frame, it goes back to normal straight away.
   - The trailing field still uses the default Next, and subtask rows keep their explicit Next to the following field.
2. **Minor 2, drag-direction tint.**
   - While `periodSwipe` holds a horizontal drag, the arrow in the drag direction is tinted: a left drag tints the next arrow, a right drag the previous one. The tint clears on release or cancel.
   - Where it applies:
     - Weekly header chevrons, at about 19% of the header text colour. A drag on the panel tints them too, as in the prototype.
     - Week picker month arrows.
     - Date calendar month arrows, only while that arrow is enabled.
     - Compact chooser week arrows, all three using the theme's `surfaceVariant`.
   - To do this I added an optional `onTurn` parameter to `periodSwipe`, before `onStep`. Existing calls, including the ones in tests, still compile.
3. **Minor 3, repeated announcements.**
   - The announcement text is cleared for one frame before it's set again, so repeats are spoken. This covers every removal ("Subtask removed"), undoing the same title twice, and repeated tick announcements on the details page.
   - The bar's own live region is gone, so the first removal isn't announced twice.
4. **Nits.**
   - The `EditorDraftDao` comment now names the new table.
   - The long lines in `RoomEditorDraftStore.kt` and `ChecklistEditorSection.kt` are wrapped. The latter now uses a small `removeIfSame` helper.

**New testable state for the test writer**
- `swipeTurn(dx: Float): Int` (internal, `PlannerGestures.kt`): +1 for a drag to the left, -1 to the right, 0 when it's back at its start.
- `SwipeHighlighted` (public semantics key, `PlannerGestures.kt`): true on an arrow while its tint shows. Match it with `SemanticsMatcher.expectValue(SwipeHighlighted, true)`. It isn't exposed to accessibility services.
- `PlannerTestTags.ANNOUNCEMENT = "politeAnnouncement"`: the 1 dp announcement node on the editor and details page. Its content description holds the current announcement.
- `SubtaskFocusRegistry` (internal) now has `touchFocusableRemove`, `undoTouchFocusable`, `focusedRemove`, `undoFocused`, `onRemoveFocusChanged()` and `onUndoFocusChanged()`. It lives in a composable, so device tests are the way to cover it. The test that matters: remove a row, focus the trailing field, press Next, and check that focus is on neither Undo nor a trash button.

**Still to check**
- **Focus timing on a device:** whether the focus target change lands within one frame on a real device.
- **Clear-then-set announcements:** whether TalkBack actually speaks them again. This belongs to the spoken TalkBack check, which is still open.

**Files changed this round**, all in `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\`:
- `planner\PlannerGestures.kt`
- `planner\WeeklyPlannerScreen.kt`
- `planner\WeekPickerDialog.kt`
- `planner\WeekChooserSheet.kt`
- `planner\DateCalendar.kt`
- `planner\ChecklistEditorSection.kt`
- `planner\TaskEditorScreen.kt`
- `planner\TaskDetailScreen.kt`
- `planner\PlannerTestTags.kt`
- `data\EditorDraftDao.kt`
- `data\RoomEditorDraftStore.kt`
