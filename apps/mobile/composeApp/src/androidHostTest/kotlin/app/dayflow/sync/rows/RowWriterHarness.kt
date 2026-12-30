package app.dayflow.sync.rows

import app.dayflow.backup.BackupAppVersion
import app.dayflow.backup.BackupController
import app.dayflow.backup.BackupFileHandle
import app.dayflow.backup.BackupPlatform
import app.dayflow.backup.DeliveredMark
import app.dayflow.backup.ExportOutcome
import app.dayflow.backup.InMemoryBackupFileIo
import app.dayflow.backup.ReminderSync
import app.dayflow.backup.RestoreCoordinator
import app.dayflow.backup.Sha256BackupDigest
import app.dayflow.contract.PlannerFixtures
import app.dayflow.data.DataEpochCounter
import app.dayflow.data.DayflowDatabase
import app.dayflow.data.Entry
import app.dayflow.data.PlannerWriter
import app.dayflow.data.RoomBackupStore
import app.dayflow.data.TestDatabases
import app.dayflow.data.WriteIntent
import app.dayflow.data.WriteOrigin
import app.dayflow.data.assertCaptureConsistent
import app.dayflow.data.enableCapture
import app.dayflow.data.exec
import app.dayflow.data.outbox
import app.dayflow.data.rawRows
import app.dayflow.sync.RowKey
import app.dayflow.sync.ServerRow
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.TombstoneReason
import app.dayflow.sync.conflict.ConflictEntry
import app.dayflow.sync.conflict.ConflictStore
import app.dayflow.sync.conflict.RoomConflictStore
import app.dayflow.sync.push.UnitChange
import app.dayflow.sync.wire.Tombstone
import app.dayflow.testing.TestClock
import kotlin.test.assertIs
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The baseline's IDs are the numbers of the conformance fixtures; a new row takes a free one. */
internal fun key(entity: SyncEntity, number: Int) = RowKey(entity, "10000000-0000-4000-8000-${number.toString().padStart(12, '0')}")

/** An ID as the generator derives it (UUIDv5). */
internal fun generatedKey(entity: SyncEntity, number: Int) = RowKey(entity, "20000000-0000-5000-8000-${number.toString().padStart(12, '0')}")

internal fun category(id: String) = RowKey(SyncEntity.CATEGORY, id)

internal val NOTES_TASK = key(SyncEntity.TASK, 1)
internal val CHECKLIST_TASK = key(SyncEntity.TASK, 2)
internal val SERIES = key(SyncEntity.TASK_SERIES, 4)
internal val SUBTASK = key(SyncEntity.TASK_ITEM, 6)
internal val TEMPLATE_ITEM = key(SyncEntity.SERIES_ITEM, 7)
internal val ERRANDS = key(SyncEntity.LIST, 9)
internal val BUY = key(SyncEntity.LIST_ITEM, 11)
internal val SEND = key(SyncEntity.LIST_ITEM, 12)
internal val GOAL = key(SyncEntity.GOAL, 13)
internal val WORK = category("work_tasks")

internal fun json(value: Any?): JsonElement = when (value) {
    null -> JsonNull
    is JsonElement -> value
    is Number -> JsonPrimitive(value)
    is Boolean -> JsonPrimitive(value)
    else -> JsonPrimitive(value.toString())
}

internal fun values(vararg columns: Pair<String, Any?>) = JsonObject(columns.associate { (name, value) -> name to json(value) })

private val BASELINE = PlannerFixtures.state(null).rows

/** The baseline row [key], or for a new ID the first baseline row of its entity, with [changes]. */
internal fun live(key: RowKey, revision: Long, vararg changes: Pair<String, Any?>): ServerRow.Live {
    val base = BASELINE[key] ?: BASELINE.entries.first { it.key.entity == key.entity }.value
    return ServerRow.Live(key, revision, JsonObject(base + values(*changes)))
}

internal fun gone(key: RowKey, revision: Long, replacedBy: String? = null, reason: TombstoneReason = TombstoneReason.DELETED) =
    ServerRow.Gone(key, revision, reason, replacedBy)

internal fun refusal(key: RowKey, code: String, vararg units: Pair<String, Pair<Any?, Any?>>) =
    Refusal(key, code, units.associate { (name, change) -> name to UnitChange(json(change.first), json(change.second)) })

/**
 * A device that has pulled the conformance baseline at revision 1 and captures changes. Every apply also checks that the
 * outbox and its images still belong together.
 */
internal class RowWriterHarness private constructor(val database: DayflowDatabase) {
    val conflicts = RoomConflictStore(database)
    val clock = TestClock(Instant.parse("2027-01-04T08:00:00Z"))
    private val dao = database.serverRowDao()
    private val planner = PlannerWriter(database, DataEpochCounter())

