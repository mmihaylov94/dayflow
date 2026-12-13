package app.dayflow.planner

import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.TestCategories
import app.dayflow.data.DayflowDatabase
import app.dayflow.data.EditorDraft
import app.dayflow.data.EditorDraftTab
import app.dayflow.data.EditorReturn
import app.dayflow.data.RoomEditorDraftStore
import app.dayflow.data.TaskRepository
import app.dayflow.data.TestDatabases
import app.dayflow.data.awaitMatching
import app.dayflow.data.rawRows
import app.dayflow.task.Category
import app.dayflow.task.ChangeScope
import app.dayflow.task.RepeatEnd
import app.dayflow.task.RepeatEndKind
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.Task
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.TaskPriority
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
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * V2 section 1 end to end: the ViewModel against the real Room repository and the real Room draft store, with fixed
 * clocks (AC-V2S1-01 to 27). The fakes-based ViewModel tests and the repository tests cover the parts; these drive the
 * acceptance paragraph through the editor, week navigation and process restarts. Same threading as
 * [WeeklyPlannerRepositoryIntegrationTest]: a single-threaded dispatcher stands in for main and waits run in real time.
 */
@RunWith(RobolectricTestRunner::class)
class WeeklyPlannerV2IntegrationTest {

    private val databases = TestDatabases()

    /** Monday 7 December 2026 unless a test sets another instant before its first ViewModel. */
    private val clock = TestClock(Instant.parse("2026-12-07T09:00:00Z"))
    private val main = Dispatchers.Default.limitedParallelism(1)
    private val scopes = mutableListOf<CoroutineScope>()

    @AfterTest
    fun tearDown() {
        runBlocking { scopes.forEach { it.stop() } }
        databases.closeAndDeleteAll()
    }

    private fun date(text: String) = LocalDate.parse(text)

    private fun week(text: String) = WeekStart.containing(date(text))

    private val thisWeek get() = week("2026-12-07")

    private suspend fun CoroutineScope.stop() = coroutineContext.job.cancelAndJoin()

    /** A ViewModel on [database] with the real repository and the real draft store. */
    private suspend fun newViewModel(database: DayflowDatabase): Pair<WeeklyPlannerViewModel, CoroutineScope> {
        val scope = CoroutineScope(SupervisorJob() + main).also { scopes += it }
        val vm = withContext(main) {
            WeeklyPlannerViewModel(TaskRepository(database, clock), clock, { TimeZone.UTC }, RoomEditorDraftStore(database), FakeCategoryOperations(), FakePlannerPreferences(), scope)
        }
        return vm to scope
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

    /** Lets background generation and draft writes finish; the ViewModel launches them and exposes no handle. */
    private suspend fun settle() = withContext(Dispatchers.Default) { delay(400.milliseconds) }

    private fun WeeklyPlannerUiState.weekTasks(): List<Task> =
        (content as? WeekContent.Loaded)?.groups?.flatMap { it.tasks }.orEmpty()

    private suspend fun WeeklyPlannerViewModel.showWeekLoaded(week: WeekStart): WeeklyPlannerUiState {
        onMain { showWeek(week) }
        return awaitState { it.selectedWeek == week && (it.content as? WeekContent.Loaded)?.week == week }
    }

    private suspend fun WeeklyPlannerViewModel.waitLoaded(): WeeklyPlannerUiState = try {
        awaitState { it.content is WeekContent.Loaded }
    } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
        throw AssertionError("never loaded: " + onMain { uiState.content.toString() + " " + uiState.selectedWeek }, e)
    }

    private suspend fun WeeklyPlannerViewModel.awaitEditorClosed(): WeeklyPlannerUiState =
        awaitState { it.editor == null }.also { assertNull(it.editor) }

    private suspend fun DayflowDatabase.seriesDays(): List<String?> =
        rawRows("SELECT occurrence_date FROM tasks WHERE series_id IS NOT NULL ORDER BY occurrence_date").map { it.single() }

    private suspend fun DayflowDatabase.assertNoDuplicateSlots() = assertEquals(
        emptyList(),
        rawRows("SELECT series_id, occurrence_date FROM tasks WHERE series_id IS NOT NULL GROUP BY series_id, occurrence_date HAVING COUNT(*) > 1"),
        "no (series, date) slot is stored twice",
    )

