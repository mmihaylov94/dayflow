package app.dayflow.data

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.updateAndGet

/**
 * The process-wide data generation (v2 section 5, D-147): one per `DayflowStorage`, shared by every repository write
 * helper and the backup store. It advances once per committed restore and never on a rollback.
 */
class DataEpochCounter internal constructor() {
    private val current = MutableStateFlow(0L)

    /** The current epoch; observers adopt a restore when it grows. */
    val value: StateFlow<Long> get() = current

    /** Called only by `RoomBackupStore.replaceAll` after its transaction committed, still holding the writer. */
    internal fun advance(): Long = current.updateAndGet { it + 1 }
}

/**
 * The epoch a write was started under. Added only to leaf write launches (for example
 * `viewModelScope.launch(DataEpoch(viewEpoch)) { … }`), never around a flow collection.
 */
class DataEpoch(val value: Long) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<DataEpoch>
}

/**
 * A write started before a restore reached the database after it, and wrote nothing. A [CancellationException]
 * subclass, so the ViewModels' existing `catch (e: CancellationException) { throw e }` paths end the launch silently;
 * safe because only epoch-tagged leaf launches can receive it (untagged writes are never superseded).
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
    if (tagged.value != now) throw DataSupersededException(tagged.value, now)
}
