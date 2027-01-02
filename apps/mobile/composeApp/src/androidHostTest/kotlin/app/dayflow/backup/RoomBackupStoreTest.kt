package app.dayflow.backup

import androidx.room.immediateTransaction
import androidx.room.useReaderConnection
import androidx.room.useWriterConnection
import app.dayflow.data.BACKUP_ROOM_SCHEMA_VERSION
import app.dayflow.data.DayflowDatabase
import app.dayflow.data.exec
import app.dayflow.data.rawRows
import app.dayflow.data.LATEST_SCHEMA_VERSION
import app.dayflow.data.ListItemEntity
import app.dayflow.data.ListRepository
import app.dayflow.data.RoomBackupStore
import app.dayflow.data.RoomEditorDraftStore
import app.dayflow.data.TaskChecklistItemEntity
import app.dayflow.data.TaskEntity
import app.dayflow.data.TaskRepository
import app.dayflow.data.TestDatabases
import app.dayflow.data.toEntity
import app.dayflow.data.toRecord
import app.dayflow.lists.ListKind
import app.dayflow.task.TaskId
import app.dayflow.testing.TestClock
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalDate
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * [RoomBackupStore] on real temp-file databases (never a device database): lossless round trips into clean and
 * populated databases, close and reopen, rollback on injected faults, a real SQL failure and cancellation, a consistent
 * export during a concurrent write, and legacy rows (AC-BR2 to AC-BR5, AC-BR10, AC-BR16).
 */
@RunWith(RobolectricTestRunner::class)
class RoomBackupStoreTest {
    private val databases = TestDatabases()
    private val clock = TestClock(Instant.parse("2026-12-07T08:00:00Z"))

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private fun newDatabase(): Pair<String, DayflowDatabase> = databases.newName().let { it to databases.open(it) }

    /** Encodes [snapshot] as a file and decodes and validates it again, as a real export and restore do. */
    private fun throughFile(snapshot: BackupSnapshot): BackupSnapshot {
        val bytes = BackupCodec.encode(snapshot, testMetadata, Sha256BackupDigest)
        val decoded = assertIs<BackupDecodeResult.Decoded>(BackupCodec.decode(bytes, Sha256BackupDigest)).snapshot
        assertIs<BackupValidation.Valid>(validateBackup(decoded))
        return decoded
    }

    @Test
    fun aPopulatedDatabaseRoundTripsIntoACleanOneAndSurvivesReopening() = runBlocking<Unit> {
        val (_, source) = newDatabase()
        seedPopulated(source, clock)
        val expected = source.tableDump()
        assertTrue(expected.values.all { it.isNotEmpty() }, "every table is seeded: $expected")

        val (targetName, target) = newDatabase()
        RoomBackupStore(target).replaceAll(throughFile(RoomBackupStore(source).readSnapshot()), 1L)
        assertEquals(expected, target.tableDump())

        databases.close(target)
        val reopened = databases.open(targetName)
        assertEquals(expected, reopened.tableDump())
        // The app's own read paths accept the restored rows.
        val tasks = TaskRepository(reopened, clock)
        assertNotNull(tasks.getTask(TaskId("a-planned")))
        assertEquals("Edited ✏️ a", RoomEditorDraftStore(reopened).load()?.title)

        // AC-BR13: generation over the seeded range adds nothing, so there are no duplicates and the deleted
        // occurrence (2026-12-14) stays deleted through the restored generated_through.
        tasks.prepareOccurrences(LocalDate(2026, 12, 7), LocalDate(2026, 12, 27))
        assertEquals(expected.getValue("tasks"), reopened.tableDump().getValue("tasks"))
        assertTrue(expected.getValue("tasks").none { "occurrence_date=2026-12-14" in it })

        // The Lists read path (ListMapping) reads the restored lists, the legacy `shopping` kind as Checklist.
        val lists = withTimeout(10.seconds) { ListRepository(reopened, clock).observeLists().first() }
        assertEquals(
            listOf("Errands a" to ListKind.LIST, "Groceries 🛒" to ListKind.CHECKLIST),
            lists.map { it.list.name to it.list.kind }.sortedBy { it.first },
        )
        val errands = lists.single { it.list.name == "Errands a" }
        val detail = assertNotNull(withTimeout(10.seconds) { ListRepository(reopened, clock).observeList(errands.list.id).first() })
        assertEquals(listOf("Post office", "Gone task"), detail.items.map { it.title })
        assertNotNull(detail.items[0].link, "the scheduled item stays linked")
        assertEquals(null, detail.items[1].link, "a dangling link reads as unlinked")
    }

