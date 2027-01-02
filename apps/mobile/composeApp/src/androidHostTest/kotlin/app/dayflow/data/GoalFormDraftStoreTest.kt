package app.dayflow.data

import app.dayflow.goals.GoalDraft
import app.dayflow.goals.GoalId
import app.dayflow.goals.GoalKind
import app.dayflow.goals.GoalLinkChanges
import app.dayflow.goals.GoalStatus
import app.dayflow.task.TaskId
import app.dayflow.testing.testOutcome
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The unsaved goal form: it comes back exactly as typed, belongs to this device alone and is never a goal. */
@RunWith(RobolectricTestRunner::class)
class GoalFormDraftStoreTest {
    private val databases = TestDatabases()
    private val name = databases.newName()

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private val baseline = testOutcome("g", "Find a job", GoalStatus.PAUSED, "Old", null, LocalDate(2027, 1, 4), null)
    private val initial = GoalDraft("Find a job", GoalKind.OUTCOME, "0", "", "0", "Old", "", LocalDate(2027, 1, 4), null, GoalStatus.PAUSED)
    private val edit = GoalFormDraft("account-1", GoalId("g"), GoalId("g"), initial.copy(name = "  Find  ", plan = "\n"), initial, baseline,
        GoalLinkChanges(setOf(TaskId("a"), TaskId("b")), setOf(TaskId("c"))))

    /** Every field as typed, also what no goal could be saved with. */
    private val new = GoalFormDraft(
        "account-1", null, GoalId("new"),
        GoalDraft(" ", GoalKind.NUMERIC, "ten", "км", "-1,", "x".repeat(10_001), "\uD83C\uDFC3\n\"", LocalDate(2027, 3, 1), LocalDate(2027, 1, 1)),
        GoalDraft("", GoalKind.NUMERIC), null,
    )

    @Test
    fun theFormSurvivesAReopenAsTyped() = runTest {
        for (draft in listOf(edit, new)) {
            val database = databases.open(name)
            RoomGoalFormDraftStore(database).save(draft)
            databases.close(database)
            val reopened = databases.open(name)
            assertEquals(draft, RoomGoalFormDraftStore(reopened).load())
            assertEquals(0, reopened.count("goals"))
            databases.close(reopened)
        }
    }

    @Test
    fun aSaveReplacesAndAClearRemovesTheOneForm() = runTest {
        val database = databases.open(name)
        val store = RoomGoalFormDraftStore(database)
        assertNull(store.load())
        store.clear()
        store.save(edit)
        store.save(new)
        assertEquals(new, store.load())
        assertEquals(1, database.count("app_preferences"))
        store.clear()
        assertNull(store.load())
        assertEquals(0, database.count("app_preferences"))
    }

    @Test
    fun aFormThatCannotBeReadIsNoForm() = runTest {
        val database = databases.open(name)
        val store = RoomGoalFormDraftStore(database)
        store.save(edit)
        val stored = database.rawRows("SELECT value FROM app_preferences").single().single()!!
        val broken = listOf(
            "", "no json", "{}", stored.replace("\"version\":1", "\"version\":2"), stored.replace("2027-01-04", "2027-02-30"),
            stored.replace("outcome", "streak"), stored.replace("paused", "late"), stored.replaceFirst("{", "{\"later\":1,"),
        )
        for (text in broken) {
            database.preferencesDao().putValue(PREFERENCE_GOAL_FORM_DRAFT, text)
            assertNull(store.load(), text)
        }
        store.save(new)
        assertEquals(new, store.load())
    }

    @Test
    fun theFormIsNeitherCapturedNorBackedUpAndALocalRestoreRemovesIt() = runTest {
        val database = databases.open(name)
        database.disableCapture()
        val store = RoomGoalFormDraftStore(database)
        val backup = RoomBackupStore(database)
        val before = backup.readSnapshot()
        store.save(edit)
        assertEquals(before, backup.readSnapshot())
        backup.replaceAll(before, 1L)
        assertNull(store.load())

        database.enableCapture()
        store.save(edit)
        assertEquals(edit, store.load())
        assertEquals(emptyList(), database.outbox())
    }

    /** A form opened before a restore must not come back into the data after it. */
    @Test
    fun aFormFromBeforeAReplacementIsNotStored() = runTest {
        val database = databases.open(name)
        val epoch = DataEpochCounter()
        val store = RoomGoalFormDraftStore(database, epoch)
        val opened = DataEpoch(epoch.value.value)
        epoch.advance()
        assertFailsWith<DataSupersededException> { withContext(opened) { store.save(edit) } }
        assertNull(store.load())
    }

    @Test
    fun theTextNeverShowsInALog() {
        assertFalse("Find" in edit.toString())
    }
}