    /** Visits [count] weeks forward from the current one, then back to it, with the ViewModel generating on the way. */
    private suspend fun WeeklyPlannerViewModel.walkWeeks(count: Int) {
        var week = thisWeek
        repeat(count) {
            week = week.next()
            showWeekLoaded(week)
        }
        repeat(count) {
            week = week.previous()
            showWeekLoaded(week)
        }
        settle()
    }

    /** The Choose-days selection of the open editor set to exactly [days]. */
    private fun WeeklyPlannerViewModel.chooseDays(vararg days: DayOfWeek) {
        selectRepeat(RepeatRule.WEEKLY)
        selectWeeklySchedule(chooseDays = true)
        val current = assertNotNull(uiState.editor).fields.weekdays
        val wanted = days.toSet()
        ((current - wanted) + (wanted - current)).forEach(::toggleRepeatWeekday)
        assertEquals(wanted, assertNotNull(uiState.editor).fields.weekdays)
    }

    private suspend fun createRow(
        repository: TaskRepository,
        id: String,
        due: String? = null,
        week: WeekStart? = thisWeek,
        priority: TaskPriority = TaskPriority.MEDIUM,
        time: LocalTime? = null,
        reminder: LocalDateTime? = null,
        repeat: RepeatSchedule? = null,
        repeatEnd: RepeatEnd = RepeatEnd.Never,
        category: Category = TestCategories.WORK_TASKS,
    ): Task = assertIs<TaskCreated>(
        repository.createTask(
            TaskDraft(
                id, category.id, null, week, due?.let(::date), repeat, reminder,
                priority = priority, plannedTime = time, repeatEnd = repeatEnd,
            ),
            clock.today(),
            TaskId(id),
        ),
    ).task

    // 1. Mon/Wed/Fri After 4 (AC-V2S1-12, 13, 16)

    @Test
    fun monWedFriAfterFourNeverGetsAFifthSlot() = runTest {
        val name = databases.newName()
        val database = databases.open(name)
        val (vm, scope) = newViewModel(database)
        vm.waitLoaded()

        vm.onMain {
            startNewTask(TestCategories.FITNESS.id)
            updateTitle("Gym")
            setDueToday()
            chooseDays(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY)
            selectRepeatEnd(RepeatEndKind.COUNT)
            updateRepeatCount("4")
            openReminderPicker()
            pickDate(date("2026-12-07"))
            pickReminderTime(LocalTime(18, 0))
            save()
        }
        vm.awaitEditorClosed()
        val first = vm.awaitState { it.weekTasks().size == 3 }
        assertEquals(
            listOf(date("2026-12-07"), date("2026-12-09"), date("2026-12-11")),
            first.weekTasks().map { it.occurrence?.occurrenceDate },
            "Monday, Wednesday and Friday of the first week",
        )
        assertEquals(RepeatEnd.AfterCount(4), first.weekTasks().first().occurrence?.end)
        vm.showWeekLoaded(thisWeek.next())
        assertEquals(
            listOf(date("2026-12-14")),
            vm.awaitState { it.selectedWeek == thisWeek.next() && it.weekTasks().isNotEmpty() }.weekTasks().map { it.occurrence?.occurrenceDate },
            "the fourth slot is the next Monday",
        )
        assertEquals(listOf("2026-12-07", "2026-12-09", "2026-12-11", "2026-12-14"), database.seriesDays())

        vm.showWeekLoaded(thisWeek)
        val wednesday = vm.awaitState { it.weekTasks().size == 3 }.weekTasks().single { it.occurrence?.occurrenceDate == date("2026-12-09") }
        vm.onMain {
            requestDelete(wednesday)
            confirmDelete(ChangeScope.THIS_OCCURRENCE)
        }
        vm.awaitState { it.weekTasks().size == 2 && it.pendingDeletion.isEmpty() }

        vm.walkWeeks(8)
        val expectedDays = listOf("2026-12-07", "2026-12-11", "2026-12-14")
        assertEquals(expectedDays, database.seriesDays(), "three rows, no fifth slot, nothing after the next Monday")
        database.assertNoDuplicateSlots()
        assertEquals(
            listOf(date("2026-12-07"), date("2026-12-11")),
            vm.awaitState { it.weekTasks().size == 2 }.weekTasks().map { it.occurrence?.occurrenceDate },
        )

        val candidates = TaskRepository(database, clock).reminderCandidates()
        assertEquals(
            listOf(LocalDateTime.parse("2026-12-07T18:00"), LocalDateTime.parse("2026-12-11T18:00"), LocalDateTime.parse("2026-12-14T18:00")),
            candidates.map { it.reminderAt },
            "a reminder for each remaining slot and none beyond the end",
        )

        // A restart: a new ViewModel on the same database, generating far past the end again.
        scope.stop()
        databases.close(database)
        val reopened = databases.open(name)
        val (restarted, _) = newViewModel(reopened)
        restarted.waitLoaded()
        restarted.walkWeeks(8)

        assertEquals(expectedDays, reopened.seriesDays())
        reopened.assertNoDuplicateSlots()
        assertEquals(2, restarted.awaitState { it.weekTasks().size == 2 }.weekTasks().size)
        assertEquals(1, restarted.showWeekLoaded(thisWeek.next()).weekTasks().size)
        assertEquals(0, restarted.showWeekLoaded(thisWeek.next().next()).weekTasks().size)
        assertEquals(3, TaskRepository(reopened, clock).reminderCandidates().size)
        assertEquals(
            listOf(date("2026-12-14")),
            TaskRepository(reopened, clock).reminderCandidates().mapNotNull { it.reminderAt?.date }.filter { it > date("2026-12-11") },
        )
    }

