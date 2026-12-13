package app.dayflow.data

import app.dayflow.planner.EditorFields
import app.dayflow.planner.ScopeChoice
import app.dayflow.planner.deleteScopeChoice
import app.dayflow.planner.initialRepeat
import app.dayflow.planner.saveScopeChoice
import app.dayflow.task.ChangeScope
import app.dayflow.task.RepeatEnd
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.Task
import app.dayflow.task.TaskDeleted
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskUpdated
import app.dayflow.task.WeekStart
import app.dayflow.testing.today
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Series chains and split regeneration (code review 002 findings 1 to 4; decisions C-13, R-3, R-4).
 *
 * A recurring task that was split keeps its pieces in one chain, so "This and following" from an earlier occurrence
 * reaches the later pieces, a stop is never undone and no date ever has two rows.
 *
 * Fixtures: a weekly Saturday series "Water plants" anchored on 5 Dec 2026 and generated through 9 Jan 2027 (rows on
 * 5, 12, 19 and 26 Dec and 2 and 9 Jan), and a daily series anchored on 5 Dec 2026 generated through 20 Dec.
 */
@RunWith(RobolectricTestRunner::class)
class TaskSeriesChainTest {

    private val harness = RepositoryHarness()
    private val repository get() = harness.repository
    private val saturdays = dates("2026-12-05", "2026-12-12", "2026-12-19", "2026-12-26", "2027-01-02", "2027-01-09")

    @AfterTest
    fun tearDown() {
        harness.close()
    }

    private suspend fun weeklyFixture(): Task =
        harness.createWeekly("2026-12-05").also { harness.prepare(today = "2026-12-05", through = "2027-01-09") }

    private suspend fun dailyFixture(): Task =
        harness.createDaily("2026-12-05").also { harness.prepare(today = "2026-12-10", through = "2026-12-20") }

    /** A test body followed by the chain invariant check on whatever state it leaves (plan 003 I-1, K-3). */
    private fun chainTest(body: suspend TestScope.() -> Unit) = runTest {
        body()
        harness.assertChainInvariant("end of test")
    }

    private suspend fun allTasks() = harness.tasks(from = "2026-09-28", to = "2027-06-30")

    private suspend fun dueDates() = allTasks().map { it.dueDate }

    private suspend fun occurrenceDates() = allTasks().map { it.occurrence?.occurrenceDate }

    private suspend fun on(due: String) = allTasks().filter { it.dueDate == date(due) }.also {
        assertEquals(1, it.size, "exactly one task due $due")
    }.single()

    /**
     * The editor's draft for [task] with nothing changed. Since v2 the editor carries the series end it shows
     * ([app.dayflow.task.Occurrence.end]), so an unchanged save keeps a stop rather than asking to remove it.
     */
    private fun draftOf(task: Task): TaskDraft {
        val repeat = initialRepeat(task)?.let(::RepeatSchedule)
        return TaskDraft(
            title = task.title,
            categoryId = task.categoryId,
            notes = task.notes,
            weekStart = task.weekStart,
            dueDate = task.dueDate,
            repeat = repeat,
            repeatEnd = if (repeat == null) RepeatEnd.Never else task.occurrence?.end ?: RepeatEnd.Never,
        )
    }

    /** Renames [due]'s occurrence for it and every following one. */
    private suspend fun renameFrom(due: String, title: String): Task {
        val target = on(due)
        val renamed = assertIs<TaskUpdated>(
            repository.editTask(target.id, draftOf(target).copy(title = title), ChangeScope.THIS_AND_FOLLOWING, harness.clock.today()),
        ).task
        harness.assertChainInvariant("after renaming $due")
        return renamed
    }

    private suspend fun stopAt(due: String) {
        val target = on(due)
        assertIs<TaskUpdated>(repository.editTask(target.id, draftOf(target).copy(repeat = null, repeatEnd = RepeatEnd.Never), ChangeScope.THIS_AND_FOLLOWING, harness.clock.today()))
        harness.assertChainInvariant("after stopping at $due")
    }

    private fun days(from: String, through: String): List<LocalDate> =
        generateSequence(date(from)) { it.plus(1, DateTimeUnit.DAY) }.takeWhile { it <= date(through) }.toList()

    // Finding 1: splitting a series that already ended or was split

    @Test
    fun seriesWideEditAfterASplitLeavesOneRowPerDate() = chainTest {
        weeklyFixture()
        renameFrom("2026-12-19", "Evening watering")

        renameFrom("2026-12-05", "Garden watering")

        assertEquals(saturdays, dueDates())
        assertTrue(allTasks().all { it.title == "Garden watering" })
        harness.prepare(today = "2026-12-05", through = "2027-01-09")
        assertEquals(saturdays, dueDates())
    }

    @Test
    fun seriesWideEditAfterASplitDoesNotGrowOnLaterPrepares() = chainTest {
        weeklyFixture()
        renameFrom("2026-12-19", "Evening watering")
        renameFrom("2026-12-05", "Garden watering")

        harness.prepare(today = "2026-12-05", through = "2027-02-06")
        harness.prepare(today = "2026-12-05", through = "2027-02-06")
        harness.prepare(today = "2026-12-12", through = "2027-02-13")

        assertEquals(saturdays + dates("2027-01-16", "2027-01-23", "2027-01-30", "2027-02-06", "2027-02-13"), dueDates())
    }

    @Test
    fun editingTheMiddleOccurrenceAfterASplitLeavesOneRowPerDate() = chainTest {
        weeklyFixture()
        renameFrom("2026-12-19", "Evening watering")

        renameFrom("2026-12-12", "Midweek watering")
        harness.prepare(today = "2026-12-05", through = "2027-01-23")

        assertEquals(saturdays + dates("2027-01-16", "2027-01-23"), dueDates())
        assertEquals("Water plants", on("2026-12-05").title)
        assertTrue(allTasks().filter { it.dueDate!! >= date("2026-12-12") }.all { it.title == "Midweek watering" })
    }

    @Test
    fun aCompletedOccurrenceInALaterPieceSurvivesAnEarlierEditOnce() = chainTest {
        weeklyFixture()
        renameFrom("2026-12-19", "Evening watering")
        harness.clock.advanceBy(1.minutes)
        val done = assertIs<TaskUpdated>(repository.completeTask(on("2027-01-02").id)).task

        renameFrom("2026-12-05", "Garden watering")
        harness.prepare(today = "2026-12-05", through = "2027-01-23")

        assertEquals(saturdays + dates("2027-01-16", "2027-01-23"), dueDates())
        val kept = on("2027-01-02")
        assertEquals(done.id, kept.id)
        assertTrue(kept.isCompleted)
        assertEquals(done.completedAt, kept.completedAt)
        assertEquals("Evening watering", kept.title)
    }

    @Test
    fun renamingAfterAStopKeepsTheStop() = chainTest {
        weeklyFixture()
        stopAt("2026-12-19")

        renameFrom("2026-12-05", "Garden watering")

        assertEquals(dates("2026-12-05", "2026-12-12", "2026-12-19"), dueDates())
        assertTrue(allTasks().all { it.title == "Garden watering" })
        harness.prepare(today = "2026-12-05", through = "2027-03-01")
        assertEquals(dates("2026-12-05", "2026-12-12", "2026-12-19"), dueDates())
        assertEquals(date("2026-12-19"), on("2026-12-19").occurrence?.seriesUntil)
        assertTrue(on("2026-12-12").isRecurring)
        assertFalse(on("2026-12-19").isRecurring)
    }

