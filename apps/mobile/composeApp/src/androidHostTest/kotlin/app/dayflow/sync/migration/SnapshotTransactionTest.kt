package app.dayflow.sync.migration

import app.dayflow.account.BindingState
import app.dayflow.account.StoredCredential
import app.dayflow.account.StoredSession
import app.dayflow.backup.BackupFileHandle
import app.dayflow.data.TestDatabases
import app.dayflow.data.exec
import app.dayflow.data.outbox
import app.dayflow.data.rawRows
import app.dayflow.data.readPlanner
import app.dayflow.data.synced
import app.dayflow.data.toSnapshot
import app.dayflow.sync.RowKey
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.bootstrap.everything
import app.dayflow.sync.pull.ACCOUNT
import app.dayflow.sync.pull.OTHER_ACCOUNT
import app.dayflow.sync.wire.SyncReply
import app.dayflow.testing.INSTALLATION
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The confirmation: one moment for the backup, the upload and the beginning of capture, or no change at all (AC-MG2, MG5; m7, m10, m11). */
@RunWith(RobolectricTestRunner::class)
class SnapshotTransactionTest {
    private val databases = TestDatabases()

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private fun uploadOf(file: File): Map<RowKey, JsonObject> = Json.parseToJsonElement(file.readText()).jsonObject.also {
        assertEquals("app.dayflow.upload", it.getValue("format").jsonPrimitive.content)
        assertEquals("1", it.getValue("version").jsonPrimitive.content)
        assertEquals(setOf("format", "version", "sections"), it.keys)
    }.getValue("sections").jsonObject.also { assertEquals(SyncEntity.entries.map { entity -> entity.wire }, it.keys.toList()) }
        .flatMap { (wire, rows) ->
            rows.jsonArray.map { it.jsonObject }.map { row ->
                assertEquals(setOf("id", "values"), row.keys, "every row counts as the user's")
                RowKey(SyncEntity.entries.single { it.wire == wire }, row.getValue("id").jsonPrimitive.content) to row.getValue("values").jsonObject
            }
        }.toMap()

    @Test
    fun bothFilesAreThePlannerOfTheMoment() = databases.migration {
        val before = rows()
        val planner = database.backupDao().readPlanner()
        process.confirm()
        assertEquals(before, uploadOf(file("upload")))
        assertEquals("migrating", binding()[0])
        assertEquals(listOf<String?>("1", "initial", null), binding().drop(2))
        process.export()
        val backup = backupIn("exported")
        assertEquals(planner.toSnapshot().copy(reminderDelivery = marks), backup)
        assertEquals(planner.synced().mapValues { (_, rows) -> rows.keys }, backup.synced().mapValues { (_, rows) -> rows.keys }, "a backup has the same rows")
        assertEquals(emptyList(), database.outbox())
        assertTrue("sync_migration" !in backup.appPreferences.map { it.key })
    }

    /** Whatever is written at the same time is either in the file or in the outbox, never in both and never in neither. */
    @Test
    fun nothingFallsBetweenTheFilesAndTheOutbox() = databases.migration {
        assertIs<MigrationLook.Ready>(process.migrations.look())
        coroutineScope {
            val writes = (1..24).map { number ->
                async(Dispatchers.Default) {
                    process.edit(
                        "INSERT INTO goals SELECT 'n-$number', 'N', kind, target_hundredths, current_hundredths, unit, created_at, updated_at FROM goals WHERE id = 'a-run'",
                    )
                }
            }
            val confirmed = async(Dispatchers.Default) { process.migrations.confirm(MigrationChoice.UPLOAD) }
            writes.forEach { it.await() }
            assertEquals(ConfirmOutcome.Started, confirmed.await())
        }
        val inFile = uploadOf(file("upload")).keys.map { it.id }.filter { it.startsWith("n-") }
        val waiting = database.outbox().map { it.id }
        assertEquals((1..24).map { "n-$it" }.sorted(), (inFile + waiting).sorted())
    }

    @Test
    fun aFailureLeavesNothing() = databases.migration {
        assertIs<MigrationLook.Ready>(process.migrations.look())
        val before = database.everything()
        // The directory cannot be made, because a file has its name.
        root.writeText("taken")
        assertEquals(ConfirmOutcome.Failed, process.migrations.confirm(MigrationChoice.UPLOAD))
        root.delete()
        assertEquals(before, database.everything())
        assertEquals("none", binding().first())
        assertEquals(ConfirmOutcome.Started, process.migrations.confirm(MigrationChoice.UPLOAD), "and it can be tried again")
    }