    // 2. N=1 and U2 (AC-V2S1-11, 22, 27)

    @Test
    fun afterOneOnWednesdayIsOneRowWithRepeatNone() = runTest {
        val database = databases.open(databases.newName())
        val (vm, _) = newViewModel(database)
        vm.waitLoaded()

        vm.onMain {
            startNewTask(TestCategories.FITNESS.id)
            updateTitle("Once")
            selectRepeat(RepeatRule.DAILY)
            openDuePicker()
            pickDate(date("2026-12-09"))
            selectRepeatEnd(RepeatEndKind.COUNT)
            updateRepeatCount("1")
            save()
        }
        vm.awaitEditorClosed()
        vm.walkWeeks(3)

        assertEquals(listOf("2026-12-09"), database.seriesDays(), "exactly one row, on Wednesday, nothing backfilled")
        val row = vm.awaitState { it.weekTasks().size == 1 }.weekTasks().single()
        assertEquals(date("2026-12-09"), row.dueDate)

        vm.onMain { startEditing(row) }
        val editor = assertNotNull(vm.awaitState { it.editor != null }.editor)
        assertNull(editor.fields.repeat, "the last slot opens with Repeat None")
        assertEquals(RepeatEndKind.NEVER, editor.fields.repeatEndKind)
        vm.onMain {
            updateTitle("Once, renamed")
            save()
        }
        val closed = vm.awaitEditorClosed()
        assertNull(closed.editor?.scopePrompt)
        assertEquals("Once, renamed", assertNotNull(TaskRepository(database, clock).getTask(row.id)).title)
        assertEquals(listOf("2026-12-09"), database.seriesDays())
    }

    // 3. Inclusive Until and "This and following" splits (AC-V2S1-14, 15, 24)

    private suspend fun createDailyUntilFriday(database: DayflowDatabase): Pair<WeeklyPlannerViewModel, List<Task>> {
        val (vm, _) = newViewModel(database)
        vm.waitLoaded()
        vm.onMain {
            startNewTask(TestCategories.FITNESS.id)
            updateTitle("Stretch")
            setDueToday()
            selectRepeat(RepeatRule.DAILY)
            selectRepeatEnd(RepeatEndKind.UNTIL)
            assertEquals(DatePickerPurpose.RepeatEnd, assertNotNull(uiState.editor).datePicker)
            pickDate(date("2026-12-11"))
            save()
        }
        vm.awaitEditorClosed()
        val rows = vm.awaitState { it.weekTasks().size == 5 }.weekTasks()
        return vm to rows
    }

