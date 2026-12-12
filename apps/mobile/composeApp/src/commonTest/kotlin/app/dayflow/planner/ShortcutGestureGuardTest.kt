package app.dayflow.planner

import androidx.compose.ui.input.pointer.PointerId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame

/**
 * The owner bookkeeping of [ShortcutGestureGuard]: every [ShortcutGestureGuard.begin] hands out its own entry and
 * [ShortcutGestureGuard.end] removes exactly that entry. The pointer-driven cancel and the refusals while another
 * pointer is down need real pointer events and are proved on a device (`GestureGuardAcceptanceTest`).
 */
class ShortcutGestureGuardTest {

    private val pointer = PointerId(1L)

    @Test
    fun beginHandsOutAnOwnerOfItsPointerAndNothingIsCancelled() {
        val guard = ShortcutGestureGuard()

        val owner = guard.begin(pointer) {}

        assertEquals(pointer, assertNotNull(owner).pointer)
        assertFalse(guard.cancelled)
    }

    @Test
    fun twoOwnersOnTheSamePointerAreDistinctEntries() {
        val guard = ShortcutGestureGuard()

        val a = assertNotNull(guard.begin(pointer) {})
        val b = assertNotNull(guard.begin(pointer) {})

        assertNotSame(a, b)
    }

    @Test
    fun endingOneOwnerLeavesTheOtherOnTheSamePointerCancellable() {
        val guard = ShortcutGestureGuard()
        val cancelled = mutableListOf<String>()
        val a = assertNotNull(guard.begin(pointer) { cancelled += "a" })
        assertNotNull(guard.begin(pointer) { cancelled += "b" })

        guard.end(a)
        guard.cancelFromWindow()

        assertEquals(listOf("b"), cancelled)
    }

    @Test
    fun theOwnersAreEndedIndependentlyInEitherOrder() {
        val guard = ShortcutGestureGuard()
        val cancelled = mutableListOf<String>()
        val a = assertNotNull(guard.begin(pointer) { cancelled += "a" })
        val b = assertNotNull(guard.begin(pointer) { cancelled += "b" })

        guard.end(b)
        guard.cancelFromWindow()
        assertEquals(listOf("a"), cancelled)

        guard.end(a)
        guard.cancelFromWindow()
        assertEquals(listOf("a"), cancelled, "nothing is left to cancel")
    }

    @Test
    fun endingTwiceIsANoOpAndDoesNotRemoveAnotherOwner() {
        val guard = ShortcutGestureGuard()
        val cancelled = mutableListOf<String>()
        val a = assertNotNull(guard.begin(pointer) { cancelled += "a" })
        assertNotNull(guard.begin(pointer) { cancelled += "b" })

        guard.end(a)
        guard.end(a)
        guard.cancelFromWindow()

        assertEquals(listOf("b"), cancelled)
    }

    @Test
    fun aWindowCancelRunsEveryOwnerInProgressAndTheOwnerCanStillBeEnded() {
        val guard = ShortcutGestureGuard()
        val cancelled = mutableListOf<String>()
        val a = assertNotNull(guard.begin(pointer) { cancelled += "a" })
        val b = assertNotNull(guard.begin(PointerId(2L)) { cancelled += "b" })

        guard.cancelFromWindow()
        guard.end(a)
        guard.end(b)
        guard.cancelFromWindow()

        assertEquals(listOf("a", "b"), cancelled)
    }
}