    /** A backup that this version would refuse to restore is no way back, so nothing may depend on it. */
    @Test
    fun aBackupThatWouldNotRestoreStopsIt() = databases.migration {
        database.exec("UPDATE tasks SET due_date = 'broken' WHERE id = 'a-planned'")
        assertIs<MigrationLook.Ready>(process.migrations.look())
        val before = database.everything()
        assertIs<ConfirmOutcome.Unrestorable>(process.migrations.confirm(MigrationChoice.UPLOAD))
        assertEquals(before, database.everything())
        assertEquals(emptyList(), root.list().orEmpty().toList())
    }

    @Test
    fun onlyTheShownAccountIsBound() = databases.migration {
        assertEquals(ConfirmOutcome.Changed, process.migrations.confirm(MigrationChoice.UPLOAD), "nobody was asked")
        assertIs<MigrationLook.Ready>(process.migrations.look())
        val before = database.everything()
        credentials.credential = StoredCredential.Active(StoredSession("other", OTHER_ACCOUNT, "other@example.invalid"))
        assertEquals(ConfirmOutcome.Changed, process.migrations.confirm(MigrationChoice.UPLOAD))
        credentials.credential = StoredCredential.Active(StoredSession("token", ACCOUNT, EMAIL))
        isLoggingOut = true
        assertEquals(ConfirmOutcome.Changed, process.migrations.confirm(MigrationChoice.UPLOAD), "the logout marker is set")
        assertEquals(MigrationLook.NotAvailable, process.migrations.look())
        assertEquals(before, database.everything())
    }

    @Test
    fun aLookChangesNothing() = databases.migration {
        val before = database.everything()
        server.onSnapshot = { SyncReply.NoAnswer }
        assertEquals(MigrationLook.Offline, process.migrations.look())
        server.onSnapshot = { SyncReply.Unreadable }
        assertEquals(MigrationLook.Failed, process.migrations.look())
        server.onSnapshot = { null }
        fill(emptyMap(), task("deleted"))
        assertEquals(true, assertIs<MigrationLook.Ready>(process.migrations.look()).hasAccountData, "an account that had something once is not empty")
        assertEquals(before, database.everything())
    }

    /** M5: files without a state are of a migration that never began. */
    @Test
    fun theSweepRemovesWhatNothingNames() = databases.migration {
        File(root, "left.tmp").mkdirs()
        File(root, "left.tmp/backup.json").writeText("{}")
        File(root, "gone").mkdirs()
        process.migrations.sweep()
        assertEquals(emptyList(), root.list().orEmpty().toList())
        process.confirm()
        File(root, "gone").mkdirs()
        restart()
        process.migrations.sweep()
        assertEquals(listOf(process.store.find()?.record?.id), root.list().orEmpty().toList())
        process.export(target = "still there")
    }

    /** P-90, DS4: the operating system put the files onto another device. Its data is offered again, and nothing is sent before. */
    @Test
    fun aRestoredInstallationIsAskedAnew() = databases.migration {
        val before = rows()
        process.confirm()
        process.edit("UPDATE goals SET name = 'Later' WHERE id = 'a-run'")
        credentials.installation = "another installation"
        restart()
        process.run()
        assertEquals(listOf<String?>(BindingState.NONE.id, null, "0", null, null), binding())
        assertEquals(emptyList(), database.rawRows("SELECT 1 FROM app_preferences WHERE `key` = 'sync_migration'"))
        assertEquals(emptyList(), uploads.calls.toList())
        process.migrations.sweep()
        assertEquals(emptyList(), root.list().orEmpty().toList())
        assertEquals(before.keys, rows().keys)
        process.confirm()
        process.migrations.skipExport()
        process.run()
        assertConverged()
        credentials.installation = INSTALLATION
    }

    @Test
    fun aDeviceWithoutDataHasNothingToMove() = databases.migration {
        listOf("editor_draft", "editor_draft_items", "editor_draft_removed_items", "checklist_trips", "checklist_trip_items", "task_checklist_items",
            "series_checklist_items", "list_items", "tasks", "task_series", "lists", "goals").forEach { database.exec("DELETE FROM $it") }
        database.exec("DELETE FROM categories WHERE id = 'a-user'")
        assertEquals(MigrationLook.NotAvailable, process.migrations.look())
        assertEquals(ConfirmOutcome.Changed, process.migrations.confirm(MigrationChoice.UPLOAD))
        process.migrations.export(BackupFileHandle("x"))
        assertTrue(documents.files.isEmpty())
    }
}
