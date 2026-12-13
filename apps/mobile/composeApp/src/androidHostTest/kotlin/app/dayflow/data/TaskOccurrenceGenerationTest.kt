package app.dayflow.data

import app.dayflow.testing.TestCategories
import app.dayflow.task.Category
import app.dayflow.task.Occurrence
import app.dayflow.task.RepeatRule
import app.dayflow.task.TaskId
import app.dayflow.task.TaskUpdated
import app.dayflow.task.WeekStart
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.datetime.DayOfWeek
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Creating a recurring task and generating its later occurrences with `prepareOccurrences` (R2, R5, AC-27, AC-30).
 * "Today" is always passed in; the repository never reads a time zone.
 */
@RunWith(RobolectricTestRunner::class)
class TaskOccurrenceGenerationTest {

    private val harness = RepositoryHarness()
    private val repository get() = harness.repository

    @AfterTest
    fun tearDown() {
        harness.close()
    }

    private suspend fun dueDates(from: String = "2026-09-28", to: String = "2027-06-30") = harness.dueDates(from, to)

    /** Whether [block] committed a write to the tasks or series tables, seen through Room's invalidation tracker. */
    private suspend fun commitsWrites(block: suspend () -> Unit): Boolean {
        val changes = harness.database.invalidationTracker.createFlow("tasks", "task_series", emitInitialState = false)
        val seen = Channel<Set<String>>(Channel.UNLIMITED)
        val observer = CoroutineScope(Dispatchers.Default).launch { changes.collect { seen.send(it) } }
        try {
            withContext(Dispatchers.Default) { delay(500) } // real time: let the observer register and settle earlier writes
            while (seen.tryReceive().isSuccess) Unit // drop invalidations of the setup writes
            block()
            withContext(Dispatchers.Default) { delay(500) } // real time: let any invalidation arrive
            return seen.tryReceive().isSuccess
        } finally {
            observer.cancel()
        }
    }

    // Creating a recurring task

    @Test
    fun createWithRepeatWritesFirstOccurrenceAndAnchor() = runTest {
        val first = harness.createWeekly("2026-12-05", notes = "Back garden")

        val occurrence = assertIs<Occurrence>(first.occurrence)
        assertEquals(date("2026-12-05"), occurrence.occurrenceDate)
        assertEquals(RepeatRule.WEEKLY, occurrence.rule)
        assertNull(occurrence.seriesUntil)
        assertEquals(date("2026-12-05"), first.dueDate)
        assertEquals(first, repository.getTask(first.id))
        assertEquals(listOf(first), harness.tasks())
        val series = harness.series().single()
        assertEquals(occurrence.seriesId.value, series.id)
        assertEquals("weekly", series.repeatRule)
        assertEquals("2026-12-05", series.anchorDate)
        assertEquals("2026-12-05", series.generatedThrough)
        assertNull(series.untilDate)
    }

    @Test
    fun firstOccurrenceKeepsEditorWeekAndKeysOnDueDate() = runTest {
        val editorWeek = WeekStart.containing(date("2026-12-09")) // the week rule: the deadline lies inside the chosen week

        val first = harness.create(harness.draft(due = "2026-12-09", repeat = RepeatRule.WEEKLY, week = editorWeek))

        assertEquals(editorWeek, first.weekStart)
        assertEquals(date("2026-12-09"), first.dueDate)
        assertEquals(date("2026-12-09"), first.occurrence?.occurrenceDate)
        assertEquals("2026-12-09", harness.series().single().generatedThrough)
    }

    @Test
    fun aDailySeriesStoresItsRuleByStableId() = runTest {
        val first = harness.createDaily("2026-12-05")

        assertEquals(RepeatRule.DAILY, first.occurrence?.rule)
        assertEquals("daily", harness.series().single().repeatRule)
    }

    // Generation

