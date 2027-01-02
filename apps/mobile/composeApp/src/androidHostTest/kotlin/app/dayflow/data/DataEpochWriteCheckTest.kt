package app.dayflow.data

import app.dayflow.backup.populatedSnapshot
import app.dayflow.backup.tableDump
import app.dayflow.goals.GoalId
import app.dayflow.lists.ListCreated
import app.dayflow.lists.ListKind
import app.dayflow.task.CategoryColor
import app.dayflow.task.CategoryIcon
import app.dayflow.task.CategoryId
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.WeekStart
import app.dayflow.task.paint
import app.dayflow.testing.TestCategories
import app.dayflow.testing.TestClock
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalDate
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The data epoch (rev 002 section 6.2): every repository write helper checks it first inside its transaction, so a
 * write that started before a restore (tagged with the old epoch) writes nothing into the restored data.
 */
@RunWith(RobolectricTestRunner::class)
class DataEpochWriteCheckTest {
    private val databases = TestDatabases()
    private val clock = TestClock(Instant.parse("2026-12-07T08:00:00Z"))
    private val epoch = DataEpochCounter()

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    @Test
    fun anUntaggedOrCurrentWriteProceedsAndAStaleOneIsRejected() = runTest(timeout = 30.seconds) {
        epoch.requireCurrent()
        withContext(DataEpoch(0)) { epoch.requireCurrent() }

        assertEquals(1, epoch.advance())

        val superseded = assertFailsWith<DataSupersededException> {
            withContext(DataEpoch(0)) { epoch.requireCurrent() }
        }
        assertEquals(0, superseded.startedUnder)
        assertEquals(1, superseded.current)
        withContext(DataEpoch(1)) { epoch.requireCurrent() }
    }

    /** StaleEpochRepositoryTest: each repository's write helper rejects a stale write before writing anything. */
    @Test
    fun everyRepositoryRejectsAStaleWriteAndWritesNothing() = runBlocking<Unit> {
        withTimeout(30.seconds) {
            val database = databases.open(databases.newName())
            val tasks = TaskRepository(database, clock, epoch = epoch)
            val lists = ListRepository(database, clock, epoch = epoch)
            val categories = CategoryRepository(database, clock, epoch)
            val goals = GoalRepository(database, clock, epoch)
            val preferences = RoomPlannerPreferences(database, epoch)
            val drafts = RoomEditorDraftStore(database, epoch)
            val stale = DataEpoch(epoch.value.value)
            epoch.advance()
            val before = database.tableDump()

            withContext(stale) {
                assertFailsWith<DataSupersededException> {
                    tasks.createTask(
                        TaskDraft(
                            title = "Stale",
                            categoryId = TestCategories.WORK_TASKS.id,
                            notes = null,
                            weekStart = WeekStart.containing(LocalDate.parse("2026-12-07")),
                            dueDate = null,
                            repeat = null,
                            reminderAt = null,
                        ),
                        LocalDate.parse("2026-12-07"),
                        TaskId.random(),
                    )
                }
                assertFailsWith<DataSupersededException> { lists.createList("Stale", ListKind.LIST) }
                assertFailsWith<DataSupersededException> { categories.createCategory(CategoryId("stale"), "Stale") }
                // AC3.8: the Edit write (name, icon and color) and the name-only rename are epoch-checked as well.
                assertFailsWith<DataSupersededException> {
                    categories.updateCategory(TestCategories.FITNESS.id, "Gym", CategoryIcon.LABEL, CategoryColor.CORAL.paint)
                }
                assertFailsWith<DataSupersededException> { categories.renameCategory(TestCategories.FITNESS.id, "Gym") }
                assertFailsWith<DataSupersededException> { goals.deleteGoal(GoalId("none")) }
                assertFailsWith<DataSupersededException> { preferences.setShowCompleted(false) }
                assertFailsWith<DataSupersededException> { drafts.clear() }
            }

            assertEquals(before, database.tableDump())
            withContext(DataEpoch(epoch.value.value)) {
                assertIs<ListCreated>(lists.createList("Current", ListKind.LIST))
            }
        }
    }

    // A write that a reset or repair refused

