package app.dayflow.sync.push

import app.dayflow.sync.RowKey
import app.dayflow.sync.WireValues
import app.dayflow.sync.wire.PushRequest
import kotlinx.serialization.json.JsonElement

/**
 * [maxChanges] counts wire changes after coalescing, as the server does, not outbox entries. It says where a batch is cut
 * and can be halved after timeouts. A single transaction may exceed it, but not [maxTransactionChanges], the floor that
 * protocol 1 guarantees, unless it is one group, which the server takes alone at any size up to 10,000.
 */
internal data class BatchLimits(
    val maxChanges: Int = 400,
    val maxBodyBytes: Int = 16 * 1024 * 1024,
    val maxTransactionChanges: Int = 400,
)

/**
 * [RETRY_PARKED] sends each parked transaction once more, alone in its batch: one per call, until a call returns
 * [FreezeOutcome.Nothing], which ends the round. Use it after [NORMAL] returned Nothing: a parked transaction never
 * overtakes a change to its rows that is still waiting.
 */
internal enum class FreezeMode { NORMAL, RETRY_PARKED }

/** One operation or group of a frozen batch, with the outbox entries it covers. */
internal data class FrozenChange(val id: String, val isGroup: Boolean, val seqs: List<Long>, val ops: List<FrozenOp>) {
    override fun toString() = "FrozenChange(id=$id, isGroup=$isGroup, ops=${ops.size})"
}

/**
 * [units] is filled for an update, [values] for a create; [baseRevision] is null when the server never confirmed the row.
 * A category delete has its replacement in [values], as on the wire. [shift] is a reminder that moved with the planned day
 * in the `schedule` unit: it is applied only with that unit.
 *
 * A unit can go from a value to the same value. The user undid a change, but the server may have a newer value that the
 * pending change hid. Nothing of the user's is in such a unit: when it conflicts, the server's value stands.
 */
internal data class FrozenOp(
    val opId: String,
    val key: RowKey,
    val kind: String,
    val units: Map<String, UnitChange>,
    val values: WireValues?,
    val base: WireValues?,
    val baseRevision: Long?,
    val shift: UnitChange? = null,
) {
    /** Never the values. */
    override fun toString() = "FrozenOp(opId=$opId, key=$key, kind=$kind, units=${units.keys}, baseRevision=$baseRevision)"
}

/** A merge unit's value before and after the change. */
internal data class UnitChange(val from: JsonElement, val to: JsonElement) {
    /** Never the values. */
    override fun toString() = "UnitChange"
}

/** The one batch that is sent, and sent again unchanged, until it has a definite answer. */
internal class FrozenBatch(
    val request: PushRequest,
    val changes: List<FrozenChange>,
    val changeCount: Int,
    /** It holds one local transaction, so a smaller batch is impossible. */
    val isSingleTransaction: Boolean,
)

internal sealed interface FreezeOutcome {
    class Frozen(val batch: FrozenBatch) : FreezeOutcome

    data object Nothing : FreezeOutcome

    /** A series group waits for a pull. Nothing behind it is sent before it. */
    data object NeedsPull : FreezeOutcome

    /** A transaction that cannot be sent was set aside as entry [conflictId]; call again. */
    data class Parked(val conflictId: String) : FreezeOutcome
}

/** [REBATCH]: the server confirmed it did not commit the batch. [RESET]: a resynchronization replays the changes. */
internal enum class ReleaseReason { REBATCH, RESET }

/** Turns the outbox into batches. At most one batch is frozen at a time. */
internal interface BatchBuilder {
    /** The frozen batch rebuilt from the outbox, byte for byte, or null. */
    suspend fun frozen(): FrozenBatch?

    /** Freezes the next batch, or returns the frozen one. A frozen batch has at least one change. */
    suspend fun freezeNext(limits: BatchLimits, mode: FreezeMode = FreezeMode.NORMAL): FreezeOutcome

    /** Unfreezes the batch; its changes stay pending. */
    suspend fun release(reason: ReleaseReason)

    /** Sets a frozen single transaction aside that can never be sent. Returns the entry's ID, the same one after a retry. */
    suspend fun parkFrozen(code: String): String
}
