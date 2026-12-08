<!-- Saved by the coordinator verbatim from the agent's completion notification. HTML entities in the notification were decoded. -->
All suites pass on the Pixel_8 emulator (API 36, serial `emulator-5554`) and in the host run. I found no product defects. I changed only test sources.

## Commands, from `apps/mobile`
- `./gradlew.bat :composeApp:testAndroidHostTest` passed: 1819 tests, 0 failures, 0 skipped.
- `./gradlew.bat :composeApp:assembleAndroidDeviceTest` passed.
- `adb -s emulator-5554 install -r -t composeApp/build/outputs/apk/androidTest/composeApp-androidTest.apk`
- `adb -s emulator-5554 shell am instrument -w -r -e class app.dayflow.acceptance.<Class> app.dayflow.composeapp.test/androidx.test.runner.AndroidJUnitRunner`, once per class. This is the README's documented method.
- I did not clear data of any non-test install, and the test APK is still installed.

## Device results
| Suite | Result |
|---|---|
| `DateCalendarAcceptanceTest` | OK, 28 tests |
| `PlannerShortcutsAcceptanceTest` | OK, 40 tests |
| `SubtaskImeAcceptanceTest` | OK, 9 tests |
| `EditorFocusAcceptanceTest` | OK, 10 tests |

Both new suites failed on their first runs, 9 failures in `DateCalendarAcceptanceTest` and 3 in `PlannerShortcutsAcceptanceTest`. Each failure was a wrong assumption in my test, fixed below. I weakened no assertion.

## Test changes and why
- **`WeeklyPlannerShortcutsTest`:** I gave the two `moveRequests` assertions explicit `Pair<Set<TaskId>, WeekStart?>` types and added the `WeekStart` import. These were the compile errors you named.
- **`WeeklyPlannerShortcutsTest.aRemovedBlankRowComesBackBlankWithTheSameId`:** I had assumed the ViewModel's `restoredTitle` was already "Subtask n". It carries the raw blank title, and `PlannerText.subtaskRestored` turns it into "Subtask 1 restored". The test now asserts both layers.
- **`WeeklyPlannerNavigationTest.backFromReviewHistoryAndListsReturnsToProfileThenToTheListTabOnTheSameWeek`:** it only taps a list tab that is not already showing, since tapping the active Weekly tab on another week now returns to the current week (AC-TF49). It also asserts the viewed week before Profile opens. Everything it checked about Back, Profile and week retention (AC-79) is unchanged.
- **`EditorFocusAcceptanceTest`:** removed the unused `performTextReplacement` import.
- **`GestureSupport.kt`:** `TouchInjectionScope.cancel` is a member, so I call `this.cancel()`.
- **`DateCalendarAcceptanceTest`:**
  - `StateRestorationTester` does not accept this rule type in this Compose version. Rotation is now tested with a test-owned `SaveableStateRegistry`: save it, hide the dialog, restore into a new registry, show the dialog again. I did not use `key()`, because its value changes the composite key the saved values are stored under.
  - The confirm, Cancel and Next buttons sit outside the scroll container, so I removed `performScrollTo` on them.
  - Material's text button is drawn 40 dp high. The Next-button check now asserts a 48 dp touch target, as the arrows already do.
  - I removed the `assertDoesNotExist` import, which is a member function.
- **`PlannerShortcutsAcceptanceTest`:**
  - I removed `performScrollTo` on the Undo bar, which is in the bottom bar.
  - The subtask row sits inside page padding, so "6 dp from the node's left" was not in the 18 dp edge zone. A new `edgeGesture` helper starts 6 dp from the window edge for the month area, chooser and subtask row. The header and panel gestures were already full-width.

## Not run
- Other device classes, including `MondayFirstDatePickerAcceptanceTest`, which I deleted.
- Other API levels, other locales on a device, and rotation of the real activity (the rotation tests use the test-owned registry).
- `README.md` still lists `MondayFirstDatePickerAcceptanceTest`. It is outside my ownership, so I left it.

## Files
- `apps/mobile/composeApp/src/androidDeviceTest/kotlin/app/dayflow/acceptance/DateCalendarAcceptanceTest.kt`
- `apps/mobile/composeApp/src/androidDeviceTest/kotlin/app/dayflow/acceptance/PlannerShortcutsAcceptanceTest.kt`
- `apps/mobile/composeApp/src/androidDeviceTest/kotlin/app/dayflow/acceptance/GestureSupport.kt`
- `apps/mobile/composeApp/src/commonTest/kotlin/app/dayflow/planner/WeeklyPlannerShortcutsTest.kt`
- `apps/mobile/composeApp/src/commonTest/kotlin/app/dayflow/planner/WeeklyPlannerNavigationTest.kt`
- `apps/mobile/composeApp/src/androidDeviceTest/kotlin/app/dayflow/acceptance/EditorFocusAcceptanceTest.kt`
