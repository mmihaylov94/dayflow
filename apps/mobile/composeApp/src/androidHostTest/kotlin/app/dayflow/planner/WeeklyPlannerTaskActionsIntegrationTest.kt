package app.dayflow.planner

import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.TestCategories
import app.dayflow.data.TaskRepository
import app.dayflow.data.TestDatabases
import app.dayflow.data.awaitMatching
import app.dayflow.data.rawRows
import app.dayflow.task.Category
import app.dayflow.task.ChecklistDraftItem
import app.dayflow.task.ChecklistItem
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.Task
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.WeekStart
import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.testing.TestClock
import app.dayflow.testing.today
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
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
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The V2 task actions through the ViewModel on the real repository (AC-TA23, AC-TA38 to AC-TA53): a completion with open
 * subtasks survives a restart (close and reopen) and unrelated edits, History and the reminder stay consistent, and no
 * completion is written twice. Room emits on its own threads, so a single-threaded dispatcher stands in for main.
 */
@RunWith(RobolectricTestRunner::class)
class WeeklyPlannerTaskActionsIntegrationTest {

    private val databases = TestDatabases()
    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = WeekStart.containing(LocalDate.parse("2026-12-07"))
    private val main = Dispatchers.Default.limitedParallelism(1)
    private val scopes = mutableListOf<CoroutineScope>()

    @AfterTest
    fun tearDown() {
        runBlocking { scopes.forEach { it.coroutineContext.job.cancelAndJoin() } }
        databases.closeAndDeleteAll()
    }

    private suspend fun newViewModel(repository: TaskRepository): Pair<WeeklyPlannerViewModel, CoroutineScope> {
        val scope = CoroutineScope(SupervisorJob() + main).also { scopes += it }
        return withContext(main) { WeeklyPlannerViewModel(repository, clock, { TimeZone.UTC }, FakeEditorDraftStore(), FakeCategoryOperations(), FakePlannerPreferences(), scope) } to scope
    }

    private suspend fun <T> WeeklyPlannerViewModel.onMain(action: WeeklyPlannerViewModel.() -> T): T = withContext(main) { action() }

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

    private suspend fun createChecklist(repository: TaskRepository, reminder: String? = null): Task = assertIs<TaskCreated>(
        repository.createTask(
            TaskDraft(
                title = "Pack",
                categoryId = TestCategories.WORK_TASKS.id,
                notes = null,
                weekStart = thisWeek,
                reminderAt = reminder?.let(LocalDateTime::parse),
                contentMode = TaskContentMode.CHECKLIST,
                checklist = listOf("Passport", "Charger", "Adapter").map { ChecklistDraftItem(ChecklistItemId.random(), it) },
            ),
            clock.today(),
            TaskId.random(),
        ),
    ).task

    private suspend fun items(repository: TaskRepository, id: TaskId): List<ChecklistItem> =
        checkNotNull(awaitMatching(repository.observeTaskChecklist(id)) { true }).items

    private fun WeeklyPlannerUiState.shown(id: TaskId): Task? =
        (content as? WeekContent.Loaded)?.groups?.flatMap { it.tasks }?.firstOrNull { it.id == id }

    private suspend fun WeeklyPlannerViewModel.askThenKeepOpen(task: Task) {
        onMain { setCompleted(task, true) }
        awaitState { it.subtaskChoice != null }
        onMain { chooseOpenSubtasks(OpenSubtaskChoice.KEEP_OPEN) }
        awaitState { it.subtaskChoice == null && it.shown(task.id)?.completedAt != null }
    }

    @Test
    fun keepOpenSurvivesRestart() = runTest {
        val name = databases.newName()
        val database = databases.open(name)
        val repository = TaskRepository(database, clock)
        val task = createChecklist(repository)
        val (vm, scope) = newViewModel(repository)
        vm.awaitState { it.shown(task.id) != null }

        vm.onMain { setCompleted(task, true) }
        val asked = vm.awaitState { it.subtaskChoice != null }
        assertEquals(SubtaskChoicePrompt(task.id, "Pack", open = 3, total = 3), asked.subtaskChoice)
        assertNull(repository.getTask(task.id)?.completedAt, "nothing is written before the answer")
        vm.onMain { chooseOpenSubtasks(OpenSubtaskChoice.KEEP_OPEN) }
        vm.awaitState { it.shown(task.id)?.completedAt != null }
        val completedAt = repository.getTask(task.id)?.completedAt

        scope.coroutineContext.job.cancelAndJoin()
        databases.close(database)
        val reopened = TaskRepository(databases.open(name), clock)
        val (restarted, _) = newViewModel(reopened)
        val state = restarted.awaitState { it.shown(task.id) != null }

        assertEquals(completedAt, state.shown(task.id)?.completedAt)
        assertEquals(listOf(false, false, false), items(reopened, task.id).map { it.isChecked })
        assertNull(state.subtaskChoice)
        assertEquals(listOf(task.id), awaitMatching(reopened.observeCompleted()) { true }.map { it.id })
    }

