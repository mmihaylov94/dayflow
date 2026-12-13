package app.dayflow.lists.ui

import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.TestCategories
import app.dayflow.data.DayflowDatabase
import app.dayflow.data.ListRepository
import app.dayflow.data.RoomEditorDraftStore
import app.dayflow.data.TaskRepository
import app.dayflow.data.TestDatabases
import app.dayflow.data.awaitMatching
import app.dayflow.lists.ItemAdded
import app.dayflow.lists.ItemScheduled
import app.dayflow.lists.ListCreated
import app.dayflow.lists.ListKind
import app.dayflow.planner.WeekContent
import app.dayflow.planner.WeeklyPlannerUiState
import app.dayflow.planner.WeeklyPlannerViewModel
import app.dayflow.task.Category
import app.dayflow.task.ChangeScope
import app.dayflow.task.Occurrence
import app.dayflow.task.RepeatEnd
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.Task
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.TaskUpdated
import app.dayflow.task.WeekStart
import app.dayflow.testing.TestClock
import app.dayflow.testing.today
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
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
 * F001 F2 end to end: the repeat end a series row has in the Weekly week list is the end the Lists import candidates and
 * the task opened from Lists carry, with the real repositories, the real ViewModels and a real Room file.
 */
@RunWith(RobolectricTestRunner::class)
class ListsEndFlowTest {

    private val databases = TestDatabases()
    private val clock = TestClock(Instant.parse("2026-12-07T09:00:00Z"))
    private val main = Dispatchers.Default.limitedParallelism(1)
    private val scopes = mutableListOf<CoroutineScope>()

    @AfterTest
    fun tearDown() {
        runBlocking { scopes.forEach { it.coroutineContext.job.cancelAndJoin() } }
        databases.closeAndDeleteAll()
    }

    private fun date(text: String) = LocalDate.parse(text)

    private val thisWeek get() = WeekStart.containing(date("2026-12-07"))

    private fun newScope() = CoroutineScope(SupervisorJob() + main).also { scopes += it }

    private suspend fun planner(database: DayflowDatabase): WeeklyPlannerViewModel {
        val scope = newScope()
        return withContext(main) {
            WeeklyPlannerViewModel(TaskRepository(database, clock), clock, { TimeZone.UTC }, RoomEditorDraftStore(database), FakeCategoryOperations(), FakePlannerPreferences(), scope)
        }
    }

    private suspend fun listsViewModel(database: DayflowDatabase): ListsViewModel {
        val scope = newScope()
        return withContext(main) { ListsViewModel(ListRepository(database, clock), clock, { TimeZone.UTC }, FakeCategoryOperations(), scope) }
    }

    private suspend fun <T> awaitOn(read: () -> T, predicate: (T) -> Boolean): T = withContext(Dispatchers.Default) {
        withTimeout(15.seconds) {
            var value = withContext(main) { read() }
            while (!predicate(value)) {
                delay(10.milliseconds)
                value = withContext(main) { read() }
            }
            value
        }
    }

    private suspend fun WeeklyPlannerViewModel.awaitState(predicate: (WeeklyPlannerUiState) -> Boolean) = awaitOn({ uiState }, predicate)

    private suspend fun ListsViewModel.awaitState(predicate: (ListsUiState) -> Boolean) = awaitOn({ uiState }, predicate)

    private fun draftOf(task: Task, repeat: RepeatSchedule?, end: RepeatEnd) = TaskDraft(
        task.title, task.categoryId, task.notes, task.weekStart, task.dueDate, repeat, task.reminderAt,
        priority = task.priority, plannedTime = task.plannedTime, repeatEnd = end,
    )

    private suspend fun create(repository: TaskRepository, title: String, category: Category, rule: RepeatRule, end: RepeatEnd): Task =
        assertIs<TaskCreated>(
            repository.createTask(
                TaskDraft(title, category.id, null, thisWeek, date("2026-12-07"), RepeatSchedule(rule), repeatEnd = end),
                clock.today(),
                TaskId.random(),
            ),
        ).task

    /** Three series: Daily After 5, Weekly On 28 Dec, and Daily After 6 split on Wednesday with a new After 2. */
    private suspend fun seed(database: DayflowDatabase) {
        val repository = TaskRepository(database, clock)
        create(repository, "A five", TestCategories.FITNESS, RepeatRule.DAILY, RepeatEnd.AfterCount(5))
        create(repository, "B until", TestCategories.WORK_TASKS, RepeatRule.WEEKLY, RepeatEnd.OnDate(date("2026-12-28")))
        create(repository, "C split", TestCategories.EVENTS, RepeatRule.DAILY, RepeatEnd.AfterCount(6))
        repeat(2) { repository.prepareOccurrences(clock.today(), date("2027-01-31")) }
        val wednesday = awaitMatching(repository.observeWeek(thisWeek)) { true }
            .single { it.title == "C split" && it.occurrence?.occurrenceDate == date("2026-12-09") }
        assertIs<TaskUpdated>(
            repository.editTask(
                wednesday.id,
                draftOf(wednesday, RepeatSchedule(RepeatRule.DAILY), RepeatEnd.AfterCount(2)),
                ChangeScope.THIS_AND_FOLLOWING,
                clock.today(),
            ),
        )
    }

