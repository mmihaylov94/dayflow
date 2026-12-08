The F002 window hook is in: each picker window (the week picker sheet, the compact chooser sheet and the date dialog) now cancels a swipe when a second finger lands anywhere in that window, not only on the guarded parts. `checkSharedSources`, `compileAndroidMain` and the host tests pass. I ran no device tests, so whether this turns `PickerWindowGuardAcceptanceTest` green is not checked yet.

**How it works**
- A new Android-side piece wraps the touch handling of the dialog window it is placed in.
- With one finger, every touch passes through untouched, so a backdrop tap still dismisses, the sheet still drags and a handle tap behaves as before.
- When a second finger goes down during a swipe, the window cancels the whole gesture. It drops every further touch from either finger until all fingers lift.
- It also cancels when a swipe starts while another finger is already resting somewhere in the window.
- Back and key events are untouched. The main window gets no hook, and the existing in-window Compose guards are kept as you decided.

**The wrapper logic** (`dispatchTouchEvent` in `GuardedWindowCallback`, which delegates every other method to the original callback):
```kotlin
if (swallowing) {
    if (action != ACTION_DOWN) {
        if (action == ACTION_UP || action == ACTION_CANCEL) swallowing = false
        return true                                  // drop the rest of a cancelled gesture
    }
    swallowing = false                               // a new gesture always starts fresh
}
if (action == ACTION_POINTER_DOWN && guard.isTracking) { cancelWindowGesture(event); return true }
val handled = original.dispatchTouchEvent(event)
val refused = guard.takeRefusedStart()
val ended = action == ACTION_UP || action == ACTION_CANCEL
if (!ended && event.pointerCount > 1 && (guard.isTracking || refused)) { cancelWindowGesture(event); return true }
return handled
```
`cancelWindowGesture` first calls `guard.cancelFromWindow()`, which runs each swipe's cancel callback and clears the tint immediately. It then sends one `ACTION_CANCEL` copy of the event to the original callback and starts swallowing.

The Compose cancel then ends every gesture in the window:
- the swipe gets a cancelled release, so it does not step;
- taps, the handle and the backdrop's dismiss all cancel;
- the guard's tracked state empties, so nothing stale is left.

**One addition beyond the design.** If finger 1 is resting on the drag handle itself, which has its own Compose guard, the swipe never starts. So `isTracking` alone would not catch it, and the handle's tap could still fire on release. The guard now records a refused start (`noteRefusedStart` / `takeRefusedStart`), and the wrapper treats that like tracking. The flag clears when it is read and when no finger is pressed. A finger resting on the backdrop or the strip is caught by the "after delivery" check, as planned.

**Files changed**
- `WindowGestureGuard.kt` (new): `@Composable internal expect fun InstallWindowGestureGuard(guard: ShortcutGestureGuard)`. Its KDoc is worded so it doesn't trip `checkSharedSources`.
- `WindowGestureGuard.android.kt` (new): finds the window through `(LocalView.current.parent as? DialogWindowProvider)?.window` and installs the wrapper in a `DisposableEffect`.
  - On dispose it restores the original callback if ours is still on top, otherwise it switches ours to pass-through so a chain isn't broken.
  - If the window isn't found it does nothing.
  - `onProvideKeyboardShortcuts` and `onPointerCaptureChanged` are forwarded explicitly.
- `PlannerGestures.kt`: `isTracking`, `cancelFromWindow()`, the refused-start flag and KDoc updates. The KDoc now says that in picker windows real input is covered by the window hook. The Compose guard nodes (`GuardedDragHandle`, the inset split, the content column, the date box) remain for Compose test injection and as a fallback. The old "Not covered" list is replaced.
- `WeekPickerDialog.kt`, `WeekChooserSheet.kt`, `DateCalendar.kt`: one `InstallWindowGestureGuard(gestureGuard)` call as the first line of the sheet or dialog content, plus comment updates.

**Checks** (from `apps/mobile`)
- `./gradlew.bat :composeApp:checkSharedSources :composeApp:compileAndroidMain :composeApp:testAndroidHostTest` succeeded.
- Host tests: 111 suites, 1823 tests, 0 failures, 0 skipped.
- A forced recompile showed no warnings in the new or changed files.

**Unresolved**
- Nothing in the code. Whether the 21 matrix tests turn green on API 26 and 36 depends on the test writer's run.

Files:
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WindowGestureGuard.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidMain\kotlin\app\dayflow\planner\WindowGestureGuard.android.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\PlannerGestures.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeekPickerDialog.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeekChooserSheet.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\DateCalendar.kt

Nothing is committed.
