F001 follow-up on PR #25 (branch `feat/2026-12-08-planner-shortcuts`, head 74f6fea). Fix review findings G1 and G2 in the planner gestures.

Read these first, in `docs/tasks/2026-12-08-planner-shortcuts/follow-ups/F001/`:
- `plan.md`: the acceptance, the design direction and the ownership;
- `evidence/001-reproduction.md`: what happens on the device;
- `agents/017-test-writer-red-result.md`: 22 new device tests in `androidDeviceTest/.../acceptance/GestureGuardAcceptanceTest.kt`, 21 of them red on the current code.

The approved prototype is `docs/task-flow-prototype.html`. Lines 858–920 are the reference for second-pointer handling: any `pointerdown` ends a swipe in progress, and a non-primary pointer never starts one.

**Ownership**
- Production files you may edit: `commonMain/.../planner/PlannerGestures.kt`, plus the guard installation points in `App.kt`, `WeekPickerDialog.kt`, `WeekChooserSheet.kt` and `DateCalendar.kt`.
- Edit `TaskDetailScreen.kt` and `WeeklyPlannerScreen.kt` only if the wiring needs them.
- Do not edit tests. If a test seems wrong, say so in your report instead.

**G1: an edge-zone down**
- Make a drag that starts in the edge zone inert rather than ignored. Once it crosses touch slop horizontally, or in any direction when `consumeAnyDirection` is set, it consumes every change until release.
- It produces no cue, step or toggle.
- Child taps under the edge must be cancelled that way. Stationary taps keep working.
- Do not add gesture-exclusion rects and do not interfere with system Back.

**G2: a second pointer, before or after the claim**
- A second pointer cancels the shortcut: no step or toggle, and the cue or offset is cleared at once.
- The rest of the gesture is inert until every pointer lifts. Neither finger's release taps anything, including a control outside the surface such as the date range button, an arrow, a week row, a heading, a task row or the Inbox tab.
- A second pointer that lands outside the detector's bounds must also cancel. This needs a window-level guard in `PointerEventPass.Initial`, provided through a CompositionLocal and installed at:
  - the App root;
  - the `WeekPickerDialog` sheet content;
  - the `WeekChooserSheet` content;
  - the `DueDatePickerDialog` content;
  - and the compact Inbox chooser's window, if it differs; check `DeadlineConflictDialog.kt` (`MoveChooser`) and `InboxScreen`.
- Detectors also cancel locally on a second pressed pointer in their own events, as a fallback.
- Keep the guard inactive unless a shortcut gesture is in progress, so that other two-finger use is unaffected.
- Do not change existing single-finger behaviour: thresholds, the axis rule, child-owned drags, `blocksPeriodSwipe`, task-row swipes, cancel handling, the tint, and the edge zone being off for the date dialog.
- If some window root cannot be reached (for example a `ModalBottomSheet` scrim), state what happens there.

**Checks.** Keep `checkSharedSources` clean: no `android.*` in commonMain. Run these from `apps/mobile`:
- `./gradlew.bat :composeApp:testAndroidHostTest :composeApp:checkSharedSources :composeApp:assembleAndroidDeviceTest`
- then `adb -s emulator-5554 install -r -t composeApp/build/outputs/apk/androidTest/composeApp-androidTest.apk` and `am instrument ... -e class app.dayflow.acceptance.GestureGuardAcceptanceTest`, to see the new tests turn green.
- `PlannerShortcutsAcceptanceTest` and `DateCalendarAcceptanceTest`, as a regression sweep.

You are the only check runner until you report. The emulator uses three-button navigation; leave it that way. Do not clear or uninstall the app's data.

**Report**
- The design you chose and any deviation from the plan.
- The files changed.
- The exact commands and results: host totals, and each device class with pass/fail counts.
- Any window root that cannot be reached, and any remaining limitation.
