<!-- Saved by the coordinator verbatim from the agent's completion notification. HTML entities in the notification were decoded. -->
I've implemented the plan's production code, and the main code compiles. I couldn't run the host tests in the repo: the test writer's `WeeklyPlannerShortcutsTest.kt` doesn't compile (two type-inference errors, details below; neither comes from my interfaces). No device tests were run (not my scope), and nothing was committed or pushed.

## Checks (run from `apps/mobile`)
- **Compile:** `./gradlew.bat :composeApp:compileAndroidMain` succeeded.
- **Shared-source check:** `./gradlew.bat :composeApp:checkSharedSources --rerun` succeeded. The first run without `--rerun` reported UP-TO-DATE, so I forced it. My new shared code also imports no `java.*`. The only Android code added (`android.icu.text.NumberFormat`) is in `androidMain`.
- **Debug build:** `./gradlew.bat :androidApp:assembleDebug` succeeded and generated `9.json`.
  - Ignoring CRLF, the only differences from `8.json` are the version, the identity hash and the new `editor_draft_removed_items` table.
  - `8.json` is unchanged; `git diff` on it is empty.
- **Host tests in the repo:** `./gradlew.bat :composeApp:testAndroidHostTest --continue` fails at `compileAndroidHostTest`. `WeeklyPlannerShortcutsTest.kt` lines 405 and 445 compare `listOf(setOf(id) to week)` with the fake's `MutableList<Pair<Set<TaskId>, WeekStart?>>`, and Kotlin can't infer the type. The test writer needs explicit types, as `WeeklyPlannerInboxTest.kt:159` already does.
- **Host tests in an isolated scratch copy:** to see what my change breaks, I combined HEAD's `apps/mobile` with only my production changes, so the tests were at HEAD.
  - Two tests that depend on removed code were left out (the deleted `MondayFirstLocaleTest` and `MondayFirstDatePickerAcceptanceTest`), and I removed the `datePickerMillis` cases from that copy's `WeekHeaderLabelsTest`. Nothing in the repo's tests was touched.
  - Result: 1697 tests in 107 suites, 12 failed. The run used my code just before the final `selectTab` refinement, which doesn't affect these failures.

## Existing tests that break, and why
- **11 migration assertions** still expect the latest version to be 8, or treat version 9 as the "newer database" for the downgrade case (that needs 10 now):
  - `ListMigrationV5Test` (2)
  - `TaskMigrationTest` (1)
  - `TaskMigrationV3Test` (2)
  - `TaskMigrationV4Test` (1)
  - `TaskMigrationV6Test` (2)
  - `TaskMigrationV7Test` (1)
  - `TaskMigrationV8Test` (2)

  The plan only listed V8; all of these files are already modified in the working tree, so the test writer appears to be on it.
- **`WeeklyPlannerNavigationTest.backFromReviewHistoryAndListsReturnsToProfileThenToTheListTabOnTheSameWeek`** taps the active Weekly tab while viewing next week. Under AC-TF49 that now returns to the current week, so the test needs updating.
- **Expected and already handled by the test writer:** the `datePickerMillis` cases in `WeekHeaderLabelsTest`, `MondayFirstLocaleTest`, and the device tests that press the picker's old "OK" (`MondayFirstDatePickerAcceptanceTest` deleted, `EditorFocusAcceptanceTest` modified). `MondayFirstLocaleTest` wasn't in the plan, but it tested the removed `CalendarLocale.android.kt` and is already deleted in the working tree.

## Deviations from the agreed interfaces
All agreed names and signatures are kept. These additions are compatible with them:
- `toDraftOrNull(items, removed = emptyList())`: the default keeps the old one-argument call compiling.
- `SubtaskFocusRequest.restoredTitle` carries the row's title as drafted, which may be blank. The screen turns it into "{title} restored", or "Subtask n restored" when blank.
- `PlannerTestTags` is a public object rather than internal, so every test source set can see it.
- `WeeklyPlannerScreen` gets `onSwipeWeek` only. The tab flag is read from `state.weeklyTabReturnsToCurrentWeek`, not passed as a parameter.
- `TaskDetailScreen` gets `onTickAnnounced: (Long) -> Unit`, and `TaskEditorActions` gets `onRemoveSubtask`, `onUndoSubtaskRemoval` and `onSubtaskFocusHandled`. Neither is used by any test.
- The Android `dayOfMonth` uses an ICU integer number format rather than a date pattern. A date pattern can add a suffix (for example "日" in Japanese); the number format gives the locale's digits only.

## How each acceptance criterion is implemented
- **AC-TF45 to 47 (week swipes):**
  - The header and the panel each get `periodSwipe` and a test tag; the header consumes the slop-crossing move in any direction, which cancels taps on the range button and chevrons.
  - Gesture rules: platform touch slop, horizontal when |dx| ≥ 1.5·|dy|, and the angle and 64 dp threshold are checked again at release.
  - Edge zone: max(18 dp, the system gesture inset), measured in window coordinates. A cancelled drag does nothing.
