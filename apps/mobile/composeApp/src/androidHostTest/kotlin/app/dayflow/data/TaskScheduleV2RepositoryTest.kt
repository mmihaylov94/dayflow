package app.dayflow.data

import app.dayflow.testing.TestCategories
import app.dayflow.task.Category
import app.dayflow.task.ChangeScope
import app.dayflow.task.DeadlineChoice
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.RepeatRule
import app.dayflow.task.Task
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.TaskPriority
import app.dayflow.task.TaskUnchanged
import app.dayflow.task.TaskUpdated
import app.dayflow.task.TasksMoved
import app.dayflow.testing.today
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * V2 planned day, time and priority on the real repository (AC-V2S1-03 storage side, 04, 05, 06, 10 and 25): the
 * fields persist and change on their own, the time needs a day and follows it on moves, reminders ignore the time,
 * generated occurrences copy the template's priority and time, and every observed list uses the V2 order.
 */
@RunWith(RobolectricTestRunner::class)
class TaskScheduleV2RepositoryTest {

    private val harness = RepositoryHarness(Instant.parse("2026-12-07T09:00:00Z")) // a Monday
    private val repository get() = harness.repository

    @AfterTest
    fun tearDown() = harness.close()

    private fun draft(
        title: String = "Plan",
        week: String? = "2026-12-07",
        due: String? = null,
        time: String? = null,
        priority: TaskPriority = TaskPriority.MEDIUM,
        reminder: String? = null,
        repeat: RepeatSchedule? = null,
        category: Category = TestCategories.WORK_TASKS,
    ) = TaskDraft(
        title = title,
        categoryId = category.id,
        notes = null,
        weekStart = week?.let(::weekOf),
        dueDate = due?.let(::date),
        repeat = repeat,
        reminderAt = reminder?.let(LocalDateTime::parse),
        priority = priority,
        plannedTime = time?.let(LocalTime::parse),
    )

    private suspend fun edit(task: Task, draft: TaskDraft, scope: ChangeScope = ChangeScope.THIS_OCCURRENCE) =
        repository.editTask(task.id, draft, scope, harness.clock.today())

    private suspend fun week(day: String): List<Task> = awaitMatching(repository.observeWeek(weekOf(day))) { true }

    // AC-V2S1-03 and 25

    @Test
    fun priorityAndTimeAreStoredAndSurviveAReopen() = runTest {
        val created = harness.create(draft(due = "2026-12-09", time = "09:30", priority = TaskPriority.HIGH))

        assertEquals(TaskPriority.HIGH to LocalTime(9, 30), created.priority to created.plannedTime)
        assertEquals(
            listOf(listOf<String?>("high", "09:30")),
            harness.database.rawRows("SELECT priority, planned_time FROM tasks"),
        )
        harness.reopen()
        assertEquals(created, repository.getTask(created.id))
    }

    @Test
    fun aPriorityOnlyOrTimeOnlyEditIsAnUpdateAndAnEqualSaveIsUnchanged() = runTest {
        val created = harness.create(draft(due = "2026-12-09", time = "09:30"))

        val timed = assertIs<TaskUpdated>(edit(created, draft(due = "2026-12-09", time = "14:05"))).task
        assertEquals(LocalTime(14, 5), timed.plannedTime)
        val high = assertIs<TaskUpdated>(edit(created, draft(due = "2026-12-09", time = "14:05", priority = TaskPriority.HIGH))).task
        assertEquals(TaskPriority.HIGH, high.priority)
        assertIs<TaskUnchanged>(edit(created, draft(due = "2026-12-09", time = "14:05", priority = TaskPriority.HIGH)))
        val untimed = assertIs<TaskUpdated>(edit(created, draft(due = "2026-12-09", priority = TaskPriority.HIGH))).task
        assertNull(untimed.plannedTime)
        assertEquals(untimed, repository.getTask(created.id))
    }

    @Test
    fun aTimeIsStoredAtMinutePrecision() = runTest {
        val created = harness.create(draft(due = "2026-12-09").copy(plannedTime = LocalTime(9, 30, 45)))

        assertEquals(LocalTime(9, 30), created.plannedTime)
        assertIs<TaskUnchanged>(edit(created, draft(due = "2026-12-09").copy(plannedTime = LocalTime(9, 30, 10))))
    }