    @Test
    fun untilIsInclusiveAndAUnchangedEndSurvivesASplit() = runTest {
        val database = databases.open(databases.newName())
        val (vm, rows) = createDailyUntilFriday(database)
        assertEquals(
            (7..11).map { date("2026-12-${it.toString().padStart(2, '0')}") },
            rows.map { it.occurrence?.occurrenceDate },
            "Monday to Friday, the end date included",
        )
        assertTrue(rows.all { it.occurrence?.end == RepeatEnd.OnDate(date("2026-12-11")) })
        vm.walkWeeks(3)
        assertEquals(5, database.seriesDays().size, "nothing after Friday")

        val wednesday = rows.single { it.occurrence?.occurrenceDate == date("2026-12-09") }
        vm.onMain {
            startEditing(wednesday)
            updateTitle("Stretch more")
            save()
            assertEquals(ScopePrompt(allowThisOccurrence = true), assertNotNull(uiState.editor).scopePrompt)
            chooseSaveScope(ChangeScope.THIS_AND_FOLLOWING)
        }
        vm.awaitEditorClosed()
        vm.walkWeeks(3)
        TaskRepository(database, clock).prepareOccurrences(date("2026-12-07"), date("2027-03-01"))
        TaskRepository(database, clock).prepareOccurrences(date("2026-12-07"), date("2027-03-01"))

        val after = vm.awaitState { it.weekTasks().size == 5 && it.weekTasks().count { t -> t.title == "Stretch more" } == 3 }.weekTasks()
        assertEquals(listOf("Stretch", "Stretch", "Stretch more", "Stretch more", "Stretch more"), after.map { it.title })
        assertTrue(after.all { it.occurrence?.end == RepeatEnd.OnDate(date("2026-12-11")) }, "the end is unchanged for both pieces")
        assertEquals(
            (7..11).map { "2026-12-${it.toString().padStart(2, '0')}" },
            database.seriesDays(),
            "no duplicates and nothing past the end after repeated generation",
        )
        database.assertNoDuplicateSlots()
    }

    @Test
    fun aNewCountOnASplitCountsFromTheSplit() = runTest {
        val database = databases.open(databases.newName())
        val (vm, rows) = createDailyUntilFriday(database)
        val wednesday = rows.single { it.occurrence?.occurrenceDate == date("2026-12-09") }

        vm.onMain {
            startEditing(wednesday)
            selectRepeatEnd(RepeatEndKind.COUNT)
            updateRepeatCount("2")
            save()
            assertEquals(ScopePrompt(allowThisOccurrence = false), assertNotNull(uiState.editor).scopePrompt, "only This and following")
            chooseSaveScope(ChangeScope.THIS_OCCURRENCE)
            assertNotNull(assertNotNull(uiState.editor).scopePrompt, "This occurrence is not accepted for an end change")
            chooseSaveScope(ChangeScope.THIS_AND_FOLLOWING)
        }
        vm.awaitEditorClosed()
        val after = vm.awaitState { it.weekTasks().size == 4 }.weekTasks()
        vm.walkWeeks(3)
        TaskRepository(database, clock).prepareOccurrences(date("2026-12-07"), date("2027-03-01"))

        assertEquals(listOf("2026-12-07", "2026-12-08", "2026-12-09", "2026-12-10"), database.seriesDays(), "Wednesday and Thursday only")
        assertEquals(
            RepeatEnd.AfterCount(2),
            after.single { it.occurrence?.occurrenceDate == date("2026-12-09") }.occurrence?.end,
            "two slots counted from the split row",
        )
        database.assertNoDuplicateSlots()
    }

    // 4. Ordering and groups (AC-V2S1-04 to 07)

    private suspend fun seedOrderingRows(repository: TaskRepository) {
        createRow(repository, "a-high-1700", due = "2026-12-09", priority = TaskPriority.HIGH, time = LocalTime(17, 0))
        createRow(repository, "b-medium-0900", due = "2026-12-09", time = LocalTime(9, 0))
        createRow(repository, "c-medium-untimed", due = "2026-12-09")
        createRow(repository, "d-undated")
        createRow(repository, "e-early-0800", due = "2026-12-09", time = LocalTime(8, 0))
        createRow(repository, "f-past-day", due = "2026-12-07", time = LocalTime(8, 0))
        createRow(repository, "g-done-high", due = "2026-12-09", priority = TaskPriority.HIGH, time = LocalTime(8, 0))
        repository.completeTask(TaskId("g-done-high"))
        createRow(repository, "i-fri-low", due = "2026-12-11", week = null, priority = TaskPriority.LOW)
        createRow(repository, "j-thu-high", due = "2026-12-10", week = null, priority = TaskPriority.HIGH, time = LocalTime(12, 0))
        createRow(repository, "k-undated", week = null)
        createRow(repository, "l-done", due = "2026-12-08", week = null)
        repository.completeTask(TaskId("l-done"))
    }

