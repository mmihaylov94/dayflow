<!-- Saved by the coordinator verbatim from the agent's completion notification. -->
All the tests from my brief are written, but none of them has been compiled or run. I didn't run Gradle, as instructed. The implementer is the sole Gradle user, so the first run of these tests is still to do.

## Files

**Added, `commonTest/.../planner/`**
- `PlannerGesturesTest.kt` covers `classifyDrag`, `periodSwipeStep` and `subtaskSwipeToggles` boundaries, the per-side edge zones, the 64, 72 and 18 dp constants, and the `PlannerTestTags` strings.
- `DateCalendarTest.kt` covers `browsableMonths` (single month, month boundary, year boundary, leap week), `canStepMonth`/`stepMonth`, `calendarMonthCells` (every month 2024–2030 is Monday-first, contiguous and a multiple of 7), `isSelectableDay`, and the `dayOfMonth` default.
- `WeeklyPlannerShortcutsTest.kt` has about 63 ViewModel tests:
  - the Weekly tab flag and tap, and `swipeToWeek` with all its guards;
  - picker month steps and compact-chooser week steps (applied only on confirm, ignored while moving);
  - tick announcements;
  - remove, Undo, focus requests, and the Cancel/Discard/Save/recurring-scope/save-failure paths;
  - draft storage, kill-and-restore, a row deleted elsewhere, and a restored draft that is still loading.

**Added, `androidHostTest`**
- `data/TaskMigrationV9Test.kt` covers the 8→9 auto-migration, the v7→9 and v6→9 chains, the removal table's columns, the `9.json` content, and that `8.json` is unchanged.

**Added, `androidDeviceTest/.../acceptance/`**
- `GestureSupport.kt` has `gesture`, `holdGesture` and `releaseGesture` helpers built on `performTouchInput`.
- `DateCalendarAcceptanceTest.kt`, 28 tests, replaces the deleted `MondayFirstDatePickerAcceptanceTest`. It hosts `DueDatePickerDialog` directly so dates don't depend on the device clock. It covers:
  - Monday-first layout in en-US and en-GB;
  - day-button names, roles, selected state and 48 dp size;
  - the "Use date" and "Next" confirm labels;
  - Cancel, Back and tap-outside;
  - bounded one-week, two-month and year-end weeks;
  - swipe rules;
  - 360 dp at 200% font;
  - state restoration.
- `PlannerShortcutsAcceptanceTest.kt`, about 45 tests against the real app. It covers:
  - week swipes on the header, headings, the Due today heading and the failure body, the row and overview exceptions, and the Weekly tab;
  - picker month swipes and the compact chooser's week swipes;
  - the details-page subtask swipe, its hint and its announcement;
  - the editor's trash button, "Subtask removed" bar, focus and Undo, and the Cancel, Discard and Save outcomes.

**Edited**
- `commonTest`: `WeekHeaderLabelsTest` (removed the `datePickerMillis` tests) and `PlannerTextTest` (new strings).
- `androidHostTest`:
  - `RoomEditorDraftStoreTest` has removal round-trip tests appended.
  - `AndroidTaskDateFormatTest` has a `dayOfMonth` test for en-US, en-GB, bg-BG and Arabic-Indic digits.
  - `ListMigrationV5Test`, `TaskMigrationTest` and `TaskMigrationV3/V4/V6/V7/V8Test` now expect schema version 9; their "newer version" cases use 10.
- `androidDeviceTest`:
  - `AcceptanceSupport` has a new `pickCalendarDate` helper.
  - `EditorFocusAcceptanceTest` uses the calendar and "Next" in the reminder flow. This leaves an unused `performTextReplacement` import.
  - `SubtaskImeAcceptanceTest` has the trash-button and focus tests appended.

**Deleted**
- `androidHostTest/.../planner/MondayFirstLocaleTest.kt`, because it tested the removed `CalendarLocale.android.kt`.
- `androidDeviceTest/.../MondayFirstDatePickerAcceptanceTest.kt`, replaced by `DateCalendarAcceptanceTest`.

