package app.dayflow.backup

import app.dayflow.data.DataEpochCounter
import app.dayflow.data.RoomBackupStore
import app.dayflow.data.TestDatabases
import app.dayflow.testing.TestClock
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Repair R1 test gap 1 (post-v2 smoke fixes AC3.7): a refused color file, loaded through the controller onto a real,
 * populated database, never reaches the preview and leaves every table, and the data epoch, exactly as they were. The
 * refusals are a version 3 or 4 file with a category missing its `color`, a version 2 file whose category carries one and a
 * version 4 file with a malformed custom color (D-220), which version 3 still takes. Each file is the committed fixture with that one change and a re-signed payload, so only the color differs.
 */
@RunWith(RobolectricTestRunner::class)
class RefusedColorRestoreTest {
    private val databases = TestDatabases()
    private val clock = TestClock(Instant.parse("2026-12-15T09:00:00Z"))
    private val epoch = DataEpochCounter()
    private val io = InMemoryBackupFileIo()
    private val file = BackupFileHandle("content://test/refused.json")

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    /** Commits the replacement (never reached here) and reports reminders as done. */
    private class Platform : BackupPlatform {
        override val appVersion = BackupAppVersion("test", 1)
        override suspend fun deliveredMarks(): List<DeliveredMark> = emptyList()
        override suspend fun replaceData(
            restoreId: Long,
            restoredDelivered: List<DeliveredMark>,
            commit: suspend () -> Unit,
        ): ReminderSync {
            commit()
            return ReminderSync.Done
        }
        override suspend fun remindersExpected(): Boolean = false
        override fun log(message: String, error: Throwable?) = Unit
    }

    private fun resource(name: String): ByteArray =
        assertNotNull(javaClass.classLoader?.getResourceAsStream(name), "$name is committed").use { it.readBytes() }

    /** [bytes] with the first category row changed by [change], re-signed for [FakeDigest]. */
    private fun withFirstCategory(bytes: ByteArray, change: (JsonObject) -> JsonObject): ByteArray {
        val envelope = envelopeOf(bytes)
        val payload = payloadOf(envelope)
        val sections = payload.getValue("sections").jsonObject
        val rows = sections.getValue("categories").jsonArray
        val changed = JsonArray(listOf(change(rows[0].jsonObject)) + rows.drop(1))
        return fileOf(withPayload(envelope, payload.with("sections", sections.with("categories", changed))))
    }

    private fun assertRefusedWithoutWriting(bytes: ByteArray, expected: BackupProblem) = runBlocking<Unit> {
        withTimeout(30.seconds) {
            val database = databases.open(databases.newName())
            RoomBackupStore(database).replaceAll(v3FixtureSnapshot(), 1L)
            val before = database.tableDump()
            val epochBefore = epoch.value
            val controller = BackupController(
                RoomBackupStore(database, epoch), io, FakeDigest, Platform(), RestoreCoordinator(epoch.value, clock), clock,
                Dispatchers.Default,
            )
            io.files[file.value] = bytes

            val outcome = assertIs<LoadOutcome.Invalid>(controller.load(file))

            assertEquals(expected, outcome.problem)
            assertEquals(before, database.tableDump(), "nothing was written")
            assertEquals(epochBefore, epoch.value, "the data epoch did not advance")
        }
    }

    @Test
    fun aVersion3FileWithACategoryMissingItsColorIsRefusedAndTheDatabaseIsUntouched() {
        val bytes = withFirstCategory(resource("backup/backup-v3-populated.json")) { it.without("color") }
        assertRefusedWithoutWriting(
            bytes,
            BackupProblem.InvalidContent("categories", "sections.categories.[0].color: missing key"),
        )
    }

    @Test
    fun aVersion4FileWithACategoryMissingItsColorIsRefusedAndTheDatabaseIsUntouched() {
        val bytes = withFirstCategory(resource("backup/backup-v4-populated.json")) { it.without("color") }
        assertRefusedWithoutWriting(
            bytes,
            BackupProblem.InvalidContent("categories", "sections.categories.[0].color: missing key"),
        )
    }

    @Test
    fun aVersion4FileWithAMalformedCustomColorIsRefusedAndTheDatabaseIsUntouched() {
        listOf("#3a7bd5", "#3AB", "#3A7BD5FF").forEach { color ->
            val bytes = withFirstCategory(resource("backup/backup-v4-populated.json")) { it.with("color", JsonPrimitive(color)) }
            val id = v4FixtureSnapshot().categories.first().id
            assertRefusedWithoutWriting(bytes, BackupProblem.InvalidContent("categories", "category $id has a malformed custom color"))
        }
    }

    /** Version 3 keeps its rule, through the same controller. */
    @Test
    fun aVersion3FileWithSuchAColorIsStillTaken() = runBlocking<Unit> {
        val database = databases.open(databases.newName())
        val controller = BackupController(
            RoomBackupStore(database, epoch), io, FakeDigest, Platform(), RestoreCoordinator(epoch.value, clock), clock, Dispatchers.Default,
        )
        io.files[file.value] = withFirstCategory(resource("backup/backup-v3-populated.json")) { it.with("color", JsonPrimitive("#3a7bd5")) }

        assertEquals("#3a7bd5", assertIs<LoadOutcome.Loaded>(controller.load(file)).snapshot.categories.first().color)
    }

    @Test
    fun aVersion2FileWhoseCategoryCarriesAColorIsRefusedAndTheDatabaseIsUntouched() {
        val bytes = withFirstCategory(resource("backup/backup-v2-populated.json")) { it.with("color", JsonPrimitive("teal")) }
        assertRefusedWithoutWriting(
            bytes,
            BackupProblem.InvalidContent("categories", "sections.categories.[0].color: unknown key"),
        )
    }
}
