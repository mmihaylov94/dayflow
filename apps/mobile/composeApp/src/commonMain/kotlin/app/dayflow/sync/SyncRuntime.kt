package app.dayflow.sync

import app.dayflow.data.DataEpochCounter
import app.dayflow.data.DayflowDatabase
import app.dayflow.data.PREFERENCE_SYNC_RUNTIME
import app.dayflow.data.PlannerWriter
import app.dayflow.data.WriteOrigin
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * What the engine remembers between runs besides the position: one JSON value in `app_preferences`, never in a backup.
 * Losing it only causes an earlier retry or a missed [resync] request. Times are epoch milliseconds.
 *
 * [blocked] is why runs stop, a [SyncBlock] ID (null while they do not); [newer] adds to [SyncBlock.UPGRADE] that this
 * version is ahead of the server, not behind it; [attempt] counts failures since the last complete run, and [offline] says that
 * the last of them had no network, so that the next one takes its place in that count; [notBefore] is the earliest next try; [retryAfter] is the part of it that the server asked for, which even Sync now respects; [timeouts]
 * and [serverErrors] count consecutive answers of that kind; [maxChanges] is the current batch limit; [probeAt] is the next
 * retry of a blocked or parked change; [appVersion] is the version whose run last got an answer, which detects an app
 * update. [reset] says that the server asked for a full resynchronization that is not finished. [resync] asks for one by
 * this device before the next push, and [resyncTried] says that one already ran for a reference that is still missing.
 */
@Serializable
internal data class SyncRuntime(
    val v: Int = 1,
    val blocked: String? = null,
    val newer: Boolean = false,
    val attempt: Int = 0,
    val offline: Boolean = false,
    val notBefore: Long = 0,
    val retryAfter: Long = 0,
    val timeouts: Int = 0,
    val serverErrors: Int = 0,
    val maxChanges: Int = 400,
    val probeAt: Long = 0,
    val appVersion: Long = 0,
    val reset: Boolean = false,
    val resync: Boolean = false,
    val resyncTried: Boolean = false,
) {
    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /** The defaults when [text] is missing or cannot be read. */
        fun of(text: String?): SyncRuntime = try {
            text?.let { json.decodeFromString<SyncRuntime>(it) } ?: SyncRuntime()
        } catch (_: SerializationException) {
            SyncRuntime()
        } catch (_: IllegalArgumentException) {
            SyncRuntime()
        }
    }

    fun toText(): String = json.encodeToString(this)
}

internal interface SyncRuntimeStore {
    /** The defaults when nothing readable is stored. */
    suspend fun read(): SyncRuntime

    /** Usable inside an open transaction, so a result and its resync request commit together. */
    suspend fun update(change: (SyncRuntime) -> SyncRuntime)
}

/**
 * The runtime value in Room. An [update] inside a [PlannerWriter] transaction belongs to it; any other one is a
 * transaction of its own.
 */
internal class RoomSyncRuntimeStore(database: DayflowDatabase, epoch: DataEpochCounter) : SyncRuntimeStore {
    private val writer = PlannerWriter(database, epoch)
    private val preferences = database.preferencesDao()
    private val state = database.syncStateDao()

    override suspend fun read(): SyncRuntime = SyncRuntime.of(preferences.findValue(PREFERENCE_SYNC_RUNTIME))

    override suspend fun update(change: (SyncRuntime) -> SyncRuntime) {
        if (state.isInWrite()) store(change) else writer.write(WriteOrigin.REMOTE) { store(change) }
    }

    private suspend fun store(change: (SyncRuntime) -> SyncRuntime) {
        val before = read()
        val after = change(before)
        if (after != before) preferences.putValue(PREFERENCE_SYNC_RUNTIME, after.toText())
    }
}