    @Test
    fun generatedOccurrencesAreSeparateTasksCopiedFromTheSeries() = runTest {
        val first = harness.createWeekly("2026-12-05", title = "Water plants", notes = "Back garden")
        harness.clock.advanceBy(26.hours)

        harness.prepare(today = "2026-12-06", through = "2026-12-19")

        val later = harness.tasks().filter { it.id != first.id }
        assertEquals(dates("2026-12-12", "2026-12-19"), later.map { it.dueDate })
        later.forEach { task ->
            assertEquals("Water plants", task.title)
            assertEquals(TestCategories.RANDOM.id, task.categoryId)
            assertEquals("Back garden", task.notes)
            assertEquals(WeekStart.containing(task.dueDate!!), task.weekStart)
            assertEquals(task.dueDate, task.occurrence?.occurrenceDate)
            assertEquals(first.occurrence?.seriesId, task.occurrence?.seriesId)
            assertEquals(harness.clock.now, task.createdAt)
            assertEquals(harness.clock.now, task.updatedAt)
            assertNull(task.completedAt)
        }
        assertEquals(3, (later.map { it.id } + first.id).distinct().size)
    }

    @Test
    fun saturdaySeriesCompletedOnSundayGivesOneOccurrenceNextWeek() = runTest {
        val saturday = harness.createWeekly("2026-12-26")
        harness.clock.advanceBy(1.days)
        assertIs<TaskUpdated>(repository.completeTask(saturday.id))

        harness.prepare(today = "2026-12-27", through = "2027-01-03")

        assertEquals(dates("2026-12-26", "2027-01-02"), dueDates())
        val nextWeekTasks = awaitMatching(repository.observeWeek(WeekStart.containing(date("2026-12-28")))) { true }
        val january2 = nextWeekTasks.single()
        assertEquals(date("2027-01-02"), january2.dueDate)
        assertEquals(date("2026-12-28"), january2.weekStart?.date)
        assertNull(january2.completedAt)
        assertTrue(repository.getTask(saturday.id)!!.isCompleted)
    }

    @Test
    fun weeklySeriesAcrossTheMarchClockChangeKeepsOneSaturdayEach() = runTest {
        val previous = java.util.TimeZone.getDefault()
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Europe/London"))
        try {
            harness.createWeekly("2027-03-06")
            harness.prepare(today = "2027-03-06", through = "2027-04-10")

            val tasks = harness.tasks(from = "2027-03-01", to = "2027-04-30")
            assertEquals(dates("2027-03-06", "2027-03-13", "2027-03-20", "2027-03-27", "2027-04-03", "2027-04-10"), tasks.map { it.dueDate })
            assertTrue(tasks.all { it.dueDate!!.dayOfWeek == DayOfWeek.SATURDAY })
            assertTrue(tasks.all { it.weekStart == WeekStart.containing(it.dueDate!!) })
            assertEquals(tasks.size, tasks.map { it.weekStart }.distinct().size)
        } finally {
            java.util.TimeZone.setDefault(previous)
        }
    }

    @Test
    fun dailySeriesAcrossNewYearPlacesEachDayInItsWeek() = runTest {
        harness.createDaily("2026-12-28")
        harness.prepare(today = "2026-12-28", through = "2027-01-04")

        val tasks = harness.tasks(from = "2026-12-21", to = "2027-01-10")
        assertEquals(dates("2026-12-28", "2026-12-29", "2026-12-30", "2026-12-31", "2027-01-01", "2027-01-02", "2027-01-03", "2027-01-04"), tasks.map { it.dueDate })
        assertEquals(
            listOf("2026-12-28", "2026-12-28", "2026-12-28", "2026-12-28", "2026-12-28", "2026-12-28", "2026-12-28", "2027-01-04"),
            tasks.map { it.weekStart.toString() },
        )
    }

    @Test
    fun generationStopsAtThroughAndRecordsHowFarItGot() = runTest {
        val first = harness.createDaily("2026-12-05")

        harness.prepare(today = "2026-12-05", through = "2026-12-08")

        assertEquals(dates("2026-12-05", "2026-12-06", "2026-12-07", "2026-12-08"), dueDates())
        assertEquals("2026-12-08", harness.seriesOf(first).generatedThrough)
    }

    @Test
    fun weeklyThroughBetweenGridDatesStopsAtLastGridDate() = runTest {
        harness.createWeekly("2026-12-05")

        harness.prepare(today = "2026-12-05", through = "2026-12-18")

        assertEquals(dates("2026-12-05", "2026-12-12"), dueDates())
    }