    @Test
    fun theStopSurvivesASplitFromTheOccurrenceBeforeItAndAReopen() = chainTest {
        weeklyFixture()
        stopAt("2026-12-19")

        renameFrom("2026-12-12", "Evening watering")
        harness.reopen()
        harness.prepare(today = "2026-12-12", through = "2027-03-01")

        assertEquals(dates("2026-12-05", "2026-12-12", "2026-12-19"), dueDates())
        assertTrue(on("2026-12-19").title == "Evening watering")
        assertFalse(on("2026-12-19").isRecurring)
    }

    // "This and following" from before a split boundary reaches the later pieces

    @Test
    fun anOccurrenceBeforeASplitBoundaryStillRepeats() = chainTest {
        weeklyFixture()
        renameFrom("2026-12-19", "Evening watering")

        val before = on("2026-12-12")

        assertTrue(before.occurrence?.chainContinues == true)
        assertTrue(before.isRecurring)
        assertEquals(RepeatRule.WEEKLY, initialRepeat(before))
        assertTrue(on("2026-12-05").isRecurring)
        // The last piece has nothing after it that it does not generate itself.
        assertFalse(on("2026-12-19").occurrence?.chainContinues == true)
        assertTrue(on("2026-12-19").isRecurring)
    }

    @Test
    fun anOccurrenceBeforeTheBoundaryStillRepeatsAfterAReopen() = chainTest {
        weeklyFixture()
        renameFrom("2026-12-19", "Evening watering")

        harness.reopen()

        assertTrue(on("2026-12-12").isRecurring)
        assertEquals(RepeatRule.WEEKLY, initialRepeat(on("2026-12-12")))
    }

    @Test
    fun editingOneOccurrenceBeforeTheBoundaryAddsNoSeries() = chainTest {
        weeklyFixture()
        renameFrom("2026-12-19", "Evening watering")
        val seriesBefore = harness.series()
        val before = on("2026-12-12")

        assertIs<TaskUpdated>(repository.editTask(before.id, draftOf(before).copy(title = "Just this"), ChangeScope.THIS_OCCURRENCE, harness.clock.today()))

        assertEquals(seriesBefore, harness.series())
        assertEquals(saturdays, dueDates())
    }

    @Test
    fun stoppingBeforeASplitBoundaryEndsTheLaterPieceToo() = chainTest {
        weeklyFixture()
        renameFrom("2026-12-19", "Evening watering")
        harness.clock.advanceBy(1.minutes)
        assertIs<TaskUpdated>(repository.completeTask(on("2027-01-02").id))

        stopAt("2026-12-12")

        assertEquals(dates("2026-12-05", "2026-12-12", "2027-01-02"), dueDates())
        assertTrue(on("2027-01-02").isCompleted)
        harness.prepare(today = "2026-12-12", through = "2027-03-01")
        assertEquals(dates("2026-12-05", "2026-12-12", "2027-01-02"), dueDates())
        assertTrue(on("2026-12-05").isRecurring)
        assertFalse(on("2026-12-12").isRecurring)
    }

    @Test
    fun deletingThisAndFollowingBeforeABoundaryReachesTheLaterPiece() = chainTest {
        weeklyFixture()
        renameFrom("2026-12-19", "Evening watering")
        harness.clock.advanceBy(1.minutes)
        assertIs<TaskUpdated>(repository.completeTask(on("2027-01-02").id))

        assertIs<TaskDeleted>(repository.deleteTask(on("2026-12-12").id, ChangeScope.THIS_AND_FOLLOWING))

        assertEquals(dates("2026-12-05", "2027-01-02"), dueDates())
        harness.prepare(today = "2026-12-12", through = "2027-03-01")
        assertEquals(dates("2026-12-05", "2027-01-02"), dueDates())
        assertFalse(on("2026-12-05").isRecurring)
    }

    @Test
    fun deletingThisAndFollowingFromTheFirstOccurrenceClearsEveryPiece() = chainTest {
        weeklyFixture()
        renameFrom("2026-12-12", "Midweek watering")
        renameFrom("2026-12-19", "Evening watering")

        assertIs<TaskDeleted>(repository.deleteTask(on("2026-12-05").id, ChangeScope.THIS_AND_FOLLOWING))
        harness.prepare(today = "2026-12-05", through = "2027-03-01")

        assertEquals(emptyList(), allTasks())
    }

    @Test
    fun reEnablingARepeatAfterAStopContinuesWithoutOverlap() = chainTest {
        weeklyFixture()
        stopAt("2026-12-19")
        val last = on("2026-12-19")
        assertFalse(last.isRecurring)

        val resumed = assertIs<TaskUpdated>(repository.editTask(last.id, draftOf(last).copy(repeat = RepeatSchedule(RepeatRule.WEEKLY)), today = harness.clock.today())).task
        harness.prepare(today = "2026-12-05", through = "2027-01-09")

        assertTrue(resumed.isRecurring)
        assertEquals(saturdays, dueDates())
        harness.prepare(today = "2026-12-05", through = "2027-01-09")
        assertEquals(saturdays, dueDates())
    }

    // Finding 3: moving the due date back with "This and following"

    @Test
    fun aDailySeriesMovedBackTwoDaysHasOneRowPerDate() = chainTest {
        dailyFixture()
        val target = on("2026-12-10")

        val moved = assertIs<TaskUpdated>(
            repository.editTask(
                target.id,
                draftOf(target).copy(dueDate = date("2026-12-08"), weekStart = WeekStart.containing(date("2026-12-08"))),
                ChangeScope.THIS_AND_FOLLOWING,
                harness.clock.today(),
            ),
        ).task

        assertEquals(target.id, moved.id)
        assertEquals(date("2026-12-08"), moved.dueDate)
        // Plan revision 003 section B: a same-week daily split keeps the row on its own slot, 10 Dec, with the 8 Dec
        // deadline as entered. The old series keeps 5 to 9 Dec; nothing is generated before the old 10 Dec.
        assertEquals(date("2026-12-10"), moved.occurrence?.occurrenceDate)
        assertEquals(dates("2026-12-05", "2026-12-06", "2026-12-07", "2026-12-08", "2026-12-08", "2026-12-09") + days("2026-12-11", "2026-12-20"), dueDates())
        assertEquals(days("2026-12-05", "2026-12-20"), occurrenceDates().map { checkNotNull(it) }.sorted())
        assertEquals(1, allTasks().count { it.dueDate == date("2026-12-09") })
        assertEquals(1, allTasks().count { it.occurrence?.occurrenceDate == date("2026-12-10") })
        harness.prepare(today = "2026-12-10", through = "2026-12-22")
        assertEquals(dates("2026-12-05", "2026-12-06", "2026-12-07", "2026-12-08", "2026-12-08", "2026-12-09") + days("2026-12-11", "2026-12-22"), dueDates())
    }

