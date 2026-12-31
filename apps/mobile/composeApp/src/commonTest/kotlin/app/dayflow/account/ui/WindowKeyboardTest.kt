package app.dayflow.account.ui

import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

private const val FRAME = 16L

/**
 * When the keyboard is asked for (F001-2), over a window that behaves as Android 16's: what is asked for goes out with the
 * next frame, a show that meets a hide is lost, and a keyboard that counts as shown is not shown again.
 */
class WindowKeyboardTest {
    private object Frames : MonotonicFrameClock {
        override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
            delay(FRAME)
            return onFrame(0)
        }
    }

    private class Window(private val test: TestScope) : WindowKeyboard {
        override var isWindowFocused by mutableStateOf(true)
        override var isMoving by mutableStateOf(false)
        override var isOpen by mutableStateOf(false)

        /** What the app's side of the window believes, which is what decides whether a request goes out. */
        var countsAsShown = false
        val log = mutableListOf<String>()
        private var isAskedFor: Boolean? = null

        override fun show() = ask(true)

        /** What a field does that loses its focus or is switched off. */
        fun hide() = ask(false)

        override fun forget() {
            if (countsAsShown) log += "forget"
            countsAsShown = false
        }

        private fun ask(shown: Boolean) {
            val isFirst = isAskedFor == null
            isAskedFor = shown
            if (isFirst) test.backgroundScope.launch {
                delay(FRAME)
                val last = checkNotNull(isAskedFor)
                isAskedFor = null
                if (last == countsAsShown) return@launch
                countsAsShown = last
                log += if (last) "show" else "hide"
                if (!isMoving) isOpen = last
            }
        }

        fun set(change: Window.() -> Unit) {
            change()
            Snapshot.sendApplyNotifications()
            test.runCurrent()
        }
    }

    private fun TestScope.open(window: Window) = backgroundScope.launch(Frames) { window.openFor { window.log += "focus" } }

    private fun TestScope.passes(millis: Long = 1_000) {
        advanceTimeBy(millis)
        runCurrent()
    }

    @Test
    fun aKeyboardClosedByHandOpensAgainAlthoughTheFieldKeptItsFocus() = runTest {
        val window = Window(this)
        repeat(2) {
            open(window)
            passes()
            assertTrue(window.isOpen)
            window.set { isOpen = false; countsAsShown = false }
        }
        assertEquals(listOf("focus", "show", "focus", "show"), window.log)
    }

    /** The state of the failing device test: every later show is ignored until the lost one is taken back. */
    @Test
    fun aShowThatGotLostIsTakenBackFirst() = runTest {
        val window = Window(this)
        window.countsAsShown = true
        window.show()
        passes()
        assertFalse(window.isOpen)
        open(window)
        passes()
        assertTrue(window.isOpen)
        assertEquals(listOf("forget", "focus", "show"), window.log)
    }

    @Test
    fun aKeyboardOnItsWayDownIsWaitedFor() = runTest {
        val window = Window(this)
        window.set { isOpen = true; countsAsShown = true; isMoving = true; hide() }
        open(window)
        passes(60_000)
        assertEquals(listOf("hide"), window.log, "it depends on the window, not on the time")
        window.set { isMoving = false; isOpen = false }
        passes()
        assertTrue(window.isOpen)
        assertEquals(listOf("hide", "focus", "show"), window.log)
    }

    @Test
    fun anOpenKeyboardStaysOpen() = runTest {
        val window = Window(this)
        window.isOpen = true
        window.countsAsShown = true
        open(window)
        passes()
        assertEquals(listOf("focus"), window.log)
        assertTrue(window.isOpen)
    }

    @Test
    fun aWindowWithoutFocusIsNotAskedForAKeyboard() = runTest {
        val window = Window(this)
        window.isWindowFocused = false
        open(window)
        passes()
        assertEquals(emptyList(), window.log)
        window.set { isWindowFocused = true }
        passes()
        assertEquals(listOf("focus", "show"), window.log)

        val again = Window(this)
        again.isWindowFocused = false
        backgroundScope.launch(Frames) { again.returnTo { again.log += "focus" } }
        passes()
        assertEquals(listOf("focus"), again.log, "a new window gets its field first, and the keyboard with its own focus")
        again.set { isWindowFocused = true }
        passes()
        assertEquals(listOf("focus", "show"), again.log)
    }

    /** The page stops asking when a request starts or the user leaves: the effect it runs in ends. */
    @Test
    fun whoeverStopsWaitingAsksForNothing() = runTest {
        val window = Window(this)
        window.set { isMoving = true }
        val waiting = open(window)
        passes()
        waiting.cancel()
        window.set { isMoving = false }
        passes()
        assertEquals(emptyList(), window.log)
    }
}
