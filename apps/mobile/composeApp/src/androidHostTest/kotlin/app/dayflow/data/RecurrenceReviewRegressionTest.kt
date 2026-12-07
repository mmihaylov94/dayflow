package app.dayflow.data

import app.dayflow.planner.initialRepeat
import app.dayflow.task.ChangeScope
import app.dayflow.task.RepeatRule
import app.dayflow.task.TaskUpdated
import app.dayflow.testing.today
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Regressions for the two recurrence defects found in the review of PR 18 (prompt 002, items 1 and 2).
 *
 * Both scenarios come from the review's own failing tests (`.dayflow/rt-d1b9d6/Review18Test.kt`) and keep their steps.
 */
@RunWith(RobolectricTestRunner::class)
class RecurrenceReviewRegressionTest {

    private val harness = RepositoryHarness()
    private val repository get() = harness.repository

    @AfterTest
    fun tearDown() {
        harness.close()
    }

    /** Task counts per due date for the two weeks Mon 7 Dec to Sun 20 Dec 2026. */
    private suspend fun countsDec7ToDec20(): Map<String?, Int> =
        harness.tasks("2026-12-07", "2026-12-20").groupingBy { it.dueDate?.toString() }.eachCount()

    private suspend fun assertOneOccurrencePerDate(stage: String) {
        val counts = countsDec7ToDec20()
        val duplicated = counts.filterValues { it != 1 }
        assertEquals(emptyMap(), duplicated, "$stage: dates in 7 to 20 Dec with other than exactly one task; all counts $counts")
        assertEquals(1, counts["2026-12-13"], "$stage: tasks due 13 Dec; all counts $counts")
        assertEquals(1, counts["2026-12-20"], "$stage: tasks due 20 Dec; all counts $counts")
        assertEquals(1, counts["2026-12-08"], "$stage: tasks due 8 Dec; all counts $counts")
        // Daily again from 8 Dec: 9 to 20 Dec are each one daily occurrence.
        val rows = harness.tasks("2026-12-07", "2026-12-20")
        (9..20).forEach { day ->
            val due = date("2026-12-" + day.toString().padStart(2, '0'))
            val onDay = rows.filter { it.dueDate == due }
            assertEquals(listOf(RepeatRule.DAILY), onDay.map { it.occurrence?.rule }, "$stage: rule of the task due $due")
        }
    }

    // Item 1: a preserved occurrence set to Daily again next to a weekly split piece

    @Test
    fun restartingAPreservedOccurrenceKeepsOneTaskPerDate() = runTest {
        harness.createDaily("2026-12-05")
        harness.prepare("2026-12-05", "2026-12-20")
        val history = harness.taskOn("2026-12-08")
        repository.completeTask(history.id)
        val split = harness.taskOn("2026-12-06")
        repository.editTask(
            split.id,
            harness.draft(due = "2026-12-06", title = split.title, repeat = RepeatRule.WEEKLY),
            ChangeScope.THIS_AND_FOLLOWING,
            harness.clock.today(),
        )
        val stray = harness.taskOn("2026-12-08")
        assertEquals(true, stray.occurrence?.chainActiveAfter, "stray 8 Dec row: another piece of its chain is active (its editor repeat is ${initialRepeat(stray)})")
        harness.assertChainInvariant("after the split")

        repository.editTask(
            history.id,
            harness.draft(due = "2026-12-08", title = history.title, repeat = RepeatRule.DAILY),
            ChangeScope.THIS_OCCURRENCE,
            harness.clock.today(),
        )
        assertEquals(false, harness.taskOn("2026-12-08").occurrence?.chainActiveAfter, "8 Dec row after re-enable")
        harness.prepare("2026-12-05", "2026-12-20")
        assertOneOccurrencePerDate("after the edit and one prepare")
        harness.assertChainInvariant("after the edit and one prepare")
        harness.prepare("2026-12-05", "2026-12-20")
        harness.prepare("2026-12-06", "2026-12-27")
        assertOneOccurrencePerDate("after repeated prepares")

        harness.reopen()
        assertOneOccurrencePerDate("after reopen")
        harness.prepare("2026-12-07", "2026-12-20")
        harness.prepare("2026-12-08", "2026-12-27")
        assertOneOccurrencePerDate("after reopen and prepare")
        harness.assertChainInvariant("after reopen and prepare")
    }