    /** What the Weekly week lists show for the series rows of 7, 14, 21 and 28 December, by task id. */
    private suspend fun WeeklyPlannerViewModel.weeklyOccurrences(): Map<TaskId, Pair<String, Occurrence>> {
        val found = linkedMapOf<TaskId, Pair<String, Occurrence>>()
        var week = thisWeek
        repeat(4) {
            val target = week
            withContext(main) { showWeek(target) }
            awaitState { it.selectedWeek == target && (it.content as? WeekContent.Loaded)?.week == target }
            delay(300.milliseconds)
            val state = awaitState { it.selectedWeek == target }
            (state.content as WeekContent.Loaded).groups.flatMap { it.tasks }.forEach { task ->
                task.occurrence?.let { found[task.id] = task.title to it }
            }
            week = week.next()
        }
        return found
    }

    private fun Map<TaskId, Pair<String, Occurrence>>.ends(title: String) =
        values.filter { it.first == title }.map { it.second }.sortedBy { it.occurrenceDate }

    @Test
    fun importCandidatesCarryTheWeeklyEnds() = runTest {
        val database = databases.open(databases.newName())
        seed(database)
        val weekly = planner(database).weeklyOccurrences()
        assertEquals(13, weekly.size, "5 + 4 + 4 series rows, none past an end")

        val lists = ListRepository(database, clock)
        val list = assertIs<ListCreated>(lists.createList("Groceries", ListKind.LIST)).list
        val vm = listsViewModel(database)
        vm.awaitState { it.lists is ListsOverviewState.Loaded }
        withContext(main) { vm.openList(list.id) }
        vm.awaitState { it.loadedDetail != null }
        withContext(main) { vm.openImport() }
        val candidates = (vm.awaitState { it.importCandidates is ImportCandidatesState.Loaded }.importCandidates as ImportCandidatesState.Loaded)
            .tasks.filter { it.occurrence != null }.associateBy { it.id }

        assertEquals(weekly.keys, candidates.keys)
        weekly.forEach { (id, titled) ->
            val candidate = assertNotNull(candidates[id]?.occurrence)
            assertEquals(titled.second.end, candidate.end, "end of ${titled.first} ${titled.second.occurrenceDate}")
            assertEquals(titled.second.endDate, candidate.endDate, "end date of ${titled.first} ${titled.second.occurrenceDate}")
        }

        assertEquals(
            listOf(5, 4, 3, 2, 1).map { RepeatEnd.AfterCount(it) },
            weekly.ends("A five").map { it.end },
            "After 5 reads the slots left from each row",
        )
        assertEquals(date("2026-12-11"), weekly.ends("A five").first().endDate)
        assertEquals(
            List(4) { RepeatEnd.OnDate(date("2026-12-28")) },
            weekly.ends("B until").map { it.end },
        )
        assertEquals(
            listOf(4, 3, 2, 1).map { RepeatEnd.AfterCount(it) },
            weekly.ends("C split").map { it.end },
            "both split pieces: the first counts through the new piece, the new piece counts from the split",
        )
        assertEquals(date("2026-12-10"), weekly.ends("C split").first().endDate)
    }

    @Test
    fun aStaleScheduleOpensTheLinkedTaskWithItsEnd() = runTest {
        val database = databases.open(databases.newName())
        val lists = ListRepository(database, clock)
        val tasks = TaskRepository(database, clock)
        val list = assertIs<ListCreated>(lists.createList("To do", ListKind.LIST)).list
        val item = assertIs<ItemAdded>(lists.addItem(list.id, "Pay rent")).item
        val vm = listsViewModel(database)
        vm.awaitState { it.lists is ListsOverviewState.Loaded }
        withContext(main) { vm.openList(list.id) }
        vm.awaitState { it.loadedDetail?.items?.any { row -> row.id == item.id } == true }
        withContext(main) {
            vm.requestSchedule(item)
            vm.chooseScheduleCategory(TestCategories.WORK_TASKS.id)
        }

        // The item gets linked elsewhere while the week chooser is open, and its task becomes a limited Daily.
        val linked = assertIs<ItemScheduled>(lists.scheduleItem(item.id, TestCategories.WORK_TASKS.id, thisWeek)).task
        assertIs<TaskUpdated>(
            tasks.editTask(linked.id, draftOf(linked, RepeatSchedule(RepeatRule.DAILY), RepeatEnd.AfterCount(3)), ChangeScope.THIS_OCCURRENCE, clock.today()),
        )
        val stored = assertNotNull(tasks.getTask(linked.id)).occurrence
        assertEquals(RepeatEnd.AfterCount(3), stored?.end)

        withContext(main) { vm.confirmSchedule() }
        val request = assertNotNull(vm.awaitState { it.openTaskRequest != null }.openTaskRequest)
        assertEquals(linked.id, request.taskId, "an already scheduled item opens its linked task")

        val planner = planner(database)
        withContext(main) { planner.openTaskInPlace(request.taskId) }
        val detail = assertNotNull(planner.awaitState { it.detail?.task != null }.detail?.task)
        assertEquals(RepeatEnd.AfterCount(3), detail.occurrence?.end, "the details page shows the end")

        withContext(main) { vm.openImport() }
        val candidate = (vm.awaitState { it.importCandidates is ImportCandidatesState.Loaded }.importCandidates as ImportCandidatesState.Loaded)
            .tasks.single { it.id == request.taskId }
        assertEquals(detail.occurrence?.end, candidate.occurrence?.end)
        assertEquals(detail.occurrence?.endDate, candidate.occurrence?.endDate)
    }
}
