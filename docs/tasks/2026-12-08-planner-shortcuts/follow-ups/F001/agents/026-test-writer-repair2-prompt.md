F001 repair round 2 of 2 (final). See follow-ups/F001/agents/023-reviewer-closure-result.md, "Minor 2 weak spot".

Own only these files:
- apps/mobile/composeApp/src/androidDeviceTest/kotlin/app/dayflow/acceptance/GestureGuardAcceptanceTest.kt
- GestureSupport.kt

The current drag-handle tests always move the second finger 80 dp (`secondMovesDownDp = 80f`). Their "not dismissed" and "sheet bounds unchanged" checks therefore cannot fail, because the handle's own click cancels once the finger leaves its bounds.

Add a stationary variant for both sheets, the week picker and the week chooser:
1. The first finger starts a month or week swipe on the content and gets claimed.
2. A second finger presses the drag handle centre and does not move (0 dp).
3. The first finger lifts, then the second.

Assert all of the following:
- the sheet is still shown, not dismissed;
- no month or week step happened;
- the swipe tint is cleared;
- the next one-finger swipe steps exactly once.

You can use the existing `pickerWithSecondPointer({ dragHandle }, beforeClaim = false)` path with a 0 dp move, or the chooser equivalent. Do not weaken any existing assertion.

The implementer is changing comments only in PlannerGestures.kt, WeekPickerDialog.kt and WeekChooserSheet.kt at the same time. Behaviour does not change.

You are the only runner. Run GestureGuardAcceptanceTest on emulator-5554 (Pixel_8, API 36) and emulator-5556 (API 26), both already booted. Only the test app is installed or cleared; never clear other apps' data.

If you can show the new tests are meaningful, do so. For example, temporarily remove the handle guard locally, show the stationary test fails, and restore it, confirming with git diff that production files are unchanged afterwards. If that is impractical, say so.

Report pass counts per device, the new test names, and any product defect separately.
