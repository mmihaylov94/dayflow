package app.dayflow.planner

import android.view.KeyboardShortcutGroup
import android.view.Menu
import android.view.MotionEvent
import android.view.Window
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider

/**
 * Wraps the touch dispatch of the dialog window this is composed in. Material3's modal sheet and Compose's dialog both
 * put their content in a view that is a [DialogWindowProvider], the parent of this composition's view. A sheet's
 * window fills the screen (backdrop, strip and insets included). The date dialog's window is full width and only as
 * tall as its box, but it is touch-modal, so touches above and below it are delivered to it as well.
 */
@Composable
internal actual fun InstallWindowGestureGuard(guard: ShortcutGestureGuard) {
    val view = LocalView.current
    DisposableEffect(view, guard) {
        val window = (view.parent as? DialogWindowProvider)?.window
        val original = window?.callback
        if (window == null || original == null) return@DisposableEffect onDispose {}
        val wrapper = GuardedWindowCallback(original, guard)
        window.callback = wrapper
        onDispose {
            // Restore only if nothing wrapped the callback after us; otherwise pass through, keeping the chain intact.
            if (window.callback === wrapper) window.callback = original else wrapper.active = false
        }
    }
}

/**
 * The window callback wrapper: every call goes to [original]; touch dispatch is filtered. The picker-window rule is
 * that a second finger, anywhere in the window and whether or not a swipe is pending or active, cancels the window's
 * whole gesture.
 *
 * - While swallowing (after a cancel), every touch event is dropped until the last finger lifts (`ACTION_UP`) or the
 *   system cancels; a new `ACTION_DOWN` also ends it, in case the end of a gesture was never delivered.
 * - `ACTION_POINTER_DOWN` (a second finger) is not delivered: the window cancels instead.
 * - Every other event (all one-finger input: a backdrop tap, the handle's drag and tap) is delivered untouched.
 * - Cancelling clears any swipe's cue at once ([ShortcutGestureGuard.cancelFromWindow]), then delivers one
 *   `ACTION_CANCEL` to [original], so Compose cancels every gesture in the window (a swipe ends without a step; taps,
 *   the handle and the backdrop's or the dialog's outside dismiss do not fire), and starts swallowing.
 */
private class GuardedWindowCallback(
    private val original: Window.Callback,
    private val guard: ShortcutGestureGuard,
) : Window.Callback by original {
    /** False once disposed while another wrapper sits on top of this one: then everything passes through. */
    var active = true

    // Not tracked per input device: an interleaved `ACTION_DOWN` from another device (a stylus, say) ends swallowing
    // early. Low risk, as Compose itself cancels the gesture when the input device changes.
    private var swallowing = false

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (!active) return original.dispatchTouchEvent(event)
        val action = event.actionMasked
        if (swallowing) {
            if (action != MotionEvent.ACTION_DOWN) {
                if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) swallowing = false
                return true
            }
            swallowing = false
        }
        if (action == MotionEvent.ACTION_POINTER_DOWN) {
            cancelWindowGesture(event)
            return true
        }
        return original.dispatchTouchEvent(event)
    }

    private fun cancelWindowGesture(event: MotionEvent) {
        guard.cancelFromWindow()
        val cancel = MotionEvent.obtain(event)
        cancel.action = MotionEvent.ACTION_CANCEL
        try {
            original.dispatchTouchEvent(cancel)
        } finally {
            cancel.recycle()
        }
        swallowing = true
    }

    // Java default methods of the callback interface, forwarded explicitly (minSdk 26 has both).
    override fun onProvideKeyboardShortcuts(data: MutableList<KeyboardShortcutGroup>?, menu: Menu?, deviceId: Int) {
        original.onProvideKeyboardShortcuts(data, menu, deviceId)
    }

    override fun onPointerCaptureChanged(hasCapture: Boolean) {
        original.onPointerCaptureChanged(hasCapture)
    }
}
