package app.dayflow.sync.wire

import app.dayflow.sync.RowKey
import app.dayflow.sync.ServerRow
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.TombstoneReason
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/*
 * The sync responses of `packages/contracts/openapi/openapi.yaml` as they are on the wire, and their model values. Each
 * conversion throws an IllegalArgumentException for an answer outside the contract, such as an unknown entity or status: a
 * part of an answer is never skipped, because that would lose a change. No message repeats a value.
 */

@Serializable
internal class PushResponseDto(val accountId: String, val dataGeneration: Long, val revision: Long, val results: List<ResultDto>) {
    fun toResponse() = PushResponse(accountId(accountId), dataGeneration, revision, results.map { it.toResult() })
}

@Serializable
internal class ChangesPageDto(
    val accountId: String,
    val dataGeneration: Long,
    val upTo: Long,
    val changes: List<RowDto>,
    val nextCursor: Long,
    val hasMore: Boolean,
    val lastRevision: Long? = null,
) {
    fun toPage(): ChangesPage {
        require(hasMore || lastRevision != null) { "A final page has no lastRevision" }
        return ChangesPage(accountId(accountId), dataGeneration, upTo, changes.map { it.toRow() }, nextCursor, hasMore, lastRevision)
    }
}

@Serializable
internal class SnapshotPageDto(
    val accountId: String,
    val dataGeneration: Long,
    val startRevision: Long? = null,
    val rows: List<RowDto>,
    val tombstones: List<RowDto>,
    val next: String? = null,
    val hasMore: Boolean,
) {
    fun toPage(first: Boolean): SnapshotPage {
        require(!first || startRevision != null) { "A first page has no startRevision" }
        require(!hasMore || next != null) { "A page with more to come has no next" }
        return SnapshotPage(accountId(accountId), dataGeneration, startRevision, (rows + tombstones).map { it.toRow() }, next, hasMore)
    }
}

/** A live row, which has [values], or a tombstone, which is [deleted] and has a [reason]. */
@Serializable
internal class RowDto(
    val entity: String,
    val id: String,
    val revision: Long,
    val values: JsonObject? = null,
    val deleted: Boolean = false,
    val reason: String? = null,
    val replacedBy: String? = null,
) {
    fun toRow(): ServerRow {
        val key = rowKey(entity, id)
        require(deleted == (values == null)) { "A row is neither live nor a tombstone" }
        return if (values != null) ServerRow.Live(key, revision, values.completed(key.entity)) else ServerRow.Gone(key, revision, tombstoneReason(reason), replacedBy)
    }
}

/**
 * An operation's result, which has an [opId], or a group's, which has a [groupId]. The members `field` and `server` are not
 * read: they repeat the first of [conflicts]. `units` is not either, because every unit it calls a conflict is in there too.
 */
@Serializable
internal class ResultDto(
    val opId: String? = null,
    val groupId: String? = null,
    val status: ResultStatus,
    val code: String? = null,
    val revision: Long? = null,
    val previousRevision: Long? = null,
    val conflicts: List<ConflictDto> = emptyList(),
    val row: RowDto? = null,
    val rows: List<GroupRowDto> = emptyList(),
    val current: List<RowDto> = emptyList(),
    val chain: List<RowDto> = emptyList(),
    val tombstone: TombstoneDto? = null,
    val existingId: String? = null,
    val rule: String? = null,
    val adjustments: List<AdjustmentDto> = emptyList(),
    val errors: List<FieldErrorDto> = emptyList(),
) {
    fun toResult(): ChangeResult {
        require((opId == null) != (groupId == null)) { "A result is neither an operation's nor a group's" }
        require(status != ResultStatus.CONFLICT || conflicts.isNotEmpty()) { "A conflict names no unit" }
        val current = current.map { it.toRow() }
        val adjustments = adjustments.map { it.toAdjustment() }
        val errors = errors.map { FieldError(it.field, it.code) }
        if (groupId != null) {
            return ChangeResult.Group(
                groupId, status, code, revision, rows.map { it.toGroupRow() }, current, chain.map { it.toRow() }, rule, adjustments, errors,
            )
        }
        return ChangeResult.Op(
            checkNotNull(opId), status, code, revision, previousRevision, conflicts.map { UnitConflict(it.field, it.server) }, row?.toRow(), current,
            tombstone?.let { Tombstone(tombstoneReason(it.reason), it.revision, it.replacedBy) }, existingId, rule, adjustments, errors,
        )
    }
}

@Serializable
internal class ConflictDto(val field: String, val server: JsonElement)

/** [previousRevision] is always sent: null says the group created the row, which a missing one must not. */
@Serializable
internal class GroupRowDto(val entity: String, val id: String, val revision: Long, val previousRevision: Long?, val deleted: Boolean = false) {
    fun toGroupRow() = GroupRow(rowKey(entity, id), revision, previousRevision, deleted)
}

@Serializable
internal class TombstoneDto(val reason: String, val revision: Long, val replacedBy: String? = null)

/** [field] and [value] are optional in the contract but always sent (D-180), and the notice needs both. */
@Serializable
internal class AdjustmentDto(val entity: String, val id: String, val code: String, val field: String, val value: JsonElement) {
    fun toAdjustment() = Adjustment(rowKey(entity, id), code, field, value)
}

@Serializable
internal class FieldErrorDto(val field: String, val code: String)

private val UUID = Regex("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")

/** In lower case, as the signed-in account's ID is stored. */
internal fun accountId(text: String): String {
    require(UUID.matches(text)) { "The account ID is malformed" }
    return text.lowercase()
}

internal fun rowKey(entity: String, id: String): RowKey =
    RowKey(requireNotNull(SyncEntity.entries.firstOrNull { it.wire == entity }) { "Unknown entity" }, id)

private fun tombstoneReason(reason: String?): TombstoneReason = when (reason) {
    "deleted" -> TombstoneReason.DELETED
    "replaced" -> TombstoneReason.REPLACED
    else -> throw IllegalArgumentException("Unknown tombstone reason")
}
