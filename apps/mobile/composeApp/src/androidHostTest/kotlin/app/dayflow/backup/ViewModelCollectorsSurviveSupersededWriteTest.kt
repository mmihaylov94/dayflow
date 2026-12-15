package app.dayflow.backup

import app.dayflow.data.CategoryRepository
import app.dayflow.data.DataEpochCounter
import app.dayflow.data.GoalRepository
import app.dayflow.data.RoomBackupStore
import app.dayflow.data.RoomEditorDraftStore
import app.dayflow.data.RoomPlannerPreferences
import app.dayflow.data.TaskRepository
import app.dayflow.data.TestDatabases
import app.dayflow.goals.GoalDraft
import app.dayflow.goals.GoalId
import app.dayflow.goals.GoalKind
import app.dayflow.goals.ui.GoalListState
import app.dayflow.goals.ui.GoalsViewModel
import app.dayflow.planner.WeekContent
import app.dayflow.planner.WeeklyPlannerViewModel
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.WeekStart
import app.dayflow.testing.TestCategories
import app.dayflow.testing.TestClock
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A ViewModel write launched under the old data epoch that reaches storage after a restore committed is superseded
 * ([app.dayflow.data.DataSupersededException], a cancellation): it writes nothing, shows no error, and the ViewModel's
 * collectors keep running on the restored data (rev 002 section 6.6).
 */
@RunWith(RobolectricTestRunner::class)
class ViewModelCollectorsSurviveSupersededWriteTest {
    private val databases = TestDatabases()
    private val clock = TestClock(Instant.parse("2026-12-07T08:00:00Z"))
    private val epoch = DataEpochCounter()
    private val main = Dispatchers.Default.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + main)
    private val thisWeek = WeekStart.containing(LocalDate.parse("2026-12-07"))

    @AfterTest
    fun tearDown() {
        runBlocking { scope.coroutineContext.job.cancelAndJoin() }
        databases.closeAndDeleteAll()
    }

    private suspend fun <T> onMain(action: () -> T): T = withContext(main) { action() }

    private suspend fun <T> awaitOn(read: () -> T, predicate: (T) -> Boolean): T {
        var value = onMain(read)
        while (!predicate(value)) {
            delay(10.milliseconds)
            value = onMain(read)
        }
        return value
    }

    @Test
    fun aSupersededPlannerWriteLeavesItsCollectorsRunning() = runTest(timeout = 30.seconds) {
        realTime {
            val database = databases.open(databases.newName())
            val tasks = TaskRepository(database, clock, epoch = epoch)
            val preferences = RoomPlannerPreferences(database, epoch)
            val planner = onMain {
                WeeklyPlannerViewModel(
                    tasks, clock, { TimeZone.UTC }, RoomEditorDraftStore(database, epoch),
                    CategoryRepository(database, clock, epoch), preferences, scope,
                    goals = GoalRepository(database, clock, epoch),
                    restore = RestoreCoordinator(epoch.value, clock),
                )
            }
            awaitOn({ planner.uiState.content }) { it is WeekContent.Loaded }
            assertTrue(onMain { planner.uiState.showCompleted })

            // The backup keeps Show completed on (no stored row); the planner's toggle to off is superseded.
            val gate = RestoreGate()
            val restore = async {
                RoomBackupStore(database, epoch, gate.injector).replaceAll(populatedSnapshot().copy(appPreferences = emptyList()), 1L)
            }
            gate.holding.await()
            onMain { planner.toggleShowCompleted() }
            gate.release.complete(Unit)
            restore.await()

            val settled = awaitOn({ planner.uiState }) { it.showCompleted }
            assertNull(settled.message, "a superseded write shows no error")
            assertTrue(preferences.observeShowCompleted().first(), "the superseded write stored nothing")

            tasks.createTask(
                TaskDraft(title = "After the restore", categoryId = TestCategories.WORK_TASKS.id, notes = null, weekStart = thisWeek),
                LocalDate.parse("2026-12-07"),
                TaskId.random(),
            )
            awaitOn({ planner.uiState.content }) { content ->
                content is WeekContent.Loaded && content.groups.any { group -> group.tasks.any { it.title == "After the restore" } }
            }
            assertNull(onMain { planner.uiState.message })
        }
    }

    @Test
    fun aSupersededGoalsWriteLeavesItsCollectorsRunning() = runTest(timeout = 30.seconds) {
        realTime {
            val database = databases.open(databases.newName())
            val goals = GoalRepository(database, clock, epoch)
            val viewModel = onMain { GoalsViewModel(goals, scope, epoch.value) }
            awaitOn({ viewModel.uiState.goals }) { it is GoalListState.Loaded }

            val gate = RestoreGate()
            val restore = async { RoomBackupStore(database, epoch, gate.injector).replaceAll(populatedSnapshot(), 1L) }
            gate.holding.await()
            onMain {
                viewModel.startNewGoal()
                viewModel.updateName("Started before the restore")
                viewModel.selectKind(GoalKind.LINKED_TASKS)
                viewModel.updateTarget("5")
                viewModel.saveForm()
            }
            gate.release.complete(Unit)
            restore.await()

            val restored = awaitOn({ viewModel.uiState }) { state ->
                (state.goals as? GoalListState.Loaded)?.goals?.map { it.goal.id.value }?.toSet() == setOf("g1", "g2") &&
                    state.form?.isSaving != true
            }
            assertNull(restored.message, "a superseded write shows no error")
            assertTrue(restored.form?.failed != true)
            assertEquals(setOf("g1", "g2"), database.backupDao().goals().map { it.id }.toSet(), "it wrote nothing")

            goals.createGoal(GoalDraft("After the restore", GoalKind.LINKED_TASKS, "2"), GoalId("after"))
            awaitOn({ viewModel.uiState.goals }) { list ->
                list is GoalListState.Loaded && list.goals.any { it.goal.id == GoalId("after") }
            }
            assertNull(onMain { viewModel.uiState.message })
        }
    }
}