    @Test
    fun aFarPastDueDateCreatesNoRowsBeforeTheOriginalOccurrence() = chainTest {
        dailyFixture()
        val target = on("2026-12-10")

        assertIs<TaskUpdated>(
            repository.editTask(
                target.id,
                draftOf(target).copy(dueDate = date("2026-01-02"), weekStart = WeekStart.containing(date("2026-01-02"))),
                ChangeScope.THIS_AND_FOLLOWING,
                harness.clock.today(),
            ),
        )

        val after = harness.tasks(from = "2025-12-29", to = "2027-03-01")
        // 5 to 9 Dec of the old series, the moved row on 2 Jan 2026, and 10 to 20 Dec of the new one: nothing in between.
        assertEquals(1 + 5 + 11, after.size)
        assertEquals(listOf(date("2026-01-02")), after.map { it.dueDate!! }.filter { it < date("2026-12-05") })
        assertEquals(days("2026-12-10", "2026-12-20"), after.map { it.dueDate!! }.filter { it >= date("2026-12-10") })
    }


    @Test
    fun aWeeklySeriesMovedBackMoreThanAWeekResumesAfterTheOriginalDate() = chainTest {
        weeklyFixture()
        val target = on("2026-12-19")

        assertIs<TaskUpdated>(
            repository.editTask(
                target.id,
                draftOf(target).copy(dueDate = date("2026-12-02"), weekStart = WeekStart.containing(date("2026-12-02"))),
                ChangeScope.THIS_AND_FOLLOWING,
                harness.clock.today(),
            ),
        )

        // Wednesdays: the moved row, then the first new Wednesdays on or after the original 19 Dec, up to the old end.
        assertEquals(dates("2026-12-02", "2026-12-05", "2026-12-12", "2026-12-23", "2026-12-30", "2027-01-06"), dueDates())
    }

    // Finding 4: rename-only edits of an occurrence whose own due date was moved

    @Test
    fun renamingAWeeklyOccurrenceWithAMovedDueDateKeepsTheGrid() = chainTest {
        weeklyFixture()
        val target = on("2026-12-12")
        harness.clock.advanceBy(1.minutes)
        val movedDraft = draftOf(target).copy(dueDate = date("2026-12-14"), weekStart = WeekStart.containing(date("2026-12-14")))
        val moved = assertIs<TaskUpdated>(repository.editTask(target.id, movedDraft, ChangeScope.THIS_OCCURRENCE, harness.clock.today())).task
        assertEquals(RepeatRule.WEEKLY, initialRepeat(moved))

        val renamed = renameFrom("2026-12-14", "Water the ferns")

        assertEquals(target.id, renamed.id)
        assertEquals(date("2026-12-14"), renamed.dueDate)
        assertEquals(date("2026-12-12"), renamed.occurrence?.occurrenceDate)
        assertEquals(WeekStart.containing(date("2026-12-14")), renamed.weekStart)
        assertEquals(dates("2026-12-05", "2026-12-14", "2026-12-19", "2026-12-26", "2027-01-02", "2027-01-09"), dueDates())
        assertEquals("2026-12-12", harness.seriesOf(renamed).anchorDate)
        assertEquals("Water plants", on("2026-12-05").title)
        assertTrue(allTasks().filter { it.dueDate!! >= date("2026-12-14") }.all { it.title == "Water the ferns" })
        harness.prepare(today = "2026-12-05", through = "2027-01-23")
        assertEquals(
            dates("2026-12-05", "2026-12-14", "2026-12-19", "2026-12-26", "2027-01-02", "2027-01-09", "2027-01-16", "2027-01-23"),
            dueDates(),
        )
    }

    @Test
    fun renamingADailyOccurrenceWithAMovedDueDateLosesNoOccurrence() = chainTest {
        dailyFixture()
        val target = on("2026-12-13")
        val movedDraft = draftOf(target).copy(dueDate = date("2026-12-15"), weekStart = WeekStart.containing(date("2026-12-15")))
        assertIs<TaskUpdated>(repository.editTask(target.id, movedDraft, ChangeScope.THIS_OCCURRENCE, harness.clock.today()))
        val moved = allTasks().single { it.id == target.id }

        val renamed = assertIs<TaskUpdated>(
            repository.editTask(moved.id, draftOf(moved).copy(title = "Vitamins"), ChangeScope.THIS_AND_FOLLOWING, harness.clock.today()),
        ).task

        assertEquals(date("2026-12-13"), renamed.occurrence?.occurrenceDate)
        assertEquals(date("2026-12-15"), renamed.dueDate)
        // Every date from 5 to 20 Dec is still an occurrence of the recurring task, exactly once.
        assertEquals(days("2026-12-05", "2026-12-20"), occurrenceDates().map { checkNotNull(it) }.sorted())
        assertEquals(2, allTasks().count { it.dueDate == date("2026-12-15") })
        harness.prepare(today = "2026-12-10", through = "2026-12-20")
        assertEquals(days("2026-12-05", "2026-12-20"), occurrenceDates().map { checkNotNull(it) }.sorted())
    }


    // Chain identifiers

    @Test
    fun aNewRecurringTaskStartsItsOwnChain() = chainTest {
        weeklyFixture()
        harness.create(harness.draft(title = "Other", due = "2026-12-06", repeat = RepeatRule.DAILY))

        val series = harness.series()

        assertEquals(2, series.size)
        series.forEach { assertEquals(it.id, it.chainId) }
        assertNotEquals(series[0].chainId, series[1].chainId)
    }

    @Test
    fun aSplitPieceJoinsTheChainOfTheSeriesItCameFrom() = chainTest {
        val first = weeklyFixture()
        renameFrom("2026-12-19", "Evening watering")
        renameFrom("2026-12-12", "Midweek watering")

        val series = harness.series()

        assertEquals(3, series.size)
        assertEquals(setOf(harness.seriesOf(first).chainId), series.map { it.chainId }.toSet())
        assertEquals(harness.seriesOf(first).id, harness.seriesOf(first).chainId)
        harness.reopen()
        assertEquals(series, harness.series())
    }

    @Test
    fun aSplitStartsTheNewPieceWhereTheOldOneEnds() = chainTest {
        val first = weeklyFixture()
        renameFrom("2026-12-19", "Evening watering")

        val series = harness.series()

        assertEquals("2026-12-18", harness.seriesOf(first).untilDate)
        assertEquals("2026-12-19", series.single { it.id != first.occurrence?.seriesId?.value }.anchorDate)
        assertNull(series.single { it.id != first.occurrence?.seriesId?.value }.untilDate)
    }

    @Test
    fun resumingAfterAStopJoinsTheStoppedChain() = chainTest {
        val first = weeklyFixture()
        stopAt("2026-12-19")
        val last = on("2026-12-19")

        assertIs<TaskUpdated>(repository.editTask(last.id, draftOf(last).copy(repeat = RepeatSchedule(RepeatRule.WEEKLY)), today = harness.clock.today()))

        val series = harness.series()
        assertEquals(2, series.size)
        assertEquals(setOf(harness.seriesOf(first).chainId), series.map { it.chainId }.toSet())
    }

    @Test
    fun aOneOffTaskThatBecomesRecurringStartsItsOwnChain() = chainTest {
        val one = harness.create(harness.draft(title = "One-off", due = "2026-12-05"))

        val recurring = assertIs<TaskUpdated>(
            repository.editTask(one.id, harness.draft(title = "One-off", due = "2026-12-05", repeat = RepeatRule.WEEKLY), today = harness.clock.today()),
        ).task

        val series = harness.seriesOf(recurring)
        assertEquals(series.id, series.chainId)
    }

