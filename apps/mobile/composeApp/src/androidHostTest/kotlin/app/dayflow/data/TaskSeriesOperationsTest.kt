package app.dayflow.data

import app.dayflow.planner.initialRepeat
import app.dayflow.task.ChangeScope
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.Task
import app.dayflow.task.TaskDeleted
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskInputRejected
import app.dayflow.task.TaskInputError
import app.dayflow.task.TaskNotFound
import app.dayflow.task.TaskUnchanged
import app.dayflow.task.TaskUpdated
import app.dayflow.task.WeekStart
import app.dayflow.testing.today
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Editing and deleting recurring tasks with scopes: "This occurrence" and "This and following" (R3, R4, AC-28, AC-29).
 *
 * The standard fixture is a weekly Saturday series "Water plants" anchored on 5 Dec 2026 and generated through
 * 9 Jan 2027: rows on 5, 12, 19 and 26 Dec and 2 and 9 Jan, all incomplete.
 */
@RunWith(RobolectricTestRunner::class)
class TaskSeriesOperationsTest {

    private val harness = RepositoryHarness()
    private val repository get() = harness.repository
    private val saturdays = dates("2026-12-05", "2026-12-12", "2026-12-19", "2026-12-26", "2027-01-02", "2027-01-09")

    @AfterTest
    fun tearDown() {
        harness.close()
    }

    private suspend fun weeklyFixture(): Task =
        harness.createWeekly("2026-12-05", notes = "Back garden").also {
            harness.prepare(today = "2026-12-05", through = "2027-01-09")
        }

    private suspend fun dueDates() = harness.dueDates(from = "2026-09-28", to = "2027-06-30")

    private suspend fun allTasks() = harness.tasks(from = "2026-09-28", to = "2027-06-30")

    private suspend fun on(due: String) = allTasks().filter { it.dueDate == date(due) }.also {
        assertEquals(1, it.size, "exactly one task due $due")
    }.single()

    /** The editor's draft for [task] with nothing changed; use `copy` to change fields. */
    private fun draftOf(task: Task) = TaskDraft(
        title = task.title,
        categoryId = task.categoryId,
        notes = task.notes,
        weekStart = task.weekStart,
        dueDate = task.dueDate,
        repeat = initialRepeat(task)?.let(::RepeatSchedule),
    )

    private suspend fun state() = allTasks() to harness.series()

    private fun days(from: String, through: String): List<LocalDate> =
        generateSequence(date(from)) { it.plus(1, DateTimeUnit.DAY) }.takeWhile { it <= date(through) }.toList()

    // Delete

    @Test
    fun deletingThisOccurrenceRemovesOnlyThatRow() = runTest {
        weeklyFixture()

        assertIs<TaskDeleted>(repository.deleteTask(on("2026-12-19").id, ChangeScope.THIS_OCCURRENCE))
        harness.prepare(today = "2026-12-05", through = "2027-01-16")

        assertEquals(saturdays - date("2026-12-19") + date("2027-01-16"), dueDates())
    }

    @Test
    fun deletingThisAndFollowingKeepsEarlierAndCompleted() = runTest {
        val first = weeklyFixture()
        harness.clock.advanceBy(1.minutes)
        val completedLater = assertIs<TaskUpdated>(repository.completeTask(on("2027-01-02").id)).task

        assertIs<TaskDeleted>(repository.deleteTask(on("2026-12-19").id, ChangeScope.THIS_AND_FOLLOWING))

        assertEquals(dates("2026-12-05", "2026-12-12", "2027-01-02"), dueDates())
        assertEquals(completedLater.completedAt, on("2027-01-02").completedAt)
        assertEquals(completedLater.title, on("2027-01-02").title)
        assertTrue(on("2027-01-02").isCompleted)
        assertEquals("2026-12-18", harness.seriesOf(first).untilDate)
        harness.prepare(today = "2026-12-05", through = "2027-03-01")
        assertEquals(dates("2026-12-05", "2026-12-12", "2027-01-02"), dueDates())
    }

