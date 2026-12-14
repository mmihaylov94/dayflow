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
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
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
 * A draft store whose first [load] reads, reports what it read ([firstRead]) and then holds its result until [resume]:
 * the planner's start-up read is suspended across whatever the test does meanwhile (a restore). Every [clear] records
 * the [DataEpoch] it was launched with ([clearEpochs], null when untagged) and completes [clearFinished] when it ends,
 * written or superseded. Each [save] that was written adds its title to [savedTitles].
 */
internal class PausingDraftStore(private val inner: EditorDraftStore) : EditorDraftStore by inner {
    val firstRead = CompletableDeferred<EditorDraft?>()
    val resume = CompletableDeferred<Unit>()
    val loads = AtomicInteger()
    val clearEpochs: MutableList<Long?> = java.util.Collections.synchronizedList(mutableListOf())
    val clearFinished = CompletableDeferred<Unit>()
    val savedTitles = MutableStateFlow<List<String>>(emptyList())

    override suspend fun load(): EditorDraft? {
        val draft = inner.load()
        if (loads.incrementAndGet() == 1) {
            firstRead.complete(draft)
            resume.await()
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
