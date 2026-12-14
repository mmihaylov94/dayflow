package app.dayflow.goals.ui

import app.dayflow.data.CategoryRepository
import app.dayflow.data.GoalRepository
import app.dayflow.data.RoomPlannerPreferences
import app.dayflow.data.TaskRepository
import app.dayflow.data.TestDatabases
import app.dayflow.data.rawRows
import app.dayflow.goals.GoalDraft
import app.dayflow.goals.GoalId
import app.dayflow.goals.GoalKind
import app.dayflow.planner.SearchResultsState
import app.dayflow.planner.TaskSearchViewModel
import app.dayflow.task.CategoryId
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.WeekStart
import app.dayflow.testing.TestClock
import app.dayflow.testing.today
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration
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
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalDate
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The Goals link sheet's search on real storage with the real view models (D-113): searching from the sheet reads
 * stored rows only, so it never generates repeat occurrences or writes any row, and linking a result writes only that
 * task's goal.
 */
@RunWith(RobolectricTestRunner::class)
class GoalLinkSearchIntegrationTest {

    private val databases = TestDatabases()
    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = WeekStart.containing(LocalDate.parse("2026-12-07"))
    private val main = Dispatchers.Default.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + main)

    @AfterTest
    fun tearDown() {
        runBlocking { scope.coroutineContext.job.cancelAndJoin() }
        databases.closeAndDeleteAll()
    }

    private suspend fun <T> onMain(action: () -> T): T = withContext(main) { action() }

    private suspend fun <T> awaitOn(read: () -> T, predicate: (T) -> Boolean): T = withContext(Dispatchers.Default) {
        withTimeout(8.seconds) {
            var value = onMain(read)
            while (!predicate(value)) {
                delay(10.milliseconds)
                value = onMain(read)
            }
            value
        }
    }

    @Test
    fun searchingFromTheSheetNeverGeneratesOccurrencesAndLinkingWritesOnlyTheGoal() = runTest {
        val database = databases.open("goal-link-search")
        val tasks = TaskRepository(database, clock)
        val goalStore = GoalRepository(database, clock)
        val goalId = GoalId("habits")
        goalStore.createGoal(GoalDraft("Habits", GoalKind.LINKED_TASKS, "5"), goalId)
        val created = tasks.createTask(
            TaskDraft(
                title = "Daily habit",
                categoryId = CategoryId("fitness"),
                notes = null,
                weekStart = thisWeek,
                dueDate = LocalDate.parse("2026-12-07"),
                repeat = RepeatSchedule(RepeatRule.DAILY),
            ),
            clock.today(),
            TaskId.random(),
        )
        val habit = assertIs<TaskCreated>(created).task
        suspend fun taskRows() = database.rawRows("SELECT * FROM tasks ORDER BY id")
        suspend fun seriesRows() = database.rawRows("SELECT * FROM task_series ORDER BY id")
        val tasksBefore = taskRows()
        val seriesBefore = seriesRows()
        clock.advanceBy(Duration.parse("72h"))

        val sheet = runBlocking(main) { TaskSearchViewModel(tasks, CategoryRepository(database, clock), RoomPlannerPreferences(database), scope) }
        val goals = runBlocking(main) { GoalsViewModel(goalStore, scope) }
        onMain {
            goals.openGoal(goalId)
            goals.openPicker()
            sheet.updateText("habit")
        }
        val found = awaitOn({ sheet.uiState.results }) { it is SearchResultsState.Loaded && it.tasks.isNotEmpty() }
        val results = assertIs<SearchResultsState.Loaded>(found).tasks
        onMain {
            sheet.setRangeStart(LocalDate.parse("2026-12-20"))
            sheet.setRangeEnd(LocalDate.parse("2027-02-01"))
        }
        awaitOn({ sheet.uiState.results }) { it is SearchResultsState.Loaded && it.tasks.isEmpty() }
        onMain { sheet.clearFilters() }
        awaitOn({ sheet.uiState.results }) { it is SearchResultsState.Loaded && it.tasks.isNotEmpty() }

        assertEquals(tasksBefore, taskRows(), "searching wrote no task row and generated no occurrence")
        assertEquals(seriesBefore, seriesRows())
        assertEquals(tasksBefore.size, results.size, "only stored rows are found")

        onMain { goals.requestLink(results.single { it.id == habit.id }) }
        awaitOn({ goals.uiState.detail }) { (it as? GoalDetailState.Loaded)?.detail?.linkedTasks?.size == 1 }

        val goalColumn = database.rawRows("SELECT id, goal_id FROM tasks ORDER BY id")
        assertEquals(tasksBefore.size, goalColumn.size, "linking adds no row")
        assertEquals(listOf(habit.id.value to goalId.value), goalColumn.filter { it[1] != null }.map { it[0] to it[1] })
        assertEquals(seriesBefore, seriesRows(), "the series is untouched")
    }
}
