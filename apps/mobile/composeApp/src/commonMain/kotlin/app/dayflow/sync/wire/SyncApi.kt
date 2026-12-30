package app.dayflow.sync.wire

import app.dayflow.sync.RowKey
import app.dayflow.sync.ServerRow
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.TombstoneReason
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/*
 * The answers hold planner content, so the text of every type here leaves it out: it names statuses, codes, IDs and counts.
 */

/** One push. [body] is sent exactly as it is, so a retry of the same batch has the same bytes. */
internal class PushRequest(val batchId: String, val generation: Long, val body: String)

/** The sync endpoints. No function throws for an answer or a failed connection; [SyncReply] names them all. */
internal interface SyncApi {
    suspend fun push(token: String, request: PushRequest): SyncReply<PushResponse>

    /** Changes after [cursor]. [upTo] is null on the first page and that page's `upTo` on the next ones. */
    suspend fun changes(token: String, generation: Long, cursor: Long, upTo: Long?, limit: Int): SyncReply<ChangesPage>

    /** [generation] and [after] are null on the first page. */
    suspend fun snapshot(token: String, generation: Long?, after: String?, limit: Int): SyncReply<SnapshotPage>
}

internal sealed interface SyncReply<out T> {
    data class Ok<T>(val value: T) : SyncReply<T>

    /**
     * A 4xx or 5xx answer; each optional value is set only by the problems that carry it. [code] is null when the body is
     * not a problem document, as from a proxy, and can be one this version does not know.
     */
    data class Problem(
        val status: Int,
        val code: String?,
        val retryAfterSeconds: Long? = null,
        val dataGeneration: Long? = null,
        val accountId: String? = null,
        val maxChanges: Int? = null,
        val processedChanges: Int? = null,
        val reason: String? = null,
    ) : SyncReply<Nothing>

    /** No connection, or a timeout: the server may or may not have applied the request. */
    data object NoAnswer : SyncReply<Nothing>

    /** An answer this version cannot read, such as one with an unknown entity or status. Nothing of it is used. */
    data object Unreadable : SyncReply<Nothing>
}

/** [results] are in the order of the batch's changes. */
internal data class PushResponse(
    val accountId: String,
    val dataGeneration: Long,
    val revision: Long,
    val results: List<ChangeResult>,
) {
    override fun toString() = "PushResponse(revision=$revision, results=${results.size})"
}

@Serializable
internal enum class ResultStatus {
    @SerialName("applied") APPLIED,
    @SerialName("noop") NOOP,
    @SerialName("conflict") CONFLICT,
    @SerialName("rejected") REJECTED,
    @SerialName("adjusted") ADJUSTED,
}

/** The server's value of a merge unit that did not accept the change. */
internal data class UnitConflict(val unit: String, val server: JsonElement) {
    override fun toString() = "UnitConflict(unit=$unit)"
}

/** A value the server changed while applying, such as a deleted category's replacement. */
internal data class Adjustment(val key: RowKey, val code: String, val field: String, val value: JsonElement) {
    override fun toString() = "Adjustment(key=$key, code=$code, field=$field)"
}

internal data class FieldError(val field: String, val code: String)

/** A row an applied group wrote. */
internal data class GroupRow(val key: RowKey, val revision: Long, val previousRevision: Long?, val deleted: Boolean)

/** The result of one operation or one all-or-nothing group. */
internal sealed interface ChangeResult {
    val status: ResultStatus
    val code: String?

    /**
     * [row] can be another row than the operation's own (`natural_key_conflict`), so compare the IDs before using it. In
     * a result with a [revision], a null [previousRevision] says that the row did not exist before this batch.
     */
    data class Op(
        val opId: String,
        override val status: ResultStatus,
        override val code: String?,
        val revision: Long?,
        val previousRevision: Long?,
        val conflicts: List<UnitConflict>,
        val row: ServerRow?,
        val current: List<ServerRow>,
        val tombstone: Tombstone?,
        val existingId: String?,
        val rule: String?,
        val adjustments: List<Adjustment>,
        val errors: List<FieldError>,
    ) : ChangeResult {
        override fun toString() = "Op(opId=$opId, status=$status, code=$code)"
    }

    /** [current] is empty when the server refused the group before looking at its rows. */
    data class Group(
        val groupId: String,
        override val status: ResultStatus,
        override val code: String?,
        val revision: Long?,
        val rows: List<GroupRow>,
        val current: List<ServerRow>,
        val chain: List<ServerRow>,
        val rule: String?,
        val adjustments: List<Adjustment>,
        val errors: List<FieldError>,
    ) : ChangeResult {
        override fun toString() = "Group(groupId=$groupId, status=$status, code=$code)"
    }
}

internal data class Tombstone(val reason: TombstoneReason, val revision: Long, val replacedBy: String?)

/** [lastRevision] is the account's newest revision; above [upTo], more changes wait for another pull. */
internal data class ChangesPage(
    val accountId: String,
    val dataGeneration: Long,
    val upTo: Long,
    val changes: List<ServerRow>,
    val nextCursor: Long,
    val hasMore: Boolean,
    val lastRevision: Long?,
) {
    override fun toString() = "ChangesPage(upTo=$upTo, changes=${changes.size}, nextCursor=$nextCursor, hasMore=$hasMore)"
}

/** [startRevision], on the first page only, is where the pull after the snapshot starts. [rows] has the tombstones last. */
internal data class SnapshotPage(
    val accountId: String,
    val dataGeneration: Long,
    val startRevision: Long?,
    val rows: List<ServerRow>,
    val next: String?,
    val hasMore: Boolean,
) {
    override fun toString() = "SnapshotPage(startRevision=$startRevision, rows=${rows.size}, hasMore=$hasMore)"
}

/**
 * Stored column text to wire value and back; one table for all eight entities. A value without a counterpart, null in a
 * column that has none and an unknown column throw [UnconvertibleValueException]; nothing is guessed.
 */
internal interface ColumnCodec {
    /** [stored] is the column as the capture triggers write it: text, or null. */
    fun toWire(entity: SyncEntity, column: String, stored: String?): JsonElement

    fun toStored(entity: SyncEntity, column: String, wire: JsonElement): String?
}
