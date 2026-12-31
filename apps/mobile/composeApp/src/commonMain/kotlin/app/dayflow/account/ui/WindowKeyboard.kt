package app.dayflow.account.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.flow.first

/** The soft keyboard as the window really shows it, which is not always what was asked for last. */
internal interface WindowKeyboard {
    val isWindowFocused: Boolean

    /** It is on its way up or down. */
    val isMoving: Boolean

    /** Asked while it does not move. */
    val isOpen: Boolean
    fun show()

    /** Takes back an earlier request that the window did not follow: while it counts as followed, every later one is ignored. */
    fun forget()
}

@Composable
internal expect fun rememberWindowKeyboard(): WindowKeyboard

/**
 * Gives a field focus with [requestFocus] and opens the keyboard for it, also when the field has focus already and the
 * keyboard was closed by hand, which moves no focus and so asks for nothing by itself.
 *
 * A page that loses its field, or switches it off for a request, hides the keyboard. A show that meets this hide can get
 * lost, and Android 16 then counts the keyboard as shown and ignores every later show. So this waits until the keyboard
 * stands still, and when the window shows none, nothing asked for before counts any more.
 */
internal suspend fun WindowKeyboard.openFor(requestFocus: () -> Unit) {
    snapshotFlow { isWindowFocused }.first { it }
    awaitStill()
    if (!isOpen) {
        forget()
        awaitStill()
    }
    requestFocus()
    show()
}

/**
 * Gives the field focus again on a screen that was made again. The new window gets its keyboard together with its focus,
 * as a platform field does, so this does not wait first; Android 8 ignores what is asked for before.
 */
internal suspend fun WindowKeyboard.returnTo(requestFocus: () -> Unit) {
    withFrameNanos { }
    requestFocus()
    snapshotFlow { isWindowFocused }.first { it }
    show()
}

/** Two frames first: text input sends what it was asked for with the next frame, and the window reports a movement after that. */
private suspend fun WindowKeyboard.awaitStill() {
    withFrameNanos { }
    withFrameNanos { }
    snapshotFlow { isMoving }.first { !it }
}