    companion object {
        suspend fun open(databases: TestDatabases): RowWriterHarness {
            val harness = RowWriterHarness(databases.open(databases.newName()))
            harness.apply(BASELINE.map { (key, values) -> ServerRow.Live(key, 1, values) })
            harness.database.enableCapture()
            return harness
        }
    }

    suspend fun apply(vararg rows: ServerRow, refusals: List<Refusal> = emptyList(), mayDefer: Boolean = false): ServerRowReport =
        apply(rows.toList(), refusals, mayDefer)

    suspend fun apply(
        rows: List<ServerRow>,
        refusals: List<Refusal> = emptyList(),
        mayDefer: Boolean = false,
        store: ConflictStore = conflicts,
    ): ServerRowReport {
        val writer = RoomServerRowWriter(database, store, clock)
        return planner.write(WriteOrigin.REMOTE) { writer.apply(this, ServerRows(rows, refusals, mayDefer)) }
            .also { database.assertCaptureConsistent() }
    }

    suspend fun rebase(vararg refusals: Refusal) =
        planner.write(WriteOrigin.REMOTE) { RoomServerRowWriter(database, conflicts, clock).rebase(this, refusals.toList()) }

    /** What the device's own code does in one transaction. */
    suspend fun write(origin: WriteOrigin = WriteOrigin.USER, intent: WriteIntent? = null, block: suspend Local.() -> Unit) =
        planner.write(origin) {
            intent?.let { group(it) }
            Local().block()
        }

    /** The planner's tables as the device's own code writes them. */
    inner class Local {
        suspend fun create(key: RowKey, vararg changes: Pair<String, Any?>) =
            dao.writeRow(key, StoredRow(checkNotNull(storedOf(key.entity, live(key, 0, *changes).values)), 1), exists = false)

        suspend fun edit(key: RowKey, vararg columns: Pair<String, Any?>) = dao.writeRow(
            key,
            checkNotNull(row(key)).with(columns.associate { (name, value) -> name to value?.toString() }),
            exists = true,
        )

        suspend fun delete(key: RowKey) = dao.deleteRow(key)
    }

    suspend fun create(key: RowKey, vararg changes: Pair<String, Any?>) = write { create(key, *changes) }

    suspend fun edit(key: RowKey, vararg columns: Pair<String, Any?>) = write { edit(key, *columns) }

    suspend fun delete(vararg keys: RowKey) = write { keys.forEach { delete(it) } }

    /** Removes the entries of [key] up to now, as the caller does when the server took them. */
    suspend fun acknowledge(key: RowKey) {
        val seqs = pending(key).joinToString { it.seq.toString() }
        database.exec("DELETE FROM sync_row_images WHERE seq IN ($seqs)")
        database.exec("DELETE FROM sync_outbox WHERE seq IN ($seqs)")
    }

    suspend fun row(key: RowKey): StoredRow? = dao.findRows(key.entity, listOf(key.id))[key.id]

    suspend fun value(key: RowKey, column: String): String? = checkNotNull(row(key)) { "$key is gone" }[column]

    suspend fun known(key: RowKey): Long? = dao.findKnownRevision(key.entity.wire, key.id)

    suspend fun pending(key: RowKey): List<Entry> = database.outbox().filter { it.entity == key.entity.wire && it.id == key.id }

    suspend fun tombstone(key: RowKey): Tombstone? = dao.findTombstones(key.entity.wire, listOf(key.id)).singleOrNull()?.tombstone

    suspend fun entries(): List<ConflictEntry> = conflicts.observe().first()

    /** Every synchronized row and what synchronization keeps about it. */
    suspend fun everything(): Map<String, List<List<String?>>> =
        (SyncEntity.entries.map { it.table } + listOf("sync_outbox", "sync_row_images", "sync_row_state", "sync_tombstones", "sync_conflicts"))
            .associateWith { database.rawRows("SELECT * FROM $it ORDER BY rowid") }

    /** The device's own export with its self-check, which refuses a file that would not restore. */
    suspend fun assertExports() {
        val epoch = DataEpochCounter()
        val controller = BackupController(
            RoomBackupStore(database, epoch), InMemoryBackupFileIo(), Sha256BackupDigest, NoPlatform,
            RestoreCoordinator(epoch.value, clock), clock, Dispatchers.Default,
        )
        assertIs<ExportOutcome.Exported>(controller.export(BackupFileHandle("content://test/backup.json")))
    }

    private object NoPlatform : BackupPlatform {
        override val appVersion = BackupAppVersion("test", 1)
        override suspend fun deliveredMarks(): List<DeliveredMark> = emptyList()
        override suspend fun replaceData(
            restoreId: Long,
            restoredDelivered: List<DeliveredMark>,
            commit: suspend () -> Unit,
        ): ReminderSync = error("Nothing is restored here")
        override suspend fun remindersExpected(): Boolean = false
        override fun log(message: String, error: Throwable?) = println("$message ${error.orEmptyText()}")
        private fun Throwable?.orEmptyText() = this?.toString().orEmpty()
    }
}
