package app.dayflow.data

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The process-wide data generation (v2 section 5, D-147): one per `DayflowStorage`, shared by every repository write
 * helper and the backup store. It advances once per committed whole-data replace (a restore, a synchronization bootstrap or
 * resynchronization, the removal of an account's data) and never on a rollback. It also remembers which replacements brought
 * the same account's data again, so that an open screen goes on ([keepsDataSince]), and knows the writes that the screens
 * have started and not finished ([launchWrite]).
 */
class DataEpochCounter internal constructor() {
    private val current = MutableStateFlow(0L)
    private val lastOther = MutableStateFlow(0L)
    private val writes = MutableStateFlow(emptySet<Job>())

    /** The current epoch; observers adopt a replacement when it grows. [keepsDataSince] tells what kind it was. */
    val value: StateFlow<Long> = EpochFlow(current, lastOther, writes, ::onRefused)

    /** The last epoch that reported what it refused, and how many writes that were. */
    private val lastReporting = MutableStateFlow(0L)
    private val refused = MutableStateFlow(0)

    /** The writes that a restore into the account, or account data in place of this device's, has refused in this process. What they would have changed is not stored. */
    internal val refusedWrites: StateFlow<Int> = refused.asStateFlow()

    /**
     * Runs a [replacement] whose refused writes are worth a word to the user. When it did not happen, the next one is another,
     * and only that one says what is worth a word.
     */
    internal suspend fun <T> reportingRefused(replacement: suspend () -> T): T {
        val before = lastReporting.value
        lastReporting.value = current.value + 1
        try {
            return replacement()
        } finally {
            if (current.value < lastReporting.value) lastReporting.value = before
        }
    }

    /** A write that began under epoch [started] was refused. */
    internal fun onRefused(started: Long) {
        if (started < lastReporting.value) refused.update { it + 1 }
    }

    /** A write of a screen is still on its way, for example a draft that is saved a moment after the last letter. */
    internal val hasOpenWrites: Boolean get() = writes.value.isNotEmpty()

    /**
     * Lets the writes that are on their way end, for at most [limit]. False: some have not. Never from inside a transaction,
     * which they may need.
     */
    internal suspend fun awaitWrites(limit: Duration): Boolean = withTimeoutOrNull(limit) { awaitWrites() } != null

    internal suspend fun awaitWrites() {
        writes.first { it.isEmpty() }
    }

    /**
     * Called only after a transaction that replaced the data committed, still holding the writer, so never twice at once.
     * [keepsViews]: the same account's data came again, and what the user is doing is still about it.
     */
    internal fun advance(keepsViews: Boolean = false): Long {
        val next = current.value + 1
        // First, so whoever sees the new epoch also sees its kind.
        if (!keepsViews) lastOther.value = next
        current.value = next
        return next
    }
}

/** The epoch, with the last one that brought other data: a backup, an account's first download or an emptied planner. */
@OptIn(ExperimentalForInheritanceCoroutinesApi::class)
private class EpochFlow(
    current: StateFlow<Long>,
    val lastOther: StateFlow<Long>,
    val writes: MutableStateFlow<Set<Job>>,
    val onRefused: (started: Long) -> Unit,
) : StateFlow<Long> by current

/**
 * Whether every replacement after [epoch] brought the same account's data again (a reset or a repair). False for a flow that
 * does not come from a [DataEpochCounter]: other data is the assumption that never mixes two planners.
 */
internal fun StateFlow<Long>.keepsDataSince(epoch: Long): Boolean = this is EpochFlow && lastOther.value <= epoch

/** What the user did under epoch [epoch] came too late to be written at all, which counts as a write that was refused. */
internal fun StateFlow<Long>.refuse(epoch: Long) {
    (this as? EpochFlow)?.onRefused?.invoke(epoch)
}

/**
 * Launches a write of a screen that shows the data of epoch [epoch] of [epochs]. Once other data is there it writes nothing
 * ([DataEpoch]), and until it ends, whoever is about to remove the data knows of it. Null [epochs]: a screen without a
 * storage of its own, as in tests. Only for writes that end by themselves, never for a flow collection.
 */
internal fun CoroutineScope.launchWrite(epochs: StateFlow<Long>?, epoch: Long, block: suspend CoroutineScope.() -> Unit): Job {
    if (epochs == null) return launch(block = block)
    val job = launch(DataEpoch(epoch), CoroutineStart.LAZY, block)
    if (epochs is EpochFlow) {
        // Before it starts, so no moment is left in which nobody knows of it.
        epochs.writes.update { it + job }
        job.invokeOnCompletion { epochs.writes.update { open -> open - job } }
    }
    job.start()
    return job
}

/** The epoch a write was started under. Added only to leaf writes ([launchWrite]), never around a flow collection. */
class DataEpoch(val value: Long) : AbstractCoroutineContextElement(Key) {
    /** The transactions of this launch that passed the check. Its writes run one after another, so nothing else counts here. */
    internal var passed = 0L

    companion object Key : CoroutineContext.Key<DataEpoch>
}

/**
 * A write started before a restore or another whole-data replace reached the database after it, and wrote nothing. A
 * [CancellationException] subclass, so the ViewModels' existing `catch (e: CancellationException) { throw e }` paths end the
 * launch silently; safe because only epoch-tagged leaf launches can receive it (untagged writes are never superseded).
 * After a replacement that keeps the data, [repeatingOnReset] catches it first.
 */
class DataSupersededException(val startedUnder: Long, val current: Long) :
    CancellationException("Write started under data epoch $startedUnder superseded by restore epoch $current")

/**
 * The first statement inside every repository write helper's immediate transaction: a write tagged with a
 * [DataEpoch] other than the current one throws [DataSupersededException] before it writes; an untagged write always
 * proceeds.
 */
internal suspend fun DataEpochCounter.requireCurrent() {
    val tagged = currentCoroutineContext()[DataEpoch] ?: return
    val now = value.value
    if (tagged.value != now) {
        onRefused(tagged.value)
        throw DataSupersededException(tagged.value, now)
    }
    tagged.passed++
}

/**
 * A write that a reset or repair of the same account refused was not repeated, or not with success. An ordinary failure, not a
 * cancellation, so the user reads that the change was not saved. Without content.
 */
internal class WriteInterruptedException : Exception("The data was replaced during the write")

/**
 * Runs [write], one repository operation, from a launch tagged with the epoch of the screen; this is that epoch's flow, null
 * without one. When a reset or repair of the same account refused it, it runs once more under the new epoch: a refused
 * operation wrote nothing, and the repeat reads the rows as they are now. An operation of several transactions that was
 * refused after its first ones is never repeated, because its beginning is already stored. That, a second refusal and a repeat
 * that no longer fits the rows are a [WriteInterruptedException]. After other data came in, the refusal stays a silent end.
 */
internal suspend fun <R> StateFlow<Long>?.repeatingOnReset(write: suspend () -> R): R {
    val started = currentCoroutineContext()[DataEpoch]
    if (this == null || started == null) return write()
    val before = started.passed
    val refused = try {
        return write()
    } catch (e: DataSupersededException) {
        e
    }
    if (!keepsDataSince(started.value)) throw refused
    if (started.passed != before) throw WriteInterruptedException()
    return try {
        withContext(DataEpoch(refused.current)) { write() }
    } catch (e: DataSupersededException) {
        throw if (keepsDataSince(started.value)) WriteInterruptedException() else e
    } catch (e: IllegalArgumentException) {
        // For example a place in a list that is shorter now. The screens pass over this exception in silence.
        throw WriteInterruptedException()
    }
}
