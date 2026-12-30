package app.dayflow.sync.bootstrap

import app.dayflow.data.CategoryRepository
import app.dayflow.data.DataEpochCounter
import app.dayflow.data.DayflowDatabase
import app.dayflow.data.PlannerWriter
import app.dayflow.data.TestDatabases
import app.dayflow.data.WriteOrigin
import app.dayflow.data.assertCaptureConsistent
import app.dayflow.data.exec
import app.dayflow.data.outbox
import app.dayflow.data.rawRows
import app.dayflow.sync.SyncSession
import app.dayflow.sync.pull.ACCOUNT
import app.dayflow.sync.pull.OTHER_ACCOUNT
import app.dayflow.task.CategoryId
import app.dayflow.testing.TestClock
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private const val HERE = "synthetic-installation"
private const val EMAIL = "sam@example.invalid"

/** Every row of every table, so a comparison shows any change at all. */
internal suspend fun DayflowDatabase.everything(): Map<String, List<List<String?>>> =
    rawRows("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'android_%' ORDER BY name").map { checkNotNull(it.single()) }
        .associateWith { rawRows("SELECT * FROM `$it`") }

/** One row of [table] with a value in every column. */
internal suspend fun DayflowDatabase.insertAny(table: String) {
    val columns = rawRows("PRAGMA table_info($table)")
    exec("INSERT INTO $table (${columns.joinToString { "`${it[1]}`" }}) VALUES (${columns.joinToString { if (it[2] == "INTEGER") "1" else "'x'" }})")
}

/** Which installations are bound, and that no other one is changed ([RoomBindingCoordinator]). */
@RunWith(RobolectricTestRunner::class)
class BindingCoordinatorTest {
    private val databases = TestDatabases()
    private val epoch = DataEpochCounter()
    private val session = SyncSession("synthetic-token", ACCOUNT, HERE)

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private fun coordinator(database: DayflowDatabase, installation: String = HERE) = RoomBindingCoordinator(database, epoch) { installation }

    /** Runs [block] on a new installation. */
    private fun fresh(block: suspend DayflowDatabase.() -> Unit) = runBlocking { databases.open(databases.newName()).block() }

    private suspend fun DayflowDatabase.state() =
        rawRows("SELECT binding_state, account_id, email, installation_id, capture_enabled FROM sync_state").single()

    private suspend fun DayflowDatabase.bind(state: String = "bound", installation: String = HERE) = exec(
        "UPDATE sync_state SET binding_state = '$state', account_id = '$ACCOUNT', email = '$EMAIL', installation_id = '$installation', " +
            "capture_enabled = 1, cursor = 7, data_generation = 2, last_tx_seq = 40, last_synced_at = 9",
    )

    // The table of the plan, section C7.

    @Test
    fun aSessionBindsAnInstallationWithoutData() = fresh {
        assertFalse(coordinator(this).isPlannerReady())
        assertEquals(BindingStep.BOOTSTRAP, coordinator(this).ensure(session, EMAIL))
        assertEquals(listOf<String?>("migrating", ACCOUNT, EMAIL, HERE, "1"), state())
        assertFalse(coordinator(this).isPlannerReady(), "the account's data is not there yet")
    }

    @Test
    fun withoutASessionNothingIsBound() = fresh {
        val before = everything()
        assertEquals(BindingStep.NOT_SIGNED_IN, coordinator(this).ensure(null, null))
        assertEquals(before, everything())
        assertFalse(coordinator(this).isPlannerReady())
    }

    @Test
    fun aBindingInProgressIsResumed() = fresh {
        coordinator(this).ensure(session, EMAIL)
        val before = everything()
        assertEquals(BindingStep.BOOTSTRAP, coordinator(this).ensure(session, EMAIL))
        assertEquals(before, everything(), "also after a process death, and it writes nothing")
        assertEquals(BindingStep.NOT_SIGNED_IN, coordinator(this).ensure(null, null))
        assertEquals(before, everything())
    }

    /** What V3-17's upload will leave: its edits are captured, so its planner stays open (AC-MG13). */
    @Test
    fun aBindingInProgressWithDataIsResumedToo() = fresh {
        coordinator(this).ensure(session, EMAIL)
        exec("INSERT INTO sync_tx_context (id, origin, tx_seq) VALUES (1, 'user', 1)")
        insertAny("goals")
        exec("DELETE FROM sync_tx_context")
        assertEquals(BindingStep.BOOTSTRAP, coordinator(this).ensure(session, EMAIL))
        assertTrue(coordinator(this).isPlannerReady())
    }

