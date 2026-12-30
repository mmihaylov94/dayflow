package app.dayflow.data

import app.dayflow.sync.RowKey
import app.dayflow.sync.SyncEntity
import kotlinx.serialization.json.JsonObjectBuilder

/** The changes the server always accepts in one batch (`MIN_MAX_CHANGES`), so the most a transaction may hold outside a group. */
internal const val MAX_TRANSACTION_CHANGES: Int = 400

/**
 * The changes one local transaction sends, counted as the server counts them (its `protocol.ts`): one
 * per row it creates, updates or deletes, however many `sync_outbox` rows describe it. A row written twice counts once.
 */
internal class WireChanges {
    private val rows = mutableSetOf<RowKey>()

    val count: Int get() = rows.size

    fun add(entity: SyncEntity, ids: Collection<String>): WireChanges = apply { ids.forEach { rows += RowKey(entity, it) } }
}

/**
 * Keeps every local transaction small enough to send (`docs/SYNC_PROTOCOL.md`, "Transaction size"): a transaction outside
 * a group holds at most [limit] changes, because a batch is never cut inside one. A larger one is declared an `edit` group,
 * which the server accepts alone at that size. Tests lower [limit].
 */
internal class TransactionBudget(val limit: Int = MAX_TRANSACTION_CHANGES) {
    init {
        require(limit > 0) { "A transaction holds at least one change" }
    }

    fun fits(changes: WireChanges): Boolean = changes.count <= limit

    /**
     * Declares the transaction of [scope] an `edit` group of [type] when its [changes] do not fit; otherwise it stays
     * ordinary. Call it before the first write, with everything the transaction will change, and never in a transaction
     * that declares another group.
     */
    suspend fun groupIfOver(
        scope: WriteScope,
        changes: WireChanges,
        type: String,
        details: JsonObjectBuilder.() -> Unit = {},
    ) {
        if (!fits(changes)) scope.group(WriteIntent(GroupKind.EDIT, type, details = details))
    }
}
