F002 independent review on PR #25. This is a new round after F001. You reviewed F001; I am not giving you my conclusions.

**Read first:**
- follow-ups/F002/prompt.md (the owner's request)
- plan.md
- evidence/001-reproduction.md
- agents/028 (red tests, 21 of 29 failing on 855b689)
- agents/029 (the design)
- agents/030 (the fix)

**Review the working-tree diff against 855b689** (fingerprint e1887a76…):
- `apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/planner/WindowGestureGuard.kt` (new)
- `apps/mobile/composeApp/src/androidMain/kotlin/app/dayflow/planner/WindowGestureGuard.android.kt` (new)
- `PlannerGestures.kt`, `WeekPickerDialog.kt`, `WeekChooserSheet.kt` and `DateCalendar.kt`
- the new device tests: `androidDeviceTest/.../PickerWindowGuardAcceptanceTest.kt`, and the `WindowTouch` and `screenBounds` additions in `GestureSupport.kt`

The test writer is concurrently adding a few resting-finger tests to that file and running the green suites on API 36 and API 26. I will send you those results for closure. Do not run anything yourself.

**Check against the owner's acceptance:**
- **Cancel point and swallowing.** A second finger anywhere in the picker window, before or after the claim, including the strip, top inset, backdrop, handle and content, cancels at once and clears the cue. Both fingers are then ignored until they lift. In either release order the picker stays open with the same period and selection, and the next one-finger swipe works.
- **Preserved.** A one-finger backdrop dismissal, handle behaviour, Android Back, and the main-window F001 behaviour.

**Specifically examine:**
- **The `Window.Callback` wrapper's event state machine:**
  - `ACTION_CANCEL` synthesis;
  - the swallowing end conditions;
  - a new `ACTION_DOWN` while swallowing;
  - events with `pointerCount > 1` after delivery;
  - the refused-start flag's lifetime;
  - what happens to `ACTION_HOVER` and other non-touch events, and to mouse or stylus input.
- **Correctness of finding the window** through `LocalView.parent as DialogWindowProvider`, for ModalBottomSheet (Material3 1.5) and the Compose Dialog behind DatePickerDialog, on API 26 and 36. Also: what happens on recomposition and when `view` changes.
- **Dispose and restore of the callback,** and interaction with other code that wraps the same callback, such as Compose's own dialog or the activity.
- **Whether the date dialog's touch-modal outside touches really reach `Window.Callback.dispatchTouchEvent`** (versus `Dialog.onTouchEvent`), using the sources in the Gradle cache or the scratchpad `m3all` copy.
- **Thread and state safety** of the guard fields touched from the window callback and from Compose pointer input.
- **Accessibility:** TalkBack touch exploration sends hover events and double-tap synthesis. Make sure nothing is broken.
- **Whether the tests really exercise the real window path** and could fail without the hook. Look for assertions that cannot fail.
- **KDoc and comments** match the code, and `checkSharedSources` constraints hold.

Return prioritised findings (Blocker, Major, Minor or Nit), each with file:line, evidence and a suggested fix. Give a verdict per acceptance point.
