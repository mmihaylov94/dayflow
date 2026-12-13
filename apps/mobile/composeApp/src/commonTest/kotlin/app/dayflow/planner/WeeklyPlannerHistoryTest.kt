package app.dayflow.planner

import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.TestCategories
import app.dayflow.testing.EnglishTaskDateFormat
import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.task.Category
import app.dayflow.task.Occurrence
import app.dayflow.task.RepeatRule
import app.dayflow.task.SeriesId
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestClock
import app.dayflow.testing.testTask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone

/** The completion history on the planner's side (AC-43, AC-44): grouping, order, opening and what leaves it. */
class WeeklyPlannerHistoryTest {

    /** Wednesday 9 December 2026, 09:00 UTC. */
    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val today = LocalDate.parse("2026-12-09")
    private val thisWeek = week("2026-12-07")
    private val tasks = FakeTaskOperations(clock)
    private var zone: TimeZone = TimeZone.UTC

    private fun TestScope.loadedViewModel(): WeeklyPlannerViewModel =
        WeeklyPlannerViewModel(tasks, clock, { zone }, FakeEditorDraftStore(), FakeCategoryOperations(), FakePlannerPreferences(), backgroundScope).also { runCurrent() }

    private fun done(id: String, at: String, week: app.dayflow.task.WeekStart? = thisWeek, category: Category = TestCategories.WORK_TASKS) =
        testTask(id, weekStart = week, completedAt = Instant.parse(at), category = category)

    private fun WeeklyPlannerViewModel.entries(): List<HistoryEntry> = assertIs<HistoryState.Loaded>(uiState.history).entries

    private fun WeeklyPlannerViewModel.rows(): List<HistoryRow> = historyRows(entries())

    private fun HistoryRow.describe(): String = when (this) {
        is HistoryRow.DateHeader -> "# ${formatHistoryDate(date, today, EnglishTaskDateFormat)}"
        is HistoryRow.Item -> "${entry.task.id.value} ${entry.detailText(TestCategories.all)}"
    }

    @Test
    fun entriesAreGroupedUnderTodayYesterdayAndAFullDateNewestFirst() = runTest {
        tasks.seed(
            done("old", "2026-12-04T15:00:00Z", week = week("2026-11-30")),
            done("late", "2026-12-09T08:30:00Z", category = TestCategories.FITNESS),
            done("early", "2026-12-09T07:05:00Z"),
            done("yest", "2026-12-08T22:10:00Z", week = null),
        )
        val vm = loadedViewModel()

        vm.openHistory()
        runCurrent()

        assertEquals(PlannerDestination.History, vm.uiState.destination)
        assertEquals(
            listOf(
                "# Today",
                "late Fitness · 08:30",
                "early Work Tasks · 07:05",
                "# Yesterday",
                "yest Work Tasks · 22:10",
                "# Fri 4 Dec",
                "old Work Tasks · 15:00",
            ),
            vm.rows().map { it.describe() },
        )
    }

    @Test
    fun completionTimesUseTheTwentyFourHourClock() = runTest {
        tasks.seed(done("a", "2026-12-08T23:30:00Z"), done("b", "2026-12-08T00:05:00Z"))
        val vm = loadedViewModel()

        vm.openHistory()
        runCurrent()

        assertEquals(listOf("Work Tasks · 23:30", "Work Tasks · 00:05"), vm.entries().map { it.detailText(TestCategories.all) })
    }

    @Test
    fun theGroupingFollowsTheDeviceTimeZoneAndAZoneChangeReexpressesTheTimes() = runTest {
        zone = TimeZone.of("Europe/Sofia") // UTC+2 in December
        tasks.seed(done("a", "2026-12-08T22:30:00Z"))
        val vm = loadedViewModel()
        vm.openHistory()
        runCurrent()

        assertEquals(LocalDateTime.parse("2026-12-09T00:30"), vm.entries().single().completedAt)
        assertEquals("# Today", vm.rows().first().describe())

        zone = TimeZone.UTC
        vm.onDateMayHaveChanged()
        runCurrent()

        assertEquals(LocalDateTime.parse("2026-12-08T22:30"), vm.entries().single().completedAt)
        assertEquals(Instant.parse("2026-12-08T22:30:00Z"), vm.entries().single().task.completedAt, "the stored instant is unchanged")
        assertEquals(0, tasks.editCalls + tasks.completeCalls + tasks.reopenCalls)
    }

