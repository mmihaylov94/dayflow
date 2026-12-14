package app.dayflow.data

import app.dayflow.goals.GoalDraft
import app.dayflow.goals.GoalId
import app.dayflow.goals.GoalKind
import app.dayflow.goals.GoalLinkChanged
import app.dayflow.goals.GoalSaved
import app.dayflow.goals.GoalSummary
import app.dayflow.task.ChangeScope
import app.dayflow.task.RepeatEnd
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.Task
import app.dayflow.task.TaskDeleted
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskUpdated
import app.dayflow.task.CategoryId
import app.dayflow.testing.deleteCategoryAsShown
import app.dayflow.testing.today
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DayOfWeek
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Goal links on recurring occurrences through the public `editTask` and `deleteTask` (V2 section 4, D-114, plan
 * revision 2 R1): a split or restart moves a deleted unfinished occurrence's link to the newly generated row on the same
 * date of the same chain only; stop, delete-following and other dates drop it; adopted and edited rows keep their own.
 * Also the verify-list items of this layer: completion and reopen, delete and unlink, one occurrence linked without its
 * series, a category delete with a replacement, and a database restart.
 */
@RunWith(RobolectricTestRunner::class)
class GoalSeriesLinkTest {

    private val harnesses = mutableListOf<RepositoryHarness>()
    private var harness = at("2026-12-07T09:00:00Z")
    private val tasks get() = harness.repository
    private val goals get() = GoalRepository(harness.database, harness.clock)
    private val g1 = GoalId("g1")
    private val g2 = GoalId("g2")

    @AfterTest
    fun tearDown() {
        harnesses.forEach { it.close() }
    }

    private fun at(now: String) = RepositoryHarness(Instant.parse(now)).also { harnesses += it }