    @Test
    fun theOccurrenceBeforeADeletedTailNoLongerRepeats() = runTest {
        weeklyFixture()

        repository.deleteTask(on("2026-12-19").id, ChangeScope.THIS_AND_FOLLOWING)

        val previous = on("2026-12-12")
        assertFalse(previous.isRecurring)
        assertNull(initialRepeat(previous))
    }

    @Test
    fun theScopeIsIgnoredWhenDeletingATaskThatDoesNotRepeat() = runTest {
        val alone = harness.create(harness.draft(title = "Alone", due = "2026-12-05"))
        val other = harness.create(harness.draft(title = "Other", due = "2026-12-06"))

        assertEquals(TaskDeleted(alone.id), repository.deleteTask(alone.id, ChangeScope.THIS_AND_FOLLOWING))

        assertEquals(listOf(other), allTasks())
    }

    @Test
    fun deletingAMissingRecurringTaskReportsNotFound() = runTest {
        weeklyFixture()
        val removed = on("2026-12-12")
        repository.deleteTask(removed.id, ChangeScope.THIS_OCCURRENCE)

        assertEquals(TaskNotFound(removed.id), repository.deleteTask(removed.id, ChangeScope.THIS_AND_FOLLOWING))
        assertEquals(saturdays - date("2026-12-12"), dueDates())
    }

    // Edit, "This occurrence"

    @Test
    fun editingThisOccurrenceChangesOnlyThatRow() = runTest {
        val first = weeklyFixture()
        val target = on("2026-12-12")
        val before = allTasks()
        harness.clock.advanceBy(1.minutes)
        val movedWeek = WeekStart.containing(date("2026-12-14"))

        val edited = assertIs<TaskUpdated>(
            repository.editTask(
                target.id,
                draftOf(target).copy(title = "Special", notes = "Front garden", dueDate = date("2026-12-14"), weekStart = movedWeek),
                ChangeScope.THIS_OCCURRENCE,
                harness.clock.today(),
            ),
        ).task

        assertEquals("Special", edited.title)
        assertEquals(date("2026-12-14"), edited.dueDate)
        assertEquals(movedWeek, edited.weekStart)
        assertEquals(date("2026-12-12"), edited.occurrence?.occurrenceDate)
        assertEquals(first.occurrence?.seriesId, edited.occurrence?.seriesId)
        assertEquals(before.filter { it.id != target.id }, allTasks().filter { it.id != target.id })
        // Its original date is not generated again, even though no row carries that due date any more.
        harness.prepare(today = "2026-12-05", through = "2027-01-16")
        assertEquals(7, allTasks().size)
        assertEquals(1, allTasks().count { it.id == target.id })
        assertEquals(1, allTasks().count { it.occurrence?.occurrenceDate == date("2026-12-12") })
    }

    @Test
    fun editingThisOccurrenceDoesNotChangeTheSeriesOrTheOtherRows() = runTest {
        val first = weeklyFixture()
        val (tasksBefore, seriesBefore) = state()

        repository.editTask(on("2026-12-19").id, draftOf(on("2026-12-19")).copy(title = "Only this one"), ChangeScope.THIS_OCCURRENCE, harness.clock.today())

        assertEquals(seriesBefore, harness.series())
        assertEquals(tasksBefore.filter { it.dueDate != date("2026-12-19") }, allTasks().filter { it.dueDate != date("2026-12-19") })
        assertEquals("Water plants", on("2026-12-26").title)
        assertEquals(first.occurrence?.seriesId, on("2026-12-19").occurrence?.seriesId)
    }

    @Test
    fun thisOccurrenceIsTheDefaultScope() = runTest {
        weeklyFixture()
        val target = on("2026-12-12")

        repository.editTask(target.id, draftOf(target).copy(title = "Default scope"), today = harness.clock.today())

        assertEquals("Default scope", on("2026-12-12").title)
        assertEquals("Water plants", on("2026-12-19").title)
    }

