package app.dayflow.backup

import app.dayflow.data.DataEpoch
import app.dayflow.data.EditorDraft
import app.dayflow.data.EditorDraftStore
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * Holds a restore inside its transaction, with the writer connection held, after every row is inserted and counted
 * ([RestorePhase.VERIFIED]): [holding] completes there and the restore waits for [release]. With [rollBack] it then
 * throws, so the transaction rolls back.
 */
internal class RestoreGate(private val rollBack: Boolean = false) {
    val holding = CompletableDeferred<Unit>()
    val release = CompletableDeferred<Unit>()

    val injector = RestoreFaultInjector { phase, _ ->
        if (phase == RestorePhase.VERIFIED) {
            holding.complete(Unit)
            release.await()
            if (rollBack) error("injected rollback")
        }
    }
}

/**
 * Runs [block] on a real dispatcher with a real-time [timeout]. Inside `runTest` a plain `withTimeout` uses virtual
 * time, which the test scheduler skips while the test waits for Room's own threads.
 */
internal suspend fun <T> realTime(timeout: Duration = 20.seconds, block: suspend CoroutineScope.() -> T): T =
    withContext(Dispatchers.Default) { withTimeout(timeout, block) }

/**
 * A draft store whose first [heldLoads] loads each read, report what they read ([readOf], with the reading coroutine's
 * job, [jobOf]) and then hold their result until released ([resumeOf]): the planner's start-up read (load 0) and, with
 * two held loads, Done's reload (load 1) are suspended across whatever the test does meanwhile. [firstRead] and
 * [resume] are load 0's. Every [clear] records
 * the [DataEpoch] it was launched with ([clearEpochs], null when untagged) and completes [clearFinished] when it ends,
 * written or superseded. Each [save] that was written adds its title to [savedTitles].
 */
internal class PausingDraftStore(
    private val inner: EditorDraftStore,
    heldLoads: Int = 1,
) : EditorDraftStore by inner {
    private class HeldLoad {
        val read = CompletableDeferred<EditorDraft?>()
        val job = CompletableDeferred<Job>()
        val resume = CompletableDeferred<Unit>()
    }

    private val held = List(heldLoads) { HeldLoad() }
    val firstRead: CompletableDeferred<EditorDraft?> get() = held[0].read
    val resume: CompletableDeferred<Unit> get() = held[0].resume
    val loads = AtomicInteger()

    /** What held load [n] (0-based) read. */
    fun readOf(n: Int): CompletableDeferred<EditorDraft?> = held[n].read

    /** The coroutine job that made held load [n]: it ends when that planner read has ended. */
    fun jobOf(n: Int): CompletableDeferred<Job> = held[n].job

    /** Releases held load [n]. */
    fun resumeOf(n: Int): CompletableDeferred<Unit> = held[n].resume
    val clearEpochs: MutableList<Long?> = java.util.Collections.synchronizedList(mutableListOf())
    val clearFinished = CompletableDeferred<Unit>()
    val savedTitles = MutableStateFlow<List<String>>(emptyList())

    override suspend fun load(): EditorDraft? {
        val draft = inner.load()
        held.getOrNull(loads.getAndIncrement())?.let { load ->
            load.job.complete(currentCoroutineContext().job)
            load.read.complete(draft)
            load.resume.await()
        }
        return draft
    }

    override suspend fun save(draft: EditorDraft) {
        inner.save(draft)
        savedTitles.update { it + draft.title }
    }

    override suspend fun clear() {
        clearEpochs += currentCoroutineContext()[DataEpoch]?.value
        try {
            inner.clear()
        } finally {
            clearFinished.complete(Unit)
        }
    }
}
