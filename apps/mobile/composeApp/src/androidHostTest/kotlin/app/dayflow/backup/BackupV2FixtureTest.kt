package app.dayflow.backup

import app.dayflow.data.RoomBackupStore
import app.dayflow.data.TestDatabases
import java.io.File
import java.security.MessageDigest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.time.Instant
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private const val V2_FIXTURE_RESOURCE = "backup/backup-v2-populated.json"

/**
 * The SHA-256 of the committed version 2 fixture (LF line endings): a changed file must be a deliberate, reviewed
 * change.
 */
private const val V2_FIXTURE_SHA256 = "8d2a29246ea7a02d584dd3739cf696af8a197f25f22739c14481a592e228e313"

/**
 * The frozen version 2 fixture (AC-BR7): a file this build writes, committed as bytes, with every section populated
 * (categories incl. a Cyrillic user category, a collapsed category, the backed-up preference, a linked-tasks and a
 * numeric goal with hundredths, goal links on a task and on the draft, series, subtasks, lists, legacy trips, the
 * draft with items, delivered marks). Rewritten only with `DAYFLOW_WRITE_BACKUP_FIXTURE=1`; otherwise it must decode
 * to the same snapshot, re-encode to the same bytes and restore into a database the app reads.
 */
@RunWith(RobolectricTestRunner::class)
class BackupV2FixtureTest {
    private val databases = TestDatabases()

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    /** The committed bytes with LF line endings (a Windows checkout with `core.autocrlf` may turn them into CRLF). */
    private fun committedBytes(): ByteArray =
        assertNotNull(javaClass.classLoader?.getResourceAsStream(V2_FIXTURE_RESOURCE), "$V2_FIXTURE_RESOURCE is committed")
            .use { it.readBytes() }
            .decodeToString()
            .replace("\r\n", "\n")
            .encodeToByteArray()

    private fun encoded() = BackupCodec.encode(v2FixtureSnapshot(), v2FixtureMetadata, Sha256BackupDigest)

    @Test
    fun theCommittedFixtureIsPinned() {
        val sha = MessageDigest.getInstance("SHA-256").digest(committedBytes()).joinToString("") { "%02x".format(it) }
        assertEquals(V2_FIXTURE_SHA256, sha)
    }

    @Test
    fun theEncoderStillWritesTheCommittedBytes() {
        assertContentEquals(committedBytes(), encoded())
    }

    @Test
    fun theCommittedFixtureDecodesAndRestores() = runBlocking<Unit> {
        val decoded = assertIs<BackupDecodeResult.Decoded>(BackupCodec.decode(committedBytes(), Sha256BackupDigest))
        assertEquals(v2FixtureMetadata, decoded.metadata)
        assertEquals(v2FixtureSnapshot(), decoded.snapshot)
        assertIs<BackupValidation.Valid>(validateBackup(decoded.snapshot))

        val database = databases.open(databases.newName())
        RoomBackupStore(database).replaceAll(decoded.snapshot, 1L)
        assertEquals(decoded.snapshot.copy(reminderDelivery = emptyList()), RoomBackupStore(database).readSnapshot())
    }

    /** Opt-in generator: `DAYFLOW_WRITE_BACKUP_FIXTURE=1` rewrites the committed fixture from [v2FixtureSnapshot]. */
    @Test
    fun generate() {
        assumeTrue(System.getenv("DAYFLOW_WRITE_BACKUP_FIXTURE") == "1")
        File("src/androidHostTest/resources/$V2_FIXTURE_RESOURCE").writeBytes(encoded())
    }
}

internal val v2FixtureMetadata = BackupMetadata(
    formatVersion = 2,
    provisional = false,
    createdAt = Instant.parse("2026-12-14T09:00:00Z"),
    appVersion = BackupAppVersion("v2-fixture", 0),
    roomSchemaVersion = 13,
)

/** [populatedSnapshot] plus a Bulgarian task in the user category linked to the goal, and a goal-linked draft. */
internal fun v2FixtureSnapshot(): BackupSnapshot {
    val base = populatedSnapshot()
    return base.copy(
        tasks = base.tasks + task("t4", title = "Купи МЛЯКО", categoryId = "user-1", completedAt = 6_000, goalId = "g1"),
        editorDraft = base.editorDraft.copy(draft = draft(categoryId = "user-1", goalId = "g2")),
    )
}