    @Test
    fun changingTheRepeatWithThisOccurrenceIsRejectedBeforeAnyWrite() = runTest {
        weeklyFixture()
        val target = on("2026-12-12")
        val before = state()
        harness.clock.advanceBy(1.minutes)

        assertFailsWith<IllegalArgumentException> {
            repository.editTask(target.id, draftOf(target).copy(title = "Nope", repeat = RepeatSchedule(RepeatRule.DAILY)), ChangeScope.THIS_OCCURRENCE, harness.clock.today())
        }
        assertFailsWith<IllegalArgumentException> {
            repository.editTask(target.id, draftOf(target).copy(repeat = null), ChangeScope.THIS_OCCURRENCE, harness.clock.today())
        }
        assertFailsWith<IllegalArgumentException> {
            repository.editTask(target.id, draftOf(target).copy(repeat = RepeatSchedule(RepeatRule.DAILY)), today = harness.clock.today())
        }

        assertEquals(before, state())
    }

    @Test
    fun editingThisOccurrenceKeepsItsCompletion() = runTest {
        weeklyFixture()
        harness.clock.advanceBy(1.minutes)
        val done = assertIs<TaskUpdated>(repository.completeTask(on("2026-12-12").id)).task
        harness.clock.advanceBy(1.minutes)

        val edited = assertIs<TaskUpdated>(
            repository.editTask(done.id, draftOf(done).copy(title = "Watered early"), ChangeScope.THIS_OCCURRENCE, harness.clock.today()),
        ).task

        assertEquals(done.completedAt, edited.completedAt)
        assertEquals("Watered early", edited.title)
    }

    // Edit, "This and following": stop

    @Test
    fun stoppingKeepsThisCompletedAndEarlierRemovesLaterUnfinished() = runTest {
        val first = weeklyFixture()
        harness.clock.advanceBy(1.minutes)
        assertIs<TaskUpdated>(repository.completeTask(on("2027-01-02").id))
        val target = on("2026-12-19")

        val stopped = assertIs<TaskUpdated>(
            repository.editTask(target.id, draftOf(target).copy(title = "Last watering", repeat = null), ChangeScope.THIS_AND_FOLLOWING, harness.clock.today()),
        ).task

        assertEquals(target.id, stopped.id)
        assertEquals("Last watering", stopped.title)
        assertEquals(dates("2026-12-05", "2026-12-12", "2026-12-19", "2027-01-02"), dueDates())
        assertTrue(on("2027-01-02").isCompleted)
        assertEquals("2026-12-19", harness.seriesOf(first).untilDate)
        assertEquals(date("2026-12-19"), stopped.occurrence?.seriesUntil)
        assertFalse(stopped.isRecurring)
        assertNull(initialRepeat(stopped))
        harness.prepare(today = "2026-12-05", through = "2027-03-01")
        assertEquals(dates("2026-12-05", "2026-12-12", "2026-12-19", "2027-01-02"), dueDates())
    }

    @Test
    fun stoppedOccurrenceEditsAsPlainTaskKeepingHistoryLink() = runTest {
        val first = weeklyFixture()
        val target = on("2026-12-19")
        repository.editTask(target.id, draftOf(target).copy(repeat = null), ChangeScope.THIS_AND_FOLLOWING, harness.clock.today())
        val stopped = on("2026-12-19")
        val seriesBefore = harness.series()

        val edited = assertIs<TaskUpdated>(
            repository.editTask(stopped.id, draftOf(stopped).copy(title = "Renamed", dueDate = date("2026-12-21"), weekStart = WeekStart.containing(date("2026-12-21"))), ChangeScope.THIS_AND_FOLLOWING, harness.clock.today()),
        ).task

        assertEquals("Renamed", edited.title)
        assertEquals(date("2026-12-21"), edited.dueDate)
        assertEquals(first.occurrence?.seriesId, edited.occurrence?.seriesId)
        assertEquals(seriesBefore, harness.series())
        assertFalse(edited.isRecurring)
    }

