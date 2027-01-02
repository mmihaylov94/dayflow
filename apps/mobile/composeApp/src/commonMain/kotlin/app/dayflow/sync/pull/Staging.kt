package app.dayflow.sync.pull

import app.dayflow.data.MAX_BOUND_IDS
import app.dayflow.data.StageDao
import app.dayflow.data.SyncStageMetaEntity
import app.dayflow.data.SyncStageRowEntity
import app.dayflow.sync.RowKey
import app.dayflow.sync.ServerRow
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.TombstoneReason
import app.dayflow.sync.wire.completed
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

private const val PULL = "pull"

/**
 * A pull in progress, as `sync_stage_meta` keeps it. It ends at [upTo]; [nextCursor] is where its next page starts.
 * [lastRevision], from the final page only, is the account's newest revision at that time. It is stored as `start_revision`,
 * which a pull has no other use for.
 */
internal data class StagedPull(val dataGeneration: Long, val upTo: Long, val nextCursor: Long, val lastRevision: Long?) {
    val isComplete: Boolean get() = nextCursor == upTo && lastRevision != null

    /** The server already has changes newer than the staged ones. */
    val moreWaiting: Boolean get() = lastRevision != null && lastRevision > upTo

    fun toMeta() = SyncStageMetaEntity(
        kind = PULL,
        dataGeneration = dataGeneration,
        startRevision = lastRevision,
        upTo = upTo,
        nextCursor = nextCursor,
        nextKey = null,
    )

    companion object {
        /** Null when [meta] is not a pull's, but a snapshot's. */
        fun from(meta: SyncStageMetaEntity): StagedPull? {
            if (meta.kind != PULL) return null
            return StagedPull(meta.dataGeneration ?: return null, meta.upTo ?: return null, meta.nextCursor ?: return null, meta.startRevision)
        }
    }
}

/** Stages [rows]. A row that is staged already gets the state in [rows], which the server sent later and is never older. */
internal suspend fun StageDao.putRows(rows: List<ServerRow>) {
    removeRows(rows.map { it.key })
    rows.map { row ->
        SyncStageRowEntity(
            entity = row.key.entity.wire,
            id = row.key.id,
            revision = row.revision,
            deleted = row is ServerRow.Gone,
            reason = (row as? ServerRow.Gone)?.reason?.name?.lowercase(),
            replacedBy = (row as? ServerRow.Gone)?.replacedBy,
            rowValues = (row as? ServerRow.Live)?.values?.toString(),
        )
    }.let { insertStagedRows(it) }
}

internal suspend fun StageDao.removeRows(keys: Collection<RowKey>) {
    keys.groupBy({ it.entity }, { it.id }).forEach { (entity, ids) ->
        ids.chunked(MAX_BOUND_IDS).forEach { deleteStagedRows(entity.wire, it) }
    }
}

internal suspend fun StageDao.readRows(): List<ServerRow> = findStagedRows().map { row ->
    val key = RowKey(SyncEntity.entries.single { it.wire == row.entity }, row.id)
    if (row.deleted) {
        val reason = TombstoneReason.entries.single { it.name.lowercase() == row.reason }
        ServerRow.Gone(key, row.revision, reason, row.replacedBy)
    } else {
        ServerRow.Live(key, row.revision, Json.parseToJsonElement(checkNotNull(row.rowValues)).jsonObject.completed(key.entity))
    }
}