    @Test
    fun generatedPastOccurrencesAppearInTheDueQuery() = runTest {
        harness.createDaily("2026-12-01", today = "2026-12-01") // the series existed from 1 Dec
        harness.prepare(today = "2026-12-03", through = "2026-12-06")

        val due = awaitMatching(repository.observeUnfinishedDueThrough(date("2026-12-03"))) { true }

        assertEquals(dates("2026-12-01", "2026-12-02", "2026-12-03"), due.map { it.dueDate })
    }

    // Idempotence (R5, AC-30)

    @Test
    fun preparingTheSameRangeAgainAddsNoRows() = runTest {
        harness.createWeekly("2026-12-05")
        harness.prepare(today = "2026-12-05", through = "2027-01-09")
        val once = harness.tasks()

        harness.prepare(today = "2026-12-05", through = "2027-01-09")
        harness.prepare(today = "2026-12-05", through = "2026-12-20")

        assertEquals(once, harness.tasks())
        assertEquals(6, once.size)
    }

    @Test
    fun parallelPreparationCreatesEachOccurrenceOnce() = runTest {
        harness.createWeekly("2026-12-05")

        coroutineScope {
            (1..4).map { async(Dispatchers.Default) { harness.prepare(today = "2026-12-05", through = "2027-01-09") } }.awaitAll()
        }

        assertEquals(dates("2026-12-05", "2026-12-12", "2026-12-19", "2026-12-26", "2027-01-02", "2027-01-09"), dueDates())
    }

    @Test
    fun deletedOccurrenceIsNeverGeneratedAgain() = runTest {
        harness.createDaily("2026-12-01", today = "2026-12-01")
        harness.prepare(today = "2026-12-01", through = "2026-12-06")
        repository.deleteTask(harness.taskOn("2026-12-03").id)
        repository.deleteTask(harness.taskOn("2026-12-06").id)

        harness.prepare(today = "2026-12-01", through = "2026-12-06")
        harness.prepare(today = "2026-12-01", through = "2026-12-08")

        assertEquals(dates("2026-12-01", "2026-12-02", "2026-12-04", "2026-12-05", "2026-12-07", "2026-12-08"), dueDates())
    }

    @Test
    fun completingAndReopeningNeverAddsRowsOrShiftsTheSeries() = runTest {
        harness.createWeekly("2026-12-05")
        harness.prepare(today = "2026-12-05", through = "2026-12-19")
        val expectedDates = dates("2026-12-05", "2026-12-12", "2026-12-19")
        harness.clock.advanceBy(1.days)

        assertIs<TaskUpdated>(repository.completeTask(harness.taskOn("2026-12-05").id))
        assertIs<TaskUpdated>(repository.completeTask(harness.taskOn("2026-12-12").id))
        harness.prepare(today = "2026-12-06", through = "2026-12-19")
        assertEquals(expectedDates, dueDates())

        assertIs<TaskUpdated>(repository.reopenTask(harness.taskOn("2026-12-05").id))
        harness.prepare(today = "2026-12-06", through = "2026-12-26")
        assertEquals(expectedDates + date("2026-12-26"), dueDates())
    }

    @Test
    fun failedGenerationStoresNothingAndRetryGeneratesAll() = runTest {
        val first = harness.createWeekly("2026-12-05")
        var calls = 0
        harness.idFactory = { if (++calls == 2) error("storage went away") else TaskId.random() }

        assertFails { harness.prepare(today = "2026-12-05", through = "2027-01-09") }

        assertEquals(listOf(first), harness.tasks())
        assertEquals("2026-12-05", harness.seriesOf(first).generatedThrough)

        harness.idFactory = { TaskId.random() }
        harness.prepare(today = "2026-12-05", through = "2027-01-09")
        assertEquals(dates("2026-12-05", "2026-12-12", "2026-12-19", "2026-12-26", "2027-01-02", "2027-01-09"), dueDates())
    }