    @Test
    fun occurrenceBeforeStoppedOneStillRepeatsWhileNextDateKept() = runTest {
        weeklyFixture()
        val target = on("2026-12-19")

        repository.editTask(target.id, draftOf(target).copy(repeat = null), ChangeScope.THIS_AND_FOLLOWING, harness.clock.today())

        // 12 Dec's next date, 19 Dec, is kept, so the series still continues after 12 Dec.
        assertTrue(on("2026-12-12").isRecurring)
        assertFalse(on("2026-12-19").isRecurring)
    }

    // Edit, "This and following": split

    @Test
    fun saturdayToSundaySplitLeavesOneRowThenOnlySundays() = runTest {
        val first = weeklyFixture()
        val target = on("2026-12-12")

        val moved = assertIs<TaskUpdated>(
            repository.editTask(
                target.id,
                draftOf(target).copy(dueDate = date("2026-12-13"), weekStart = WeekStart.containing(date("2026-12-13"))),
                ChangeScope.THIS_AND_FOLLOWING,
                harness.clock.today(),
            ),
        ).task

        assertEquals(target.id, moved.id)
        assertEquals(date("2026-12-13"), moved.dueDate)
        assertEquals(date("2026-12-13"), moved.occurrence?.occurrenceDate)
        assertNotEquals(first.occurrence?.seriesId, moved.occurrence?.seriesId)
        assertEquals(dates("2026-12-05", "2026-12-13", "2026-12-20", "2026-12-27", "2027-01-03"), dueDates())
        assertEquals(DayOfWeek.SUNDAY, date("2026-12-13").dayOfWeek)
        val sundays = allTasks().filter { it.dueDate != date("2026-12-05") }
        assertTrue(sundays.all { it.dueDate!!.dayOfWeek == DayOfWeek.SUNDAY })
        assertTrue(sundays.all { it.occurrence?.seriesId == moved.occurrence?.seriesId })
        assertTrue(sundays.all { it.weekStart == WeekStart.containing(it.dueDate!!) })
        assertEquals("2026-12-11", harness.seriesOf(first).untilDate)
        assertEquals(date("2026-12-11"), on("2026-12-05").occurrence?.seriesUntil)
        assertEquals("2026-12-13", harness.seriesOf(moved).anchorDate)

        // The new series carries on as Sundays; the old Saturdays never come back.
        harness.prepare(today = "2026-12-05", through = "2027-01-31")
        assertEquals(
            dates("2026-12-05", "2026-12-13", "2026-12-20", "2026-12-27", "2027-01-03", "2027-01-10", "2027-01-17", "2027-01-24", "2027-01-31"),
            dueDates(),
        )
    }

    @Test
    fun splitSeriesSurvivesReopenWithoutDuplicates() = runTest {
        weeklyFixture()
        val target = on("2026-12-12")
        repository.editTask(target.id, draftOf(target).copy(dueDate = date("2026-12-13")), ChangeScope.THIS_AND_FOLLOWING, harness.clock.today())
        val before = state()

        harness.reopen()
        harness.prepare(today = "2026-12-05", through = "2027-01-09")

        assertEquals(before, state())
    }

    @Test
    fun splitFromThreeWeeksOverdueRegeneratesWithoutAGap() = runTest {
        val first = harness.createWeekly("2026-11-14")
        harness.prepare(today = "2026-11-14", through = "2026-12-20") // stored: 14, 21, 28 Nov and 5, 12, 19 Dec
        assertEquals(dates("2026-11-14", "2026-11-21", "2026-11-28", "2026-12-05", "2026-12-12", "2026-12-19"), dueDates())

        // "Today" is 5 Dec: the edited occurrence is three weeks overdue and older than the catch-up window.
        val moved = assertIs<TaskUpdated>(
            repository.editTask(
                first.id,
                draftOf(first).copy(dueDate = date("2026-11-15"), weekStart = WeekStart.containing(date("2026-11-15"))),
                ChangeScope.THIS_AND_FOLLOWING,
                harness.clock.today(),
            ),
        ).task

        // The old high-water mark is the prepared `through` (20 Dec), not its last grid date, so the new series fills up to it.
        assertEquals(dates("2026-11-15", "2026-11-22", "2026-11-29", "2026-12-06", "2026-12-13", "2026-12-20"), dueDates())
        assertEquals(first.id, moved.id)
    }

