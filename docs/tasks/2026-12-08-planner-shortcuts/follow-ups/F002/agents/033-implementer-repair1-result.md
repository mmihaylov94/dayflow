Repair round 1 is done. In a picker window, any second finger now cancels the whole window gesture, wherever either finger is and whether or not a swipe has started. One-finger input still passes straight through. Host tests, `checkSharedSources` and `assembleDebug` all pass; I ran no device tests.

**How the hook now handles events** (`GuardedWindowCallback.dispatchTouchEvent`):
- **After dispose with another wrapper on top:** everything passes through.
- **Swallowing** (set by a cancel): every touch event is dropped. Swallowing ends at the final `ACTION_UP` or a system `ACTION_CANCEL`. A new `ACTION_DOWN` also ends it, as a safety net in case a gesture's end was never delivered; that down is then handled normally.
- **`ACTION_POINTER_DOWN`** (a second finger): not delivered. The hook calls `guard.cancelFromWindow()`, which clears any swipe tint or offset at once and does nothing if no swipe is running. It then sends one `ACTION_CANCEL` copy to the original callback and starts swallowing. That cancels every Compose gesture in the window: no step, no tap, no backdrop or outside-box dismiss.
- **Every other event**: delivered untouched. This covers a backdrop tap that dismisses, the handle's drag and tap, and Back, which never goes through touch dispatch.
- This also fixes Minor 3. A finger resting outside the date box followed by a second finger is cancelled, so the dialog stays open in either release order.

**What I removed and why**
- **The after-delivery check:** with a cancel on any second finger, a swipe can no longer start in a picker window while another finger is down, so the check is unreachable.
- **`noteRefusedStart`, `takeRefusedStart` and the refused-start field:** only the hook read them. The main window keeps F001's rule that a swipe doesn't start when another finger is already down, through the unchanged checks in `begin()` and `beginShortcut`.
- **`isTracking`:** nothing reads it any more.
- **Kept:** `cancelFromWindow()`, which the hook still uses. The main window still has no hook.

**KDoc and comments**
- `PlannerGestures.kt`:
  - The `periodSwipe` second-pointer bullet now separates the main window ("does not start a swipe") from picker windows (any second finger cancels the whole gesture).
  - The guard KDoc says the hook cancels before Compose sees the second finger and calls `cancelFromWindow`.
  - The tooltip note now applies only to Compose test injection.
  - "Other two-finger use is unaffected" is replaced by the actual rule: picker windows cancel on any second finger, and the main window keeps F001 behaviour.
- `WindowGestureGuard.android.kt`: the date dialog window is full width, only as tall as its box, and touch-modal, so touches above and below it reach it. I added the Nit 8 note that `swallowing` is not tracked per input device: an interleaved `ACTION_DOWN` from a stylus could end it early, which is low risk because Compose cancels on a device change.
- `WindowGestureGuard.kt`: rewritten for the new rule.

**Checks** (from `apps/mobile`): `./gradlew.bat :composeApp:testAndroidHostTest :composeApp:checkSharedSources :androidApp:assembleDebug` succeeded. Host tests: 111 suites, 1823 tests, 0 failures, 0 skipped.

**Risk**
- Any two-finger use inside a picker window is now cancelled, which is the intended rule. Nothing in those windows uses two fingers.
- This change has not been run on a device. The D031 green run was on the earlier logic, so the test writer's next run is the first device check of it.

Files changed:
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidMain\kotlin\app\dayflow\planner\WindowGestureGuard.android.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WindowGestureGuard.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\PlannerGestures.kt

`WeekPickerDialog.kt`, `WeekChooserSheet.kt` and `DateCalendar.kt` did not need changes; their comments are still accurate. Nothing is committed.