    @Test
    fun onlyReplacementsThatKeepTheDataLetTheScreensGoOn() {
        assertTrue(epoch.value.keepsDataSince(0))
        epoch.advance(keepsViews = true)
        epoch.advance(keepsViews = true)
        assertTrue(epoch.value.keepsDataSince(0))

        epoch.advance()
        epoch.advance(keepsViews = true)
        assertEquals(4, epoch.value.value)
        assertFalse(epoch.value.keepsDataSince(2), "other data came in between, also when a screen sees only the last epoch")
        assertTrue(epoch.value.keepsDataSince(3))
        assertFalse(MutableStateFlow(1L).keepsDataSince(0), "an unknown source counts as other data")
    }

    /** Runs [operation] as a screen that shows epoch 0 does. */
    private suspend fun <R> fromTheScreen(operation: suspend () -> R): R = withContext(DataEpoch(0)) { epoch.value.repeatingOnReset(operation) }

    @Test
    fun aRefusedWriteIsRepeatedOnceUnderTheNewEpoch() = runTest {
        val seen = ArrayList<Long?>()
        epoch.advance(keepsViews = true)
        val result = fromTheScreen {
            seen += currentCoroutineContext()[DataEpoch]?.value
            epoch.requireCurrent()
            "stored"
        }
        assertEquals("stored", result)
        assertEquals(listOf<Long?>(0, 1), seen)
    }

    @Test
    fun aWriteThatIsRefusedTwiceIsAnOrdinaryFailure() = runTest {
        var runs = 0
        assertFailsWith<WriteInterruptedException> {
            fromTheScreen {
                runs++
                epoch.advance(keepsViews = true)
                epoch.requireCurrent()
            }
        }
        assertEquals(2, runs)
    }

    @Test
    fun anOperationWhoseBeginningIsStoredIsNeverRepeated() = runTest {
        var stored = 0
        assertFailsWith<WriteInterruptedException> {
            fromTheScreen {
                epoch.requireCurrent()
                stored++
                epoch.advance(keepsViews = true)
                epoch.requireCurrent()
            }
        }
        assertEquals(1, stored)
    }

    @Test
    fun aRepeatThatNoLongerFitsIsNotPassedOverInSilence() = runTest {
        epoch.advance(keepsViews = true)
        assertFailsWith<WriteInterruptedException> {
            fromTheScreen {
                epoch.requireCurrent()
                require(false) { "The place is gone" }
            }
        }
    }

    @Test
    fun afterOtherDataARefusedWriteEndsInSilence() = runTest {
        var runs = 0
        epoch.advance()
        assertFailsWith<DataSupersededException> { fromTheScreen { runs++; epoch.requireCurrent() } }
        assertEquals(1, runs)

        // The other data comes in between the reset and the repeat.
        val second = DataEpochCounter().also { it.advance(keepsViews = true) }
        assertFailsWith<DataSupersededException> {
            withContext(DataEpoch(0)) { second.value.repeatingOnReset { if (++runs == 3) second.advance(); second.requireCurrent() } }
        }
        assertEquals(3, runs)

        // Without a source of epochs, or without a tag, nothing is repeated.
        val none: StateFlow<Long>? = null
        assertEquals("once", none.repeatingOnReset { "once" })
        assertEquals("once", epoch.value.repeatingOnReset { epoch.requireCurrent(); "once" })
    }

    /** A committed restore advances the epoch while it still holds the writer; writes from before it are rejected. */
    @Test
    fun aRestoreAdvancesTheEpochAndSupersedesEarlierWrites() = runBlocking<Unit> {
        withTimeout(30.seconds) {
            val database = databases.open(databases.newName()).also { it.disableCapture() }
            val lists = ListRepository(database, clock, epoch = epoch)
            val before = DataEpoch(epoch.value.value)

            val advanced = RoomBackupStore(database, epoch = epoch).replaceAll(populatedSnapshot(), 1L)

            assertEquals(1, advanced)
            assertEquals(1, epoch.value.value)
            val restored = database.tableDump()
            withContext(before) {
                assertFailsWith<DataSupersededException> { lists.createList("From before", ListKind.LIST) }
            }
            assertEquals(restored, database.tableDump())
        }
    }

    @Test
    fun aFailedRestoreLeavesTheEpochUnchanged() = runBlocking<Unit> {
        withTimeout(30.seconds) {
            val database = databases.open(databases.newName()).also { it.disableCapture() }
            val store = RoomBackupStore(database, epoch) { _, _ -> error("injected") }
            assertFailsWith<IllegalStateException> { store.replaceAll(populatedSnapshot(), 1L) }
            assertEquals(0, epoch.value.value)
        }
    }
}