    @Test
    fun renameOnlySplitFromOverdueKeepsEveryDateOnce() = runTest {
        val first = harness.createWeekly("2026-11-14")
        harness.prepare(today = "2026-11-14", through = "2026-12-20")

        repository.editTask(first.id, draftOf(first).copy(title = "Water the ferns"), ChangeScope.THIS_AND_FOLLOWING, harness.clock.today())

        assertEquals(dates("2026-11-14", "2026-11-21", "2026-11-28", "2026-12-05", "2026-12-12", "2026-12-19"), dueDates())
        assertTrue(allTasks().all { it.title == "Water the ferns" })
    }

    @Test
    fun renameOnlySplitDoesNotDuplicateEarlyCompleted() = runTest {
        weeklyFixture()
        harness.clock.advanceBy(1.minutes)
        val completedEarly = assertIs<TaskUpdated>(repository.completeTask(on("2026-12-26").id)).task
        val target = on("2026-12-12")

        val renamed = assertIs<TaskUpdated>(
            repository.editTask(target.id, draftOf(target).copy(title = "Water the ferns"), ChangeScope.THIS_AND_FOLLOWING, harness.clock.today()),
        ).task
        harness.prepare(today = "2026-12-05", through = "2027-01-09")

        assertEquals(saturdays, dueDates())
        val december26 = on("2026-12-26")
        assertTrue(december26.isCompleted)
        assertEquals(completedEarly.completedAt, december26.completedAt)
        assertEquals("Water plants", december26.title)
        assertEquals(renamed.occurrence?.seriesId, december26.occurrence?.seriesId)
        assertEquals("Water plants", on("2026-12-05").title)
        assertEquals(
            listOf("Water the ferns", "Water the ferns", "Water plants", "Water the ferns", "Water the ferns"),
            saturdays.drop(1).map { on(it.toString()).title },
        )
    }

    @Test
    fun splitReplacesIndividuallyChangedKeepsCompleted() = runTest {
        weeklyFixture()
        harness.clock.advanceBy(1.minutes)
        val individual = on("2026-12-19")
        repository.editTask(
            individual.id,
            draftOf(individual).copy(title = "Special", weekStart = WeekStart.containing(date("2026-12-14")).next()),
            ChangeScope.THIS_OCCURRENCE,
            harness.clock.today(),
        )
        val done = assertIs<TaskUpdated>(repository.completeTask(on("2027-01-02").id)).task
        val target = on("2026-12-12")

        repository.editTask(target.id, draftOf(target).copy(title = "Water the ferns"), ChangeScope.THIS_AND_FOLLOWING, harness.clock.today())

        assertEquals(saturdays, dueDates())
        assertTrue(allTasks().none { it.title == "Special" })
        val replaced = on("2026-12-19")
        assertEquals("Water the ferns", replaced.title)
        assertEquals(WeekStart.containing(date("2026-12-19")), replaced.weekStart)
        assertEquals(done.completedAt, on("2027-01-02").completedAt)
        assertEquals("Water plants", on("2027-01-02").title)
    }

    @Test
    fun weeklyToDailySplitFillsDailyUpToOldMark() = runTest {
        val first = weeklyFixture()
        val target = on("2026-12-12")

        val daily = assertIs<TaskUpdated>(
            repository.editTask(target.id, draftOf(target).copy(repeat = RepeatSchedule(RepeatRule.DAILY)), ChangeScope.THIS_AND_FOLLOWING, harness.clock.today()),
        ).task

        assertEquals(listOf(date("2026-12-05")) + days("2026-12-12", "2027-01-09"), dueDates())
        assertEquals(RepeatRule.DAILY, daily.occurrence?.rule)
        assertEquals("daily", harness.seriesOf(daily).repeatRule)
        assertEquals("weekly", harness.seriesOf(first).repeatRule)
        assertTrue(allTasks().drop(1).all { it.occurrence?.seriesId == daily.occurrence?.seriesId })
    }