    private suspend fun WeeklyPlannerViewModel.assertOrdering() {
        val state = awaitState {
            it.weekTasks().size == 7 && it.inbox is TaskListState.Loaded && it.dueOverview is DueOverviewState.Loaded
        }
        assertEquals(
            listOf("f-past-day", "a-high-1700", "e-early-0800", "b-medium-0900", "c-medium-untimed", "d-undated", "g-done-high"),
            state.weekTasks().map { it.id.value },
            "planned day, then priority, then time with untimed last; undated after dated; completed last",
        )
        val overview = state.dueOverview as DueOverviewState.Loaded
        assertEquals(
            listOf("a-high-1700", "e-early-0800", "b-medium-0900", "c-medium-untimed"),
            overview.dueToday.map { it.id.value },
            "Planned today keeps the 08:00 task whose time has passed, and not the completed one",
        )
        assertEquals(listOf("f-past-day"), overview.overdue.map { it.id.value }, "Past planned day")
        assertEquals(
            listOf("j-thu-high", "i-fri-low", "k-undated", "l-done"),
            state.inbox.loadedTasks.map { it.id.value },
            "Backlog: dated first, undated next, completed last",
        )
    }

    @Test
    fun orderingAndGroupsHoldAfterWeekChangeAndRestart() = runTest {
        clock.now = Instant.parse("2026-12-09T09:00:00Z")
        val name = databases.newName()
        val database = databases.open(name)
        seedOrderingRows(TaskRepository(database, clock))
        val (vm, scope) = newViewModel(database)
        vm.assertOrdering()

        vm.showWeekLoaded(thisWeek.next())
        vm.showWeekLoaded(thisWeek)
        vm.assertOrdering()

        scope.stop()
        databases.close(database)
        val (restarted, _) = newViewModel(databases.open(name))
        restarted.assertOrdering()
    }

    // 5. Shortcuts (AC-V2S1-08)

    @Test
    fun shortcutsOnASundayAndAfterAWeekChange() = runTest {
        clock.now = Instant.parse("2026-12-13T09:00:00Z")
        val database = databases.open(databases.newName())
        val (vm, _) = newViewModel(database)
        vm.waitLoaded()

        vm.onMain {
            startNewTask(TestCategories.WORK_TASKS.id)
            updateTitle("Weekend")
            assertEquals(setOf(DayShortcut.TODAY), plannedDayShortcuts(assertNotNull(uiState.editor).fields.week, uiState.today))
            setDueTomorrow()
            assertNull(assertNotNull(uiState.editor).fields.dueDate, "no Tomorrow on Sunday")
            setDueToday()
            assertEquals(date("2026-12-13"), assertNotNull(uiState.editor).fields.dueDate)
            moveEditorToNextWeek()
            assertEquals(thisWeek.next(), assertNotNull(uiState.editor).fields.week)
            assertEquals(emptySet(), plannedDayShortcuts(assertNotNull(uiState.editor).fields.week, uiState.today), "none outside the current week")
            clearDueDate()
            setDueToday()
            setDueTomorrow()
            assertNull(assertNotNull(uiState.editor).fields.dueDate)
            moveEditorToInbox()
            assertEquals(
                setOf(DayShortcut.TODAY, DayShortcut.TOMORROW),
                plannedDayShortcuts(assertNotNull(uiState.editor).fields.week, uiState.today),
                "a weekless task has both",
            )
            setDueTomorrow()
            assertEquals(date("2026-12-14"), assertNotNull(uiState.editor).fields.dueDate)
            save()
        }
        vm.awaitEditorClosed()

        val stored = vm.awaitState { it.inbox.loadedTasks.size == 1 }.inbox.loadedTasks.single()
        assertNull(stored.weekStart)
        assertEquals(date("2026-12-14"), stored.dueDate, "the Backlog task keeps the Monday it was given")
    }

    // 6. A v9 draft (AC-V2S1-02b, 19)