    @Test
    fun tappingAnEntryOpensItsEditorAndClosingReturnsToTheHistory() = runTest {
        val finished = testTask(
            "a",
            weekStart = thisWeek,
            notes = "n",
            completedAt = Instant.parse("2026-12-08T10:00:00Z"),
            dueDate = LocalDate.parse("2026-12-11"),
        )
        tasks.seed(finished)
        val vm = loadedViewModel()
        vm.openHistory()
        runCurrent()

        vm.startEditing(vm.entries().single().task)

        val editor = assertNotNull(vm.uiState.editor)
        assertEquals(EditorTarget.Existing(finished.id), editor.target)
        assertEquals("n", editor.fields.notes)
        assertEquals(LocalDate.parse("2026-12-11"), editor.fields.dueDate)
        assertEquals(PlannerDestination.History, vm.uiState.destination)

        vm.requestCloseEditor()

        assertNull(vm.uiState.editor)
        assertEquals(PlannerDestination.History, vm.uiState.destination)
        assertEquals(0, tasks.completeCalls + tasks.reopenCalls)
    }

    @Test
    fun openingTheHistoryOrAnEntryNeverCompletesOrReopensAnything() = runTest {
        tasks.seed(done("a", "2026-12-08T10:00:00Z"))
        val vm = loadedViewModel()

        vm.openHistory()
        runCurrent()
        vm.startEditing(vm.entries().single().task)
        vm.requestCloseEditor()
        vm.navigateBack()

        assertEquals(0, tasks.completeCalls)
        assertEquals(0, tasks.reopenCalls)
        assertEquals(0, tasks.editCalls)
        assertTrue(tasks.tasks.single().isCompleted)
    }

    @Test
    fun reopeningATaskFromTheWeekViewRemovesItsEntryTheNextTimeTheHistoryOpens() = runTest {
        tasks.seed(testTask("a", weekStart = thisWeek), testTask("b", weekStart = thisWeek))
        val vm = loadedViewModel()
        val a = vm.shownTasks().first { it.id.value == "a" }
        vm.setCompleted(a, true)
        runCurrent()
        vm.openHistory()
        runCurrent()
        assertEquals(listOf("a"), vm.entries().map { it.task.id.value })
        vm.navigateBack()

        vm.setCompleted(vm.shownTasks().first { it.id.value == "a" }, false)
        runCurrent()
        vm.openHistory()
        runCurrent()

        assertEquals(emptyList(), vm.entries())
        assertEquals(1, tasks.reopenCalls)
    }

    @Test
    fun aTaskCompletedWhileTheHistoryShowsAppearsAtTheTop() = runTest {
        tasks.seed(done("a", "2026-12-08T10:00:00Z"), testTask("b", weekStart = thisWeek))
        val vm = loadedViewModel()
        vm.openHistory()
        runCurrent()

        tasks.completeTask(app.dayflow.task.TaskId("b"))
        runCurrent()

        assertEquals(listOf("b", "a"), vm.entries().map { it.task.id.value })
        assertEquals("# Today", vm.rows().first().describe())
    }

    @Test
    fun theHistoryStopsUpdatingOnceLeftAndIsFreshWhenOpenedAgain() = runTest {
        tasks.seed(done("a", "2026-12-08T10:00:00Z"), testTask("b", weekStart = thisWeek))
        val vm = loadedViewModel()
        vm.openHistory()
        runCurrent()
        vm.navigateBack()

        tasks.completeTask(app.dayflow.task.TaskId("b"))
        runCurrent()
        assertEquals(listOf("a"), vm.entries().map { it.task.id.value }, "not observed while away")

        vm.openHistory()
        assertEquals(HistoryState.Loading, vm.uiState.history)
        runCurrent()

        assertEquals(listOf("b", "a"), vm.entries().map { it.task.id.value })
    }

    @Test
    fun deletingAnEntrysTaskFromItsEditorRemovesItFromTheHistory() = runTest {
        tasks.seed(done("a", "2026-12-08T10:00:00Z"), done("b", "2026-12-08T11:00:00Z"))
        val vm = loadedViewModel()
        vm.openHistory()
        runCurrent()
        vm.startEditing(vm.entries().first { it.task.id.value == "a" }.task)

        vm.requestDeleteFromEditor()
        vm.confirmEditorDelete()
        runCurrent()

        assertNull(vm.uiState.editor)
        assertEquals(listOf("b"), vm.entries().map { it.task.id.value })
    }

    @Test
    fun anOccurrenceEntryShowsAPlainDueLabelAndNeverOverdue() {
        val occurrence = Occurrence(SeriesId("s"), LocalDate.parse("2026-12-03"), RepeatRule.WEEKLY, null)
        val recurring = testTask(
            "r",
            weekStart = week("2026-11-30"),
            dueDate = LocalDate.parse("2026-12-03"),
            occurrence = occurrence,
            completedAt = Instant.parse("2026-12-08T10:00:00Z"),
        )
        val plain = recurring.copy(occurrence = null)
        fun entry(task: app.dayflow.task.Task) = HistoryEntry(task, LocalDateTime.parse("2026-12-08T10:00"))

        assertEquals("Planned Thu 3 Dec", entry(recurring).dueLabel(today, EnglishTaskDateFormat))
        assertNull(entry(plain).dueLabel(today, EnglishTaskDateFormat), "only occurrences of repeating tasks carry a due label")
    }
}