## Criterion coverage

| Criterion | Where |
|---|---|
| AC-TF45–48 (week swipes) | `PlannerGesturesTest`; `swipeToWeek` and guards in `WeeklyPlannerShortcutsTest`; header, heading, panel and row cases in `PlannerShortcutsAcceptanceTest` |
| AC-TF49 (Weekly tab) | `WeeklyPlannerShortcutsTest`; tab tests in `PlannerShortcutsAcceptanceTest` |
| AC-TF50 (week announcement) | Header live region only (not tested directly); spoken output is manual |
| AC-TF51 (picker months) | `WeeklyPlannerShortcutsTest`; picker tests in `PlannerShortcutsAcceptanceTest` |
| AC-TF52, AC-TF61 (calendar) | `DateCalendarTest`, `DateCalendarAcceptanceTest`, `EditorFocusAcceptanceTest` |
| AC-TF53 (compact chooser) | `WeeklyPlannerShortcutsTest`; chooser tests in `PlannerShortcutsAcceptanceTest` |
| AC-TF54 (chooser guards) | `WeeklyPlannerShortcutsTest`; chooser-ignored-while-moving device test |
| AC-TF55 (subtask swipe, announcement) | `PlannerGesturesTest`; tick tests in `WeeklyPlannerShortcutsTest`; details-page tests in `PlannerShortcutsAcceptanceTest` |
| AC-TF56–58 (trash, Undo, focus) | `WeeklyPlannerShortcutsTest`; `PlannerShortcutsAcceptanceTest`; `SubtaskImeAcceptanceTest` |
| AC-TF59–60 (draft, v9) | `TaskMigrationV9Test`, `RoomEditorDraftStoreTest`, draft tests in `WeeklyPlannerShortcutsTest` |

## API assumptions beyond the agreed block
- The new `PlannerText` names and signatures are as listed in my brief. All of them exist in the code now.
- The tab tag names (`weekHeader`, `plannerPanel`, `pickerMonthArea`, `chooserWeekArea`, `dateCalendar`, `subtaskUndo`, `subtaskSwipe:{id}`, `subtaskRemove:{id}`, `dateDay:{date}`) match `PlannerTestTags`.
- `applyDraft` restores `removedSubtasks`.
- `swipeToWeek` is ignored while a running-move chooser is open.
- `undoSubtaskRemoval` clamps the index to the current row count.
- The details page announcement is a 1 dp polite live region.
- The editor "restored" announcement uses the restored title, or "Subtask n" when the title is blank.
- Rotation of the hosted calendar is tested with `StateRestorationTester`, because recreating the activity would clear the `setContent` content.
- `FakeTaskOperations.editTask` applies the draft's checklist. I checked this by reading it.

## Untestable on host, and what remains for the first run
- **Device only:** pointer-pass behaviour and consumption, system gesture insets, the focus system, dialog and sheet windows, and 48 dp touch targets.
- **Device with manual steps:** a real finger over the system back-gesture zone, spoken TalkBack, and keyboard-composition behaviour. Injected touches go straight to the Compose view, so the app's 18 dp edge zone is tested with a 6 dp start.
- **Fragile points to watch on the first run:**
  - `tappingOutsideTheCardCancels` uses `input tap` and skips itself if there is no scrim above the card.
  - The rotation tests depend on `StateRestorationTester` working through the dialog window.
  - Focus assertions on the trash buttons assume the tag and the button share one semantics node.
  - The Arabic-digit `dayOfMonth` test assumes the `-u-nu-arab` locale extension is honoured.
- **Still to do:** compile and run everything: host tests, `DateCalendarAcceptanceTest`, `PlannerShortcutsAcceptanceTest`, and the two edited device tests. Fix any failure in the code under test rather than weakening a test.