    @Test
    fun restoringIntoAPopulatedDatabaseReplacesEverythingWithoutMerging() = runBlocking<Unit> {
        val (_, source) = newDatabase()
        seedPopulated(source, clock, tag = "a")
        val (_, target) = newDatabase()
        seedPopulated(target, clock, tag = "b")
        // The same id with other values must end with the backup's values.
        target.backupDao().insertTasks(listOf(RoomBackupStore(source).readSnapshot().tasks.first().toEntity().copy(title = "Old")))
        assertNotEquals(source.tableDump(), target.tableDump())

        RoomBackupStore(target).replaceAll(throughFile(RoomBackupStore(source).readSnapshot()), 1L)

        assertEquals(source.tableDump(), target.tableDump())
        val leftovers = listOf("Gym 💪 b", "Legacy row b", "Errands b", "Edited ✏️ b", "id=b-", "title=Old")
        assertTrue(target.tableDump().values.flatten().none { row -> leftovers.any { it in row } }, "no leftover rows")
    }

    /** Whose the data is and what its account was found to hold are about this device: no backup carries them, and no restore removes them. */
    @Test
    fun aRestoreKeepsWhoseTheDataIs() = runBlocking<Unit> {
        suspend fun DayflowDatabase.keep(owner: String, setup: String) =
            exec("INSERT INTO app_preferences (`key`, value) VALUES ('account.data_owner', '$owner'), ('account.setup', '$setup')")
        suspend fun DayflowDatabase.kept() = rawRows("SELECT `key`, value FROM app_preferences WHERE `key` LIKE 'account.%' ORDER BY `key`")

        val (_, source) = newDatabase()
        seedPopulated(source, clock, tag = "a")
        source.keep("theirs", "{}")
        val snapshot = throughFile(RoomBackupStore(source).readSnapshot())
        assertTrue(snapshot.appPreferences.none { it.key.startsWith("account.") })

        val (_, target) = newDatabase()
        seedPopulated(target, clock, tag = "b")
        target.keep("mine", "{\"account\":\"mine\",\"notEmpty\":true}")
        val before = target.kept()
        assertEquals(2, before.size)
        RoomBackupStore(target).replaceAll(snapshot, 1L)
        assertEquals(before, target.kept())
        assertEquals(source.tableDump() - "app_preferences", target.tableDump() - "app_preferences")

        // One of them alone, as on a device whose account has nothing stored about it.
        target.exec("DELETE FROM app_preferences WHERE `key` = 'account.setup'")
        RoomBackupStore(target).replaceAll(snapshot, 2L)
        assertEquals(before.take(1), target.kept())
    }

    private suspend fun assertRolledBack(target: DayflowDatabase, snapshot: BackupSnapshot, store: RoomBackupStore) {
        val before = target.tableDump()
        assertFailsWith<Exception> { store.replaceAll(snapshot, 1L) }
        assertEquals(before, target.tableDump())
    }

    @Test
    fun aFaultAfterTheDeletesMidInsertOrAfterTheCountsRollsBackEverything() = runBlocking<Unit> {
        val (_, source) = newDatabase()
        seedPopulated(source, clock, tag = "a")
        val snapshot = RoomBackupStore(source).readSnapshot()
        val (_, target) = newDatabase()
        seedPopulated(target, clock, tag = "b")
        listOf<(RestorePhase, Int) -> Boolean>(
            { phase, _ -> phase == RestorePhase.DELETED },
            { phase, inserted -> phase == RestorePhase.INSERTING && inserted > 0 },
            { phase, _ -> phase == RestorePhase.VERIFIED },
        ).forEach { at ->
            val store = RoomBackupStore(target) { phase, inserted -> if (at(phase, inserted)) error("injected at $phase") }
            assertRolledBack(target, snapshot, store)
        }
    }