    @Test
    fun aWeekOnlyChangeToAWeekExcludingTheDueDateIsRejectedAndWritesNothing() = runTest {
        // Plan 003: a row's week can no longer change on its own while it has a deadline, so there is no week-only split.
        weeklyFixture()
        val target = on("2026-12-12")
        val (tasksBefore, seriesBefore) = state()
        harness.clock.advanceBy(1.minutes)

        val result = repository.editTask(
            target.id,
            draftOf(target).copy(weekStart = WeekStart.containing(date("2026-12-21"))),
            ChangeScope.THIS_AND_FOLLOWING,
            harness.clock.today(),
        )

        val rejected = assertIs<TaskInputRejected>(result)
        assertEquals(listOf(TaskInputError.DueOutsideWeek(WeekStart.containing(date("2026-12-21")), date("2026-12-12"))), rejected.errors)
        assertEquals(seriesBefore, harness.series())
        assertEquals(tasksBefore, allTasks())
    }

    @Test
    fun aThisAndFollowingEditWithNothingChangedWritesNothing() = runTest {
        weeklyFixture()
        val target = on("2026-12-12")
        val before = state()
        harness.clock.advanceBy(5.minutes)

        val result = repository.editTask(target.id, draftOf(target).copy(title = "  Water plants  "), ChangeScope.THIS_AND_FOLLOWING, harness.clock.today())

        assertEquals(TaskUnchanged(target), result)
        assertEquals(before, state())
    }

    @Test
    fun aFailedSplitLeavesTheOldSeriesAndRowsExactlyAsTheyWere() = runTest {
        weeklyFixture()
        val target = on("2026-12-12")
        val before = state()
        harness.idFactory = { error("storage went away") }

        assertFails {
            repository.editTask(target.id, draftOf(target).copy(dueDate = date("2026-12-13")), ChangeScope.THIS_AND_FOLLOWING, harness.clock.today())
        }

        assertEquals(before, state())
    }

    @Test
    fun completedOldRowOnNewAnchorStaysInOldSeries() = runTest {
        val first = weeklyFixture()
        harness.clock.advanceBy(1.minutes)
        val completedOnAnchor = assertIs<TaskUpdated>(repository.completeTask(on("2026-12-19").id)).task
        val target = on("2026-12-12")

        val moved = assertIs<TaskUpdated>(
            repository.editTask(target.id, draftOf(target).copy(dueDate = date("2026-12-19"), weekStart = WeekStart.containing(date("2026-12-19"))), ChangeScope.THIS_AND_FOLLOWING, harness.clock.today()),
        ).task

        val onAnchor = allTasks().filter { it.dueDate == date("2026-12-19") }
        assertEquals(2, onAnchor.size)
        val old = onAnchor.single { it.id == completedOnAnchor.id }
        assertTrue(old.isCompleted)
        assertEquals(first.occurrence?.seriesId, old.occurrence?.seriesId)
        assertEquals(moved.id, onAnchor.single { it.id != completedOnAnchor.id }.id)
        assertEquals(date("2026-12-19"), moved.occurrence?.occurrenceDate)
        assertNotEquals(first.occurrence?.seriesId, moved.occurrence?.seriesId)
        // The new series continues weekly after its anchor, up to where the old series was generated.
        assertEquals(
            dates("2026-12-05", "2026-12-19", "2026-12-19", "2026-12-26", "2027-01-02", "2027-01-09"),
            dueDates(),
        )
    }

    @Test
    fun aMovedCompletedRowKeepsItsOwnUpdateTime() = runTest {
        weeklyFixture()
        harness.clock.advanceBy(1.minutes)
        val completedEarly = assertIs<TaskUpdated>(repository.completeTask(on("2026-12-26").id)).task
        harness.clock.advanceBy(30.minutes)
        val target = on("2026-12-12")

        repository.editTask(target.id, draftOf(target).copy(title = "Water the ferns"), ChangeScope.THIS_AND_FOLLOWING, harness.clock.today())

        assertEquals(completedEarly.updatedAt, on("2026-12-26").updatedAt)
        assertEquals(completedEarly.completedAt, on("2026-12-26").completedAt)
    }

