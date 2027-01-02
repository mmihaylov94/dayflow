package app.dayflow.sync.bootstrap

import app.dayflow.account.PlannerAccess
import app.dayflow.account.SetupFailure
import app.dayflow.data.CategoryRepository
import app.dayflow.data.DataEpochCounter
import app.dayflow.data.DayflowDatabase
import app.dayflow.data.PlannerWriter
import app.dayflow.data.TestDatabases
import app.dayflow.data.WriteOrigin
import app.dayflow.data.assertCaptureConsistent
import app.dayflow.data.exec
import app.dayflow.data.hasUserData
import app.dayflow.data.outbox
import app.dayflow.data.rawRows
import app.dayflow.sync.SyncSession
import app.dayflow.sync.migration.OwnerAnswer
import app.dayflow.sync.migration.SetupRecord
import app.dayflow.sync.migration.SetupStore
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

/** Whether there is a planner to show, without a session unless one is given. Whose it is does not matter here. */
internal suspend fun RoomBindingCoordinator.isPlannerReady(session: SyncSession? = null): Boolean =
    standing(session).access.let { it != PlannerAccess.UNKNOWN && it != PlannerAccess.DOWNLOADING }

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
        assertEquals(BindingStep.QUESTION, coordinator(this).ensure(session, EMAIL), message)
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
            assertFalse(hasUserData(), "not committed, so a look before the transaction would miss it")
            val step = async(Dispatchers.Default) { coordinator(this@fresh).ensure(session, EMAIL) }
            mayCommit.complete(Unit)
            write.await()
            assertEquals(BindingStep.QUESTION, step.await())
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
        updateCategory(category.id, "Sport", category.icon, category.paint)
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

    /** [preferences] that are left. Data that stays keeps its owner. */
    private suspend fun DayflowDatabase.assertReset(vararg preferences: String = arrayOf("show_completed")) {
        for (table in metadata - "sync_state") assertEquals(emptyList(), rawRows("SELECT * FROM $table"), table)
        assertEquals(preferences.toList(), rawRows("SELECT `key` FROM app_preferences ORDER BY `key`").map { it.single() })
        assertEquals(listOf<String?>(null, null, null), rawRows("SELECT cursor, data_generation, last_synced_at FROM sync_state").single())
    }

    @Test
    fun aRestoredDatabaseKeepsItsDataAndItsOwnerAndForgetsTheBinding() = fresh {
        PlannerWriter(this, epoch).write(WriteOrigin.SEED) { listOf("goals", "tasks", "editor_draft", "sync_conflicts").forEach { insertAny(it) } }
        restored()
        val planner = everything() - metadata - "app_preferences" - "sqlite_sequence"

        assertEquals(BindingStep.INITIALIZE, coordinator(this).ensure(session, EMAIL), "it goes back into the account it came from")
        assertEquals(listOf<String?>("none", null, null, null, "0"), state())
        assertReset("account.data_owner", "show_completed")
        assertEquals(ACCOUNT, rawRows("SELECT value FROM app_preferences WHERE `key` = 'account.data_owner'").single().single())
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

    // Whose the data is.

    private val other = SyncSession("other-token", OTHER_ACCOUNT, HERE)

    private fun setups(database: DayflowDatabase) = SetupStore(database, epoch)

    private suspend fun DayflowDatabase.own(account: String = ACCOUNT) =
        exec("INSERT OR REPLACE INTO app_preferences (`key`, value) VALUES ('account.data_owner', '$account')")

    private suspend fun DayflowDatabase.stepAndAccess(session: SyncSession? = this@BindingCoordinatorTest.session) =
        coordinator(this).standing(session).let { it.step to it.access }

    /** Every state that a step depends on, for the account, for another one and without a session. */
    @Test
    fun theStepFollowsTheOwnerAndTheAnswer() = fresh {
        assertEquals(BindingStep.BOOTSTRAP to PlannerAccess.DOWNLOADING, stepAndAccess())
        assertEquals(BindingStep.NOT_SIGNED_IN to PlannerAccess.UNKNOWN, stepAndAccess(null))
        insertAny("goals")
        assertEquals(BindingStep.QUESTION to PlannerAccess.QUESTION, stepAndAccess())
        assertEquals(BindingStep.NOT_SIGNED_IN to PlannerAccess.QUESTION, stepAndAccess(null))
        assertTrue(coordinator(this).standing(null).hasUnclaimedData)

        own()
        assertEquals(BindingStep.INITIALIZE to PlannerAccess.READY, stepAndAccess())
        assertEquals(BindingStep.FOREIGN to PlannerAccess.FOREIGN, stepAndAccess(other))
        assertEquals(BindingStep.NOT_SIGNED_IN to PlannerAccess.FOREIGN, stepAndAccess(null), "nobody is signed in who may see it")
        assertFalse(coordinator(this).standing(null).hasUnclaimedData)

        setups(this).put(SetupRecord(ACCOUNT, ask = true))
        assertEquals(BindingStep.QUESTION to PlannerAccess.QUESTION, stepAndAccess())
        assertEquals(BindingStep.FOREIGN, stepAndAccess(other).first, "the question is about the owner's data")
        setups(this).put(SetupRecord(ACCOUNT, choice = OwnerAnswer.ACCOUNT_ONLY))
        assertEquals(BindingStep.INITIALIZE to PlannerAccess.DOWNLOADING, stepAndAccess())
        exec("UPDATE app_preferences SET value = '{' WHERE `key` = 'account.setup'")
        assertEquals(BindingStep.QUESTION, stepAndAccess().first, "nobody knows any more what was answered")

        setups(this).delete()
        bind()
        for (who in listOf(session, null)) assertEquals(PlannerAccess.READY, stepAndAccess(who).second)
        assertEquals(BindingStep.FOREIGN to PlannerAccess.FOREIGN, stepAndAccess(other))
        assertEquals(0, epoch.value.value)
    }

    /** An owner without data is only what is left of it. */
    @Test
    fun aDeviceWithoutDataBelongsToNobody() = fresh {
        own()
        setups(this).put(SetupRecord(ACCOUNT, notEmpty = true))
        assertEquals(BindingStep.BOOTSTRAP, coordinator(this).ensure(other, null))
        assertEquals(emptyList(), rawRows("SELECT `key` FROM app_preferences"))
        assertEquals(OTHER_ACCOUNT, state()[1])
    }

    /** The goal form's own draft names its account, so it is no data that somebody has to be asked about. A task draft is. */
    @Test
    fun aTaskDraftCountsAndAGoalFormDraftDoesNot() {
        fresh {
            exec("INSERT INTO app_preferences (`key`, value) VALUES ('goal_form_draft', '{}')")
            assertEquals(BindingStep.BOOTSTRAP, stepAndAccess().first)
        }
        fresh {
            insertAny("editor_draft")
            assertEquals(BindingStep.QUESTION, stepAndAccess().first)
        }
    }

    @Test
    fun whoeverAgreedAtTheSignInIsTheOwner() = fresh {
        insertAny("goals")
        coordinator(this).agree(session)
        assertEquals(ACCOUNT, setups(this).owner())
        coordinator(this).agree(other)
        assertEquals(ACCOUNT, setups(this).owner(), "an owner stays")
    }

    @Test
    fun anOpenQuestionIsNotAnsweredByASignIn() = fresh {
        insertAny("goals")
        setups(this).put(SetupRecord(ACCOUNT, ask = true))
        coordinator(this).agree(session)
        assertEquals(null, setups(this).owner())
        assertEquals(BindingStep.QUESTION, stepAndAccess().first)
    }

    @Test
    fun anAnswerIsTakenOnlyWhileItIsAskedFor() = fresh {
        assertFalse(coordinator(this).answer(session, OwnerAnswer.ADD), "no data")
        insertAny("goals")
        assertTrue(coordinator(this).answer(session, OwnerAnswer.ADD))
        assertEquals(ACCOUNT, setups(this).owner())
        val before = everything()
        for (answer in OwnerAnswer.entries) for (who in listOf(session, other)) assertFalse(coordinator(this).answer(who, answer))
        assertEquals(before, everything())
    }

    /** Whose session it is that cannot be read decides, so without one only the owner's own planner is said to open. */
    @Test
    fun withoutASessionItIsKnownWhetherThePlannerOpensForItsOwner() = fresh {
        suspend fun opens() = coordinator(this).standing(null).opensForOwner
        assertFalse(opens())
        insertAny("goals")
        assertFalse(opens(), "nobody owns it")
        own()
        assertTrue(opens())
        assertEquals(PlannerAccess.FOREIGN, stepAndAccess(null).second)
        setups(this).put(SetupRecord(ACCOUNT, ask = true))
        assertFalse(opens())
        setups(this).put(SetupRecord(ACCOUNT, choice = OwnerAnswer.ACCOUNT_ONLY))
        assertFalse(opens())
    }

    /** The owner has deleted everything before the set-up began. The download that follows closes nothing. */
    @Test
    fun aPlannerThatItsOwnerHasEmptiedStaysOpen() {
        for (isAdded in listOf(false, true)) fresh {
            own()
            assertEquals(BindingStep.BOOTSTRAP to PlannerAccess.READY, stepAndAccess())
            assertEquals(BindingStep.BOOTSTRAP to PlannerAccess.DOWNLOADING, stepAndAccess(other))
            assertEquals(BindingStep.BOOTSTRAP, coordinator(this).ensure(session, EMAIL))
            assertEquals("migrating", state().first())
            assertEquals(BindingStep.BOOTSTRAP to PlannerAccess.READY, stepAndAccess())
            assertEquals(PlannerAccess.READY, stepAndAccess(null).second)

            // A logout before the download: what was added meanwhile is the owner's, and otherwise nothing is anybody's.
            if (isAdded) PlannerWriter(this, epoch).write { insertAny("goals") }
            coordinator(this).abandon()
            assertEquals("none", state().first())
            assertEquals(ACCOUNT.takeIf { isAdded }, setups(this).owner())
            assertEquals(emptyList(), outbox())
            assertEquals(if (isAdded) BindingStep.FOREIGN else BindingStep.BOOTSTRAP, stepAndAccess(other).first)
        }
        // These were never open.
        for (setup in listOf(SetupRecord(ACCOUNT, ask = true), SetupRecord(ACCOUNT, choice = OwnerAnswer.ACCOUNT_ONLY))) fresh {
            own()
            setups(this).put(setup)
            repeat(2) {
                assertEquals(PlannerAccess.DOWNLOADING, stepAndAccess().second)
                coordinator(this).ensure(session, EMAIL)
            }
        }
    }

    /** A logout that keeps the data. */
    @Test
    fun theOwnerOutlivesALogoutUnlessTheQuestionIsOpen() {
        for (isAsked in listOf(false, true)) fresh {
            insertAny("goals")
            own()
            setups(this).put(SetupRecord(ACCOUNT, ask = isAsked, notEmpty = true, failure = SetupFailure.REFUSED))
            coordinator(this).abandon()
            assertEquals(ACCOUNT.takeUnless { isAsked }, setups(this).owner())
            assertEquals(SetupRecord(ACCOUNT), setups(this).find(ACCOUNT))
        }
    }

    /** The reset keeps the question, and nothing else that the other installation had found out. */
    @Test
    fun aRestoredDatabaseKeepsAnOpenQuestion() {
        for (isAsked in listOf(false, true)) fresh {
            PlannerWriter(this, epoch).write(WriteOrigin.SEED) { insertAny("goals") }
            own()
            setups(this).put(SetupRecord(ACCOUNT, ask = isAsked, notEmpty = true, damaged = 2))
            bind(state = "migrating", installation = "another")
            exec("UPDATE sync_state SET upload_mode = 'initial'")
            val step = if (isAsked) "\"choice\",\"mode\":null" else "\"upload\",\"mode\":\"initial\""
            val record = "{\"id\":\"x\",\"step\":$step,\"backup\":{\"path\":\"x/b\",\"seal\":{\"sha256\":\"0\",\"size\":1}}}"
            exec("INSERT INTO app_preferences (`key`, value) VALUES ('sync_migration', '$record')")
            assertEquals(if (isAsked) BindingStep.QUESTION else BindingStep.INITIALIZE, coordinator(this).ensure(session, EMAIL))
            assertEquals(SetupRecord(ACCOUNT, ask = isAsked), setups(this).find(ACCOUNT))
            assertEquals(ACCOUNT, setups(this).owner())
        }
    }

    @Test
    fun aBlockEndsWithAnotherVersionOnly() = fresh {
        for (failure in SetupFailure.entries - SetupFailure.STORAGE) {
            setups(this).put(SetupRecord(ACCOUNT, notEmpty = true, damaged = 2, failure = failure, appVersion = 4))
            assertTrue(setups(this).isBlocked(ACCOUNT, 4))
            assertFalse(setups(this).isBlocked(OTHER_ACCOUNT, 4), "it is about the account")
            assertFalse(setups(this).isBlocked(ACCOUNT, 5))
            assertEquals(SetupRecord(ACCOUNT, notEmpty = true), setups(this).find(ACCOUNT), "what is known about the account stays")
        }
        setups(this).put(SetupRecord(ACCOUNT, localFailures = 3, failure = SetupFailure.STORAGE))
        assertFalse(setups(this).isBlocked(ACCOUNT, 4), "a failure of this device is tried again without an end")
    }
}