    // Round 2 (R-7): a piece's chain position is its start date, not its grid anchor

    private suspend fun moveThisAndFollowing(due: String, to: String): Task {
        val target = on(due)
        val moved = assertIs<TaskUpdated>(
            repository.editTask(
                target.id,
                draftOf(target).copy(dueDate = date(to), weekStart = WeekStart.containing(date(to))),
                ChangeScope.THIS_AND_FOLLOWING,
                harness.clock.today(),
            ),
        ).task
        harness.assertChainInvariant("after moving $due to $to")
        return moved
    }

    private fun fieldsOf(task: Task) = EditorFields(
        title = task.title,
        category = task.categoryId,
        notes = task.notes.orEmpty(),
        week = checkNotNull(task.weekStart),
        dueDate = task.dueDate,
        repeat = initialRepeat(task),
    )

    @Test
    fun renamingAfterAWeeklyMoveBackKeepsTheNewestPieceRunning() = chainTest {
        weeklyFixture()
        moveThisAndFollowing("2026-12-19", "2026-12-04")
        assertEquals(dates("2026-12-04", "2026-12-05", "2026-12-12", "2026-12-25", "2027-01-01", "2027-01-08"), dueDates())

        renameFrom("2026-12-25", "Friday watering")

        val fridays = dates("2026-12-04", "2026-12-05", "2026-12-12", "2026-12-25", "2027-01-01", "2027-01-08")
        assertEquals(fridays, dueDates())
        assertEquals("Friday watering", on("2027-01-01").title)
        assertEquals("Friday watering", on("2027-01-08").title)
        harness.prepare(today = "2026-12-05", through = "2027-01-22")
        assertEquals(fridays + dates("2027-01-15", "2027-01-22"), dueDates())
        harness.prepare(today = "2026-12-05", through = "2027-01-22")
        assertEquals(fridays + dates("2027-01-15", "2027-01-22"), dueDates())
    }

    @Test
    fun aDailyMoveBackLeavesTheOldNinthOfDecemberRepeatingWithScopes() = chainTest {
        dailyFixture()
        moveThisAndFollowing("2026-12-10", "2026-12-08")

        val ninth = on("2026-12-09")

        assertTrue(ninth.occurrence?.chainContinues == true)
        assertTrue(ninth.isRecurring)
        assertEquals(RepeatRule.DAILY, initialRepeat(ninth))
        assertEquals(ScopeChoice.BOTH, deleteScopeChoice(ninth))
        assertEquals(ScopeChoice.BOTH, saveScopeChoice(ninth.occurrence, fieldsOf(ninth), fieldsOf(ninth).copy(title = "Other")))
        harness.reopen()
        assertTrue(on("2026-12-09").isRecurring)
    }

    @Test
    fun stoppingTheOldEighthAfterADailyMoveBackEndsTheNewPieceToo() = chainTest {
        dailyFixture()
        val moved = moveThisAndFollowing("2026-12-10", "2026-12-08")
        val oldEighth = allTasks().single { it.dueDate == date("2026-12-08") && it.id != moved.id }
        assertTrue(oldEighth.isRecurring)

        assertIs<TaskUpdated>(repository.editTask(oldEighth.id, draftOf(oldEighth).copy(repeat = null, repeatEnd = RepeatEnd.Never), ChangeScope.THIS_AND_FOLLOWING, harness.clock.today()))

        assertTrue(allTasks().all { it.dueDate!! <= date("2026-12-08") })
        assertTrue(allTasks().any { it.id == oldEighth.id })
        harness.prepare(today = "2026-12-10", through = "2026-12-22")
        assertTrue(allTasks().all { it.dueDate!! <= date("2026-12-08") })
        assertEquals(1, allTasks().count { it.dueDate == date("2026-12-07") })
    }

    @Test
    fun renamingTheOldEighthAfterADailyMoveBackLeavesOneRowPerDate() = chainTest {
        dailyFixture()
        val moved = moveThisAndFollowing("2026-12-10", "2026-12-08")
        val oldEighth = allTasks().single { it.dueDate == date("2026-12-08") && it.id != moved.id }

        assertIs<TaskUpdated>(repository.editTask(oldEighth.id, draftOf(oldEighth).copy(title = "Vitamins"), ChangeScope.THIS_AND_FOLLOWING, harness.clock.today()))

        assertEquals(days("2026-12-05", "2026-12-20"), dueDates())
        assertTrue(allTasks().filter { it.dueDate!! >= date("2026-12-08") }.all { it.title == "Vitamins" })
        harness.prepare(today = "2026-12-10", through = "2026-12-22")
        assertEquals(days("2026-12-05", "2026-12-22"), dueDates())
        harness.prepare(today = "2026-12-10", through = "2026-12-22")
        assertEquals(days("2026-12-05", "2026-12-22"), dueDates())
    }

    // Round 2 (R-8): the chain end comes only from pieces that are still active

    @Test
    fun aStopSurvivesARenameAfterALaterPieceWasEnded() = chainTest {
        weeklyFixture()
        renameFrom("2027-01-02", "New year watering")
        harness.clock.advanceBy(1.minutes)
        assertIs<TaskUpdated>(repository.completeTask(on("2027-01-09").id))
        stopAt("2026-12-12")
        assertEquals(dates("2026-12-05", "2026-12-12", "2027-01-09"), dueDates())

        renameFrom("2026-12-05", "Garden watering")
        harness.prepare(today = "2026-12-05", through = "2027-03-01")

        assertEquals(dates("2026-12-05", "2026-12-12", "2027-01-09"), dueDates())
        assertTrue(on("2027-01-09").isCompleted)
        assertEquals("Garden watering", on("2026-12-12").title)
    }

    @Test
    fun aStopWithNoCompletedRowsSurvivesTheSameRename() = chainTest {
        weeklyFixture()
        renameFrom("2027-01-02", "New year watering")
        stopAt("2026-12-12")

        renameFrom("2026-12-05", "Garden watering")
        harness.prepare(today = "2026-12-05", through = "2027-03-01")

        assertEquals(dates("2026-12-05", "2026-12-12"), dueDates())
    }

    // Round 2 (R-9): re-enabling a repeat does not duplicate a completed future occurrence

    @Test
    fun reEnablingARepeatDoesNotDuplicateACompletedFutureOccurrence() = chainTest {
        weeklyFixture()
        harness.clock.advanceBy(1.minutes)
        val done = assertIs<TaskUpdated>(repository.completeTask(on("2027-01-02").id)).task
        stopAt("2026-12-19")
        assertEquals(dates("2026-12-05", "2026-12-12", "2026-12-19", "2027-01-02"), dueDates())
        val last = on("2026-12-19")

        assertIs<TaskUpdated>(repository.editTask(last.id, draftOf(last).copy(repeat = RepeatSchedule(RepeatRule.WEEKLY)), today = harness.clock.today()))
        harness.prepare(today = "2026-12-05", through = "2027-01-09")

        assertEquals(saturdays, dueDates())
        val kept = on("2027-01-02")
        assertEquals(done.id, kept.id)
        assertTrue(kept.isCompleted)
        assertEquals(done.completedAt, kept.completedAt)
        harness.prepare(today = "2026-12-05", through = "2027-01-09")
        assertEquals(saturdays, dueDates())
    }