- **AC-TF48 (task rows):** `SwipeActionRow` is unchanged. Pending rows block the week swipe at the call site. Overview rows, the category plus, the due toggles, the Overdue heading and the due-failure row also block it.
- **AC-TF49 (Weekly tab):** `selectTab` returns to the current week only when Weekly shows with nothing open over it; otherwise it navigates as before, so an open week picker still closes. While the tab will do that, its name is "Weekly, return to current week".
- **AC-TF50:** the week range is a polite live region. TalkBack will read the range button's full name, which ends in "choose week".
- **AC-TF51 to 54 (pickers):**
  - The week picker's month area and the compact chooser's week row are swipe surfaces; the chooser's is disabled while a move runs.
  - `swipeToWeek` is ignored while any picker, sheet or dialog is open.
  - In the date calendar, arrows and swipes both go through `canStepMonth`, so they stop at the months the bounding week touches.
- **AC-TF55 (subtask swipe):**
  - `subtaskSwipe` on each details row (72 dp threshold) shows a Check or Reopen hint and toggles through the same path as a tap.
  - A pending tick disables both swipe and tap.
  - The announcement comes from comparing `isCompleted` before and after storage answers.
- **AC-TF56 to 58 (remove and Undo):**
  - Each non-trailing row has a 48 dp trash button.
  - The ViewModel remembers each removal and its original index, and moves focus to the next row's trash, else the previous row's, else Undo.
  - The "Subtask removed" bar is driven by state, sits above Cancel/Save, and is a polite live region.
  - Undo restores at the original index (capped at the current row count). Removing and then undoing brings the fields back to how they opened, so Cancel closes without asking.
- **AC-TF59 (draft and storage):**
  - Removals are part of the recoverable draft and are saved in the new v9 table in the same transaction as the draft.
  - A draft whose checklist is still pending stores no removals.
  - Closing the editor drops them, and a save failure keeps them.
  - A new stored-checklist emission doesn't touch the rows or the removal list.
- **AC-TF60 (Next):** subtask rows have an explicit Next to the following row's text field; the trailing row keeps the default.
- **AC-TF61 (date calendar):**
  - Material's `DatePickerDialog` remains as a plain container around the new Dayflow calendar.
  - Selection and month survive rotation.
  - Days are named by their full date with role Button, a selected state and a disabled state.
  - The confirm button reads "Use date" or "Next".

## Open risks
- **Pointer behaviour is unproven on a device:** which handler sees a drag first, how child taps cancel, and whether a cancelled drag arrives as a consumed release. These are Compose behaviours, not repository code.
- **Edge-zone width** is taken from the window's root layout; inside a bottom sheet this assumes the sheet's window spans the screen.
- **Trash and Undo buttons are focusable in touch mode** so focus can move to them. They also join Tab and D-pad traversal; Next on the keyboard skips them.
- **Blank rows get a trash button** too, named "Remove subtask {n}", as the plan specifies; the request wording said "populated" subtasks.
- **Announcements** use a 1 dp polite live-region node; spoken TalkBack hasn't been checked.
- **Landscape:** the date-calendar content scrolls inside the dialog; check the height on a device.

## Files
All under `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\`:
- **Added:**
  - `src\commonMain\kotlin\app\dayflow\planner\PlannerGestures.kt`
  - `src\commonMain\kotlin\app\dayflow\planner\PlannerTestTags.kt`
  - `src\commonMain\kotlin\app\dayflow\planner\DateCalendar.kt`
  - `schemas\app.dayflow.data.DayflowDatabase\9.json`
- **Removed:**
  - `src\commonMain\kotlin\app\dayflow\planner\CalendarLocale.kt`
  - `src\androidMain\kotlin\app\dayflow\planner\CalendarLocale.android.kt`
- **Changed in `src\commonMain\kotlin\app\dayflow\`:**
  - `App.kt`
  - `data\`: `DayflowDatabase.kt`, `EditorDraftDao.kt`, `EditorDraftEntities.kt`, `EditorDraftStore.kt`, `RoomEditorDraftStore.kt`
  - `task\TaskChecklist.kt`
  - `planner\`:
    - `BottomBar.kt`
    - `ChecklistEditorSection.kt`
    - `DeadlineConflictDialog.kt`
    - `PlannerText.kt`
    - `PlannerUiState.kt`
    - `TaskDateFormat.kt`
    - `TaskDetailScreen.kt`
    - `TaskEditorScreen.kt`
    - `WeekChooserSheet.kt`
    - `WeekLabels.kt`
    - `WeekPickerDialog.kt`
    - `WeeklyPlannerScreen.kt`
    - `WeeklyPlannerViewModel.kt`
- **Changed in `androidMain`:** `src\androidMain\kotlin\app\dayflow\planner\TaskDateFormat.android.kt`

I didn't edit any test file, `SwipeActionRow.kt` or the docs. The scratch copy used for the isolated run is at `C:\Users\mmiha\AppData\Local\Temp\claude\s\384962020769\scratchpad\iso` and can be deleted.
