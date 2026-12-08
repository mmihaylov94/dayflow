F002: go. Implement your design from follow-ups/F002/agents/029-implementer-design-result.md as proposed.

The red run is recorded in follow-ups/F002/agents/028-test-writer-red-result.md. On 855b689, all 21 tests of the new `PickerWindowGuardAcceptanceTest` matrix fail on API 36 and API 26, and its 8 controls pass. It injects real `MotionEvent`s with `UiAutomation`, so it goes through the window callback path. It also confirmed that the date dialog backdrop point is outside the dialog box and that a one-finger tap there dismisses the dialog. So outside touches do reach the dialog window.

Decisions:
- Keep `GuardedDragHandle`, the inset split, and the content and date-box Compose guards. Update their KDoc to say that real input is covered by the window hook, and that the Compose guards remain for Compose test injection and as a fallback.
- The main window gets no hook.
- Add `isTracking` as proposed.
- Make sure the cancel clears the tint immediately.
- Make sure the cancel also covers the case where finger 1 is already down on the backdrop or strip before finger 0 starts a swipe on the content. Your "after pass-through" check handles this.

Ownership:
- `planner/PlannerGestures.kt`, `WeekPickerDialog.kt`, `WeekChooserSheet.kt` and `DateCalendar.kt`.
- New `commonMain/.../planner/WindowGestureGuard.kt` and `androidMain/.../planner/WindowGestureGuard.android.kt`.
- Not test files.

Checks:
- From `apps/mobile`, run `checkSharedSources`, `:composeApp:compileAndroidMain` and `:composeApp:testAndroidHostTest`, and report the counts.
- Do not run device tests: the test writer is the only runner and will run the green suites next.

Report:
- the changed files and the key code, meaning the callback wrapper logic;
- the check results;
- anything you could not resolve.