    @Test
    fun aCompletedRowOnADailyGridStaysOnceWhenRepeatIsReEnabled() = chainTest {
        weeklyFixture()
        harness.clock.advanceBy(1.minutes)
        assertIs<TaskUpdated>(repository.completeTask(on("2027-01-02").id))
        stopAt("2026-12-19")
        val last = on("2026-12-19")

        // Daily from 19 Dec: 2 Jan is on the daily grid too, so it is the only row on that date.
        assertIs<TaskUpdated>(repository.editTask(last.id, draftOf(last).copy(repeat = RepeatSchedule(RepeatRule.DAILY)), today = harness.clock.today()))
        harness.prepare(today = "2026-12-19", through = "2027-01-04")

        assertEquals(1, allTasks().count { it.dueDate == date("2027-01-02") })
        assertTrue(on("2027-01-02").isCompleted)
        assertEquals(days("2026-12-19", "2027-01-04"), dueDates().filter { it!! >= date("2026-12-19") })
    }

    // Round 2: start dates

    @Test
    fun aCreatedSeriesStartsAtItsAnchor() = chainTest {
        val first = weeklyFixture()
        val one = harness.create(harness.draft(title = "One-off", due = "2026-12-08"))
        val converted = assertIs<TaskUpdated>(
            repository.editTask(one.id, harness.draft(title = "One-off", due = "2026-12-08", repeat = RepeatRule.DAILY), today = harness.clock.today()),
        ).task

        assertEquals("2026-12-05", harness.seriesOf(first).anchorDate)
        assertEquals("2026-12-05", harness.seriesOf(first).startDate)
        // Plan revision 003 section A: created on Sat 5 Dec for the week of 7 Dec, the daily series starts at F = Mon 7 Dec;
        // the converted row sits on its deadline's slot, 8 Dec.
        assertEquals("2026-12-07", harness.seriesOf(converted).startDate)
        assertEquals("2026-12-07", harness.seriesOf(converted).anchorDate)
        assertEquals(date("2026-12-08"), converted.occurrence?.occurrenceDate)
    }

    @Test
    fun aSplitPieceStartsAtTheSplitDateWhateverItsAnchor() = chainTest {
        weeklyFixture()

        val earlier = moveThisAndFollowing("2026-12-19", "2026-12-04")
        val piece = harness.seriesOf(earlier)
        assertEquals("2026-12-04", piece.anchorDate)
        assertEquals("2026-12-19", piece.startDate)

        val later = moveThisAndFollowing("2026-12-12", "2026-12-13")
        val laterPiece = harness.seriesOf(later)
        assertEquals("2026-12-13", laterPiece.anchorDate)
        assertEquals("2026-12-12", laterPiece.startDate)

        harness.reopen()
        assertEquals("2026-12-12", harness.seriesOf(on("2026-12-13")).startDate)
    }

    @Test
    fun aSplitWithTheDueDateUnchangedStartsAndAnchorsAtTheSplitDate() = chainTest {
        weeklyFixture()

        val renamed = renameFrom("2026-12-19", "Evening watering")

        val piece = harness.seriesOf(renamed)
        assertEquals("2026-12-19", piece.anchorDate)
        assertEquals("2026-12-19", piece.startDate)
    }

    @Test
    fun aResumedSeriesStartsAtItsAnchor() = chainTest {
        weeklyFixture()
        stopAt("2026-12-19")
        val last = on("2026-12-19")

        val resumed = assertIs<TaskUpdated>(repository.editTask(last.id, draftOf(last).copy(repeat = RepeatSchedule(RepeatRule.WEEKLY)), today = harness.clock.today())).task

        assertEquals("2026-12-19", harness.seriesOf(resumed).startDate)
    }

    // Round 2 (R-11): re-enabling a repeat with the due date moved earlier

    @Test
    fun reEnablingADailyRepeatMovedEarlierGeneratesNothingBeforeTheOldDate() = chainTest {
        dailyFixture()
        stopAt("2026-12-10")
        val last = on("2026-12-10")
        assertFalse(last.isRecurring)

        val resumed = assertIs<TaskUpdated>(
            repository.editTask(
                last.id,
                draftOf(last).copy(
                    dueDate = date("2026-12-08"),
                    weekStart = WeekStart.containing(date("2026-12-08")),
                    repeat = RepeatSchedule(RepeatRule.DAILY),
                ),
                today = harness.clock.today(),
            ),
        ).task

        assertEquals(last.id, resumed.id)
        assertEquals(date("2026-12-08"), resumed.dueDate)
        assertTrue(resumed.isRecurring)
        // Plan revision 003 section A: the restart starts at F = P = 10 Dec, where the row stays with its 8 Dec deadline,
        // and completes F's week (11 to 13 Dec) at once. Nothing is generated before the old 10 Dec.
        assertEquals(date("2026-12-10"), resumed.occurrence?.occurrenceDate)
        assertEquals(dates("2026-12-05", "2026-12-06", "2026-12-07", "2026-12-08", "2026-12-08", "2026-12-09", "2026-12-11", "2026-12-12", "2026-12-13"), dueDates())
        harness.prepare(today = "2026-12-10", through = "2026-12-20")
        val expected = dates("2026-12-05", "2026-12-06", "2026-12-07", "2026-12-08", "2026-12-08", "2026-12-09") +
            days("2026-12-11", "2026-12-20")
        assertEquals(expected, dueDates())
        assertEquals(2, allTasks().count { it.dueDate == date("2026-12-08") })
        assertEquals(1, allTasks().count { it.dueDate == date("2026-12-09") })
        harness.prepare(today = "2026-12-10", through = "2026-12-20")
        assertEquals(expected, dueDates())
        harness.prepare(today = "2026-12-10", through = "2026-12-22")
        assertEquals(expected + dates("2026-12-21", "2026-12-22"), dueDates())
    }

    // Round 3 (R-12): the chain position is max(occurrence date, series start), not the date or the anchor

    /** R-11's scenario: daily from 5 Dec, stopped at 10 Dec, then Daily set again on the 10 Dec row, due moved to 8 Dec. */
    private suspend fun reEnabledEarlier(): Task {
        dailyFixture()
        stopAt("2026-12-10")
        val last = on("2026-12-10")
        val resumed = assertIs<TaskUpdated>(
            repository.editTask(
                last.id,
                draftOf(last).copy(
                    dueDate = date("2026-12-08"),
                    weekStart = WeekStart.containing(date("2026-12-08")),
                    repeat = RepeatSchedule(RepeatRule.DAILY),
                ),
                today = harness.clock.today(),
            ),
        ).task
        harness.prepare(today = "2026-12-10", through = "2026-12-20")
        return resumed
    }

    @Test
    fun aReEnabledSeriesStartsAtTheOccurrencePositionNotItsAnchor() = chainTest {
        val resumed = reEnabledEarlier()

        val series = harness.seriesOf(resumed)

        // Plan revision 003 section A: the anchor is F, the first slot on or after P (10 Dec), not the 8 Dec deadline.
        assertEquals("2026-12-10", series.anchorDate)
        assertEquals("2026-12-10", series.startDate)
        assertEquals(date("2026-12-10"), resumed.occurrence?.occurrenceDate)
        assertEquals(dates("2026-12-05", "2026-12-06", "2026-12-07", "2026-12-08", "2026-12-08", "2026-12-09") + days("2026-12-11", "2026-12-20"), dueDates())
    }

