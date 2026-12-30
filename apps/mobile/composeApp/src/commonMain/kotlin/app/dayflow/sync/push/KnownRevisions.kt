package app.dayflow.sync.push

import app.dayflow.data.DayflowDatabase
import app.dayflow.data.SyncRowStateEntity
import app.dayflow.sync.RowKey
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.rules.number
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Stores the revisions that the server gave this device's own changes. Only inside the caller's transaction. */
internal class KnownRevisions(database: DayflowDatabase) {
    private val results = database.pushResultDao()
    private val outbox = database.outboxDao()
    private val rows = database.serverRowDao()

    suspend fun store(key: RowKey, revision: Long) {
        if (rows.updateKnownRevision(key.entity.wire, key.id, revision) == 0) {
            rows.insertRowState(SyncRowStateEntity(key.entity.wire, key.id, revision, generatedUntouched = false))
        }
    }

    /** Moves what the waiting changes have seen on to [own], as far as nothing foreign lies between. */
    suspend fun advance(own: List<OwnRevision>) {
        own.forEach { results.advanceDeleteBase(it.key.entity.wire, it.key.id, it.revision, it.previous) }
        advanceChains(own)
    }

    /** What a waiting series group has seen of its chain moves with this device's own changes, by the rule of a delete's base. */
    private suspend fun advanceChains(revisions: List<OwnRevision>) {
        val series = revisions.filter { it.key.entity == SyncEntity.TASK_SERIES }
        if (series.isEmpty()) return
        results.findWaitingIntents().forEach { waiting ->
            val intent = readJson(waiting.intent) ?: return@forEach
            val chain = intent[CHAIN] as? JsonObject ?: return@forEach
            val before = chain[PIECES] as? JsonObject ?: return@forEach
            val after = series.fold(before) { pieces, own ->
                if (own.key.id in pieces && own.follows(pieces.number(own.key.id))) JsonObject(pieces + (own.key.id to JsonPrimitive(own.revision))) else pieces
            }
            if (after != before) outbox.storeIntent(waiting.groupId, JsonObject(intent + (CHAIN to JsonObject(chain + (PIECES to after)))).toString())
        }
    }
}
