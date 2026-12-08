<!-- Saved by the coordinator verbatim from the agent's completion notification. HTML entities decoded. -->
F001 repair round 1 tests are in. All 20 new device tests pass on the first run, with no failures and no product defects found.

The new tests are in `GestureGuardAcceptanceTest.kt` (now 42 tests, up from 22). I changed `GestureSupport.kt` in no way this round (its helpers `dragPointer`, `holdGesture` and `cancelHeldGesture` were enough), and production code is untouched.

I could not run these new tests against the pre-repair code, because git stash and temporary copies were ruled out. The handle tests could not be shown to fail without the guard. For them I added control tests (below) that prove the sheet does move under one finger. The 20 tests are only known to pass on the repaired code.

## What I added
Finger 1 is my pointer 0 and finger 2 is pointer 1. Two sequence helpers support the new tests:
- **`twoFinger`**: now also takes `secondLiftsFirst`, which lifts finger 2 right after it lands. It lifts through the first node because the second node can vanish after a step.
- **`reLanding`** (new): see the re-landing group below.

1. **Date calendar** (3 tests). I host `DueDatePickerDialog` directly, as `DateCalendarAcceptanceTest` does. December 2026, 9th selected.
   - Sequence: finger 1 down at 75% of the calendar width, then (after the claim only) 30 dp left. Finger 2 goes down on the 16 December day button. Finger 1 continues to 150 dp left and lifts, then finger 2 lifts.
   - Variants: finger 2 down after the claim, before the claim, and a brief tap after the claim.
   - Checks: the tint clears when finger 2 arrives. After release, the month title, date line and selected state are unchanged, the 16th is not selected, and nothing is picked or dismissed. A one-finger swipe afterwards shows January once.
2. **Second finger lifts first** (4 tests). Finger 1 down and claims. Finger 2 goes down and up at once. Finger 1 then moves past the threshold and lifts.
   - Header, with finger 2 on the range button: week unchanged, no picker, no tint, and a one-finger swipe afterwards steps once.
   - Panel, with finger 2 on the "Bravo task" row: the same checks, plus no details opened.
   - Subtask row, with finger 2 on another row, and with finger 2 inside the same row: no toggle on either subtask and the parent not completed. The check hint is gone, and a one-finger swipe afterwards toggles.
3. **Re-landing** (3 tests: header, subtask row, picker month area).
   - Sequence: finger 1 down, claims 30 dp, finger 2 down (held), finger 1 lifts, finger 1 lands again at the same point, moves 30 dp then past the threshold, and lifts. Finger 2 lifts last.
   - Checked at each stage: no tint or hint while finger 1 drags again. Nothing changed while finger 2 is still down, and nothing changed after both lift. A one-finger swipe afterwards works.
4. **Vertical edge drag (G1)** (2 tests). Down 10 dp from the window edge inside the Previous or Next week arrow, 12 dp above its centre. Move 24 dp down and release inside the arrow. The week is unchanged and no tint appears.
5. **Off-surface use** (2 tests). Finger 1 is held down on the Weekly tab.
   - Finger 2 taps the "Bravo task" row, and its details open.
   - Finger 2 taps the Next week arrow, and the week steps.
   - Finger 1 is then cancelled through the root node. I did not lift it normally, so the tab release did not add side effects.
6. **Sheet drag handle** (4 tests, plus 2 controls). The handle is found by content description "Drag handle".
   - Sequence: week picker month swipe, and chooser week-row swipe, each with finger 2 on the handle before and after the claim. Finger 2 also drags 80 dp down on the handle.
   - Checks: the tint clears, the month or chosen week is unchanged, and no move was made. The sheet's bounds are unchanged, it is not dismissed, and a one-finger swipe afterwards steps once.
   - I also added two assertions to the existing picker and chooser helpers: the sheet is not dismissed and its bounds do not move.
   - Controls: a one-finger 80 dp drag on the handle of each sheet does move the sheet, so "not dragged" in the guard tests means something.

## Results
Commands, from `apps/mobile` unless noted:
```
./gradlew.bat :composeApp:assembleAndroidDeviceTest
./gradlew.bat :composeApp:testAndroidHostTest
adb -s <serial> install -r -t composeApp/build/outputs/apk/androidTest/composeApp-androidTest.apk
MSYS_NO_PATHCONV=1 adb -s <serial> shell am instrument -w -r -e class app.dayflow.acceptance.<Class> app.dayflow.composeapp.test/androidx.test.runner.AndroidJUnitRunner
```
I only installed the test APK. I cleared no data and uninstalled nothing.

- **Host tests:** 1823 run, 0 failed, 0 errors, 0 skipped.
- **API 36, `emulator-5554`:** gesture navigation (`navigation_mode` 2), kept. `GestureGuardAcceptanceTest` first (42 of 42), then all classes, one `am instrument` each, every class OK:

| Class | Tests |
|---|---|
| GestureGuardAcceptanceTest | 42 |
| CompactRowAcceptanceTest | 4 |
| DateCalendarAcceptanceTest | 31 |
| EditorFocusAcceptanceTest | 10 |
| EditorValidationAcceptanceTest | 2 |
| HarnessSmokeTest | 1 |
| HeaderSemanticsAcceptanceTest | 4 |
| NavigationSemanticsAcceptanceTest | 5 |
| PlannerShortcutsAcceptanceTest | 51 |
| ProfileSemanticsAcceptanceTest | 6 |
| RepeatPillsAcceptanceTest | 2 |
| RetryAcceptanceTest | 6 |
| SubtaskImeAcceptanceTest | 9 |
| TaskDetailSemanticsAcceptanceTest | 5 |
| WeekPickerSemanticsAcceptanceTest | 9 |
| WeekdayChipSemanticsAcceptanceTest | 4 |

  - `EditorValidationAcceptanceTest` ran with the README preconditions. I restored them afterwards and read them back: `font_scale` 1.0, `accelerometer_rotation` 1, `user_rotation` 0, input method Gboard, `navigation_mode` 2.
- **API 26, `emulator-5556`:**
  - `GestureGuardAcceptanceTest`: 42 of 42. The first run showed 40 because the new test APK was not installed yet. I reinstalled and reran it.
  - `PlannerShortcutsAcceptanceTest`: 51 of 51.
  - `DateCalendarAcceptanceTest`: 31 of 31.

## Limits
- Both sheet scrims, and the scrim of the date dialog, cannot be injected, because a second pointer cannot be sent into another window. They remain untested, as before.
- The sheets' bottom inset strip was not requested and has no test of its own. It could not be tested separately, because the strip is part of the same window and geometry.
- Gesture-navigation Back and spoken TalkBack remain manual or outstanding.
- A real system gesture inset is now present on 5554. The edge tests use 10 dp and 17.5 dp starts, which fall inside it. The drag tests passed on both gesture navigation and API 26.

File changed: `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidDeviceTest\kotlin\app\dayflow\acceptance\GestureGuardAcceptanceTest.kt`.