    @Test
    fun stoppingOldNinthAfterReEnableMovedEarlierEndsTheNewPiece() = chainTest {
        reEnabledEarlier()
        val ninth = on("2026-12-09")
        assertTrue(ninth.isRecurring)

        assertIs<TaskUpdated>(repository.editTask(ninth.id, draftOf(ninth).copy(repeat = null, repeatEnd = RepeatEnd.Never), ChangeScope.THIS_AND_FOLLOWING, harness.clock.today()))

        assertTrue(allTasks().all { it.dueDate!! <= date("2026-12-09") })
        assertEquals(ninth.id, on("2026-12-09").id)
        assertFalse(on("2026-12-09").isRecurring)
        harness.prepare(today = "2026-12-10", through = "2026-12-22")
        harness.prepare(today = "2026-12-12", through = "2026-12-25")
        assertTrue(allTasks().all { it.dueDate!! <= date("2026-12-09") })
        assertEquals(1, allTasks().count { it.dueDate == date("2026-12-09") })
    }

    @Test
    fun renamingOldNinthAfterReEnableMovedEarlierLeavesOneRowPerDate() = chainTest {
        reEnabledEarlier()
        val ninth = on("2026-12-09")

        assertIs<TaskUpdated>(repository.editTask(ninth.id, draftOf(ninth).copy(title = "Vitamins"), ChangeScope.THIS_AND_FOLLOWING, harness.clock.today()))

        assertEquals(days("2026-12-09", "2026-12-20"), dueDates().filter { it!! >= date("2026-12-09") })
        assertTrue(allTasks().filter { it.dueDate!! >= date("2026-12-09") }.all { it.title == "Vitamins" })
        harness.prepare(today = "2026-12-10", through = "2026-12-22")
        assertEquals(days("2026-12-09", "2026-12-22"), dueDates().filter { it!! >= date("2026-12-09") })
        harness.prepare(today = "2026-12-10", through = "2026-12-22")
        harness.prepare(today = "2026-12-12", through = "2026-12-24")
        assertEquals(days("2026-12-09", "2026-12-24"), dueDates().filter { it!! >= date("2026-12-09") })
    }

    @Test
    fun renamingMovedRowAfterADailyMoveBackLeavesOneRowPerDate() = chainTest {
        dailyFixture()
        val moved = moveThisAndFollowing("2026-12-10", "2026-12-08")

        val renamed = assertIs<TaskUpdated>(
            repository.editTask(moved.id, draftOf(moved).copy(title = "Vitamins"), ChangeScope.THIS_AND_FOLLOWING, harness.clock.today()),
        ).task

        // Plan revision 003 section B: the moved row keeps its 10 Dec slot (due 8 Dec), so no row is due on 10 Dec.
        val expected = dates("2026-12-05", "2026-12-06", "2026-12-07", "2026-12-08", "2026-12-08", "2026-12-09") + days("2026-12-11", "2026-12-20")
        assertEquals(moved.id, renamed.id)
        assertEquals(date("2026-12-10"), renamed.occurrence?.occurrenceDate)
        assertEquals(date("2026-12-08"), renamed.dueDate)
        assertEquals(expected, dueDates())
        assertEquals(1, allTasks().count { it.dueDate == date("2026-12-09") })
        assertEquals("Take vitamins", on("2026-12-09").title)
        assertTrue(allTasks().filter { it.dueDate!! >= date("2026-12-10") }.all { it.title == "Vitamins" })
        assertEquals("2026-12-10", harness.seriesOf(renamed).startDate)
        harness.prepare(today = "2026-12-10", through = "2026-12-20")
        assertEquals(expected, dueDates())
        harness.prepare(today = "2026-12-10", through = "2026-12-23")
        assertEquals(expected + dates("2026-12-21", "2026-12-22", "2026-12-23"), dueDates())
    }

    // Prompt 002 items 1 and 2: re-enabling inside another piece's range, and history before the position (I-1, R-14)

    /**
     * Daily from 5 Dec (rows 5 to 20 Dec), 8 Dec completed, then 6 Dec and following changed to weekly. The completed
     * 8 Dec row is left behind in the daily series, which ended on 5 Dec; it opens with Repeat None.
     */
    private suspend fun strayEighth(): Task {
        dailyFixture()
        harness.clock.advanceBy(1.minutes)
        assertIs<TaskUpdated>(repository.completeTask(on("2026-12-08").id))
        val sixth = on("2026-12-06")
        assertIs<TaskUpdated>(
            repository.editTask(sixth.id, draftOf(sixth).copy(repeat = RepeatSchedule(RepeatRule.WEEKLY)), ChangeScope.THIS_AND_FOLLOWING, harness.clock.today()),
        )
        harness.assertChainInvariant("after the weekly split")
        return on("2026-12-08")
    }

    private suspend fun reEnableDaily(stray: Task): Task {
        val resumed = assertIs<TaskUpdated>(
            repository.editTask(stray.id, draftOf(stray).copy(repeat = RepeatSchedule(RepeatRule.DAILY)), today = harness.clock.today()),
        ).task
        harness.assertChainInvariant("after re-enabling Daily")
        return resumed
    }

    @Test
    fun reEnablingInsideAWeeklyPieceCutsItAndKeepsOneRowPerDate() = chainTest {
        val stray = strayEighth()
        assertFalse(stray.isRecurring)
        assertTrue(stray.occurrence?.chainActiveAfter == true)
        assertEquals(dates("2026-12-05", "2026-12-06", "2026-12-08", "2026-12-13", "2026-12-20"), dueDates())

        val resumed = reEnableDaily(stray)

        assertEquals(stray.id, resumed.id)
        assertTrue(resumed.isCompleted)
        assertTrue(resumed.isRecurring)
        assertFalse(on("2026-12-08").occurrence?.chainActiveAfter == true)
        assertEquals("2026-12-07", harness.series().single { it.repeatRule == "weekly" }.untilDate)
        assertEquals(dates("2026-12-05", "2026-12-06") + days("2026-12-08", "2026-12-20"), dueDates())
        assertTrue(allTasks().filter { it.dueDate!! >= date("2026-12-08") }.all { it.occurrence?.rule == RepeatRule.DAILY })
        harness.prepare(today = "2026-12-10", through = "2026-12-27")
        harness.prepare(today = "2026-12-10", through = "2026-12-27")
        assertEquals(dates("2026-12-05", "2026-12-06") + days("2026-12-08", "2026-12-27"), dueDates())
        harness.reopen()
        harness.prepare(today = "2026-12-11", through = "2026-12-27")
        assertEquals(dates("2026-12-05", "2026-12-06") + days("2026-12-08", "2026-12-27"), dueDates())
    }

    @Test
    fun missedOccurrencesOfTheCutPieceAreRegeneratedWithoutAFloor() = chainTest {
        val stray = strayEighth()
        reEnableDaily(stray)

        // Today is more than two weeks after the 8 Dec position: 9 to 16 Dec are outside the 7-day catch-up window.
        harness.prepare(today = "2026-12-23", through = "2027-01-03")

        assertEquals(dates("2026-12-05", "2026-12-06") + days("2026-12-08", "2027-01-03"), dueDates())
        harness.reopen()
        harness.prepare(today = "2026-12-23", through = "2027-01-03")
        assertEquals(dates("2026-12-05", "2026-12-06") + days("2026-12-08", "2027-01-03"), dueDates())
    }