    @Test
    fun aRealSqlConstraintFailureRollsBackEverything() = runBlocking<Unit> {
        val (_, source) = newDatabase()
        seedPopulated(source, clock, tag = "a")
        val snapshot = RoomBackupStore(source).readSnapshot()
        val (_, target) = newDatabase()
        seedPopulated(target, clock, tag = "b")
        val store = RoomBackupStore(target)
        // Not validated on purpose: a repeated primary key and a repeated unique link reach SQLite.
        assertRolledBack(target, snapshot.copy(tasks = snapshot.tasks + snapshot.tasks.last()), store)
        val linked = snapshot.listItems.first { it.linkedTaskId != null }
        assertRolledBack(target, snapshot.copy(listItems = snapshot.listItems + linked.copy(id = "copy")), store)
    }

    @Test
    fun aCancellationThrownInsideTheTransactionRollsBackEverything() = runBlocking<Unit> {
        val (_, source) = newDatabase()
        seedPopulated(source, clock, tag = "a")
        val snapshot = RoomBackupStore(source).readSnapshot()
        val (_, target) = newDatabase()
        seedPopulated(target, clock, tag = "b")
        val store = RoomBackupStore(target) { phase, inserted ->
            if (phase == RestorePhase.INSERTING && inserted > 0) throw CancellationException("cancelled mid-insert")
        }
        assertRolledBack(target, snapshot, store)
        // The writer connection is released: a later replacement works.
        RoomBackupStore(target).replaceAll(snapshot, 1L)
        assertEquals(source.tableDump(), target.tableDump())
    }

    /**
     * Settles M3's open question as observed with Room 2.8.5 and `AndroidSQLiteDriver`: cancelling the caller does not
     * interrupt a replacement that is already inside its transaction (Room runs it on its own transaction thread, and
     * the transaction's coroutine is not cancelled), so it completes and commits as a whole. It is never left half
     * written: the result is the full backup. This is why `BackupController.restore` treats a confirmed restore as
     * non-cancellable and keeps its outcome.
     */
    @Test
    fun cancellingTheCallerMidTransactionStillEndsAllOrNothing() = runBlocking<Unit> {
        val (_, source) = newDatabase()
        seedPopulated(source, clock, tag = "a")
        val snapshot = RoomBackupStore(source).readSnapshot()
        val (_, target) = newDatabase()
        seedPopulated(target, clock, tag = "b")

        val reached = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        var activeInside: Boolean? = null
        val store = RoomBackupStore(target) { phase, inserted ->
            if (phase == RestorePhase.INSERTING && inserted > 0 && !reached.isCompleted) {
                reached.complete(Unit)
                // Released by the test after cancelling, never by a database read, so nothing can wait in a circle.
                withTimeout(10.seconds) { gate.await() }
                activeInside = currentCoroutineContext().isActive
            }
        }
        val job = launch(Dispatchers.Default) { store.replaceAll(snapshot, 1L) }
        try {
            withTimeout(10.seconds) { reached.await() }
            job.cancel()
        } finally {
            gate.complete(Unit)
        }
        withTimeout(10.seconds) { job.join() }

        assertEquals(true, activeInside, "the transaction does not see the caller's cancellation")
        assertEquals(source.tableDump(), target.tableDump(), "committed as a whole")
    }

    /**
     * Writers commit a task and its subtask in one transaction, over and over, while snapshots are taken: every
     * snapshot holds both rows of a pair or neither (minor 15). No gate holds a transaction open, so the test also works
     * when the pool serializes readers behind the writer.
     */
    @Test
    fun anExportDuringConcurrentWritesIsOneConsistentSnapshot() = runBlocking<Unit> {
        val (_, database) = newDatabase()
        val store = RoomBackupStore(database)
        val dao = database.backupDao()
        val pairs = 60
        val writer = async(Dispatchers.Default) {
            repeat(pairs) { n ->
                database.useWriterConnection { connection ->
                    connection.immediateTransaction {
                        dao.insertTasks(listOf(TaskEntity("w$n", "Written", "written", "work_tasks", null, null, null, 1, 1, null)))
                        dao.insertTaskChecklistItems(
                            listOf(TaskChecklistItemEntity("wi$n", "w$n", "Item", "item", "V", null, false, null, null, 1, 1)),
                        )
                    }
                }
            }
        }
        val snapshots = mutableListOf<BackupSnapshot>()
        withTimeout(60.seconds) {
            while (!writer.isCompleted) snapshots += withContext(Dispatchers.Default) { store.readSnapshot() }
            writer.await()
        }
        snapshots += store.readSnapshot()

        snapshots.forEach { snapshot ->
            val tasks = snapshot.tasks.map { it.id.removePrefix("w") }.toSet()
            val items = snapshot.taskChecklistItems.map { it.id.removePrefix("wi") }.toSet()
            assertEquals(tasks, items, "a snapshot never holds half of a committed write")
        }
        assertEquals(pairs, snapshots.last().tasks.size)
    }

