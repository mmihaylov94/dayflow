package app.dayflow.planner

import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.TestCategories
import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.data.TaskRepository
import app.dayflow.data.TestDatabases
import app.dayflow.data.DayflowDatabase
import app.dayflow.data.awaitMatching
import app.dayflow.data.rawRows
import app.dayflow.task.Category
import app.dayflow.task.ChangeScope
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.Task
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskInputField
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
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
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
        runBlocking { scopes.forEach { it.stop() } }
        databases.closeAndDeleteAll()
    }

    /** Cancels the ViewModel scope and waits for every coroutine in it to finish, so none can touch a closed database. */
    private suspend fun CoroutineScope.stop() = coroutineContext.job.cancelAndJoin()

    private suspend fun newViewModel(repository: TaskRepository): Pair<WeeklyPlannerViewModel, CoroutineScope> {
        val scope = CoroutineScope(SupervisorJob() + main).also { scopes += it }
        return withContext(main) { WeeklyPlannerViewModel(repository, clock, { TimeZone.UTC }, FakeEditorDraftStore(), FakeCategoryOperations(), FakePlannerPreferences(), scope) } to scope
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
            startNewTask(TestCategories.WORK_TASKS.id)
            updateTitle("Plan sprint")
            selectCategory(TestCategories.PERSONAL_DEVELOPMENT.id)
            updateNotes("Goals:\n- ship")
            save()
        }
        // The reveal is requested when the save completes, which may be before Room's emission contains the task.
        val reveal = assertNotNull(vm.awaitState { it.editor == null }.pendingReveal)
        val saved = vm.awaitState { it.editor == null && it.tasksIn(TestCategories.PERSONAL_DEVELOPMENT)?.size == 1 }
        val created = saved.tasksIn(TestCategories.PERSONAL_DEVELOPMENT)!!.single()
        assertEquals(TestCategories.PERSONAL_DEVELOPMENT.id, created.categoryId)
        assertEquals(emptyList(), saved.tasksIn(TestCategories.WORK_TASKS), "nothing was stored in the starting category")
        assertEquals("Plan sprint", created.title)
        assertEquals(thisWeek, created.weekStart)
        assertEquals(created.id, reveal.taskId)
        assertEquals(reveal, saved.pendingReveal, "the reveal outlives the wait for the emission")
        assertTrue(saved.isExpanded(TestCategories.PERSONAL_DEVELOPMENT.id))
        assertNotNull(saved.plannerRows().rowIndexOf(created.id))

        scope.stop()
        databases.close(database)
        val (reopened, _) = newViewModel(TaskRepository(databases.open(name), clock))

        val state = reopened.awaitState { it.tasksIn(TestCategories.PERSONAL_DEVELOPMENT)?.size == 1 }
        assertEquals(created, state.tasksIn(TestCategories.PERSONAL_DEVELOPMENT)!!.single())
        assertEquals("Goals:\n- ship", created.notes)
    }

    @Test
    fun listAndEditorDeletesRemoveTasksForGoodAndLeaveTheRestUntouched() = runTest {
        val name = databases.newName()
        val database = databases.open(name)
        val repository = TaskRepository(database, clock)
        val listDeleted = createTask(repository, "Buy milk", TestCategories.SHOPPING)
        val editorDeleted = createTask(repository, "Call venue", TestCategories.EVENTS)
        val kept = createTask(repository, "Run 5k", TestCategories.FITNESS)
        val (vm, scope) = newViewModel(repository)
        vm.awaitState {
            it.tasksIn(TestCategories.SHOPPING)?.size == 1 && it.tasksIn(TestCategories.EVENTS)?.size == 1 &&
                it.tasksIn(TestCategories.FITNESS)?.size == 1
        }

        vm.onMain {
            requestDelete(listDeleted)
            confirmDelete()
        }
        val afterList = vm.awaitState { it.tasksIn(TestCategories.SHOPPING)?.isEmpty() == true && it.pendingDeletion.isEmpty() }
        assertNull(afterList.message)
        assertEquals(listOf(editorDeleted), afterList.tasksIn(TestCategories.EVENTS))

        vm.onMain {
            startEditing(editorDeleted)
            requestDeleteFromEditor()
            confirmEditorDelete()
        }
        val afterEditor = vm.awaitState { it.editor == null && it.tasksIn(TestCategories.EVENTS)?.isEmpty() == true }
        assertNull(afterEditor.message)
        assertEquals(thisWeek, afterEditor.selectedWeek)
        assertEquals(listOf(kept), afterEditor.tasksIn(TestCategories.FITNESS))

        scope.stop()
        databases.close(database)
        val reopened = TaskRepository(databases.open(name), clock)

        assertEquals(listOf(kept), awaitMatching(reopened.observeWeek(thisWeek)) { true })
    }

    @Test
    fun swipingRightTwiceCompletesThenReopensAndSurvivesRestart() = runTest {
        val name = databases.newName()
        val database = databases.open(name)
        val repository = TaskRepository(database, clock)
        // Fixed ids in creation order, so the order holds with the createdAt and the V2 id tie-break (B19) alike.
        val first = createTask(repository, "Swipe A", TestCategories.WORK_TASKS, TaskId("swipe-a"))
        clock.advanceBy(1.minutes)
        val second = createTask(repository, "Swipe B", TestCategories.WORK_TASKS, TaskId("swipe-b"))
        val (vm, scope) = newViewModel(repository)
        val initial = vm.awaitState { it.tasksIn(TestCategories.WORK_TASKS)?.size == 2 }
        assertEquals(listOf(first.id, second.id), initial.workTaskIds())
        assertEquals(0 to 2, initial.workTasksCounts())

        vm.onMain { toggleCompletionBySwipe(first) }
        val completed = vm.awaitState { it.workTaskIds() == listOf(second.id, first.id) && it.pendingCompletion.isEmpty() }
        assertEquals(1 to 2, completed.workTasksCounts())
        assertTrue(completed.tasksIn(TestCategories.WORK_TASKS)!!.single { it.id == first.id }.isCompleted)
        assertNull(completed.message)

        // The row the screen now shows is the completed one; swiping it again reopens the task.
        val shownCompleted = completed.tasksIn(TestCategories.WORK_TASKS)!!.single { it.id == first.id }
        vm.onMain { toggleCompletionBySwipe(shownCompleted) }
        val reopened = vm.awaitState { it.workTaskIds() == listOf(first.id, second.id) && it.pendingCompletion.isEmpty() }
        assertEquals(0 to 2, reopened.workTasksCounts())
        assertFalse(reopened.tasksIn(TestCategories.WORK_TASKS)!!.single { it.id == first.id }.isCompleted)
        assertNull(reopened.message)

        scope.stop()
        databases.close(database)
        val afterRestart = awaitMatching(TaskRepository(databases.open(name), clock).observeWeek(thisWeek)) { true }

        assertEquals(listOf(first.id, second.id), afterRestart.map { it.id })
        assertFalse(afterRestart.first { it.id == first.id }.isCompleted)
        assertNull(afterRestart.first { it.id == first.id }.completedAt)
    }

    private fun WeeklyPlannerUiState.workTaskIds() = tasksIn(TestCategories.WORK_TASKS)?.map { it.id }

    private fun WeeklyPlannerUiState.workTasksCounts(): Pair<Int, Int> =
        plannerRows().filterIsInstance<PlannerRow.Header>().single { it.category == TestCategories.WORK_TASKS }
            .let { it.completedCount to it.totalCount }

    private suspend fun createTask(repository: TaskRepository, title: String, category: Category, id: TaskId = TaskId.random()) =
        assertIs<TaskCreated>(repository.createTask(TaskDraft(title, category.id, null, thisWeek), clock.today(), id)).task

    @Test
    fun editMovingWeekUpdatesBothWeeksWithoutDuplicate() = runTest {
        val repository = TaskRepository(databases.open(databases.newName()), clock)
        val task = assertIs<TaskCreated>(
            repository.createTask(TaskDraft("Buy milk", TestCategories.SHOPPING.id, null, thisWeek), clock.today(), TaskId.random()),
        ).task
        val (vm, _) = newViewModel(repository)
        vm.awaitState { it.tasksIn(TestCategories.SHOPPING) == listOf(task) }

        vm.onMain {
            startEditing(task)
            updateTitle("Buy oat milk")
            moveEditorToNextWeek()
            save()
        }
        val moved = vm.awaitState {
            it.editor == null && it.message is PlannerMessage.SavedToWeek && it.tasksIn(TestCategories.SHOPPING)?.isEmpty() == true
        }
        assertEquals(thisWeek, moved.selectedWeek)
        assertNull(moved.pendingReveal)
        val message = assertIs<PlannerMessage.SavedToWeek>(moved.message)
        assertEquals(task.id, message.taskId)
        assertEquals(TestCategories.SHOPPING.id, message.category)
        assertEquals(emptyList(), awaitMatching(repository.observeWeek(thisWeek)) { true })

        // Show is handled on the main stand-in, so the new week cannot have loaded before this block returns.
        val afterShow = vm.onMain {
            onMessageAction(message)
            uiState
        }
        val reveal = assertNotNull(afterShow.pendingReveal)
        assertEquals(task.id, reveal.taskId)
        assertNull(afterShow.plannerRows().rowIndexOf(task.id), "no row before the week loads")
        val shown = vm.awaitState { it.selectedWeek == thisWeek.next() && it.tasksIn(TestCategories.SHOPPING)?.size == 1 }

        val stored = shown.tasksIn(TestCategories.SHOPPING)!!.single()
        assertEquals(task.id, stored.id)
        assertEquals("Buy oat milk", stored.title)
        assertEquals(thisWeek.next(), stored.weekStart)
        assertEquals(listOf(stored), awaitMatching(repository.observeWeek(thisWeek.next())) { true })
        assertEquals(reveal, shown.pendingReveal, "the reveal outlives the wait for the emission")
        assertTrue(shown.isExpanded(TestCategories.SHOPPING.id))
        assertNull(shown.recordedExpansion(TestCategories.SHOPPING.id))
        assertNotNull(shown.plannerRows().rowIndexOf(task.id))
    }

    // F002 G1: a "This and following" split of a dated row measures an explicit reminder from the deadline the row has
    // after the split. Clock Wed 9 Dec 2026: Fri 11 Dec's dated Daily row (due Fri 11 Dec) is changed to Tue and Thu, so
    // it goes to Tue 15 Dec (week of 14 Dec) and its deadline to Fri 18 Dec.

    private val tueThu = setOf(DayOfWeek.TUESDAY, DayOfWeek.THURSDAY)

    private suspend fun datedFriday(database: DayflowDatabase): Task {
        val repository = TaskRepository(database, clock)
        repository.createTask(
            TaskDraft("Stretch", TestCategories.FITNESS.id, null, thisWeek, LocalDate.parse("2026-12-11"), RepeatSchedule(RepeatRule.DAILY)),
            LocalDate.parse("2026-12-09"),
            TaskId.random(),
        )
        repository.prepareOccurrences(LocalDate.parse("2026-12-09"), LocalDate.parse("2026-12-27"))
        return awaitMatching(repository.observeWeek(thisWeek)) { true }
            .single { it.occurrence?.occurrenceDate == LocalDate.parse("2026-12-11") }
            .also { assertEquals(LocalDate.parse("2026-12-11"), it.dueDate) }
    }

    /** The rows of the weeks of 7, 14 and 21 Dec as the repository reads them. */
    private suspend fun TaskRepository.threeWeeks(): List<List<Task>> =
        listOf(thisWeek, thisWeek.next(), thisWeek.next().next()).map { awaitMatching(observeWeek(it)) { true } }

    /** Every stored row and series, as raw columns. */
    private suspend fun DayflowDatabase.everything() =
        rawRows("SELECT * FROM tasks ORDER BY id") + rawRows("SELECT * FROM task_series ORDER BY id")

    /** Changes [row] to Weekly, Tuesday and Thursday with [reminder] explicitly picked and saves "This and following". */
    private suspend fun WeeklyPlannerViewModel.splitToTueThu(row: Task, reminder: String?) = onMain {
        startEditing(row)
        selectRepeat(RepeatRule.WEEKLY)
        selectWeeklySchedule(chooseDays = true)
        val current = assertNotNull(uiState.editor).fields.weekdays
        ((current - tueThu) + (tueThu - current)).forEach(::toggleRepeatWeekday)
        assertEquals(tueThu, assertNotNull(uiState.editor).fields.weekdays)
        reminder?.let {
            val at = LocalDateTime.parse(it)
            openReminderPicker()
            pickDate(at.date)
            pickReminderTime(at.time)
        }
        save()
        assertNotNull(assertNotNull(uiState.editor).scopePrompt, "a repeating row asks which occurrences change")
        chooseSaveScope(ChangeScope.THIS_AND_FOLLOWING)
    }

    private suspend fun assertSplitSaved(reminder: String?) {
        val name = databases.newName()
        val database = databases.open(name)
        val row = datedFriday(database)
        val (vm, scope) = newViewModel(TaskRepository(database, clock))
        vm.awaitState { it.content is WeekContent.Loaded }

        vm.splitToTueThu(row, reminder)
        val saved = vm.awaitState { it.editor == null || it.editor.reminderError != null || it.editor.failure != null }
        assertNull(saved.editor, "saved: the editor closes (reminder error ${saved.editor?.reminderError}, failure ${saved.editor?.failure})")

        // The save finished: the editor is closed and its saved message is set, which happens after storage returned.
        vm.awaitState { it.editor == null && it.message != null }
        val expectedReminder = reminder?.let(LocalDateTime::parse)
        scope.stop()
        databases.close(database)
        val reopened = TaskRepository(databases.open(name), clock)
        val reloaded = assertNotNull(reopened.getTask(row.id))
        assertEquals(LocalDate.parse("2026-12-15"), reloaded.occurrence?.occurrenceDate)
        assertEquals(WeekStart.containing(LocalDate.parse("2026-12-14")), reloaded.weekStart)
        assertEquals(LocalDate.parse("2026-12-18"), reloaded.dueDate)
        assertEquals(expectedReminder, reloaded.reminderAt, "exactly as entered, after a reload")
        val inItsWeek = awaitMatching(reopened.observeWeek(WeekStart.containing(LocalDate.parse("2026-12-14")))) { true }
        assertEquals(expectedReminder, inItsWeek.single { it.id == row.id }.reminderAt)
    }

    private suspend fun assertSplitRefused(reminder: String) {
        val database = databases.open(databases.newName())
        val row = datedFriday(database)
        val before = database.everything()
        val repository = TaskRepository(database, clock)
        val weeksBefore = repository.threeWeeks()
        val (vm, _) = newViewModel(repository)
        vm.awaitState { it.content is WeekContent.Loaded }

        vm.splitToTueThu(row, reminder)

        val state = vm.awaitState { it.editor == null || it.editor.reminderError != null }
        val editor = assertNotNull(state.editor, "the editor stays open")
        assertEquals(ReminderError.OUTSIDE_WINDOW, editor.reminderError, "the due-date window error, since the split is dated")
        assertEquals(TaskInputField.REMINDER, editor.focusRequest?.field)
        assertTrue(editor.moreExpanded)
        assertNull(editor.failure, "a reminder error, not a storage error")
        assertEquals(before, database.everything(), "nothing was written")
        assertEquals(weeksBefore, repository.threeWeeks())
    }

    @Test
    fun datedSplitNoReminder() = runTest { assertSplitSaved(reminder = null) }

    @Test
    fun datedSplitReminderDec18Saved() = runTest { assertSplitSaved("2026-12-18T09:00") }

    @Test
    fun datedSplitReminderDec24Saved() = runTest { assertSplitSaved("2026-12-24T09:00") }

    @Test
    fun datedSplitReminderDec11Refused() = runTest { assertSplitRefused("2026-12-11T09:00") }

    @Test
    fun datedSplitReminderDec25Refused() = runTest { assertSplitRefused("2026-12-25T09:00") }
}
