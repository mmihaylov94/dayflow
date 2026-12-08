F001 follow-up on PR #25. Branch `feat/2026-12-08-planner-shortcuts`; the code is unchanged at 74f6fea. Read these first:
- `docs/tasks/2026-12-08-planner-shortcuts/follow-ups/F001/plan.md`, especially the sections "Device regression tests (minimum)" and "Order and checks", step 1;
- `follow-ups/F001/evidence/001-reproduction.md`, which records what actually happens on the device for each sequence.

**Assignment: red regression tests.** Write device regression tests for G1 and G2, then run them against the current unchanged production code. The purpose is to show that they fail for the reproduced reasons.

**Ownership.** Edit only these:
- `apps/mobile/composeApp/src/androidDeviceTest/kotlin/app/dayflow/acceptance/`: `PlannerShortcutsAcceptanceTest.kt`, a new `GestureGuardAcceptanceTest.kt` if cleaner, and `GestureSupport.kt`;
- `commonTest/.../PlannerGesturesTest.kt`, only if you need it.

Do not touch production code. The implementer will edit `PlannerGestures.kt`, `App.kt`, `WeekPickerDialog.kt`, `WeekChooserSheet.kt` and `DateCalendar.kt` after you report.

**Tests**
- Use `performTouchInput` with multiple pointer ids for G2 (`down(0, …)`, `moveTo(0, …)`, `down(1, …)`, `up(0)`, `up(1)`).
- Place the second pointer in two ways:
  - inside the surface;
  - elsewhere in the same window, outside the surface's bounds. Inject it from an enclosing node, for example the root, so that it lands outside the detector's bounds.
- For G1, place the down at 10 dp from the window's left or right edge, inside the arrow, and move 24 dp inward.
- After every G2 sequence, assert that the next one-finger swipe or tap works.
- Assert that the arrow tint (`SwipeHighlighted`) or the subtask offset clears when the second pointer arrives, if the current test hooks can observe it. If they cannot, say what is missing.

**Device**
- `emulator-5554` (Pixel_8, API 36) is running. It is in three-button navigation and adbd runs as root; leave both as they are.
- The debug app on it holds manual-test data. Do not clear the data of the non-test install, and do not uninstall it.
- Use the usual flow:
  - `./gradlew.bat :composeApp:assembleAndroidDeviceTest` from `apps/mobile`;
  - `adb -s emulator-5554 install -r -t` with the androidTest APK;
  - `am instrument -w -r -e class app.dayflow.acceptance.<Class>[#method] app.dayflow.composeapp.test/androidx.test.runner.AndroidJUnitRunner`.
- You are the only check runner until you report.

**Report**
- The tests added, each with the sequence it injects.
- The red results: which tests fail and their assertion messages. Map each failing test to the reproduction step it pins (R1.x or R2.x).
- Any sequence that unexpectedly passes on the current code, with your explanation of why.
- Any limitation of Compose test injection compared with real input, such as edge insets or second pointers outside the window root.