    @Test
    fun aTimeWithoutAPlannedDayIsAPreconditionAndWritesNothing() = runTest {
        val created = harness.create(draft(due = "2026-12-09", time = "09:30"))
        val before = harness.database.rawRows("SELECT * FROM tasks")

        assertFailsWith<IllegalArgumentException> { repository.createTask(draft(time = "08:00"), harness.clock.today(), TaskId.random()) }
        assertFailsWith<IllegalArgumentException> { edit(created, draft(time = "09:30")) }
        assertEquals(before, harness.database.rawRows("SELECT * FROM tasks"))
    }

    @Test
    fun clearingThePlannedDayOnAMoveClearsItsTimeAndSettingADayKeepsIt() = runTest {
        val cleared = harness.create(draft(title = "Cleared", due = "2026-12-09", time = "09:30"))
        val moved = harness.create(draft(title = "Moved", due = "2026-12-09", time = "10:15", reminder = "2026-12-09T08:00"))
        val backlog = harness.create(draft(title = "Backlog", due = "2026-12-09", time = "11:00"))

        val result = assertIs<TasksMoved>(
            repository.moveTasks(
                setOf(cleared.id, moved.id),
                weekOf("2026-12-14"),
                mapOf(cleared.id to DeadlineChoice.Clear, moved.id to DeadlineChoice.SetTo(date("2026-12-16"))),
            ),
        ).moved.associateBy { it.title }
        repository.moveTasks(setOf(backlog.id), week = null)

        assertEquals(null to null, result.getValue("Cleared").let { it.dueDate to it.plannedTime })
        assertEquals(date("2026-12-16") to LocalTime(10, 15), result.getValue("Moved").let { it.dueDate to it.plannedTime })
        assertEquals(LocalDateTime.parse("2026-12-16T08:00"), result.getValue("Moved").reminderAt, "the reminder moves with the day")
        val inBacklog = assertNotNull(repository.getTask(backlog.id))
        assertEquals(date("2026-12-09") to LocalTime(11, 0), inBacklog.dueDate to inBacklog.plannedTime)
    }

    // AC-V2S1-04

    @Test
    fun aTimeNeverCreatesOrMovesAReminder() = runTest {
        val untimed = harness.create(draft(title = "No reminder", due = "2026-12-09"))
        val reminded = harness.create(draft(title = "Reminded", due = "2026-12-09", reminder = "2026-12-09T08:00"))
        val before = harness.repository.reminderCandidates()

        edit(untimed, draft(title = "No reminder", due = "2026-12-09", time = "07:00"))
        edit(reminded, draft(title = "Reminded", due = "2026-12-09", reminder = "2026-12-09T08:00", time = "18:00"))

        val after = harness.repository.reminderCandidates()
        assertEquals(listOf(reminded.id), after.map { it.id }, "a time alone is no reminder")
        assertEquals(before.map { it.reminderAt }, after.map { it.reminderAt })
        assertEquals(LocalTime(18, 0), after.single().plannedTime)
    }

    // AC-V2S1-10

    @Test
    fun generatedOccurrencesCopyTheTemplatesPriorityAndTime() = runTest {
        harness.create(
            draft(title = "Run", due = "2026-12-07", time = "07:00", priority = TaskPriority.HIGH, repeat = RepeatSchedule(RepeatRule.DAILY)),
        )
        harness.create(draft(title = "Gym", priority = TaskPriority.LOW, repeat = RepeatSchedule(RepeatRule.DAILY)))
        harness.prepare(today = "2026-12-07", through = "2026-12-20")

        val rows = harness.tasks(from = "2026-12-07", to = "2026-12-20").groupBy { it.title }
        assertEquals(14, rows.getValue("Run").size)
        assertEquals(setOf(TaskPriority.HIGH to LocalTime(7, 0)), rows.getValue("Run").map { it.priority to it.plannedTime }.toSet())
        assertEquals(setOf(TaskPriority.LOW to null), rows.getValue("Gym").map { it.priority to it.plannedTime }.toSet())
        assertEquals(
            listOf(listOf<String?>("high", "07:00"), listOf("low", null)),
            harness.database.rawRows("SELECT priority, planned_time FROM task_series ORDER BY priority"),
        )
    }

