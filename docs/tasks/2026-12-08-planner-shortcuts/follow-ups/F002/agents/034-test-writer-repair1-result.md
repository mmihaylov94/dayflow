Everything is green on the repaired hook, on both devices. I found no product defect. The one open point is the date-dialog resting test that passes with the hook disabled, described below.

## Test changes
All in `PickerWindowGuardAcceptanceTest.kt`. `GestureSupport.kt` is unchanged this round, and no production code was touched.

**Changed**
- **Recovery swipe:** every recovery swipe ("next one-finger swipe steps exactly once") now goes through `WindowTouch` (down, 150 dp left, up) via a new `oneFingerSwipe(picker)`. This applies to all matrix cells and the resting-finger tests.
- **Matrix cells (before and after claim):**
  - The vacuous "tint still shown after finger 1 landed" check now runs only after a claim, where a tint existed.
  - Both claim variants gain a mid-move check: finger 0 moves another 90 dp, then to 150 dp, with no tint after each step.
- **Resting-finger tests:** they gain the same mid-move checks.
- **Rename:** `weekPicker_fingerOnTopInset_afterClaim_finger0LiftsFirst` is now `weekPicker_fingerNearTopEdgeOnBackdrop_afterClaim_finger0LiftsFirst`, and the target enum is `TOP_EDGE`. The matrix KDoc says this case lands 2 dp below the status bar, on the backdrop. It also says the sheet's own top inset strip does not exist with the current content, and that the window hook covers it by construction.

**New (+9, 35 → 44)**
- `dateCalendar_fingerRestingOnBackdrop_swipeStartsLater_finger0LiftsFirst` and `…_finger1LiftsFirst`. Finger 1 rests on the backdrop outside the date box, then finger 0 swipes the month area. Assertions: dialog open, December 2026 with the 9th selected, no tint, bounds unchanged, and a real one-finger swipe afterwards steps once.
- `rule_weekPicker_aTapOnAWeekRowDoesNothingWhileAnotherFingerRestsOnTheStrip` and `…OnTheBackdrop`. These pin the picker rule. Finger 1 rests on the strip or backdrop, finger 0 taps another week's row, and both lift. The picker stays open and the month and selected week are unchanged.
- `control_weekPicker_oneFingerTapOnAWeekRowStillPicksIt`. A one-finger tap on that row does pick it, so the pin is meaningful.
- `control_weekPicker_oneFingerHandleDragMovesTheSheet` and `control_weekChooser_oneFingerHandleDragMovesTheSheet`. The real handle drag follows 80 dp, then returns and lifts. The sheet settles back to its original top.
- `control_weekPicker_oneFingerHandleTapDismissesTheSheet` and `control_weekChooser_oneFingerHandleTapDismissesTheSheet`. Real handle tap.

**What the handle tap does.** My first draft assumed the sheet stays open, and the run showed otherwise. On these fully open sheets, a one-finger tap on the handle dismisses them, because Material3's handle is clickable and hides an expanded sheet. The controls assert that. They also pass with the hook disabled, which shows it is not caused by F002. I did not check 855b689 itself.

## Results
Build and install: `./gradlew.bat :androidApp:assembleDebug :composeApp:assembleAndroidDeviceTest`, then `adb -s <serial> install -r -t` for both APKs on both emulators. I cleared nothing, and `emulator-5554` stayed at `navigation_mode` 2.

| Class | API 36 (`emulator-5554`) | API 26 (`emulator-5556`) |
|---|---|---|
| PickerWindowGuardAcceptanceTest | 44 of 44 | 44 of 44 |
| GestureGuardAcceptanceTest | 46 of 46 | 46 of 46 |
| PlannerShortcutsAcceptanceTest | 51 of 51 | 51 of 51 |
| DateCalendarAcceptanceTest | 31 of 31 | 31 of 31 |
| WeekPickerSemanticsAcceptanceTest | 9 of 9 | not run |

I ran no host tests this round, and changed no device settings.

Raw outputs are in `C:\Users\mmiha\AppData\Local\Temp\claude\s\384962020769\scratchpad\` as `r1_54_<Class>.txt` and `r1_56_<Class>.txt`. The `mutR1_54.txt` file there is the mutation run.

## Mutation check
- **Mutation:** I commented out only `window.callback = wrapper` in `WindowGestureGuard.android.kt`, rebuilt, installed on `emulator-5554` and ran `PickerWindowGuardAcceptanceTest`.
- **Result:** 30 of 44 failed and 14 passed.
  - **Failed:** all 21 matrix tests, the 6 earlier resting-finger tests, the 2 new `rule_…` pin tests, and `dateCalendar_fingerRestingOnBackdrop_…_finger0LiftsFirst`.
  - **Passed:** all 13 controls, and `dateCalendar_fingerRestingOnBackdrop_…_finger1LiftsFirst`. The latter is the one unexpected pass: with finger 1 on the backdrop lifting first, the platform dialog does not dismiss on a pointer-up, so that release order does not discriminate the hook on the date dialog. The `finger0LiftsFirst` order does fail.
- **Failure messages for the new tests:**
  - The two `rule_…` tests failed with "the selected week changed" (strip) and "closed the picker" (backdrop).
  - The date-dialog `…finger0LiftsFirst` test failed with "the date calendar dialog was dismissed".
- **Restore:** I copied the file back byte for byte. The MD5 is 2dafe1bcb857bff0c3316c611aeccd62 before the mutation and after the restore. I then rebuilt and reinstalled the restored test APK on `emulator-5554`.

## Limits
- Gesture-navigation Back, spoken TalkBack and a physical-device check remain outstanding.
- A sheet's own top inset strip cannot be touched, as above.

Files:
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidDeviceTest\kotlin\app\dayflow\acceptance\PickerWindowGuardAcceptanceTest.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidDeviceTest\kotlin\app\dayflow\acceptance\GestureSupport.kt`