    @Test
    fun aLegacyDraftRestoresInheritedAndSavesWithoutASplit() = runTest {
        clock.now = Instant.parse("2026-12-09T09:00:00Z")
        val name = databases.newName()
        val database = databases.open(name)
        val repository = TaskRepository(database, clock)
        val row = createRow(
            repository,
            "limited",
            due = "2026-12-09",
            priority = TaskPriority.HIGH,
            time = LocalTime(9, 0),
            repeat = RepeatSchedule(RepeatRule.DAILY),
            repeatEnd = RepeatEnd.AfterCount(3),
        )
        assertEquals(RepeatEnd.AfterCount(3), row.occurrence?.end)
        val seriesBefore = database.rawRows("SELECT * FROM task_series")
        val legacy = EditorDraft(
            targetTaskId = row.id,
            newTaskId = null,
            editorReturn = EditorReturn.WEEK,
            detailReturn = null,
            listId = null,
            tab = EditorDraftTab.WEEK,
            viewedWeek = thisWeek,
            title = row.title,
            category = row.categoryId,
            notes = "",
            contentMode = TaskContentMode.NOTES,
            weekStart = row.weekStart,
            dueDate = row.dueDate,
            repeatRule = RepeatRule.DAILY,
            weekdays = emptySet(),
            reminderAt = null,
            moreExpanded = false,
            initialCategory = row.categoryId,
            initialWeekStart = row.weekStart,
            updatedAt = Instant.parse("2026-12-09T08:00:00Z"),
            items = emptyList(),
        )
        RoomEditorDraftStore(database).save(legacy)
        assertEquals(
            listOf(listOf<String?>(null, null, null)),
            database.rawRows("SELECT priority, planned_time, repeat_end FROM editor_draft"),
            "a v9 draft: the v10 columns are NULL",
        )

        val (vm, _) = newViewModel(database)
        val restored = assertNotNull(vm.awaitState { it.editor != null }.editor)
        assertEquals(TaskPriority.HIGH, restored.fields.priority, "inherited from the stored occurrence")
        assertEquals(LocalTime(9, 0), restored.fields.plannedTime)
        assertEquals(RepeatEndKind.COUNT, restored.fields.repeatEndKind)
        assertEquals("3", restored.fields.repeatCountText)

        vm.onMain { save() }
        val closed = vm.awaitEditorClosed()
        assertNull(closed.editor)

        val saved = assertNotNull(TaskRepository(database, clock).getTask(row.id))
        assertEquals(row.occurrence?.seriesId, saved.occurrence?.seriesId, "no split")
        assertEquals(RepeatEnd.AfterCount(3), saved.occurrence?.end)
        assertEquals(TaskPriority.HIGH, saved.priority)
        assertEquals(LocalTime(9, 0), saved.plannedTime)
        assertEquals(seriesBefore, database.rawRows("SELECT * FROM task_series"), "the series is untouched")
        assertEquals(0, database.rawRows("SELECT * FROM editor_draft").size, "the draft is cleared")
    }

    // 7. Reminders are independent of the time (AC-V2S1-03, B4)

    @Test
    fun aTimeAloneNeverTouchesAReminder() = runTest {
        clock.now = Instant.parse("2026-12-09T09:00:00Z")
        val database = databases.open(databases.newName())
        val repository = TaskRepository(database, clock)
        val plain = createRow(repository, "plain", due = "2026-12-09")
        val reminded = createRow(repository, "reminded", due = "2026-12-09", reminder = LocalDateTime.parse("2026-12-09T18:00"))
        val (vm, _) = newViewModel(database)
        vm.waitLoaded()
        assertEquals(listOf(reminded.id), repository.reminderCandidates().map { it.id })

        vm.onMain {
            startEditing(plain)
            openPlannedTimePicker()
            pickPlannedTime(LocalTime(7, 45))
            save()
        }
        vm.awaitEditorClosed()
        assertEquals(LocalTime(7, 45), assertNotNull(repository.getTask(plain.id)).plannedTime)
        assertNull(assertNotNull(repository.getTask(plain.id)).reminderAt)
        assertEquals(listOf(reminded.id), awaitMatching(repository.observeReminderCandidates()) { true }.map { it.id }, "no reminder was added")

        vm.onMain {
            startEditing(reminded)
            openPlannedTimePicker()
            pickPlannedTime(LocalTime(23, 0))
            save()
        }
        vm.awaitEditorClosed()
        val after = assertNotNull(repository.getTask(reminded.id))
        assertEquals(LocalTime(23, 0), after.plannedTime)
        assertEquals(LocalDateTime.parse("2026-12-09T18:00"), after.reminderAt, "a changed time leaves the reminder as it was")
        assertEquals(
            listOf(LocalDateTime.parse("2026-12-09T18:00")),
            repository.reminderCandidates().map { it.reminderAt },
        )
        assertFalse(repository.reminderCandidates().any { it.id == plain.id })
    }
}
