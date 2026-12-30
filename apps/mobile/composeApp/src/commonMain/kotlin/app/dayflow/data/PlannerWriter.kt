package app.dayflow.data

import androidx.room.immediateTransaction
import androidx.room.useWriterConnection
import kotlin.uuid.Uuid
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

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

    /** A change without a kind of its own that must still apply as a whole. */
    EDIT("edit"),
    SCHEDULE("schedule"),
    SERIES("series"),
}

/**
 * What the user asked for in one all-or-nothing change: [kind] for the server, [type] and [details] for the device, which
 * shows them when the server refuses the group. [sourceTaskId] is the task a converted subtask came from. [chainOf] is a
 * series whose existing chain the group changes; [WriteScope.group] stores what the device knew of that chain with the
 * intent. A group that starts a new chain has none. [details] is built only while capture is on.
 */
internal class WriteIntent(
    val kind: GroupKind,
    val type: String,
    val sourceTaskId: String? = null,
    val chainOf: String? = null,
    val details: JsonObjectBuilder.() -> Unit = {},
) {
    /**
     * The stored form. [chain], the pieces of the chain of [chainOf], and [restores] ([WriteScope.restores]) are for the device
     * only and never sent.
     */
    fun toJson(chain: List<SyncChainPieceRow> = emptyList(), restores: String? = null): String = buildJsonObject {
        put("kind", kind.id)
        put("type", type)
        sourceTaskId?.let { put("sourceTaskId", it) }
        details()
        restores?.let { put(RESTORES, it) }
        if (chain.isNotEmpty()) {
            putJsonObject("chain") {
                put("id", chain.first().chainId)
                putJsonObject("pieces") { chain.forEach { put(it.id, it.knownRevision) } }
            }
        }
    }.toString()
}

/** The member of a stored intent that names the subtask a new one stands for. */
internal const val RESTORES = "restores"

/** The ID of that subtask in the stored [intent] of a create, or null ([WriteScope.restores]). */
internal fun restoredItem(intent: String?): String? = intent?.takeIf { RESTORES in it }?.let { text ->
    try {
        ((Json.parseToJsonElement(text) as? JsonObject)?.get(RESTORES) as? JsonPrimitive)?.contentOrNull
    } catch (e: SerializationException) {
        null
    }
}

/** What a write transaction may say about its changes. Without capture every call does nothing. */
internal interface WriteScope {
    /**
     * Makes the whole transaction one all-or-nothing group for the server. At most once per transaction and before its
     * first captured write, so every entry of the transaction belongs to the group. The revisions stored for
     * [WriteIntent.chainOf] are therefore those the user's change was based on.
     */
    suspend fun group(intent: WriteIntent)

    /**
     * Notes with the create of a subtask that it stands for subtask [id], whose delete the server has not answered. The
     * device makes one subtask of the two when the delete turns out not to happen (`docs/SYNC_PROTOCOL.md` section 5). Before
     * the first captured write, and before [group].
     */
    suspend fun restores(id: String)

    /**
     * Runs [block] with its changes attributed to [origin], then returns to the origin before it. An exception from
     * [block] must leave the transaction.
     */
    suspend fun <R> asOrigin(origin: WriteOrigin, block: suspend () -> R): R
}

/**
 * The one way to write planner data (P-75): every repository, the preferences and the draft store write through [write],
 * and a synchronization that replaces the planner's data through [replace].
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

    /**
     * As [write], for a [block] that replaces the planner's data: its changes have origin [WriteOrigin.REPLACE], so they are
     * not captured, and the data epoch advances after the commit, so a write that started before it writes nothing. A
     * rollback leaves the epoch as it was. [keepsViews] says that the same account's data came again, so the screens go on and
     * repeat such a write ([repeatingOnReset]).
     */
    suspend fun <R> replace(keepsViews: Boolean = false, block: suspend WriteScope.() -> R): R =
        database.useWriterConnection { connection ->
            val result = connection.immediateTransaction {
                epoch.requireCurrent()
                context.run(WriteOrigin.REPLACE, block)
            }
            // Committed; the writer is still held, so no write starts between the commit and the advance.
            epoch.advance(keepsViews)
            result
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
        override suspend fun restores(id: String) = Unit
        override suspend fun <R> asOrigin(origin: WriteOrigin, block: suspend () -> R): R = block()
    }

    private inner class Capturing(private var origin: WriteOrigin) : WriteScope {
        private var grouped = false
        private var restored: String? = null

        override suspend fun group(intent: WriteIntent) {
            check(!grouped) { "The transaction already is a group" }
            check(!dao.hasCapturedEntries()) { "The group ${intent.type} was declared after a captured write" }
            val chain = intent.chainOf?.let { dao.findSeenChain(it) }.orEmpty()
            dao.setContextGroup(Uuid.random().toString(), intent.toJson(chain, restored))
            grouped = true
        }

        override suspend fun restores(id: String) {
            check(!grouped && !dao.hasCapturedEntries()) { "The restored subtask was named after a captured write" }
            dao.setContextNote(buildJsonObject { put(RESTORES, id) }.toString())
            restored = id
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