    @Test
    fun scopeViolationBeatsRejectedInputButNotOtherwise() = runTest {
        weeklyFixture()
        val target = on("2026-12-12")
        val before = state()

        assertFailsWith<IllegalArgumentException> {
            repository.editTask(target.id, draftOf(target).copy(title = "   ", repeat = RepeatSchedule(RepeatRule.DAILY)), ChangeScope.THIS_OCCURRENCE, harness.clock.today())
        }
        val rejected = repository.editTask(target.id, draftOf(target).copy(title = "   "), ChangeScope.THIS_OCCURRENCE, harness.clock.today())
        val rejectedForAll = repository.editTask(
            target.id,
            draftOf(target).copy(title = "   ", repeat = RepeatSchedule(RepeatRule.DAILY)),
            ChangeScope.THIS_AND_FOLLOWING,
            harness.clock.today(),
        )

        assertIs<TaskInputRejected>(rejected)
        assertIs<TaskInputRejected>(rejectedForAll)
        assertEquals(before, state())
    }

    // Edit: tasks that do not repeat

    @Test
    fun oneOffBecomesFirstOccurrenceWhateverTheScope() = runTest {
        listOf(ChangeScope.THIS_OCCURRENCE, ChangeScope.THIS_AND_FOLLOWING).forEach { scope ->
            val one = harness.create(harness.draft(title = "One-off $scope", due = "2026-12-05", notes = "n"))

            val recurring = assertIs<TaskUpdated>(
                repository.editTask(one.id, harness.draft(title = "One-off $scope", notes = "n", due = "2026-12-08", repeat = RepeatRule.WEEKLY), scope, harness.clock.today()),
            ).task

            assertEquals(one.id, recurring.id)
            assertEquals(date("2026-12-08"), recurring.dueDate)
            assertEquals(date("2026-12-08"), recurring.occurrence?.occurrenceDate)
            assertEquals(RepeatRule.WEEKLY, recurring.occurrence?.rule)
            assertNull(recurring.occurrence?.seriesUntil)
            val series = harness.seriesOf(recurring)
            assertEquals("2026-12-08", series.anchorDate)
            assertEquals("2026-12-08", series.generatedThrough)
            assertEquals(1, allTasks().count { it.title == "One-off $scope" })
        }
    }

    @Test
    fun aCompletedOneOffTaskThatBecomesRecurringStaysCompleted() = runTest {
        val one = harness.create(harness.draft(due = "2026-12-05"))
        val done = assertIs<TaskUpdated>(repository.completeTask(one.id)).task

        val recurring = assertIs<TaskUpdated>(
            repository.editTask(one.id, harness.draft(due = "2026-12-05", repeat = RepeatRule.DAILY), today = harness.clock.today()),
        ).task

        assertEquals(done.completedAt, recurring.completedAt)
        // Plan revision 003 section A: the new daily series completes its first week (Sat 5 to Sun 6 Dec) at once; the
        // generated 6 Dec occurrence is a separate, unfinished row.
        assertEquals(2, allTasks().size)
        val generated = allTasks().single { it.id != one.id }
        assertEquals(date("2026-12-06"), generated.occurrence?.occurrenceDate)
        assertNull(generated.completedAt)
    }

    @Test
    fun oneOffEditedWithoutRepeatCreatesNoSeries() = runTest {
        val one = harness.create(harness.draft(title = "One-off", due = "2026-12-05"))

        val edited = assertIs<TaskUpdated>(
            repository.editTask(one.id, harness.draft(title = "Renamed", due = "2026-12-09"), ChangeScope.THIS_AND_FOLLOWING, harness.clock.today()),
        ).task

        assertNull(edited.occurrence)
        assertEquals(emptyList(), harness.series())
    }
}
