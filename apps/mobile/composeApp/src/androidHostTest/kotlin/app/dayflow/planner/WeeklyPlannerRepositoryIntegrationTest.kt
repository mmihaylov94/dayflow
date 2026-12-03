package app.dayflow.planner

import app.dayflow.data.TaskRepository
import app.dayflow.data.TestDatabases
import app.dayflow.data.awaitMatching
import app.dayflow.task.Category
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskDraft
import app.dayflow.task.WeekStart
import app.dayflow.testing.TestClock
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The ViewModel against the real [TaskRepository]: Room emits on its own threads, so this checks that the repository
 * meets what the ViewModel expects from the fake. A single-threaded dispatcher stands in for the main thread; every
 * ViewModel call and state read goes through it, and waits run in real time.
 */
@RunWith(RobolectricTestRunner::class)
class WeeklyPlannerRepositoryIntegrationTest {

    private val databases = TestDatabases()
    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = WeekStart.containing(LocalDate.parse("2026-12-07"))
    private val main = Dispatchers.Default.limitedParallelism(1)
    private val scopes = mutableListOf<CoroutineScope>()

    @AfterTest
    fun tearDown() {
        scopes.forEach { it.cancel() }
        databases.closeAndDeleteAll()
    }

    private suspend fun newViewModel(repository: TaskRepository): Pair<WeeklyPlannerViewModel, CoroutineScope> {
        val scope = CoroutineScope(SupervisorJob() + main).also { scopes += it }
        return withContext(main) { WeeklyPlannerViewModel(repository, clock, { TimeZone.UTC }, scope) } to scope
    }

    private suspend fun <T> WeeklyPlannerViewModel.onMain(action: WeeklyPlannerViewModel.() -> T): T =
        withContext(main) { action() }

    /** Polls the state on the main stand-in until [predicate] holds, for at most 5 s of real time. */
    private suspend fun WeeklyPlannerViewModel.awaitState(predicate: (WeeklyPlannerUiState) -> Boolean): WeeklyPlannerUiState =
        withContext(Dispatchers.Default) {
            withTimeout(5.seconds) {
                var state = onMain { uiState }
                while (!predicate(state)) {
                    delay(10.milliseconds)
                    state = onMain { uiState }
                }
                state
            }
        }

    private fun WeeklyPlannerUiState.tasksIn(category: Category) =
        (content as? WeekContent.Loaded)?.groups?.single { it.category == category }?.tasks

    @Test
    fun createdTaskAppearsInItsCategoryAndSurvivesReopen() = runTest {
        val name = databases.newName()
        val database = databases.open(name)
        val (vm, scope) = newViewModel(TaskRepository(database, clock))
        vm.awaitState { it.content is WeekContent.Loaded }

        vm.onMain {
            startNewTask()
            updateTitle("Plan sprint")
            selectCategory(Category.PERSONAL_DEVELOPMENT)
            updateNotes("Goals:\n- ship")
            save()
        }
        val saved = vm.awaitState { it.editor == null && it.tasksIn(Category.PERSONAL_DEVELOPMENT)?.size == 1 }
        val created = saved.tasksIn(Category.PERSONAL_DEVELOPMENT)!!.single()
        assertEquals("Plan sprint", created.title)
        assertEquals(thisWeek, created.weekStart)

        scope.cancel()
        databases.close(database)
        val (reopened, _) = newViewModel(TaskRepository(databases.open(name), clock))

        val state = reopened.awaitState { it.tasksIn(Category.PERSONAL_DEVELOPMENT)?.size == 1 }
        assertEquals(created, state.tasksIn(Category.PERSONAL_DEVELOPMENT)!!.single())
        assertEquals("Goals:\n- ship", created.notes)
    }

    @Test
    fun editMovingWeekUpdatesBothWeeksWithoutDuplicate() = runTest {
        val repository = TaskRepository(databases.open(databases.newName()), clock)
        val task = assertIs<TaskCreated>(
            repository.createTask(TaskDraft("Buy milk", Category.SHOPPING.id, null, thisWeek)),
        ).task
        val (vm, _) = newViewModel(repository)
        vm.awaitState { it.tasksIn(Category.SHOPPING) == listOf(task) }

        vm.onMain {
            startEditing(task)
            updateTitle("Buy oat milk")
            moveEditorToNextWeek()
            save()
        }
        val moved = vm.awaitState {
            it.editor == null && it.message is PlannerMessage.SavedToWeek && it.tasksIn(Category.SHOPPING)?.isEmpty() == true
        }
        assertEquals(thisWeek, moved.selectedWeek)
        assertEquals(emptyList(), awaitMatching(repository.observeWeek(thisWeek)) { true })

        vm.onMain { onMessageAction(moved.message!!) }
        val shown = vm.awaitState { it.selectedWeek == thisWeek.next() && it.tasksIn(Category.SHOPPING)?.size == 1 }

        val stored = shown.tasksIn(Category.SHOPPING)!!.single()
        assertEquals(task.id, stored.id)
        assertEquals("Buy oat milk", stored.title)
        assertEquals(thisWeek.next(), stored.weekStart)
        assertEquals(listOf(stored), awaitMatching(repository.observeWeek(thisWeek.next())) { true })
    }
}
