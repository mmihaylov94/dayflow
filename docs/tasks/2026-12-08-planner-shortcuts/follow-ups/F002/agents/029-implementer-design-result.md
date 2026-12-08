F002 design, read-only: I have not edited any file. The design is one Android-only hook per picker window that wraps the dialog window's `Window.Callback`. It reads one value from the existing guard, and when it cancels, Compose's own cancel path does the rest. Two points still need the red tests to confirm (listed under Uncertain).

**1. Finding the window root (API 26 and 36)**
- Material3 1.5.0 `ModalBottomSheetDialog` is a `ComponentDialog`. Its content view, `ModalBottomSheetDialogLayout`, is an `AbstractComposeView` that implements `DialogWindowProvider`. The Compose `Dialog` behind `DatePickerDialog` has the same structure with `DialogLayout`.
- Inside either window's content, `LocalView.current` is that window's Compose view, and its parent is the layout. So `(LocalView.current.parent as? DialogWindowProvider)?.window` gives the picker's `Window`.
- This uses only the view hierarchy, with no API-level differences. If the cast fails, for example after a future Material3 change, the hook does nothing and we are back to F001 behaviour.
- A dialog's `window.callback` is the dialog itself. `DecorView.dispatchTouchEvent` hands every touch to the window callback first, so a wrapper there sees the whole touch stream of that window.

**2. Swallowing the rest of the gesture**
- `ShortcutGestureGuard` gets one read-only property, `isTracking` (a shortcut is in progress). The hook reads only this; it never adds pointers to the guard.
- The wrapper's `dispatchTouchEvent` works like this:
  - **While swallowing:** return true for every event and drop it. Swallowing ends at the final `ACTION_UP` or `ACTION_CANCEL`.
  - **`ACTION_POINTER_DOWN` while tracking:** don't deliver it. Deliver one synthesized `ACTION_CANCEL` to the original callback, then start swallowing.
  - **Otherwise:** pass the event through. If afterwards `isTracking` is true and more than one pointer is down, cancel and swallow in the same way. This catches a swipe that starts while another finger is already resting on the backdrop or strip.
- With one finger, everything passes untouched. That keeps the backdrop tap, the sheet drag, the handle tap and edge-zone drags as they are. Key events and Back are just forwarded.
- What the synthesized cancel does:
  - Compose sends consumed ups to every node. The detectors already treat a consumed up as cancelled, so there is no step, and their `finally` blocks clear the tint immediately, inside the same dispatch.
  - Clickables, the Material3 scrim and the handle all cancel.
  - The guard's per-node pressed sets empty out, so no stale state is left.
- Neither finger's release is delivered, so the picker stays open with the same month, week and selection. The next `ACTION_DOWN` starts fresh, so the next one-finger swipe works.

**3. Is the backdrop inside the window?**
- **Sheets:** yes. The window is full screen, and the scrim, strip, top inset, handle and content are all inside it.
- **Date dialog:** no. `DatePickerDialog` uses `usePlatformDefaultWidth = false`, so its window is full width but only as tall as its content; the dimming above and below is outside the window.
  - Because the dialog window is touch-modal, Android still sends touches outside it to that window, which is also how `DialogWrapper.onTouchEvent` detects outside taps. So the callback sees them.
  - The reproduction fits this: in D1/D2 the second finger neither dismissed the dialog nor reached the planner behind it.
  - This needs confirming on API 26 and 36 by the test writer's `UiAutomation` injection.

**4. Lifecycle and nesting**
- The wrapper is installed in a `DisposableEffect` inside each window's content. On dispose:
  - if `window.callback` is still our wrapper, restore the original callback;
  - if something has wrapped on top of it, switch ours to plain pass-through instead, so a chain is never broken.
- Disposal happens after `dialog.dismiss()`, which is harmless.
- Nesting does occur: `MoveChooser` can open `DueDatePickerDialog` over the chooser sheet. Each is a separate `Window` with its own wrapper and its own guard. While the touch-modal date dialog is on top, the sheet's window gets no touches. So nothing nests on one window.

**5. What becomes redundant**
- **Keep the content-column and date-dialog-box Compose guards.** Compose test injection (`performTouchInput`) calls the Compose view's `dispatchTouchEvent` directly and bypasses `Window.Callback` (checked in the cached ui-test 1.7.0 sources). So `GestureGuardAcceptanceTest` depends on them. They are cheap, and they never double-count, because with real input the hook stops the second pointer before Compose sees it.
- **The App-root guard is unchanged**, and the main window gets no hook. F001 behaviour stays as it is.
- **`GuardedDragHandle` and the `sheetTopInsets`/`sheetBottomInsets` split become redundant**, since the hook covers the handle and the strip. Removing them is low-risk: the layout reverts to Material3's defaults with identical pixels, and no test targets the handle. It is still extra churn that would need the sheet tests re-run, so I recommend keeping them in this change and removing them later if wanted. If kept, their KDoc should say real input is covered by the window hook.

**6. Files I would change**
- New `commonMain/kotlin/app/dayflow/planner/WindowGestureGuard.kt`: `@Composable internal expect fun InstallWindowGestureGuard(guard: ShortcutGestureGuard)`. The KDoc must not contain text that looks like an `android.xxx` package name, because `checkSharedSources` matches that pattern even in comments.
- New `androidMain/kotlin/app/dayflow/planner/WindowGestureGuard.android.kt`: the actual function plus a private `GuardedWindowCallback(original, guard) : Window.Callback by original`. It explicitly forwards `onPointerCaptureChanged` and `onProvideKeyboardShortcuts`; minSdk is 26, so both can be called directly.
- `PlannerGestures.kt`: add `isTracking` and update the KDoc. The "Not covered" list shrinks to the main window's edge cases.
- `WeekPickerDialog.kt` and `WeekChooserSheet.kt`: one call inside the `ModalBottomSheet` content lambda, plus the comment updates.
- `DateCalendar.kt`: one call inside the `DatePickerDialog` content lambda.

**Uncertain**
- That the date dialog window receives touches outside its bounds on API 26 and 36.
- Whether Kotlin `by` delegation forwards Java default methods. The explicit overrides make this moot.

I'm waiting for "go".