    @Test
    fun aBoundInstallationIsReady() = fresh {
        bind()
        val before = everything()
        assertEquals(BindingStep.READY, coordinator(this).ensure(session, EMAIL))
        assertEquals(BindingStep.NOT_SIGNED_IN, coordinator(this).ensure(null, null))
        assertEquals(before, everything())
        assertTrue(coordinator(this).isPlannerReady(), "also without a session, and with an account that is empty")
    }

    @Test
    fun aNewEmailOfTheSameAccountIsKept() = fresh {
        coordinator(this).ensure(session, null)
        assertEquals(null, state()[2])
        coordinator(this).ensure(session, EMAIL)
        assertEquals(EMAIL, state()[2])
        coordinator(this).ensure(SyncSession("other", OTHER_ACCOUNT, HERE), "other@example.invalid")
        assertEquals(listOf<String?>(ACCOUNT, EMAIL), state().subList(1, 3), "another account changes nothing")
    }

    // User data.

    @Test
    fun anyRowOfTheUserAloneMakesAnInstallationNotFresh() {
        val tables = listOf(
            "tasks", "task_series", "task_checklist_items", "series_checklist_items", "lists", "list_items", "goals", "categories",
            "editor_draft", "editor_draft_items", "editor_draft_removed_items", "checklist_trips", "checklist_trip_items", "sync_conflicts",
        )
        for (table in tables) fresh {
            insertAny(table)
            assertUntouched(table)
        }
    }

    @Test
    fun aChangedDefaultCategoryIsUserData() {
        val changes = listOf(
            "UPDATE categories SET name = 'Sport', name_key = 'sport' WHERE id = 'fitness'",
            "UPDATE categories SET icon = 'eco' WHERE id = 'fitness'",
            "UPDATE categories SET color = 'teal' WHERE id = 'fitness'",
            "UPDATE categories SET sort_key = 'zz' WHERE id = 'work_tasks'",
            "DELETE FROM categories WHERE id = 'random'",
        )
        for (change in changes) fresh {
            exec(change)
            assertUntouched(change)
        }
    }

    private suspend fun DayflowDatabase.assertUntouched(message: String) {
        val before = everything()
        assertEquals(BindingStep.NOT_FRESH, coordinator(this).ensure(session, EMAIL), message)
        coordinator(this).abandon()
        assertEquals(before, everything(), message)
        assertTrue(coordinator(this).isPlannerReady(), message)
        assertEquals(0, epoch.value.value, message)
    }

    @Test
    fun settingsAreNoUserData() = fresh {
        exec("INSERT INTO app_preferences (`key`, value) VALUES ('show_completed', 'false')")
        exec("INSERT INTO collapsed_categories (category_id) VALUES ('fitness')")
        assertEquals(BindingStep.BOOTSTRAP, coordinator(this).ensure(session, EMAIL))
        assertEquals(listOf(listOf<String?>("fitness")), rawRows("SELECT category_id FROM collapsed_categories"))
    }

    // Writes around the start.

    @Test
    fun aWriteJustBeforeTheStartIsSeen() = fresh {
        val isWriting = CompletableDeferred<Unit>()
        val mayCommit = CompletableDeferred<Unit>()
        coroutineScope {
            val write = async(Dispatchers.Default) {
                PlannerWriter(this@fresh, epoch).write {
                    insertAny("goals")
                    isWriting.complete(Unit)
                    mayCommit.await()
                }
            }
            isWriting.await()
            assertFalse(coordinator(this@fresh).isPlannerReady(), "not committed, so a look before the transaction would miss it")
            val step = async(Dispatchers.Default) { coordinator(this@fresh).ensure(session, EMAIL) }
            mayCommit.complete(Unit)
            write.await()
            assertEquals(BindingStep.NOT_FRESH, step.await())
        }
        assertEquals(listOf("none", "0"), state().let { listOf(it.first(), it.last()) })
    }

    @Test
    fun aWriteAfterTheStartIsCaptured() = fresh {
        coordinator(this).ensure(session, EMAIL)
        CategoryRepository(this, TestClock(Instant.parse("2026-12-28T09:00:00Z")), epoch).renameFitness()
        assertEquals(listOf("update"), outbox().map { it.kind }.distinct())
        assertCaptureConsistent()
    }

    private suspend fun CategoryRepository.renameFitness() {
        val category = checkNotNull(getCategory(CategoryId("fitness")))
        updateCategory(category.id, "Sport", category.icon, category.color)
    }

