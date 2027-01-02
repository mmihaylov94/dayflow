package app.dayflow.sync.migration

import app.dayflow.account.BindingState
import app.dayflow.backup.BackupFileHandle
import app.dayflow.backup.ExportFailure
import app.dayflow.backup.ExportOutcome
import app.dayflow.data.TestDatabases
import app.dayflow.data.exec
import app.dayflow.data.outbox
import app.dayflow.data.rawRows
import app.dayflow.data.readPlanner
import app.dayflow.data.synced
import app.dayflow.data.toSnapshot
import app.dayflow.sync.RowKey
import app.dayflow.sync.RunOutcome
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.bootstrap.everything
import app.dayflow.sync.wire.SyncReply
import app.dayflow.testing.INSTALLATION
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The beginning: one moment for the backup, the upload and the beginning of capture, or no change at all (AC-MG2, MG5; m7, m10, m11). */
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
        process.prepare()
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
        coroutineScope {
            val writes = (1..24).map { number ->
                async(Dispatchers.Default) {
                    process.edit(
                        "INSERT INTO goals (id, name, kind, target_hundredths, current_hundredths, unit, created_at, updated_at) SELECT 'n-$number', 'N', kind, target_hundredths, current_hundredths, unit, created_at, updated_at FROM goals WHERE id = 'a-run'",
                    )
                }
            }
            val begun = async(Dispatchers.Default) { process.tryToPrepare() }
            writes.forEach { it.await() }
            assertEquals(Preparation.STARTED, begun.await())
        }
        val inFile = uploadOf(file("upload")).keys.map { it.id }.filter { it.startsWith("n-") }
        val waiting = database.outbox().map { it.id }
        assertEquals((1..24).map { "n-$it" }.sorted(), (inFile + waiting).sorted())
    }

    @Test
    fun aFailureLeavesNothing() = databases.migration {
        val before = database.everything()
        // The directory cannot be made, because a file has its name.
        root.writeText("taken")
        assertEquals(Preparation.FAILED, process.tryToPrepare())
        root.delete()
        assertEquals(before, database.everything())
        assertEquals("none", binding().first())
        assertEquals(Preparation.STARTED, process.tryToPrepare(), "and it can be tried again")
    }

    /** A backup that this version would refuse to restore is no way back, so nothing may depend on it. */
    @Test
    fun aBackupThatWouldNotRestoreStopsIt() = databases.migration {
        database.exec("UPDATE tasks SET due_date = 'broken' WHERE id = 'a-planned'")
        val before = database.everything()
        assertEquals(Preparation.UNRESTORABLE, process.tryToPrepare())
        assertEquals(before, database.everything())
        assertEquals(emptyList(), root.list().orEmpty().toList())
    }

    /** The question is about the account that is signed in, and ends with it. */
    @Test
    fun nothingIsAskedOrAnsweredWhileLoggingOut() = databases.migration {
        val before = database.everything()
        assertEquals(false, process.migrations.accountHasData())
        isLoggingOut = true
        assertNull(process.migrations.accountHasData())
        for (answer in OwnerAnswer.entries) assertEquals(AnswerOutcome.CHANGED, process.migrations.answer(answer))
        assertEquals(before, database.everything())
    }

    @Test
    fun aLookIntoTheAccountChangesNothing() = databases.migration {
        val before = database.everything()
        for (reply in listOf(SyncReply.NoAnswer, SyncReply.Unreadable)) {
            server.onSnapshot = { reply }
            assertNull(process.migrations.accountHasData(), "$reply")
        }
        server.onSnapshot = { null }
        fill(emptyMap(), task("deleted"))
        assertEquals(true, process.migrations.accountHasData(), "an account that had something once is not empty")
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
        process.prepare()
        File(root, "gone").mkdirs()
        restart()
        process.migrations.sweep()
        assertEquals(listOf(process.store.find()?.record?.id), root.list().orEmpty().toList())
        process.export(target = "still there")
    }

    /** P-90, DS4: the operating system put the files onto another device. Nothing of that upload counts, and the data still has its owner. */
    @Test
    fun aRestoredInstallationBeginsAnew() = databases.migration {
        val before = rows()
        process.prepare()
        process.edit("UPDATE goals SET name = 'Later' WHERE id = 'a-run'")
        credentials.installation = "another installation"
        restart()
        server.onSnapshot = { SyncReply.NoAnswer }
        process.run()
        assertEquals(listOf<String?>(BindingState.NONE.id, null, "0", null, null), binding())
        assertEquals(emptyList(), database.rawRows("SELECT 1 FROM app_preferences WHERE `key` = 'sync_migration'"))
        assertEquals(emptyList(), uploads.calls.toList())
        process.migrations.sweep()
        assertEquals(emptyList(), root.list().orEmpty().toList())
        assertEquals(before.keys, rows().keys)
        server.onSnapshot = { null }
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertConverged()
        assertEquals(JsonPrimitive("Later"), live().getValue(RowKey(SyncEntity.GOAL, "a-run"))["name"])
        credentials.installation = INSTALLATION
    }

    @Test
    fun aDeviceWithoutDataHasNothingToMove() = databases.migration {
        listOf("editor_draft", "editor_draft_items", "editor_draft_removed_items", "checklist_trips", "checklist_trip_items", "task_checklist_items",
            "series_checklist_items", "list_items", "tasks", "task_series", "lists", "goals").forEach { database.exec("DELETE FROM $it") }
        database.exec("DELETE FROM categories WHERE id = 'a-user'")
        assertNull(process.migrations.accountHasData(), "there is nothing to ask about")
        assertEquals(Preparation.CHANGED, process.tryToPrepare())
        assertEquals(ExportOutcome.Failed(ExportFailure.ReadFailed), process.migrations.exportSavedCopy(BackupFileHandle("x")))
        assertTrue(documents.files.isEmpty())
    }
}
