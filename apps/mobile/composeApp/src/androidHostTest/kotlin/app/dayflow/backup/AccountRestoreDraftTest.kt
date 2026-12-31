package app.dayflow.backup

import androidx.lifecycle.ViewModelStore
import app.dayflow.data.CategoryRepository
import app.dayflow.data.DataEpochCounter
import app.dayflow.data.DayflowDatabase
import app.dayflow.data.PlannerWriter
import app.dayflow.data.RoomBackupStore
import app.dayflow.data.RoomEditorDraftStore
import app.dayflow.data.RoomPlannerPreferences
import app.dayflow.data.TaskRepository
import app.dayflow.data.TestDatabases
import app.dayflow.planner.TaskEditorState
import app.dayflow.planner.WeekContent
import app.dayflow.planner.WeeklyPlannerViewModel
import app.dayflow.testing.TestCategories
import app.dayflow.testing.TestClock
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.TimeZone
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The open editor around a restore into the account (V3-17): its draft is stored first, and the stored one reopens after it. */
@RunWith(RobolectricTestRunner::class)
class AccountRestoreDraftTest {
    private val databases = TestDatabases()
    private val clock = TestClock(Instant.parse("2026-12-07T08:00:00Z"))
    private val epoch = DataEpochCounter()
    private val coordinator = RestoreCoordinator(epoch.value, clock)
    private val main = Dispatchers.Default.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + main)

    @AfterTest
    fun tearDown() {
        runBlocking { scope.coroutineContext.job.cancelAndJoin() }
        databases.closeAndDeleteAll()
    }

    private suspend fun <T> onMain(action: () -> T): T = withContext(main) { action() }

    /** Real time only bounds a hang. */
    private suspend fun <T : Any> await(what: String, read: () -> T?): T = checkNotNull(
        withContext(Dispatchers.Default) {
            withTimeout(20.seconds) {
                var value = onMain(read)
                while (value == null) {
                    delay(5.milliseconds)
                    value = onMain(read)
                }
                value
            }
        },
    ) { what }

    private suspend fun planner(database: DayflowDatabase): WeeklyPlannerViewModel {
        val planner = onMain {
            WeeklyPlannerViewModel(
                TaskRepository(database, clock, epoch = epoch), clock, { TimeZone.UTC }, RoomEditorDraftStore(database, epoch),
                CategoryRepository(database, clock, epoch), RoomPlannerPreferences(database, epoch), CoroutineScope(SupervisorJob(scope.coroutineContext.job) + main), restore = coordinator,
            )
        }
        await("the week") { planner.uiState.content as? WeekContent.Loaded }
        return planner
    }

    /** As the part of the restore on this device ends, with [replace] as what it writes. */
    private suspend fun restore(planner: WeeklyPlannerViewModel, replace: suspend (Long) -> Unit): TaskEditorState {
        val id = assertNotNull(coordinator.begin())
        replace(id)
        coordinator.finish(id, RestoreOutcome.AccountRestored(summary = null))
        onMain { planner.onRestoreFinished(id) }
        return await("the editor") { planner.uiState.editor }
    }

    /** m1: the draft of the backup reopens. */
    @Test
    fun theRestoredDraftReopens() = runBlocking {
        val database = databases.open(databases.newName())
        val planner = planner(database)
        val editor = restore(planner) { id -> RoomBackupStore(database, epoch).replaceAll(populatedSnapshot(), id) }
        assertEquals("Draft \u270f\ufe0f", editor.fields.title)
    }

    /** m1, m5: what was typed a moment before is stored when the flush returns, and it reopens when the restore keeps it. */
    @Test
    fun theKeptDraftReopens() = runBlocking {
        val database = databases.open(databases.newName())
        val planner = planner(database)
        onMain {
            planner.startNewTask(TestCategories.FITNESS.id)
            planner.updateTitle("Typed just now")
        }
        withContext(Dispatchers.Default) { withTimeout(20.seconds) { coordinator.flushDraft() } }
        assertEquals(listOf("Typed just now"), database.backupDao().drafts().map { it.title })
        val editor = restore(planner) { PlannerWriter(database, epoch).replace { } }
        assertEquals("Typed just now", editor.fields.title)
    }

    /** A planner that is gone is not asked, and its successor is. */
    @Test
    fun onlyTheLivingPlannerIsAsked() = runBlocking {
        val database = databases.open(databases.newName())
        val first = planner(database)
        val second = planner(database)
        onMain {
            // What the framework calls when the screen is finished.
            ViewModelStore().apply { put("planner", first) }.clear()
            second.startNewTask(TestCategories.FITNESS.id)
            second.updateTitle("Of the second")
        }
        withContext(Dispatchers.Default) { withTimeout(20.seconds) { coordinator.flushDraft() } }
        assertEquals(listOf("Of the second"), database.backupDao().drafts().map { it.title })
    }

    /** The other way round: a second planner that has come and gone does not stop the first from being asked. */
    @Test
    fun thePlannerThatStaysIsStillAsked() = runBlocking {
        val database = databases.open(databases.newName())
        val first = planner(database)
        val second = planner(database)
        onMain {
            ViewModelStore().apply { put("planner", second) }.clear()
            first.startNewTask(TestCategories.FITNESS.id)
            first.updateTitle("Of the first")
        }
        assertTrue(coordinator.hasUnstoredText)
        assertEquals(DraftFlush.STORED, withContext(Dispatchers.Default) { withTimeout(20.seconds) { coordinator.flushDraft() } })
        assertEquals(listOf("Of the first"), database.backupDao().drafts().map { it.title })
        assertFalse(coordinator.hasUnstoredText)
    }
}
