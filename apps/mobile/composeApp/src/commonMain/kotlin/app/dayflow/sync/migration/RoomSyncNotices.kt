package app.dayflow.sync.migration

import app.dayflow.data.DataEpochCounter
import app.dayflow.data.DayflowDatabase
import app.dayflow.data.PREFERENCE_SYNC_NOTICES
import app.dayflow.data.PlannerWriter
import app.dayflow.data.WriteOrigin
import kotlin.uuid.Uuid
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** [SyncNotices] in `app_preferences`. One that this version does not know is not shown and stays. */
internal class RoomSyncNotices(database: DayflowDatabase, epoch: DataEpochCounter) : SyncNotices {
    private val writer = PlannerWriter(database, epoch)
    private val dao = database.migrationDao()
    private val preferences = database.preferencesDao()

    @Serializable
    private data class Stored(val id: String, val kind: String, val count: Int = 0)

    override val open: Flow<List<SyncNotice>> = dao.observeNotices().map { row ->
        read(row.notices).mapNotNull { stored ->
            when (val kind = SyncNotice.Kind.entries.firstOrNull { it.name.lowercase() == stored.kind }) {
                null -> null
                SyncNotice.Kind.DONE -> SyncNotice(stored.id, kind, stored.count, open = row.conflicts)
                else -> SyncNotice(stored.id, kind, stored.count)
            }
        }
    }.distinctUntilChanged()

    override suspend fun dismiss(id: String) = writer.write(WriteOrigin.REMOTE) {
        val before = read(preferences.findValue(PREFERENCE_SYNC_NOTICES))
        store(before.filter { it.id != id })
    }

    /** Only inside a transaction of the caller. */
    suspend fun add(kind: SyncNotice.Kind, count: Int = 0) =
        store(read(preferences.findValue(PREFERENCE_SYNC_NOTICES)) + Stored(Uuid.random().toString(), kind.name.lowercase(), count))

    /** Ends those of [kinds], because what begins now makes them untrue. Only inside a transaction of the caller. */
    suspend fun end(kinds: Set<SyncNotice.Kind>) {
        val names = kinds.map { it.name.lowercase() }
        val before = read(preferences.findValue(PREFERENCE_SYNC_NOTICES))
        val left = before.filter { it.kind !in names }
        if (left.size != before.size) store(left)
    }

    suspend fun clear() {
        writer.write(WriteOrigin.REMOTE) { dao.deleteNotices() }
    }

    private suspend fun store(notices: List<Stored>) {
        if (notices.isEmpty()) dao.deleteNotices() else preferences.putValue(PREFERENCE_SYNC_NOTICES, json.encodeToString(notices))
    }

    private fun read(text: String?): List<Stored> = try {
        text?.let { json.decodeFromString<List<Stored>>(it) }.orEmpty()
    } catch (_: IllegalArgumentException) {
        emptyList()
    }

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
    }
}
