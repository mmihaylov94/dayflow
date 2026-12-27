package app.dayflow.data

import androidx.room.immediateTransaction
import androidx.room.useWriterConnection
import kotlin.uuid.Uuid
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Where a write comes from (`docs/SYNC_PROTOCOL.md` section 5). Only [USER] and [GENERATED] changes are captured. */
internal enum class WriteOrigin(val id: String) {
    USER("user"),
    GENERATED("generated"),
    REMOTE("remote"),
    SEED("seed"),
    REPLACE("replace"),
    SCHEMA("schema"),
}

/** The kinds of all-or-nothing change the server accepts, as this app declares them. */
internal enum class GroupKind(val id: String) {
    COMPLETION("completion"),
    CONTENT("content"),
    CONVERT("convert"),
    DELETE("delete"),
    SCHEDULE("schedule"),
    SERIES("series"),
}

/**
 * What the user asked for in one all-or-nothing change: [kind] for the server, [type] and [details] for the device, which
 * shows them when the server refuses the group. [sourceTaskId] is the task a converted subtask came from. [details] is
 * built only while capture is on.
 */
internal class WriteIntent(
    val kind: GroupKind,
    val type: String,
    val sourceTaskId: String? = null,
    val details: JsonObjectBuilder.() -> Unit = {},
) {
    fun toJson(): String = buildJsonObject {
        put("kind", kind.id)
        put("type", type)
        sourceTaskId?.let { put("sourceTaskId", it) }
        details()
    }.toString()
}

/** What a write transaction may say about its changes. Without capture every call does nothing. */
internal interface WriteScope {
    /**
     * Makes the whole transaction one all-or-nothing group for the server. At most once per transaction and before its
     * first captured write, so every entry of the transaction belongs to the group.
     */
    suspend fun group(intent: WriteIntent)

    /**
     * Runs [block] with its changes attributed to [origin], then returns to the origin before it. An exception from
     * [block] must leave the transaction.
     */
    suspend fun <R> asOrigin(origin: WriteOrigin, block: suspend () -> R): R
}

/**
 * The one way to write planner data (P-75): every repository, the preferences and the draft store write through [write].
 * The only other users of the writer connection are the two transactions of [RoomBackupStore]; `WriteHelperGateTest`
 * keeps it so.
 */
internal class PlannerWriter(private val database: DayflowDatabase, private val epoch: DataEpochCounter) {
    private val context = SyncWriteContext(database)

    /**
     * Runs [block] in one immediate write transaction. The data epoch is checked first, so a write started before a
     * restore writes nothing and captures nothing; then the change context is open while [block] runs. The change, its
     * outbox entries and its images commit or roll back together.
     */
    suspend fun <R> write(origin: WriteOrigin = WriteOrigin.USER, block: suspend WriteScope.() -> R): R =
        database.useWriterConnection { connection ->
            connection.immediateTransaction {
                epoch.requireCurrent()
                context.run(origin, block)
            }
        }
}

/**
 * The `sync_tx_context` row of one write transaction. While capture is off nothing is written, only `capture_enabled` is
 * read. While it is on, the row exists exactly as long as the block: a rollback removes it with everything else. A
 * transaction that turns capture on itself has no context, so its later writes to planner tables abort.
 */
internal class SyncWriteContext(database: DayflowDatabase) {
    private val dao = database.syncDao()

    /** Runs [block] inside the caller's immediate transaction. */
    suspend fun <R> run(origin: WriteOrigin, block: suspend WriteScope.() -> R): R {
        if (dao.captureEnabled() != true) return NotCapturing.block()
        dao.advanceTxSeq()
        dao.openContext(origin.id)
        val result = Capturing(origin).block()
        dao.closeContext()
        return result
    }

    private object NotCapturing : WriteScope {
        override suspend fun group(intent: WriteIntent) = Unit
        override suspend fun <R> asOrigin(origin: WriteOrigin, block: suspend () -> R): R = block()
    }

    private inner class Capturing(private var origin: WriteOrigin) : WriteScope {
        private var grouped = false

        override suspend fun group(intent: WriteIntent) {
            check(!grouped) { "The transaction already is a group" }
            check(!dao.hasCapturedEntries()) { "The group ${intent.type} was declared after a captured write" }
            dao.setContextGroup(Uuid.random().toString(), intent.toJson())
            grouped = true
        }

        override suspend fun <R> asOrigin(origin: WriteOrigin, block: suspend () -> R): R {
            val outer = this.origin
            if (origin == outer) return block()
            switchTo(origin)
            val result = block()
            switchTo(outer)
            return result
        }

        private suspend fun switchTo(origin: WriteOrigin) {
            dao.setContextOrigin(origin.id)
            this.origin = origin
        }
    }
}