    // Item 2 (R-14): restarting a stopped series must not rewrite completed history

    @Test
    fun restartingAStoppedSeriesKeepsCompletedHistory() = runTest {
        harness.createDaily("2026-12-05")
        harness.prepare("2026-12-05", "2026-12-20")
        // An individual edit on 8 Dec before it is completed.
        val original = harness.taskOn("2026-12-08")
        harness.clock.advanceBy(1.minutes)
        assertIs<TaskUpdated>(
            repository.editTask(
                original.id,
                harness.draft(title = "Vitamins with breakfast", notes = "Only the 8th", due = "2026-12-08", repeat = RepeatRule.DAILY),
                ChangeScope.THIS_OCCURRENCE,
                harness.clock.today(),
            ),
        )
        harness.clock.advanceBy(1.minutes)
        val history = assertIs<TaskUpdated>(repository.completeTask(original.id)).task
        // Stop the series on 10 Dec.
        val stop = harness.taskOn("2026-12-10")
        repository.editTask(stop.id, harness.draft(due = "2026-12-10", title = stop.title), ChangeScope.THIS_AND_FOLLOWING, harness.clock.today())
        val before = assertNotNull(repository.getTask(history.id))
        assertEquals(RepeatRule.DAILY, initialRepeat(before), "8 Dec repeat after the stop on 10 Dec")
        assertTrue(before.isCompleted)
        val seriesBefore = harness.seriesOf(before)

        // Restart from the 10 Dec occurrence as weekly with 1 Dec as its first due date.
        repository.editTask(
            stop.id,
            harness.draft(due = "2026-12-01", title = stop.title, repeat = RepeatRule.WEEKLY),
            ChangeScope.THIS_OCCURRENCE,
            harness.clock.today(),
        )

        suspend fun assertHistoryKept(stage: String, after: app.dayflow.task.Task) {
            assertEquals(
                initialRepeat(before),
                initialRepeat(after),
                "$stage: 8 Dec editor repeat (series ${after.occurrence?.seriesId} was ${before.occurrence?.seriesId}, completedAt ${after.completedAt})",
            )
            assertEquals(before.occurrence?.seriesId, after.occurrence?.seriesId, "$stage: 8 Dec series")
            // The rule-bearing fields only: chainContinues and chainActiveAfter are derived and may change (K-1).
            assertEquals(before.occurrence?.rule, after.occurrence?.rule, "$stage: 8 Dec rule")
            assertEquals(before.occurrence?.occurrenceDate, after.occurrence?.occurrenceDate, "$stage: 8 Dec occurrence date")
            assertEquals(before.occurrence?.seriesUntil, after.occurrence?.seriesUntil, "$stage: 8 Dec series end")
            assertEquals(date("2026-12-10"), after.occurrence?.seriesUntil, "$stage: 8 Dec series still ends on 10 Dec")
            val seriesAfter = harness.seriesOf(after)
            assertEquals(seriesBefore.id, seriesAfter.id, "$stage: 8 Dec series row")
            assertEquals(seriesBefore.repeatRule, seriesAfter.repeatRule, "$stage: 8 Dec series rule")
            assertEquals(seriesBefore.anchorDate, seriesAfter.anchorDate, "$stage: 8 Dec series anchor")
            assertEquals(seriesBefore.untilDate, seriesAfter.untilDate, "$stage: 8 Dec series last date")
            assertEquals(before.id, after.id, "$stage: 8 Dec task id")
            assertEquals(before.completedAt, after.completedAt, "$stage: 8 Dec completion timestamp")
            assertEquals("Vitamins with breakfast", after.title, "$stage: 8 Dec individual title")
            assertEquals("Only the 8th", after.notes, "$stage: 8 Dec individual notes")
            assertEquals(before.dueDate, after.dueDate, "$stage: 8 Dec due date")
        }

        assertHistoryKept("after the restart", assertNotNull(repository.getTask(history.id)))
        harness.assertChainInvariant("after the restart")
        harness.prepare("2026-12-10", "2026-12-27")
        assertHistoryKept("after the restart and prepare", assertNotNull(repository.getTask(history.id)))
        harness.reopen()
        assertHistoryKept("after reopen", assertNotNull(repository.getTask(history.id)))
    }
}
