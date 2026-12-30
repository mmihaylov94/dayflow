package app.dayflow.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/** The writes that whoever is about to remove the data has to know of (F001-2). */
@OptIn(ExperimentalCoroutinesApi::class)
class OpenWritesTest {
    private val counter = DataEpochCounter()

    @Test
    fun aWriteIsKnownFromItsLaunchToItsEnd() = runTest {
        val gate = CompletableDeferred<Unit>()
        var tag: Long? = null
        backgroundScope.launchWrite(counter.value, 3) {
            tag = currentCoroutineContext()[DataEpoch]?.value
            gate.await()
        }
        assertTrue(counter.hasOpenWrites, "it has not run yet")
        runCurrent()
        assertEquals(3, tag)
        assertTrue(counter.hasOpenWrites)
        gate.complete(Unit)
        runCurrent()
        assertFalse(counter.hasOpenWrites)
    }

    @Test
    fun aCancelledOrFailedWriteIsOver() = runTest {
        val screen = CoroutineScope(backgroundScope.coroutineContext + SupervisorJob() + CoroutineExceptionHandler { _, _ -> })
        screen.launchWrite(counter.value, 0) { throw IllegalStateException("disk full") }
        screen.launchWrite(counter.value, 0) { awaitCancellation() }.cancel()
        val running = screen.launchWrite(counter.value, 0) { awaitCancellation() }
        runCurrent()
        assertTrue(counter.hasOpenWrites)
        running.cancel()
        runCurrent()
        assertFalse(counter.hasOpenWrites)
        // A screen that is gone starts nothing.
        screen.coroutineContext[Job]?.cancel()
        screen.launchWrite(counter.value, 0) { awaitCancellation() }
        assertFalse(counter.hasOpenWrites)
    }

    @Test
    fun waitingEndsWithTheLastWriteAlsoOneThatBeganMeanwhile() = runTest {
        backgroundScope.launchWrite(counter.value, 0) { delay(1.seconds) }
        backgroundScope.launch {
            delay(500)
            backgroundScope.launchWrite(counter.value, 0) { delay(2.seconds) }
        }
        counter.awaitWrites(5.seconds)
        assertEquals(2_500, currentTime)
        assertFalse(counter.hasOpenWrites)
        counter.awaitWrites(5.seconds)
        assertEquals(2_500, currentTime, "there is nothing to wait for")
    }

    @Test
    fun aWriteThatNeverEndsIsNotWaitedForForEver() = runTest {
        backgroundScope.launchWrite(counter.value, 0) { awaitCancellation() }
        counter.awaitWrites(5.seconds)
        assertEquals(5_000, currentTime)
        assertTrue(counter.hasOpenWrites, "whoever waited has to look")
    }

    /** As in tests of a screen: nothing knows of its writes, and they run as before. */
    @Test
    fun withoutACounterAWriteOnlyRuns() = runTest {
        var tags = emptyList<Long?>()
        for (epochs in listOf(null, MutableStateFlow(4L))) {
            backgroundScope.launchWrite(epochs, 4) { tags = tags + currentCoroutineContext()[DataEpoch]?.value }
        }
        runCurrent()
        assertNull(tags.first())
        assertEquals(4, tags.last())
    }
}