    @Test
    fun unrelatedEditKeepsCompleted() = runTest {
        val database = databases.open(databases.newName())
        val repository = TaskRepository(database, clock)
        val task = createChecklist(repository)
        val (vm, _) = newViewModel(repository)
        vm.awaitState { it.shown(task.id) != null }
        vm.askThenKeepOpen(task)
        val completedAt = repository.getTask(task.id)?.completedAt

        vm.onMain {
            startEditing(checkNotNull(uiState.shown(task.id)))
        }
        vm.awaitState { it.editor?.isChecklistLoaded == true }
        vm.onMain {
            updateTitle("Pack for the trip")
            save()
        }
        vm.awaitState { it.editor == null }

        val stored = checkNotNull(repository.getTask(task.id))
        assertEquals("Pack for the trip", stored.title)
        assertEquals(completedAt, stored.completedAt, "AC-TA48: an unrelated edit keeps it completed")
        assertEquals(listOf(false, false, false), items(repository, task.id).map { it.isChecked })

        val (second, _) = newViewModel(repository)
        assertEquals(completedAt, second.awaitState { it.shown(task.id) != null }.shown(task.id)?.completedAt)
    }

    @Test
    fun oneHistoryEntryNoSecondCompletion() = runTest {
        val repository = TaskRepository(databases.open(databases.newName()), clock)
        val task = createChecklist(repository)
        val (vm, _) = newViewModel(repository)
        vm.awaitState { it.shown(task.id) != null }
        vm.askThenKeepOpen(task)
        val completedAt = repository.getTask(task.id)?.completedAt
        val updatedAt = repository.getTask(task.id)?.updatedAt
        clock.now = Instant.parse("2026-12-09T10:00:00Z")

        vm.onMain { setCompleted(task, true) } // a stale checkbox: storage answers Unchanged, no prompt
        delay(100.milliseconds)
        items(repository, task.id).forEach { repository.setChecklistItemChecked(it.id, true) }

        val stored = checkNotNull(repository.getTask(task.id))
        assertEquals(completedAt, stored.completedAt)
        assertEquals(updatedAt, stored.updatedAt, "checking the remaining items rewrites nothing of the parent (AC-TA49)")
        assertEquals(listOf(task.id), awaitMatching(repository.observeCompleted()) { true }.map { it.id })
        assertNull(vm.onMain { uiState.subtaskChoice })
    }

    @Test
    fun reminderStaysOffAfterCheckingItems() = runTest {
        val repository = TaskRepository(databases.open(databases.newName()), clock)
        val task = createChecklist(repository, reminder = "2026-12-10T09:00")
        assertEquals(listOf(task.id), repository.reminderCandidates().map { it.id })
        val (vm, _) = newViewModel(repository)
        vm.awaitState { it.shown(task.id) != null }

        vm.askThenKeepOpen(task)
        assertEquals(emptyList(), repository.reminderCandidates().map { it.id })
        items(repository, task.id).forEach { repository.setChecklistItemChecked(it.id, true) }

        assertEquals(emptyList(), repository.reminderCandidates().map { it.id })
        assertEquals(1, awaitMatching(repository.observeCompleted()) { true }.size)
    }

    @Test
    fun convertOnRealStorage() = runTest {
        val database = databases.open(databases.newName())
        val repository = TaskRepository(database, clock)
        val task = createChecklist(repository)
        val charger = items(repository, task.id)[1]
        val (vm, _) = newViewModel(repository)
        vm.awaitState { it.shown(task.id) != null }

        vm.onMain { openTask(task) }
        vm.awaitState { it.detail?.items?.size == 3 }
        vm.onMain { convertSubtask(charger.id) }
        vm.awaitState { it.editor?.conversion != null }
        vm.onMain { save() }
        vm.awaitState { it.editor == null && it.detail?.items?.size == 2 }

        assertEquals(listOf("Passport", "Adapter"), items(repository, task.id).map { it.title })
        val rows = database.rawRows("SELECT title FROM tasks WHERE title = 'Charger'")
        assertEquals(1, rows.size)
        assertNull(repository.getTask(task.id)?.completedAt)
        assertNotNull(vm.onMain { uiState.detail })
        assertTrue(database.rawRows("SELECT id FROM task_checklist_items WHERE task_id NOT IN (SELECT id FROM tasks)").isEmpty())
    }
}