    @Test
    fun theRecordedSchemaVersionIsTheDatabasesVersion() = runBlocking<Unit> {
        val (_, database) = newDatabase()
        val userVersion = database.useReaderConnection { connection ->
            connection.usePrepared("PRAGMA user_version") { it.step(); it.getLong(0) }
        }
        assertEquals(LATEST_SCHEMA_VERSION, userVersion)
        assertEquals(LATEST_SCHEMA_VERSION, BACKUP_ROOM_SCHEMA_VERSION.toLong())
        assertEquals(BACKUP_ROOM_SCHEMA_VERSION, RoomBackupStore(database).schemaVersion)
    }

    @Test
    fun currentCountsCountTheStoredData() = runBlocking<Unit> {
        val (_, database) = newDatabase()
        seedPopulated(database, clock)
        val store = RoomBackupStore(database)
        assertEquals(database.backupDao().tasks().size, store.currentCounts().tasks)
        assertEquals(database.backupDao().categories().size, store.currentCounts().categories)
    }

    /** Every record has exactly its entity's properties with the same values, so no column is dropped or swapped. */
    @Test
    fun recordsMirrorTheirEntitiesPropertyByProperty() = runBlocking<Unit> {
        val (_, database) = newDatabase()
        seedPopulated(database, clock)
        val dao = database.backupDao()
        val pairs: List<Pair<Any, Any>> = buildList {
            dao.tasks().forEach { add(it to it.toRecord()) }
            dao.series().forEach { add(it to it.toRecord()) }
            dao.taskChecklistItems().forEach { add(it to it.toRecord(POSITION)) }
            dao.seriesChecklistItems().forEach { add(it to it.toRecord(POSITION)) }
            dao.lists().forEach { add(it to it.toRecord()) }
            dao.listItems().forEach { add(it to it.toRecord(POSITION)) }
            dao.trips().forEach { add(it to it.toRecord()) }
            dao.tripItems().forEach { add(it to it.toRecord()) }
            dao.drafts().forEach { add(it to it.toRecord()) }
            dao.draftItems().forEach { add(it to it.toRecord()) }
            dao.draftRemovedItems().forEach { add(it to it.toRecord()) }
            dao.categories().forEach { add(it to it.toRecord(POSITION)) }
            dao.goals().forEach { add(it to it.toRecord()) }
        }
        assertEquals(13, pairs.map { it.first.javaClass }.distinct().size)
        pairs.forEach { (entity, record) ->
            assertEquals(
                withPosition(fields(entity)) - NOT_IN_RECORDS,
                fields(record),
                "${entity.javaClass.simpleName} vs ${record.javaClass.simpleName}",
            )
        }
        // A synthetic row whose every value differs proves no two columns are swapped.
        val distinct = ListItemEntity("id", "list", "title", "k", 8, "linked", 9, 10)
        assertEquals(withPosition(fields(distinct)), fields(distinct.toRecord(POSITION)))
        assertEquals(distinct, distinct.toRecord(POSITION).toEntity("k"))
    }

    private companion object {
        /** Derived entity columns a record does not carry: rebuilt on restore (D-146). */
        val NOT_IN_RECORDS = setOf("titleKey", "notesKey", "nameKey")

        /** The rank passed for every ordered row, unlike any other value in it. */
        const val POSITION = 77
    }

    /** A record carries `position` where the ordered entities have `sortKey` (schema 15, format 3 unchanged). */
    private fun withPosition(entity: Map<String, Any?>) =
        if ("sortKey" in entity) entity - "sortKey" + ("position" to POSITION) else entity

    private fun fields(value: Any): Map<String, Any?> = value.javaClass.declaredFields
        .filterNot { java.lang.reflect.Modifier.isStatic(it.modifiers) }
        .associate { field -> field.isAccessible = true; field.name to field.get(value) }
}