    @Test
    fun seriesAndOccurrencesSurviveReopen() = runTest {
        val first = harness.createWeekly("2026-12-05")
        harness.prepare(today = "2026-12-05", through = "2026-12-26")
        val before = harness.tasks()

        harness.reopen()

        assertEquals(before, harness.tasks())
        assertEquals(first, harness.repository.getTask(first.id))
        harness.prepare(today = "2026-12-05", through = "2026-12-26")
        assertEquals(before, harness.tasks())
        assertEquals("2026-12-26", harness.seriesOf(first).generatedThrough)
    }

    // Catch-up after an absence (U-1)

    @Test
    fun dailyCatchUpAfterLongAbsenceKeepsEarlierStoredRows() = runTest {
        harness.createDaily("2026-11-01", today = "2026-11-01") // created on 1 Nov, a Sunday: its first week is that day
        harness.prepare(today = "2026-11-01", through = "2026-11-03") // rows stored before the absence

        harness.prepare(today = "2026-12-05", through = "2026-12-07")

        assertEquals(
            dates("2026-11-01", "2026-11-02", "2026-11-03") +
                dates("2026-11-29", "2026-11-30", "2026-12-01", "2026-12-02", "2026-12-03", "2026-12-04", "2026-12-05", "2026-12-06", "2026-12-07"),
            dueDates(),
        )
    }

    @Test
    fun weeklyCatchUpAfterLongAbsenceTakesOnlyTheWindowDate() = runTest {
        harness.createWeekly("2026-11-07")

        harness.prepare(today = "2026-12-14", through = "2026-12-27")

        // 14, 21 and 28 Nov and 5 Dec are older than the window and never stored; 12 Dec is the last 7 days.
        assertEquals(dates("2026-11-07", "2026-12-12", "2026-12-19", "2026-12-26"), dueDates())
    }

    @Test
    fun sevenDaysAgoIsOutsideAndSixDaysAgoInsideTheWindow() = runTest {
        harness.createDaily("2026-11-01", today = "2026-11-01")

        harness.prepare(today = "2026-12-05", through = "2026-12-05")

        assertEquals(date("2026-11-29"), dueDates().drop(1).first())
        assertFalse(dueDates().contains(date("2026-11-28")))
    }

    @Test
    fun missedDatesAreNotBackfilledByLaterCalls() = runTest {
        harness.createWeekly("2026-11-07")
        harness.prepare(today = "2026-12-14", through = "2026-12-27")

        harness.prepare(today = "2026-12-14", through = "2027-01-10")
        harness.prepare(today = "2026-12-20", through = "2027-01-10")

        assertEquals(dates("2026-11-07", "2026-12-12", "2026-12-19", "2026-12-26", "2027-01-02", "2027-01-09"), dueDates())
    }

    // Writes only when needed (F-9, C-9)

    @Test
    fun preparingWithNothingToGenerateCommitsNoWrites() = runTest {
        val one = harness.create(harness.draft(due = "2026-12-05"))
        harness.createWeekly("2026-12-05")
        harness.prepare(today = "2026-12-05", through = "2026-12-26")

        val sameRange = commitsWrites { harness.prepare(today = "2026-12-05", through = "2026-12-26") }
        val earlierThrough = commitsWrites { harness.prepare(today = "2026-12-05", through = "2026-12-12") }
        val nextDayNoNewDates = commitsWrites { harness.prepare(today = "2026-12-06", through = "2026-12-26") }

        assertFalse(sameRange, "same range")
        assertFalse(earlierThrough, "through at or below generated_through (C-9)")
        assertFalse(nextDayNoNewDates, "no grid date between generated_through and through")
        assertEquals(one, repository.getTask(one.id))
    }

    @Test
    fun preparingWithoutAnySeriesCommitsNoWrites() = runTest {
        harness.create(harness.draft(due = "2026-12-05"))

        assertFalse(commitsWrites { harness.prepare(today = "2026-12-05", through = "2027-01-09") })
    }

    @Test
    fun preparingThatDoesGenerateCommitsAWrite() = runTest {
        harness.createWeekly("2026-12-05")

        assertTrue(commitsWrites { harness.prepare(today = "2026-12-05", through = "2026-12-26") })
    }
}
