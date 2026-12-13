package app.dayflow.planner

import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.TestCategories
import app.dayflow.data.DayflowDatabase
import app.dayflow.data.RoomEditorDraftStore
import app.dayflow.data.TaskRepository
import app.dayflow.data.TestDatabases
import app.dayflow.data.rawRows
import app.dayflow.task.Category
import app.dayflow.task.RepeatEnd
import app.dayflow.task.RepeatEndKind
import app.dayflow.task.RepeatRule
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.TaskInputError
import app.dayflow.task.TaskInputField
import app.dayflow.task.TaskPriority
import app.dayflow.task.WeekStart
import app.dayflow.testing.TestClock
import app.dayflow.testing.today
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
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
import kotlinx.datetime.TimeZone
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * F001 F1 and F3 with real Room: an "After N" count that is out of range survives process death in the draft table and
 * still blocks Save and writes nothing; and the details page carries each saved priority.
 */
@RunWith(RobolectricTestRunner::class)
class CountRestoreTest {

    private val databases = TestDatabases()
    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val main = Dispatchers.Default.limitedParallelism(1)
    private val scopes = mutableListOf<CoroutineScope>()

    @AfterTest
    fun tearDown() {
        runBlocking { scopes.forEach { it.coroutineContext.job.cancelAndJoin() } }
        databases.closeAndDeleteAll()
    }

    private val thisWeek get() = WeekStart.containing(LocalDate.parse("2026-12-07"))

    private suspend fun planner(database: DayflowDatabase): WeeklyPlannerViewModel {
        val scope = CoroutineScope(SupervisorJob() + main).also { scopes += it }
        return withContext(main) {
            WeeklyPlannerViewModel(TaskRepository(database, clock), clock, { TimeZone.UTC }, RoomEditorDraftStore(database), FakeCategoryOperations(), FakePlannerPreferences(), scope)
        }
    }

    private suspend fun <T> WeeklyPlannerViewModel.onMain(action: WeeklyPlannerViewModel.() -> T): T = withContext(main) { action() }

    private suspend fun WeeklyPlannerViewModel.awaitState(predicate: (WeeklyPlannerUiState) -> Boolean): WeeklyPlannerUiState =
        withContext(Dispatchers.Default) {
            withTimeout(15.seconds) {
                var state = onMain { uiState }
                while (!predicate(state)) {
                    delay(10.milliseconds)
                    state = onMain { uiState }
                }
                state
            }
        }

    /** Types [text] into a new Daily task's count and returns once the draft is stored. */
    private suspend fun WeeklyPlannerViewModel.typeCount(text: String) {
        awaitState { it.content is WeekContent.Loaded }
        onMain {
            startNewTask(TestCategories.FITNESS.id)
            updateTitle("Stretch")
            selectRepeat(RepeatRule.DAILY)
            selectRepeatEnd(RepeatEndKind.COUNT)
            updateRepeatCount(text)
            flushDraft()
        }
    }

    private suspend fun DayflowDatabase.counts() =
        rawRows("SELECT COUNT(*) FROM tasks").single().single() to rawRows("SELECT COUNT(*) FROM task_series").single().single()

    private suspend fun assertSurvives(text: String, stored: Long) {
        val database = databases.open(databases.newName())
        val first = planner(database)
        first.typeCount(text)
        withContext(Dispatchers.Default) {
            withTimeout(15.seconds) {
                while (RoomEditorDraftStore(database).load()?.repeatCount != stored) delay(20.milliseconds)
            }
        }

        // Process death: a new ViewModel on the same database and draft store.
        val restored = planner(database)
        val editor = assertNotNull(restored.awaitState { it.editor != null }.editor)
        assertEquals(text, editor.fields.repeatCountText, "the field reads what was typed")
        assertEquals(RepeatEndKind.COUNT, editor.fields.repeatEndKind)

        restored.onMain { save() }
        val refused = assertNotNull(restored.awaitState { it.editor?.errorFor(TaskInputField.REPEAT_END) != null }.editor)
        assertIs<TaskInputError.RepeatCountOutOfRange>(refused.errorFor(TaskInputField.REPEAT_END))
        assertEquals("0" to "0", database.counts(), "Save wrote nothing")

        restored.onMain { updateRepeatCount("12") }
        restored.onMain { save() }
        restored.awaitState { it.editor == null }
        assertEquals(listOf(listOf<String?>("12")), database.rawRows("SELECT end_count FROM task_series"))
        val series = database.rawRows("SELECT COUNT(*) FROM task_series").single().single()
        assertEquals("1", series)
    }

    @Test
    fun count1000SurvivesDeath() = runTest { assertSurvives("1000", 1000L) }

    @Test
    fun count18DigitsSurvivesDeath() = runTest { assertSurvives("123456789012345678", 123456789012345678L) }

    @Test
    fun aLongerCountIsRefusedWhole() = runTest {
        val database = databases.open(databases.newName())
        val vm = planner(database)
        vm.typeCount("123456789012345678")
        vm.onMain { updateRepeatCount("1234567890123456789") }
        assertEquals("123456789012345678", assertNotNull(vm.onMain { uiState.editor }).fields.repeatCountText)
    }

    @Test
    fun detailsCarryEachPriority() = runTest {
        val database = databases.open(databases.newName())
        val repository = TaskRepository(database, clock)
        TaskPriority.entries.forEach { priority ->
            assertIs<TaskCreated>(
                repository.createTask(
                    TaskDraft(priority.id, TestCategories.WORK_TASKS.id, null, thisWeek, priority = priority),
                    clock.today(),
                    TaskId(priority.id),
                ),
            )
        }
        val vm = planner(database)
        TaskPriority.entries.forEach { priority ->
            vm.onMain { openTaskInPlace(TaskId(priority.id)) }
            val shown = assertNotNull(vm.awaitState { it.detail?.task?.id == TaskId(priority.id) }.detail?.task)
            assertEquals(priority, shown.priority)
            assertEquals("${priority.id.replaceFirstChar { it.uppercase() }} priority", PlannerText.priorityDetail(shown.priority))
            vm.onMain { closeDetail() }
            vm.awaitState { it.detail == null }
        }
        assertNull(vm.onMain { uiState.editor })
    }
}