    @Test
    fun anAdoptedCompletedRowJoinsTheNewSeriesOnce() = chainTest {
        weeklyFixture()
        harness.clock.advanceBy(1.minutes)
        val done = assertIs<TaskUpdated>(repository.completeTask(on("2027-01-02").id)).task
        stopAt("2026-12-19")
        val last = on("2026-12-19")

        val resumed = assertIs<TaskUpdated>(repository.editTask(last.id, draftOf(last).copy(repeat = RepeatSchedule(RepeatRule.WEEKLY)), today = harness.clock.today())).task
        harness.assertChainInvariant("after re-enabling Weekly")
        harness.prepare(today = "2026-12-05", through = "2027-01-09")

        val kept = on("2027-01-02")
        assertEquals(done.id, kept.id)
        assertEquals(done.completedAt, kept.completedAt)
        assertEquals(resumed.occurrence?.seriesId, kept.occurrence?.seriesId)
        assertEquals(saturdays, dueDates())
    }

    @Test
    fun aCompletedRowOffTheNewGridIsKeptInItsOldSeries() = chainTest {
        val first = weeklyFixture()
        harness.clock.advanceBy(1.minutes)
        val done = assertIs<TaskUpdated>(repository.completeTask(on("2027-01-02").id)).task
        stopAt("2026-12-19")
        val last = on("2026-12-19")

        // Weekly again, but on Sundays from 20 Dec: the completed Saturday 2 Jan is not on the new grid.
        assertIs<TaskUpdated>(
            repository.editTask(
                last.id,
                draftOf(last).copy(repeat = RepeatSchedule(RepeatRule.WEEKLY), dueDate = date("2026-12-20"), weekStart = WeekStart.containing(date("2026-12-20"))),
                today = harness.clock.today(),
            ),
        )
        harness.assertChainInvariant("after re-enabling on Sundays")
        harness.prepare(today = "2026-12-05", through = "2027-01-09")

        val kept = on("2027-01-02")
        assertEquals(done.id, kept.id)
        assertTrue(kept.isCompleted)
        assertEquals(first.occurrence?.seriesId, kept.occurrence?.seriesId)
        assertEquals(dates("2026-12-05", "2026-12-12", "2026-12-20", "2026-12-27", "2027-01-02", "2027-01-03"), dueDates())
    }

    @Test
    fun aWeeklyRestartMovedEarlierGeneratesNothingBeforeTheOldDate() = chainTest {
        weeklyFixture()
        stopAt("2026-12-19")
        val last = on("2026-12-19")

        val resumed = assertIs<TaskUpdated>(
            repository.editTask(
                last.id,
                draftOf(last).copy(repeat = RepeatSchedule(RepeatRule.WEEKLY), dueDate = date("2026-11-28"), weekStart = WeekStart.containing(date("2026-11-28"))),
                today = harness.clock.today(),
            ),
        ).task
        harness.assertChainInvariant("after restarting three weeks earlier")

        assertEquals(date("2026-11-28"), resumed.dueDate)
        assertEquals(dates("2026-11-28", "2026-12-05", "2026-12-12"), dueDates())
        harness.prepare(today = "2026-12-05", through = "2027-01-09")
        assertEquals(dates("2026-11-28", "2026-12-05", "2026-12-12", "2026-12-19", "2026-12-26", "2027-01-02", "2027-01-09"), dueDates())
        harness.prepare(today = "2026-12-05", through = "2027-01-09")
        assertEquals(7, allTasks().size)
    }

    // Accepted deviations (decisions.md, prompt 002 implementation deviations)

    @Test
    fun aSplitAdoptsACompletedRowFromAnAlreadyEndedPieceOnTheNewGrid() = chainTest {
        weeklyFixture()
        harness.clock.advanceBy(1.minutes)
        val done = assertIs<TaskUpdated>(repository.completeTask(on("2027-01-02").id)).task
        // Stop on 12 Dec: the weekly series ends there and keeps the completed Saturday 2 Jan as history.
        stopAt("2026-12-12")
        val last = on("2026-12-12")
        // Weekly again, on Sundays from 13 Dec: 2 Jan is not on that grid, so it stays in the ended series.
        assertIs<TaskUpdated>(
            repository.editTask(
                last.id,
                draftOf(last).copy(repeat = RepeatSchedule(RepeatRule.WEEKLY), dueDate = date("2026-12-13"), weekStart = WeekStart.containing(date("2026-12-13"))),
                today = harness.clock.today(),
            ),
        )
        harness.assertChainInvariant("after restarting on Sundays")
        harness.prepare(today = "2026-12-05", through = "2027-01-09")
        assertEquals(done.id, on("2027-01-02").id)
        assertEquals(dates("2026-12-05", "2026-12-13", "2026-12-20", "2026-12-27", "2027-01-02", "2027-01-03"), dueDates())
        val sunday = on("2026-12-13")
        assertTrue(sunday.isRecurring)

        // Now back to Saturdays from 19 Dec, "This and following": 2 Jan is on the new grid and is adopted, not repeated.
        val moved = assertIs<TaskUpdated>(
            repository.editTask(
                sunday.id,
                draftOf(sunday).copy(dueDate = date("2026-12-19"), weekStart = WeekStart.containing(date("2026-12-19"))),
                ChangeScope.THIS_AND_FOLLOWING,
                harness.clock.today(),
            ),
        ).task
        harness.assertChainInvariant("after the split to Saturdays")
        harness.prepare(today = "2026-12-05", through = "2027-01-09")

        assertEquals(dates("2026-12-05", "2026-12-19", "2026-12-26", "2027-01-02", "2027-01-09"), dueDates())
        val kept = on("2027-01-02")
        assertEquals(done.id, kept.id)
        assertTrue(kept.isCompleted)
        assertEquals(done.completedAt, kept.completedAt)
        assertEquals(moved.occurrence?.seriesId, kept.occurrence?.seriesId)
        harness.prepare(today = "2026-12-05", through = "2027-01-09")
        harness.reopen()
        assertEquals(dates("2026-12-05", "2026-12-19", "2026-12-26", "2027-01-02", "2027-01-09"), dueDates())
    }