    private val mwf = RepeatSchedule(RepeatRule.WEEKDAYS, setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY))
    private val mw = RepeatSchedule(RepeatRule.WEEKDAYS, setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY))
    private val wf = RepeatSchedule(RepeatRule.WEEKDAYS, setOf(DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY))

    private suspend fun goal(id: GoalId) {
        assertIs<GoalSaved>(goals.createGoal(GoalDraft("Goal ${id.value}", GoalKind.LINKED_TASKS, "5"), id))
    }

    /** Mon, Wed and Fri from 7 Dec, generated through 27 Dec. */
    private suspend fun mwfSeries(): Task {
        goal(g1)
        goal(g2)
        val created = harness.create(harness.draft(title = "Gym").copy(repeat = mwf))
        harness.prepare(today = "2026-12-07", through = "2026-12-27")
        return created
    }

    /** The single stored row whose occurrence date is [day]. */
    private suspend fun on(day: String): Task =
        harness.tasks().filter { it.occurrence?.occurrenceDate == date(day) }.also {
            assertEquals(1, it.size, "exactly one row on $day: $it")
        }.single()

    private suspend fun link(day: String, goal: GoalId): Task {
        val task = on(day)
        assertIs<GoalLinkChanged>(goals.linkTask(goal, task.id))
        return on(day)
    }

    /** Every row with an occurrence date: date to goal id (null for none). */
    private suspend fun goalsByDate(): Map<String, String?> =
        harness.database.rawRows("SELECT occurrence_date, goal_id FROM tasks WHERE occurrence_date IS NOT NULL ORDER BY occurrence_date")
            .also { rows -> assertEquals(rows.size, rows.map { it[0] }.toSet().size, "one row per date: $rows") }
            .associate { it[0]!! to it[1] }

    private suspend fun summary(goal: GoalId = g1): GoalSummary = goals.observeGoals().first().single { it.goal.id == goal }

    /** The editor's draft for [task] with nothing changed, including its goal; use `copy` to change fields. */
    private fun draftOf(task: Task) = TaskDraft(
        title = task.title,
        categoryId = task.categoryId,
        notes = task.notes,
        weekStart = task.weekStart,
        dueDate = task.dueDate,
        repeat = task.occurrence?.takeIf { task.isRecurring }?.schedule,
        reminderAt = task.reminderAt,
        contentMode = task.contentMode,
        priority = task.priority,
        plannedTime = task.plannedTime,
        repeatEnd = task.occurrence?.takeIf { task.isRecurring }?.end ?: RepeatEnd.Never,
        goalId = task.goalId,
    )

    private suspend fun edit(task: Task, draft: TaskDraft, scope: ChangeScope = ChangeScope.THIS_AND_FOLLOWING) =
        assertIs<TaskUpdated>(tasks.editTask(task.id, draft, scope, harness.clock.today())).task

    // R1 1: a "This and following" title edit regenerates the same dates.

    @Test
    fun splitKeepsLink() = runTest {
        mwfSeries()
        val linked = link("2026-12-16", g1)

        edit(on("2026-12-14"), draftOf(on("2026-12-14")).copy(title = "Gym+"))

        val after = on("2026-12-16")
        assertNotEquals(linked.id, after.id, "a new row on the same date")
        assertEquals(g1, after.goalId)
        assertEquals("Gym+", after.title)
        assertEquals(1, summary().linkedCount)
        assertEquals(listOf("2026-12-16"), goalsByDate().filterValues { it != null }.keys.toList())
    }

    // R1 2: Choose days Mon/Wed/Fri to Mon/Wed keeps the kept dates' links.

    @Test
    fun chooseDaysKeepsMonWed() = runTest {
        mwfSeries()
        link("2026-12-16", g1)
        link("2026-12-18", g2)
        link("2026-12-21", g1)

        edit(on("2026-12-14"), draftOf(on("2026-12-14")).copy(repeat = mw))

        val byDate = goalsByDate()
        assertEquals("g1", byDate["2026-12-16"])
        assertEquals("g1", byDate["2026-12-21"])
        assertTrue("2026-12-18" !in byDate, "Friday is no longer generated")
        assertEquals(0, summary(g2).linkedCount, "the Friday link went with its row")
    }

    // R1 3: a Once per week due-date move changes the date, so the link is removed.

    @Test
    fun weeklyDueMoveDrops() = runTest {
        goal(g1)
        harness.createWeekly("2026-12-09", title = "Review")
        harness.prepare(today = "2026-12-07", through = "2026-12-27")
        link("2026-12-23", g1)
        val wednesday = on("2026-12-16")

        edit(wednesday, draftOf(wednesday).copy(dueDate = date("2026-12-18")))

        val byDate = goalsByDate()
        assertTrue("2026-12-23" !in byDate, "Wednesdays after the edit are gone: $byDate")
        assertNull(byDate["2026-12-25"], "the new Friday gets no goal")
        assertEquals(0, summary().linkedCount)
    }

    // R1 4: Weekly (Wed) to Daily keeps only that Wednesday's link.

    @Test
    fun weeklyToDailyKeepsWed() = runTest {
        goal(g1)
        harness.createWeekly("2026-12-09", title = "Review")
        harness.prepare(today = "2026-12-07", through = "2026-12-27")
        link("2026-12-23", g1)
        val wednesday = on("2026-12-16")

        edit(wednesday, draftOf(wednesday).copy(repeat = RepeatSchedule(RepeatRule.DAILY)))

        val byDate = goalsByDate()
        assertEquals("g1", byDate["2026-12-23"])
        assertEquals(listOf("2026-12-23"), byDate.filterValues { it != null }.keys.toList(), "no other day gets a goal")
        assertTrue("2026-12-22" in byDate && "2026-12-24" in byDate, "daily rows exist around it: $byDate")
    }

    // R1 5: Daily to Weekly (Wed) keeps only the links on surviving Wednesdays.

    @Test
    fun dailyToWeeklyKeepsWed() = runTest {
        goal(g1)
        goal(g2)
        harness.createDaily("2026-12-07", title = "Read", today = "2026-12-07")
        harness.prepare(today = "2026-12-07", through = "2026-12-27")
        link("2026-12-17", g1)
        link("2026-12-19", g2)
        link("2026-12-23", g1)
        val wednesday = on("2026-12-16")

        edit(wednesday, draftOf(wednesday).copy(repeat = RepeatSchedule(RepeatRule.WEEKLY)))

        val byDate = goalsByDate()
        assertEquals("g1", byDate["2026-12-23"])
        assertTrue("2026-12-17" !in byDate && "2026-12-19" !in byDate, "the other days are gone: $byDate")
        assertEquals(1, summary(g1).linkedCount)
        assertEquals(0, summary(g2).linkedCount)
    }

    // R1 6: a completed linked later occurrence is adopted with its id, link and progress.

    @Test
    fun adoptedKeepsLink() = runTest {
        mwfSeries()
        val friday = link("2026-12-18", g1)
        assertIs<TaskUpdated>(tasks.completeTask(friday.id))

        edit(on("2026-12-14"), draftOf(on("2026-12-14")).copy(title = "Gym+"))

        val after = on("2026-12-18")
        assertEquals(friday.id, after.id)
        assertEquals(g1, after.goalId)
        assertTrue(after.isCompleted)
        assertEquals(1 to 1, summary().linkedCount to summary().completedCount)
    }

    // R1 7: a reopened stray row keeps its own goal when the new piece regenerates its date; other dates still carry.
    // Only that half is tested. The other half of the plan's case, a row deleted on the same date with another goal
    // whose link must not override the stray's, is unreachable through the public API: here no row is deleted on
    // 18 Dec. It is guarded in the code instead: adoptFromChain runs before generate, so the stray already holds the
    // date, and insertOrIgnore then returns -1, so no row is inserted and no goal is carried there.

    @Test
    fun strayKeepsOwnGoal() = runTest {
        mwfSeries()
        val friday = link("2026-12-18", g2)
        assertIs<TaskUpdated>(tasks.completeTask(friday.id))
        val monday = on("2026-12-14")
        edit(monday, draftOf(monday).copy(repeat = null, repeatEnd = RepeatEnd.Never)) // stop at 14 Dec
        assertIs<TaskUpdated>(tasks.reopenTask(friday.id)) // now a stray after its series' last date
        edit(on("2026-12-14"), draftOf(on("2026-12-14")).copy(repeat = mw), ChangeScope.THIS_OCCURRENCE) // restart Mon/Wed
        harness.prepare(today = "2026-12-07", through = "2026-12-27")
        link("2026-12-21", g1)

        edit(on("2026-12-16"), draftOf(on("2026-12-16")).copy(repeat = mwf)) // back to Mon/Wed/Fri

        val stray = on("2026-12-18")
        assertEquals(friday.id, stray.id, "the stray is adopted, not replaced")
        assertEquals(g2, stray.goalId)
        assertEquals(false, stray.isCompleted)
        assertEquals("g1", goalsByDate()["2026-12-21"], "another date still carries over")
    }

    // R1 8: the edited row moves onto a date whose deleted row had another goal.

    @Test
    fun editedRowKeepsOwn() = runTest {
        mwfSeries()
        val monday = link("2026-12-14", g2)
        link("2026-12-16", g1)
        link("2026-12-18", g1)

        val moved = edit(monday, draftOf(monday).copy(repeat = wf))

        assertEquals(monday.id, moved.id)
        assertEquals(date("2026-12-16"), moved.occurrence?.occurrenceDate, "the row moves to the first Wed/Fri slot")
        assertEquals(g2, moved.goalId)
        val byDate = goalsByDate()
        assertEquals("g2", byDate["2026-12-16"])
        assertEquals("g1", byDate["2026-12-18"])
        assertEquals(1, summary(g1).linkedCount, "the Wednesday link of the deleted row is removed")
    }

    // R1 9: a restart carries over the links of the pieces it clears.

    @Test
    fun restartCarries() = runTest {
        harness = at("2026-12-05T09:00:00Z")
        goal(g1)
        harness.createDaily("2026-12-05")
        harness.prepare("2026-12-05", "2026-12-20")
        val history = harness.taskOn("2026-12-08")
        assertIs<TaskUpdated>(tasks.completeTask(history.id))
        val sunday = harness.taskOn("2026-12-06")
        edit(sunday, draftOf(sunday).copy(repeat = RepeatSchedule(RepeatRule.WEEKLY))) // weekly Sundays from 6 Dec
        val linked = harness.taskOn("2026-12-13")
        assertIs<GoalLinkChanged>(goals.linkTask(g1, linked.id))

        val stopped = harness.taskOn("2026-12-08")
        edit(stopped, draftOf(stopped).copy(repeat = RepeatSchedule(RepeatRule.DAILY)), ChangeScope.THIS_OCCURRENCE)

        val after = harness.taskOn("2026-12-13")
        assertNotEquals(linked.id, after.id)
        assertEquals(g1, after.goalId)
        assertEquals(1, summary().linkedCount)
        assertNull(harness.taskOn("2026-12-12").goalId)
    }

    // R1 10: stop and delete-following remove the later links; the counts follow.

    @Test
    fun stopDropsLinks() = runTest {
        mwfSeries()
        link("2026-12-16", g1)
        link("2026-12-18", g1)
        assertEquals(2, summary().linkedCount)
        val monday = on("2026-12-14")

        edit(monday, draftOf(monday).copy(repeat = null, repeatEnd = RepeatEnd.Never))
        harness.prepare(today = "2026-12-07", through = "2026-12-27")

        assertEquals(0, summary().linkedCount)
        assertEquals(emptyMap(), goalsByDate().filterValues { it != null })
    }

    @Test
    fun deleteFollowingDrops() = runTest {
        mwfSeries()
        link("2026-12-18", g1)
        link("2026-12-21", g1)

        assertIs<TaskDeleted>(tasks.deleteTask(on("2026-12-16").id, ChangeScope.THIS_AND_FOLLOWING))
        harness.prepare(today = "2026-12-07", through = "2026-12-27")

        assertEquals(0, summary().linkedCount)
    }

    // R1 11: a "This occurrence" edit leaves the other occurrences' links alone.

    @Test
    fun thisOccurrenceOnly() = runTest {
        mwfSeries()
        val wednesday = link("2026-12-16", g1)
        val monday = on("2026-12-14")

        val edited = edit(monday, draftOf(monday).copy(title = "Gym once", goalId = g2), ChangeScope.THIS_OCCURRENCE)

        assertEquals(g2, edited.goalId)
        assertEquals(wednesday.id, on("2026-12-16").id)
        assertEquals(g1, on("2026-12-16").goalId)
        assertNull(on("2026-12-21").goalId, "the series and later rows get no goal")
        assertEquals(1 to 1, summary(g1).linkedCount to summary(g2).linkedCount)
    }

    // R1 12: a category delete with a replacement keeps the goal.

    @Test
    fun recategorizeKeepsGoal() = runTest {
        goal(g1)
        val task = harness.create(harness.draft(title = "Swim", categoryId = "fitness"))
        assertIs<GoalLinkChanged>(goals.linkTask(g1, task.id))

        CategoryRepository(harness.database, harness.clock).deleteCategoryAsShown(CategoryId("fitness"), CategoryId("random"))

        val after = checkNotNull(tasks.getTask(task.id))
        assertEquals(CategoryId("random"), after.categoryId)
        assertEquals(g1, after.goalId)
        assertEquals(1, summary().linkedCount)
    }

    // Verify list: completion and reopen, delete and unlink, a restart.

    @Test
    fun completeReopenCounts() = runTest {
        mwfSeries()
        val wednesday = link("2026-12-16", g1)
        link("2026-12-18", g1)

        assertIs<TaskUpdated>(tasks.completeTask(wednesday.id))
        assertEquals(2 to 1, summary().linkedCount to summary().completedCount)
        assertIs<TaskUpdated>(tasks.reopenTask(wednesday.id))
        assertEquals(2 to 0, summary().linkedCount to summary().completedCount)
    }

    @Test
    fun deleteAndUnlink() = runTest {
        mwfSeries()
        val wednesday = link("2026-12-16", g1)
        val friday = link("2026-12-18", g1)

        assertIs<TaskDeleted>(tasks.deleteTask(wednesday.id, ChangeScope.THIS_OCCURRENCE))
        assertEquals(1, summary().linkedCount)
        assertIs<GoalLinkChanged>(goals.unlinkTask(friday.id))
        assertEquals(0, summary().linkedCount)
        assertEquals(friday.id, on("2026-12-18").id, "unlinking keeps the row")
    }

    @Test
    fun linksSurviveRestart() = runTest {
        mwfSeries()
        link("2026-12-16", g1)
        harness.clock.advanceBy(1.minutes)
        edit(on("2026-12-14"), draftOf(on("2026-12-14")).copy(title = "Gym+"))

        harness.reopen()

        assertEquals(g1, on("2026-12-16").goalId)
        assertEquals(1, summary().linkedCount)
    }
}
