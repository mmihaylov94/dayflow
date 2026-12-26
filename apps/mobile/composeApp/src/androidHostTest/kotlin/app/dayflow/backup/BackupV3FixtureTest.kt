package app.dayflow.backup

import app.dayflow.data.CategoryRepository
import app.dayflow.data.RoomBackupStore
import app.dayflow.data.TestDatabases
import app.dayflow.task.CategoryColor
import app.dayflow.task.CategoryId
import app.dayflow.testing.TestClock
import java.io.File
import java.security.MessageDigest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private const val V3_FIXTURE_RESOURCE = "backup/backup-v3-populated.json"

/** The SHA-256 of the committed version 3 fixture's bytes: a changed file must be a deliberate, reviewed change. */
private const val V3_FIXTURE_SHA256 = "fbf528952d2755bbe3f4b7875d5662bf869cc723b40d47237f2b843ef35f76fc"

/**
 * The version 3 fixture (post-v2 smoke fixes, AC3.6): [v2FixtureSnapshot]'s data with a color on every category (all
 * eight keys and one well-typed unknown key, Q1), committed as bytes and pinned by SHA-256. It owns the "the encoder
 * still writes the committed bytes" check and the opt-in generator (`DAYFLOW_WRITE_BACKUP_FIXTURE=1`, which writes this
 * file only). It must decode to [v3FixtureSnapshot], validate, and restore losslessly (export, restore, export).
 */
@RunWith(RobolectricTestRunner::class)
class BackupV3FixtureTest {
    private val databases = TestDatabases()
    private val clock = TestClock(Instant.parse("2026-12-15T09:00:00Z"))

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private fun committedBytes(): ByteArray =
        assertNotNull(javaClass.classLoader?.getResourceAsStream(V3_FIXTURE_RESOURCE), "$V3_FIXTURE_RESOURCE is committed")
            .use { it.readBytes() }

    private fun encoded() = BackupCodec.encode(v3FixtureSnapshot(), v3FixtureMetadata, Sha256BackupDigest)

    @Test
    fun theCommittedFixtureIsPinned() {
        val sha = MessageDigest.getInstance("SHA-256").digest(committedBytes()).joinToString("") { "%02x".format(it) }
        assertEquals(V3_FIXTURE_SHA256, sha)
    }

    @Test
    fun theEncoderStillWritesTheCommittedBytes() {
        assertContentEquals(committedBytes(), encoded())
    }

    @Test
    fun theCommittedFixtureDecodesValidatesAndRestoresLosslessly() = runBlocking<Unit> {
        withTimeout(30.seconds) {
            val decoded = assertIs<BackupDecodeResult.Decoded>(BackupCodec.decode(committedBytes(), Sha256BackupDigest))
            assertEquals(v3FixtureMetadata, decoded.metadata)
            val literal = v3FixtureSnapshot()
            val expected = literal.copy(
                taskSeries = literal.taskSeries.map { if (it.id == "v2-series-weekly") it.copy(untilDate = "2026-12-30") else it },
            )
            assertEquals(expected, decoded.snapshot)
            assertIs<BackupValidation.Valid>(validateBackup(decoded.snapshot))

            val database = databases.open(databases.newName())
            RoomBackupStore(database).replaceAll(decoded.snapshot, 1L)
            val exported = RoomBackupStore(database).readSnapshot()
            assertEquals(decoded.snapshot.copy(reminderDelivery = emptyList()), exported, "restore then export is lossless")
            val again = assertIs<BackupDecodeResult.Decoded>(
                BackupCodec.decode(BackupCodec.encode(exported, v3FixtureMetadata, Sha256BackupDigest), Sha256BackupDigest),
            )
            assertEquals(exported, again.snapshot)

            // The app reads the restored colors: the eight keys as themselves, the unknown key kept and shown as Plum.
            val catalog = CategoryRepository(database, clock).observeCategories().first().associateBy { it.id.value }
            assertEquals(CategoryColor.CORAL, catalog.getValue("events").color)
            val odd = catalog.getValue("v2-cat-reading")
            assertEquals("ultraviolet" to CategoryColor.PLUM, odd.colorKey to odd.color)
            // The fixture carries the eight original keys (V2.1 added 24 more; the committed fixture is unchanged).
            val originalEight = setOf(
                CategoryColor.PLUM, CategoryColor.BLUE, CategoryColor.TEAL, CategoryColor.GREEN,
                CategoryColor.AMBER, CategoryColor.CORAL, CategoryColor.VIOLET, CategoryColor.SLATE,
            )
            assertEquals(originalEight, catalog.values.map { it.color }.toSet())
            assertEquals(CategoryId("v2-cat-reading"), odd.id)
        }
    }

    /** Opt-in generator: `DAYFLOW_WRITE_BACKUP_FIXTURE=1` rewrites only the version 3 fixture from [v3FixtureSnapshot]. */
    @Test
    fun generate() {
        assumeTrue(System.getenv("DAYFLOW_WRITE_BACKUP_FIXTURE") == "1")
        File("src/androidHostTest/resources/$V3_FIXTURE_RESOURCE").writeBytes(encoded())
    }
}

internal val v3FixtureMetadata = BackupMetadata(
    formatVersion = 3,
    provisional = false,
    createdAt = Instant.parse("2026-12-15T09:00:00Z"),
    appVersion = BackupAppVersion("v3-fixture", 0),
    // Fixed at the schema the v3 fixture was written with, like the v2 fixture (R1 m1): a later schema bump must not
    // change the committed bytes.
    roomSchemaVersion = 14,
)

/** [v2FixtureSnapshot] with a color on every category: all eight keys, and `ultraviolet`, which renders as Plum. */
internal fun v3FixtureSnapshot(): BackupSnapshot {
    val colors = mapOf(
        "fitness" to "green",
        "work_tasks" to "blue",
        "personal_development" to "teal",
        "v2-cat-health" to "amber",
        "events" to "coral",
        "shopping" to "violet",
        "random" to "slate",
        "v2-cat-reading" to "ultraviolet",
    )
    val v2 = v2FixtureSnapshot()
    // Plum is the eighth key: the renamed default keeps it explicitly.
    return v2.copy(
        categories = v2.categories.map { it.copy(color = colors.getValue(it.id)) } +
            CategoryRecord("v3-cat-plum", "Пеперуди", "label", 8, 1_797_000_000_040L, 1_797_000_000_040L, color = "plum"),
    )
}