    @Test
    fun aPriorityChangeOnAnOccurrenceIsAScopedSeriesChange() = runTest {
        val daily = RepeatSchedule(RepeatRule.DAILY)
        harness.create(draft(title = "Run", due = "2026-12-07", repeat = daily))
        harness.prepare(today = "2026-12-07", through = "2026-12-20")
        val tuesday = harness.taskOn("2026-12-08")
        val thursday = harness.taskOn("2026-12-10")

        assertIs<TaskUpdated>(edit(tuesday, draft(title = "Run", due = "2026-12-08", repeat = daily, priority = TaskPriority.HIGH)))
        assertEquals(TaskPriority.HIGH, harness.taskOn("2026-12-08").priority)
        assertEquals(TaskPriority.MEDIUM, harness.taskOn("2026-12-09").priority, "This occurrence changes one row")

        assertIs<TaskUpdated>(
            edit(thursday, draft(title = "Run", due = "2026-12-10", repeat = daily, priority = TaskPriority.LOW), ChangeScope.THIS_AND_FOLLOWING),
        )
        harness.prepare(today = "2026-12-07", through = "2026-12-27")
        val byDay = harness.tasks(from = "2026-12-07", to = "2026-12-27").associate { it.dueDate.toString() to it.priority }
        assertEquals(TaskPriority.MEDIUM, byDay.getValue("2026-12-09"))
        assertEquals(setOf(TaskPriority.LOW), (10..27).map { byDay.getValue("2026-12-$it") }.toSet(), "This and following")
        harness.assertChainInvariant("after a priority split")
    }

    // AC-V2S1-05 and 06 (repository side)

    @Test
    fun theWeekListsUnfinishedFirstThenByDayPriorityTimeAndId() = runTest {
        harness.create(draft(title = "b-medium-0900", due = "2026-12-09", time = "09:00"))
        harness.create(draft(title = "a-high-1700", due = "2026-12-09", time = "17:00", priority = TaskPriority.HIGH))
        harness.create(draft(title = "c-medium-untimed", due = "2026-12-09"))
        harness.create(draft(title = "d-earlier-low", due = "2026-12-08", priority = TaskPriority.LOW))
        harness.create(draft(title = "e-undated-high", priority = TaskPriority.HIGH))
        val done = harness.create(draft(title = "f-done-earliest", due = "2026-12-07", priority = TaskPriority.HIGH))
        repository.completeTask(done.id)
        harness.create(draft(title = "g-other-category", due = "2026-12-07", category = TestCategories.FITNESS))

        assertEquals(
            listOf(
                "d-earlier-low",
                "a-high-1700",
                "b-medium-0900",
                "c-medium-untimed",
                "e-undated-high",
                "f-done-earliest",
                "g-other-category",
            ),
            week("2026-12-07").map { it.title },
        )
        harness.reopen()
        assertEquals("d-earlier-low", week("2026-12-07").first().title, "the order survives a restart")
    }

    @Test
    fun theBacklogAndThePlannedOverviewUseThePlanOrder() = runTest {
        harness.create(draft(title = "undated", week = null))
        harness.create(draft(title = "medium-0900", week = null, due = "2026-12-09", time = "09:00"))
        harness.create(draft(title = "high-1700", week = null, due = "2026-12-09", time = "17:00", priority = TaskPriority.HIGH))
        val done = harness.create(draft(title = "done", week = null, due = "2026-12-01"))
        repository.completeTask(done.id)
        harness.create(draft(title = "past", week = "2026-11-30", due = "2026-12-02", priority = TaskPriority.LOW))

        assertEquals(
            listOf("high-1700", "medium-0900", "undated", "done"),
            awaitMatching(repository.observeInbox()) { true }.map { it.title },
        )
        assertEquals(
            listOf("past", "high-1700", "medium-0900"),
            awaitMatching(repository.observeUnfinishedDueThrough(date("2026-12-09"))) { true }.map { it.title },
        )
    }
}