    @Test
    fun twoCallersStartOneBinding() = fresh {
        val steps = coroutineScope { List(4) { async(Dispatchers.Default) { coordinator(this@fresh).ensure(session, EMAIL) } }.awaitAll() }
        assertEquals(List(4) { BindingStep.BOOTSTRAP }, steps)
        assertEquals("migrating", state().first())
    }

    // A database restored by the operating system.

    private suspend fun DayflowDatabase.restored() {
        bind(installation = "another")
        exec("INSERT INTO sync_outbox (seq, tx_seq, entity, entity_id, kind, origin) VALUES (1, 40, 'goal', 'x', 'create', 'user')")
        exec("INSERT INTO sync_row_images (seq, column_name, value) VALUES (1, 'name', 'x')")
        for (table in listOf("sync_row_state", "sync_tombstones", "sync_stage_rows", "sync_stage_meta", "sync_replace_journal")) insertAny(table)
        exec("INSERT INTO app_preferences (`key`, value) VALUES ('sync_runtime', '{\"blocked\":\"auth\"}'), ('show_completed', 'false')")
    }

    private val metadata = setOf(
        "sync_state", "sync_outbox", "sync_row_images", "sync_row_state", "sync_tombstones", "sync_stage_rows", "sync_stage_meta", "sync_replace_journal",
    )

    private suspend fun DayflowDatabase.assertReset() {
        for (table in metadata - "sync_state") assertEquals(emptyList(), rawRows("SELECT * FROM $table"), table)
        assertEquals(listOf(listOf<String?>("show_completed")), rawRows("SELECT `key` FROM app_preferences"))
        assertEquals(listOf<String?>(null, null, null), rawRows("SELECT cursor, data_generation, last_synced_at FROM sync_state").single())
    }

    @Test
    fun aRestoredDatabaseKeepsItsDataAndForgetsTheAccount() = fresh {
        PlannerWriter(this, epoch).write(WriteOrigin.SEED) { listOf("goals", "tasks", "editor_draft", "sync_conflicts").forEach { insertAny(it) } }
        restored()
        val planner = everything() - metadata - "app_preferences" - "sqlite_sequence"

        assertEquals(BindingStep.NOT_FRESH, coordinator(this).ensure(session, EMAIL))
        assertEquals(listOf<String?>("none", null, null, null, "0"), state())
        assertReset()
        assertEquals(planner, everything() - metadata - "app_preferences" - "sqlite_sequence")
        assertEquals(1, epoch.value.value, "it is a replacement")
        assertTrue(coordinator(this).isPlannerReady())
        assertTrue(rawRows("SELECT last_tx_seq FROM sync_state").single().single()!!.toLong() >= 40, "conflict entries can name a transaction")
    }

    @Test
    fun aRestoredDatabaseIsResetWithoutASession() = fresh {
        restored()
        assertFalse(coordinator(this).isPlannerReady(), "the binding of another installation opens nothing")
        assertEquals(BindingStep.NOT_SIGNED_IN, coordinator(this).ensure(null, null))
        assertEquals("none", state().first())
        assertReset()
        val before = everything()
        coordinator(this).ensure(null, null)
        assertEquals(before, everything(), "once")
    }

    @Test
    fun aRestoredDatabaseWithoutDataIsFresh() = fresh {
        restored()
        assertEquals(BindingStep.BOOTSTRAP, coordinator(this).ensure(session, EMAIL))
        assertEquals(listOf<String?>("migrating", ACCOUNT, EMAIL, HERE, "1"), state())
        assertReset()
    }

    @Test
    fun aBindingInProgressIsRestoredToo() = fresh {
        bind(state = "migrating", installation = "another")
        assertEquals(BindingStep.NOT_SIGNED_IN, coordinator(this).ensure(null, null))
        assertEquals("none", state().first())
    }

    // Giving up.

    @Test
    fun anAbandonedStartLeavesAFreshInstallation() = fresh {
        coordinator(this).ensure(session, EMAIL)
        insertAny("sync_stage_rows")
        coordinator(this).abandon()
        assertEquals(listOf<String?>("none", null, null, null, "0"), state())
        assertEquals(emptyList(), rawRows("SELECT * FROM sync_stage_rows"))
        assertEquals(BindingStep.BOOTSTRAP, coordinator(this).ensure(SyncSession("other", OTHER_ACCOUNT, HERE), null))
        assertEquals(OTHER_ACCOUNT, state()[1])
    }

    @Test
    fun aBoundInstallationIsNotAbandoned() = fresh {
        bind()
        val before = everything()
        coordinator(this).abandon()
        assertEquals(before, everything())
    }
}