    @Test
    fun aRestartedRowReportsTheKeptSeriesThatEndsAtItsPosition() = chainTest {
        dailyFixture()
        stopAt("2026-12-10")
        val last = on("2026-12-10")
        val restarted = assertIs<TaskUpdated>(
            repository.editTask(
                last.id,
                draftOf(last).copy(repeat = RepeatSchedule(RepeatRule.WEEKLY), dueDate = date("2026-12-01"), weekStart = WeekStart.containing(date("2026-12-01"))),
                today = harness.clock.today(),
            ),
        ).task
        harness.assertChainInvariant("after the restart")

        // The old series is kept as it was and still ends on 10 Dec, exactly at the row's position.
        assertEquals("2026-12-10", harness.series().single { it.repeatRule == "daily" }.untilDate)
        assertTrue(restarted.isRecurring)
        assertTrue(restarted.occurrence?.chainActiveAfter == true)

        // Stopping the restarted row and restarting it again keeps one row per date, whatever the extra flag says.
        assertIs<TaskUpdated>(
            repository.editTask(restarted.id, draftOf(restarted).copy(repeat = null, repeatEnd = RepeatEnd.Never), ChangeScope.THIS_AND_FOLLOWING, harness.clock.today()),
        )
        harness.assertChainInvariant("after stopping the restarted row")
        val stopped = allTasks().single { it.id == restarted.id }
        assertFalse(stopped.isRecurring)
        val rowsBefore = allTasks().size
        assertIs<TaskUpdated>(repository.editTask(stopped.id, draftOf(stopped).copy(repeat = RepeatSchedule(RepeatRule.WEEKLY)), ChangeScope.THIS_AND_FOLLOWING, harness.clock.today()))
        harness.assertChainInvariant("after restarting the stopped row")
        assertEquals(rowsBefore, allTasks().size)
        harness.prepare(today = "2026-12-10", through = "2026-12-27")
        harness.prepare(today = "2026-12-10", through = "2026-12-27")
        assertEquals(1, allTasks().count { it.dueDate == date("2026-12-08") })
    }

    // Reopened history rows (V-1): an unfinished stray row after its series' last date is relinked or left alone, never doubled

    /** An individual title edit on [due], so the row can be recognised later. */
    private suspend fun editTitleOf(due: String, title: String): Task {
        val target = on(due)
        return assertIs<TaskUpdated>(
            repository.editTask(target.id, draftOf(target).copy(title = title), ChangeScope.THIS_OCCURRENCE, harness.clock.today()),
        ).task
    }

    @Test
    fun splitBackToDailyAfterReopeningAHistoryRowKeepsOneRowPerDate() = chainTest {
        dailyFixture()
        val edited = editTitleOf("2026-12-08", "Eighth special")
        harness.clock.advanceBy(1.minutes)
        assertIs<TaskUpdated>(repository.completeTask(edited.id))
        val sixth = on("2026-12-06")
        assertIs<TaskUpdated>(repository.editTask(sixth.id, draftOf(sixth).copy(repeat = RepeatSchedule(RepeatRule.WEEKLY)), ChangeScope.THIS_AND_FOLLOWING, harness.clock.today()))
        harness.assertChainInvariant("after the weekly split")
        harness.clock.advanceBy(1.minutes)
        assertIs<TaskUpdated>(repository.reopenTask(edited.id))
        assertFalse(on("2026-12-08").isCompleted)

        val weeklySixth = on("2026-12-06")
        assertIs<TaskUpdated>(repository.editTask(weeklySixth.id, draftOf(weeklySixth).copy(repeat = RepeatSchedule(RepeatRule.DAILY)), ChangeScope.THIS_AND_FOLLOWING, harness.clock.today()))
        harness.assertChainInvariant("after the split back to daily")
        harness.prepare(today = "2026-12-10", through = "2026-12-20")

        assertEquals(days("2026-12-05", "2026-12-20"), dueDates())
        val kept = on("2026-12-08")
        assertEquals(edited.id, kept.id)
        assertEquals("Eighth special", kept.title)
        assertFalse(kept.isCompleted)
        assertEquals(on("2026-12-06").occurrence?.seriesId, kept.occurrence?.seriesId)
        harness.prepare(today = "2026-12-10", through = "2026-12-27")
        harness.prepare(today = "2026-12-10", through = "2026-12-27")
        assertEquals(days("2026-12-05", "2026-12-27"), dueDates())
        harness.reopen()
        harness.prepare(today = "2026-12-11", through = "2026-12-27")
        assertEquals(days("2026-12-05", "2026-12-27"), dueDates())
        assertEquals(edited.id, on("2026-12-08").id)
    }

    @Test
    fun restartingAfterReopeningARowPastTheStopKeepsOneRowPerDate() = chainTest {
        dailyFixture()
        val edited = editTitleOf("2026-12-12", "Twelfth special")
        harness.clock.advanceBy(1.minutes)
        assertIs<TaskUpdated>(repository.completeTask(edited.id))
        stopAt("2026-12-10")
        harness.clock.advanceBy(1.minutes)
        assertIs<TaskUpdated>(repository.reopenTask(edited.id))
        assertEquals(dates("2026-12-05", "2026-12-06", "2026-12-07", "2026-12-08", "2026-12-09", "2026-12-10", "2026-12-12"), dueDates())

        val last = on("2026-12-10")
        assertIs<TaskUpdated>(repository.editTask(last.id, draftOf(last).copy(repeat = RepeatSchedule(RepeatRule.DAILY)), today = harness.clock.today()))
        harness.assertChainInvariant("after setting daily again on 10 Dec")
        harness.prepare(today = "2026-12-10", through = "2026-12-20")

        assertEquals(days("2026-12-05", "2026-12-20"), dueDates())
        val kept = on("2026-12-12")
        assertEquals(edited.id, kept.id)
        assertEquals("Twelfth special", kept.title)
        assertFalse(kept.isCompleted)
        assertEquals(on("2026-12-10").occurrence?.seriesId, kept.occurrence?.seriesId)
        harness.prepare(today = "2026-12-10", through = "2026-12-27")
        harness.prepare(today = "2026-12-10", through = "2026-12-27")
        assertEquals(days("2026-12-05", "2026-12-27"), dueDates())
        harness.reopen()
        harness.prepare(today = "2026-12-11", through = "2026-12-27")
        assertEquals(days("2026-12-05", "2026-12-27"), dueDates())
        assertEquals(edited.id, on("2026-12-12").id)
    }

    @Test
    fun anOffGridStrayRowStaysInItsOldSeriesAndNothingIsGeneratedOnIt() = chainTest {
        dailyFixture()
        val edited = editTitleOf("2026-12-12", "Twelfth special")
        harness.clock.advanceBy(1.minutes)
        assertIs<TaskUpdated>(repository.completeTask(edited.id))
        stopAt("2026-12-10")
        harness.clock.advanceBy(1.minutes)
        assertIs<TaskUpdated>(repository.reopenTask(edited.id))
        val oldSeries = on("2026-12-12").occurrence?.seriesId

        // Weekly from Thursday 10 Dec: Saturday 12 Dec is not on that grid.
        val last = on("2026-12-10")
        assertIs<TaskUpdated>(repository.editTask(last.id, draftOf(last).copy(repeat = RepeatSchedule(RepeatRule.WEEKLY)), today = harness.clock.today()))
        harness.assertChainInvariant("after setting weekly on 10 Dec")
        harness.prepare(today = "2026-12-10", through = "2026-12-27")

        assertEquals(dates("2026-12-05", "2026-12-06", "2026-12-07", "2026-12-08", "2026-12-09", "2026-12-10", "2026-12-12", "2026-12-17", "2026-12-24"), dueDates())
        val kept = on("2026-12-12")
        assertEquals(edited.id, kept.id)
        assertEquals("Twelfth special", kept.title)
        assertFalse(kept.isCompleted)
        assertEquals(oldSeries, kept.occurrence?.seriesId)
        harness.prepare(today = "2026-12-10", through = "2026-12-27")
        harness.reopen()
        harness.prepare(today = "2026-12-11", through = "2026-12-27")
        assertEquals(1, allTasks().count { it.dueDate == date("2026-12-12") })
        assertEquals(edited.id, on("2026-12-12").id)
        assertEquals(9, allTasks().size)
    }
}
