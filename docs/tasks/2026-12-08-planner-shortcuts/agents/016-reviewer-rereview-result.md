<!-- Saved by the coordinator verbatim from the agent's completion notification. HTML entities decoded (the table cells contain literal <ul>/<li> markup as sent). -->
The three findings the repair took on are fixed in the code, and the two nits I re-checked are fixed too. Docs: four statements in the applied docs don't match the code and should be corrected before delivery. I found no new code defects from the repair.

Checks behind this: host tests 1823/0 and the whole device suite on Pixel_8 API 36 (15 classes, 149 tests, 0 failures, 0 skipped) are as you and the test writer reported; I didn't run anything myself.

## Status of each finding
| Finding | Status | Evidence |
|---|---|---|
| Minor 1: Next on the trailing field could land on Undo | **Closed** | <ul><li>Undo and each trash button can take focus in touch mode only while focus is being moved to them. They lose that as soon as focus leaves, or if they don't take it within a frame (`ChecklistEditorSection.kt:335-336, 366-401`; `TaskEditorScreen.kt:255-287, 880-881`).</li><li>The trailing field keeps the default Next; subtask rows keep their explicit Next.</li><li>Device tests `PlannerShortcutsAcceptanceTest:1081-1135` check that focus lands on neither Undo nor a trash button, both after one removal and after removing every row, and that a later removal still focuses its trash button.</li><li>They don't check where Next does go; that's acceptable.</li></ul> |
| Minor 2: no drag-direction cue | **Closed** | <ul><li>`swipeTurn` plus an optional `onTurn` callback on the swipe modifier. It resets to 0 in a `finally`, so the tint clears on release, cancel, or when the gesture is dropped (`PlannerGestures.kt:80-84, 118, 136-141`).</li><li>The new `SwipeArrowButton` tints only while the arrow is enabled (`PlannerGestures.kt:290-313`).</li><li>Direction is correct everywhere: a left drag tints Next, as in the prototype. Header chevrons also tint for a panel drag (`WeeklyPlannerScreen.kt:162, 173, 177, 220, 320-339`). Week picker, chooser (disabled while a move runs) and date calendar (disabled arrows never tint) are covered.</li><li>Tests: `PlannerShortcutsAcceptanceTest:961-1071`, three new `DateCalendarAcceptanceTest` cases, and four host tests for `swipeTurn`.</li></ul> |
| Minor 3: repeated announcements not spoken again | **Closed at the node level** | <ul><li>The announcement text is cleared for one frame, then set, for every removal, every Undo (`TaskEditorScreen.kt:262-275`) and every subtask tick (`TaskDetailScreen.kt:99-106`).</li><li>The bar's own live region is gone, so the first removal isn't announced twice (`TaskEditorScreen.kt:868-872`).</li><li>Tests step the frame clock to see the cleared frame (`PlannerShortcutsAcceptanceTest:1137-1199`).</li><li>Whether TalkBack actually speaks the repeats is still part of the open spoken TalkBack check.</li></ul> |
| Minor 4: double announcement on a details tap | Open (deferred) | Part of the spoken TalkBack check. |
| Nit: `EditorDraftDao` KDoc | Closed | `EditorDraftDao.kt:9-10` now names `editor_draft_removed_items`. |
| Nit: two very long lines | Closed | Wrapped; `removeIfSame` helper at `ChecklistEditorSection.kt:186-187, 405-407`. |
| Nit: 1 dp announcement box / `composed {}` | Deferred / rejected | As decided in the dispositions. |

## New issues from the repair
None that need action. One timing edge I looked at and accept: if a second focus request arrived within two frames of the first, the first one's cleanup would be skipped. When Undo reappears, its initial focus event resets the leftover state, and no person can trigger it that fast.

## Doc inaccuracies (minor; please fix)
1. **`docs/V1_SPEC.md:319` (AC-TF50)** says the week-change live region is "cleared for one frame before it is set again". The week range live region (`WeeklyPlannerScreen.kt:365`) has no clear-then-set step; only the editor and details announcements do. Every week change alters the text anyway. Drop that clause from AC-TF50; AC-TF55, 57 and 58 are where it applies.
2. **`docs/DECISIONS.md:78` (D-70)** says "Task rows keep their own swipe (also while pending)". **`docs/DESIGN.md:172`** says "Task rows keep this swipe at any distance, also while a write is pending". Both are wrong: while a write is pending the row's swipe is off (`WeeklyPlannerScreen.kt:477`, `SwipeActionRow(enabled = !isPending)`), and the row only blocks the week swipe. AC-TF48 has it right. Suggested wording: "a task row's drag never changes the week; while a write is pending its swipe is off and it blocks the week swipe".
3. **`docs/ARCHITECTURE.md:87`** still says "`selectTab` never changes `selectedWeek`". That contradicts AC-TF49 and the same file's line 94. Add: "except that the active Weekly tab on another week returns to the current week (D-70)".
4. **Smaller ones (nits):**
   - `docs/ARCHITECTURE.md:94` leaves out `swipeTurn` and `SwipeArrowButton`/`SwipeHighlighted`.
   - `docs/DESIGN.md:16` says "an Undo bar kept in the recoverable draft"; it's the removal list that the draft keeps, not the bar.
   - `README.md:182`'s class list doesn't name `ProfileSemanticsAcceptanceTest`, `RepeatPillsAcceptanceTest` or `WeekPickerSemanticsAcceptanceTest`, though all three are in the suite. This may predate this task.
5. **Must be true at delivery:** `docs/DESIGN.md:203` item 10 and the "verification is recorded in the task audit" status lines (V1_SPEC 258, README, CLAUDE.md, P-34) cover more than has run. They name the calendar in en-US, en-GB and bg-BG and the remove, force-stop, Undo, Save and Discard walks. Per the dispositions these, and `DateCalendarAcceptanceTest` on API 26, are still to be run. Record them, or narrow the wording, before delivery.

## Still open before delivery
- **Configured checks:** re-run the shared check, `assembleDebug` and the full `build` on the final content. They last ran on the pre-repair snapshot.
- **Calendar on API 26:** `DateCalendarAcceptanceTest` on API 26, plus the manual bg-BG check.
- **Manual walk:** the plan's step-6 walk through normal entry points.
- **Device focus timing:** the test writer flagged confirming on a real device that the focus change lands within a frame.
- **Spoken TalkBack:** deferred.

Relevant files:
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\PlannerGestures.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\ChecklistEditorSection.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\TaskEditorScreen.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeeklyPlannerScreen.kt
- c:\Users\mmiha\Programming\Dayflow\docs\V1_SPEC.md
- c:\Users\mmiha\Programming\Dayflow\docs\DECISIONS.md
- c:\Users\mmiha\Programming\Dayflow\docs\DESIGN.md
- c:\Users\mmiha\Programming\Dayflow\docs\ARCHITECTURE.md
