<!-- Saved by the coordinator verbatim from the agent's completion notification. HTML entities decoded. -->
The repair-round tests are in, and everything passes: 1823 host tests, and all 15 acceptance classes on `emulator-5554` (Pixel_8, API 36). I found no product defects, and I edited only test files.

## Commands, from `apps/mobile`
- `./gradlew.bat :composeApp:testAndroidHostTest :composeApp:assembleAndroidDeviceTest` passed.
- `adb -s emulator-5554 install -r -t composeApp/build/outputs/apk/androidTest/composeApp-androidTest.apk`
- For each class in `androidDeviceTest/.../acceptance`: `adb -s emulator-5554 shell am instrument -w -r -e class app.dayflow.acceptance.<Class> app.dayflow.composeapp.test/androidx.test.runner.AndroidJUnitRunner`.
- I did not clear data of any non-test install.

## Results
Host: 1823 tests, 0 failures, 0 skipped (1819 before, plus 4 new `swipeTurn` tests).

| Device class | Result |
|---|---|
| `CompactRowAcceptanceTest` | 4 pass |
| `DateCalendarAcceptanceTest` | 31 pass (3 new) |
| `EditorFocusAcceptanceTest` | 10 pass |
| `EditorValidationAcceptanceTest` | 2 pass, with the README's preconditions (see below) |
| `HarnessSmokeTest` | 1 pass |
| `HeaderSemanticsAcceptanceTest` | 4 pass |
| `NavigationSemanticsAcceptanceTest` | 5 pass |
| `PlannerShortcutsAcceptanceTest` | 51 pass (11 new) |
| `ProfileSemanticsAcceptanceTest` | 6 pass |
| `RepeatPillsAcceptanceTest` | 2 pass |
| `RetryAcceptanceTest` | 6 pass |
| `SubtaskImeAcceptanceTest` | 9 pass |
| `TaskDetailSemanticsAcceptanceTest` | 5 pass |
| `WeekPickerSemanticsAcceptanceTest` | 9 pass |
| `WeekdayChipSemanticsAcceptanceTest` | 4 pass |

Total: 149 device tests, 0 failures, 0 skipped.

`EditorValidationAcceptanceTest` asserts a worst-case setup, so it first failed with "font_scale must be 2.0 but is 1.0". I set the README's preconditions (font scale 2.0, landscape, Gboard, which was already the default), reran it, and it passed both tests. I then restored the settings I had recorded: font scale 1.0, accelerometer rotation 1, user rotation 0.

## Tests added
- **Host, `PlannerGesturesTest`:**
  - four `swipeTurn` tests: sign for left and right, zero at the start, sign flips as the finger crosses its start, and agreement with `periodSwipeStep` beyond the threshold;
  - the new `PlannerTestTags.ANNOUNCEMENT` string.
- **Device, `PlannerShortcutsAcceptanceTest`:**
  - **Arrow tint** (`SwipeHighlighted` on the arrow in the drag direction, cleared on release and on cancel):
    - the Weekly header, dragged from the header and from the panel;
    - the week picker and the compact chooser;
    - vertical and edge-start drags tint nothing.
  - **IME Next** (AC-TF60, AC-TF57):
    - after a removal, a click on the trailing field and IME Next leave focus on neither Undo nor a trash button, and the next removal still focuses its trash button;
    - the same holds after removing every row, where focus first reaches Undo;
    - Next on a subtask row still goes to the next row's field.
  - **Announcements:**
    - a second removal and a repeated Undo of the same title ("Milk" twice) each go through a cleared frame, then speak the text. I step the frame clock by hand to see the cleared frame.
    - the bar contains no live region of its own.
- **Device, `DateCalendarAcceptanceTest`:**
  - the arrow in the drag direction is tinted and cleared on release and cancel;
  - a disabled arrow is never tinted;
  - on a two-month week, only the enabled arrow is tinted.
- **Support:** `GestureSupport.kt` gained `cancelHeldGesture`.

## Still open
- Focus timing on a real device, and whether TalkBack actually speaks the clear-then-set announcements again. The tests show the node content changes, not the spoken output.
