package app.dayflow.planner

import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.data.TaskRepository
import app.dayflow.data.TestDatabases
import app.dayflow.data.awaitMatching
import app.dayflow.task.Category
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.WeekStart
import app.dayflow.testing.TestClock
import app.dayflow.testing.today
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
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
        return withContext(main) { WeeklyPlannerViewModel(repository, clock, { TimeZone.UTC }, FakeEditorDraftStore(), scope) } to scope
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
            // Started in another category, so choosing Personal Development in the editor really changes it.
            startNewTask(Category.WORK_TASKS)
            updateTitle("Plan sprint")
            selectCategory(Category.PERSONAL_DEVELOPMENT)
            updateNotes("Goals:\n- ship")
            save()
        }
        // The reveal is requested when the save completes, which may be before Room's emission contains the task.
        val reveal = assertNotNull(vm.awaitState { it.editor == null }.pendingReveal)
        val saved = vm.awaitState { it.editor == null && it.tasksIn(Category.PERSONAL_DEVELOPMENT)?.size == 1 }
        val created = saved.tasksIn(Category.PERSONAL_DEVELOPMENT)!!.single()
        assertEquals(Category.PERSONAL_DEVELOPMENT, created.category)
        assertEquals(emptyList(), saved.tasksIn(Category.WORK_TASKS), "nothing was stored in the starting category")
        assertEquals("Plan sprint", created.title)
        assertEquals(thisWeek, created.weekStart)
        assertEquals(created.id, reveal.taskId)
        assertEquals(reveal, saved.pendingReveal, "the reveal outlives the wait for the emission")
        assertTrue(saved.isExpanded(Category.PERSONAL_DEVELOPMENT))
        assertNotNull(saved.plannerRows().rowIndexOf(created.id))

        scope.cancel()
        databases.close(database)
        val (reopened, _) = newViewModel(TaskRepository(databases.open(name), clock))

        val state = reopened.awaitState { it.tasksIn(Category.PERSONAL_DEVELOPMENT)?.size == 1 }
        assertEquals(created, state.tasksIn(Category.PERSONAL_DEVELOPMENT)!!.single())
        assertEquals("Goals:\n- ship", created.notes)
    }

    @Test
    fun listAndEditorDeletesRemoveTasksForGoodAndLeaveTheRestUntouched() = runTest {
        val name = databases.newName()
        val database = databases.open(name)
        val repository = TaskRepository(database, clock)
        val listDeleted = createTask(repository, "Buy milk", Category.SHOPPING)
        val editorDeleted = createTask(repository, "Call venue", Category.EVENTS)
        val kept = createTask(repository, "Run 5k", Category.FITNESS)
        val (vm, scope) = newViewModel(repository)
        vm.awaitState {
            it.tasksIn(Category.SHOPPING)?.size == 1 && it.tasksIn(Category.EVENTS)?.size == 1 &&
                it.tasksIn(Category.FITNESS)?.size == 1
        }

        vm.onMain {
            requestDelete(listDeleted)
            confirmDelete()
        }
        val afterList = vm.awaitState { it.tasksIn(Category.SHOPPING)?.isEmpty() == true && it.pendingDeletion.isEmpty() }
        assertNull(afterList.message)
        assertEquals(listOf(editorDeleted), afterList.tasksIn(Category.EVENTS))

        vm.onMain {
            startEditing(editorDeleted)
            requestDeleteFromEditor()
            confirmEditorDelete()
        }
        val afterEditor = vm.awaitState { it.editor == null && it.tasksIn(Category.EVENTS)?.isEmpty() == true }
        assertNull(afterEditor.message)
        assertEquals(thisWeek, afterEditor.selectedWeek)
        assertEquals(listOf(kept), afterEditor.tasksIn(Category.FITNESS))

        scope.cancel()
        databases.close(database)
        val reopened = TaskRepository(databases.open(name), clock)

        assertEquals(listOf(kept), awaitMatching(reopened.observeWeek(thisWeek)) { true })
    }

    @Test
    fun swipingRightTwiceCompletesThenReopensAndSurvivesRestart() = runTest {
        val name = databases.newName()
        val database = databases.open(name)
        val repository = TaskRepository(database, clock)
        val first = createTask(repository, "Swipe A", Category.WORK_TASKS)
        clock.advanceBy(1.minutes) // distinct creation times, so the order does not depend on the generated ids
        val second = createTask(repository, "Swipe B", Category.WORK_TASKS)
        val (vm, scope) = newViewModel(repository)
        val initial = vm.awaitState { it.tasksIn(Category.WORK_TASKS)?.size == 2 }
        assertEquals(listOf(first.id, second.id), initial.workTaskIds())
        assertEquals(0 to 2, initial.workTasksCounts())

        vm.onMain { toggleCompletionBySwipe(first) }
        val completed = vm.awaitState { it.workTaskIds() == listOf(second.id, first.id) && it.pendingCompletion.isEmpty() }
        assertEquals(1 to 2, completed.workTasksCounts())
        assertTrue(completed.tasksIn(Category.WORK_TASKS)!!.single { it.id == first.id }.isCompleted)
        assertNull(completed.message)

        // The row the screen now shows is the completed one; swiping it again reopens the task.
        val shownCompleted = completed.tasksIn(Category.WORK_TASKS)!!.single { it.id == first.id }
        vm.onMain { toggleCompletionBySwipe(shownCompleted) }
        val reopened = vm.awaitState { it.workTaskIds() == listOf(first.id, second.id) && it.pendingCompletion.isEmpty() }
        assertEquals(0 to 2, reopened.workTasksCounts())
        assertFalse(reopened.tasksIn(Category.WORK_TASKS)!!.single { it.id == first.id }.isCompleted)
        assertNull(reopened.message)

        scope.cancel()
        databases.close(database)
        val afterRestart = awaitMatching(TaskRepository(databases.open(name), clock).observeWeek(thisWeek)) { true }

        assertEquals(listOf(first.id, second.id), afterRestart.map { it.id })
        assertFalse(afterRestart.first { it.id == first.id }.isCompleted)
        assertNull(afterRestart.first { it.id == first.id }.completedAt)
    }

    private fun WeeklyPlannerUiState.workTaskIds() = tasksIn(Category.WORK_TASKS)?.map { it.id }

    private fun WeeklyPlannerUiState.workTasksCounts(): Pair<Int, Int> =
        plannerRows().filterIsInstance<PlannerRow.Header>().single { it.category == Category.WORK_TASKS }
            .let { it.completedCount to it.totalCount }

    private suspend fun createTask(repository: TaskRepository, title: String, category: Category) =
        assertIs<TaskCreated>(repository.createTask(TaskDraft(title, category.id, null, thisWeek), clock.today(), TaskId.random())).task

    @Test
    fun editMovingWeekUpdatesBothWeeksWithoutDuplicate() = runTest {
        val repository = TaskRepository(databases.open(databases.newName()), clock)
        val task = assertIs<TaskCreated>(
            repository.createTask(TaskDraft("Buy milk", Category.SHOPPING.id, null, thisWeek), clock.today(), TaskId.random()),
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
        assertNull(moved.pendingReveal)
        val message = assertIs<PlannerMessage.SavedToWeek>(moved.message)
        assertEquals(task.id, message.taskId)
        assertEquals(Category.SHOPPING, message.category)
        assertEquals(emptyList(), awaitMatching(repository.observeWeek(thisWeek)) { true })

        // Show is handled on the main stand-in, so the new week cannot have loaded before this block returns.
        val afterShow = vm.onMain {
            onMessageAction(message)
            uiState
        }
        val reveal = assertNotNull(afterShow.pendingReveal)
        assertEquals(task.id, reveal.taskId)
        assertNull(afterShow.plannerRows().rowIndexOf(task.id), "no row before the week loads")
        val shown = vm.awaitState { it.selectedWeek == thisWeek.next() && it.tasksIn(Category.SHOPPING)?.size == 1 }

        val stored = shown.tasksIn(Category.SHOPPING)!!.single()
        assertEquals(task.id, stored.id)
        assertEquals("Buy oat milk", stored.title)
        assertEquals(thisWeek.next(), stored.weekStart)
        assertEquals(listOf(stored), awaitMatching(repository.observeWeek(thisWeek.next())) { true })
        assertEquals(reveal, shown.pendingReveal, "the reveal outlives the wait for the emission")
        assertTrue(shown.isExpanded(Category.SHOPPING))
        assertNull(shown.recordedExpansion(Category.SHOPPING))
        assertNotNull(shown.plannerRows().rowIndexOf(task.id))
    }
}
