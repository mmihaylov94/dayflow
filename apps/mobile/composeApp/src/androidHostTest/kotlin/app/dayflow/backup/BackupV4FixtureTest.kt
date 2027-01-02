package app.dayflow.backup

import app.dayflow.data.CategoryRepository
import app.dayflow.data.GoalRepository
import app.dayflow.data.RoomBackupStore
import app.dayflow.data.TestDatabases
import app.dayflow.goals.GoalKind
import app.dayflow.goals.GoalStatus
import app.dayflow.task.CategoryColor
import app.dayflow.task.CategoryPaint
import app.dayflow.task.paint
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
import kotlinx.datetime.LocalDate
import org.junit.Assume.assumeTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private const val V4_FIXTURE_RESOURCE = "backup/backup-v4-populated.json"

/** The SHA-256 of the committed version 4 fixture's bytes: a changed file must be a deliberate, reviewed change. */
private const val V4_FIXTURE_SHA256 = "16633e726dedd62dfbfff83e0ae8c25045f64fdb53da4e9c1affb99ae26bb7c2"

/**
 * The version 4 fixture (3.1.0 outcome goals and custom colors): [v3FixtureSnapshot]'s data with a category in a custom color and
 * outcomes of every status and every combination of dates, committed as bytes and pinned by SHA-256. It owns the "the encoder still writes the committed
 * bytes" check and the opt-in generator (`DAYFLOW_WRITE_BACKUP_FIXTURE=1`, which writes this file only). It must decode to
 * [v4FixtureSnapshot], validate, and restore losslessly (export, restore, export).
 */
@RunWith(RobolectricTestRunner::class)
class BackupV4FixtureTest {
    private val databases = TestDatabases()
    private val clock = TestClock(Instant.parse("2027-01-04T09:00:00Z"))

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private fun committedBytes(): ByteArray =
        assertNotNull(javaClass.classLoader?.getResourceAsStream(V4_FIXTURE_RESOURCE), "$V4_FIXTURE_RESOURCE is committed")
            .use { it.readBytes() }

    private fun encoded() = BackupCodec.encode(v4FixtureSnapshot(), v4FixtureMetadata, Sha256BackupDigest)

    @Test
    fun theCommittedFixtureIsPinned() {
        val sha = MessageDigest.getInstance("SHA-256").digest(committedBytes()).joinToString("") { "%02x".format(it) }
        assertEquals(V4_FIXTURE_SHA256, sha)
    }

    @Test
    fun theEncoderStillWritesTheCommittedBytes() {
        assertContentEquals(committedBytes(), encoded())
    }

    @Test
    fun theCommittedFixtureDecodesValidatesAndRestoresLosslessly() = runBlocking<Unit> {
        withTimeout(30.seconds) {
            val decoded = assertIs<BackupDecodeResult.Decoded>(BackupCodec.decode(committedBytes(), Sha256BackupDigest))
            assertEquals(v4FixtureMetadata, decoded.metadata)
            val literal = v4FixtureSnapshot()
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
                BackupCodec.decode(BackupCodec.encode(exported, v4FixtureMetadata, Sha256BackupDigest), Sha256BackupDigest),
            )
            assertEquals(exported, again.snapshot)

            val goals = GoalRepository(database, clock).observeGoals().first().map { it.goal }.associateBy { it.id.value }
            val full = goals.getValue("v4-goal-full")
            assertEquals(GoalKind.OUTCOME to GoalStatus.PAUSED, full.kind to full.status)
            assertEquals("Да намеря работа\n\nРед 2" to "1. CV 🎯\n2. Кандидатстване", full.description to full.plan)
            assertEquals(LocalDate(2027, 1, 4) to LocalDate(2027, 3, 31), full.startDate to full.targetDate)
            assertEquals(GoalStatus.ACHIEVED, goals.getValue("v4-goal-target").status)

            val colors = CategoryRepository(database, clock).observeCategories().first().associate { it.id.value to it.paint }
            assertEquals(CategoryPaint.Custom(0x3A7BD5), colors["v4-cat-custom"])
            assertEquals(CategoryColor.CORAL.paint to CategoryColor.PLUM.paint, colors["events"] to colors["v2-cat-reading"])
        }
    }

    /** Opt-in generator: `DAYFLOW_WRITE_BACKUP_FIXTURE=1` rewrites only the version 4 fixture from [v4FixtureSnapshot]. */
    @Test
    fun generate() {
        assumeTrue(System.getenv("DAYFLOW_WRITE_BACKUP_FIXTURE") == "1")
        File("src/androidHostTest/resources/$V4_FIXTURE_RESOURCE").writeBytes(encoded())
    }
}

internal val v4FixtureMetadata = BackupMetadata(
    formatVersion = 4,
    provisional = false,
    createdAt = Instant.parse("2027-01-04T09:00:00Z"),
    appVersion = BackupAppVersion("v4-fixture", 0),
    // Fixed at the schema the v4 fixture was written with (R1 m1): a later schema bump must not change the committed bytes.
    roomSchemaVersion = 17,
)

/** [v3FixtureSnapshot] with a custom color and with outcomes: every status, and both dates, one of them, the same day twice and none. */
internal fun v4FixtureSnapshot(): BackupSnapshot {
    val v3 = v3FixtureSnapshot()
    fun outcome(id: String, name: String, minute: Int, status: String = "active", description: String? = null, plan: String? = null, start: String? = null, target: String? = null) =
        GoalRecord(id, name, "outcome", 0, 0, null, 1_798_000_000_000L + minute, 1_798_000_000_000L + minute, status, description, plan, start, target)
    return v3.copy(
        categories = v3.categories +
            CategoryRecord("v4-cat-custom", "Градина", "yard", 9, 1_798_000_000_060L, 1_798_000_000_060L, color = "#3A7BD5"),
        goals = (
            v3.goals + listOf(
                outcome("v4-goal-full", "Нова работа", 1, "paused", "Да намеря работа\n\nРед 2", "1. CV 🎯\n2. Кандидатстване", "2027-01-04", "2027-03-31"),
                outcome("v4-goal-target", "Изпит", 2, "achieved", target = "2026-12-31"),
                outcome("v4-goal-start", "Навик", 3, plan = "Всеки ден", start = "2027-01-01"),
                outcome("v4-goal-day", "Преместване", 4, start = "2027-02-01", target = "2027-02-01"),
                outcome("v4-goal-bare", "Идея", 5),
            )
            ).sortedBy { it.id },
    )
}
