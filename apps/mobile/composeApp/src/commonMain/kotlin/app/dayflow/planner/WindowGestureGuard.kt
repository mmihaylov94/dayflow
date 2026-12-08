package app.dayflow.planner

import androidx.compose.runtime.Composable

/**
 * Guards the whole picker window that this is composed in (a week picker or chooser sheet, or the date calendar
 * dialog) against a second finger (F002, AC-TF63). Call it inside the window's content, with the window's
 * [ShortcutGestureGuard].
 *
 * The platform watches the window's whole touch stream, so it also sees fingers that no Compose node in the window
 * covers: the strip beside a sheet's drag handle, a sheet's top inset, a sheet's backdrop and the area around the date
 * dialog. Any second finger, anywhere in the window and whether or not a swipe is pending or active, cancels the
 * window's whole gesture at once: a swipe's cue clears ([ShortcutGestureGuard.cancelFromWindow]), nothing steps, and
 * the rest of the gesture is dropped until every finger has lifted, so no backdrop, handle or control sees a release
 * or tap. One-finger input passes through untouched. Where the window cannot be found, this does nothing and the
 * Compose guards inside the window still apply.
 *
 * Android: wraps the dialog window's callback while composed and restores it when disposed.
 */
@Composable
internal expect fun InstallWindowGestureGuard(guard: ShortcutGestureGuard)
