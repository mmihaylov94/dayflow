package app.dayflow.data

import app.dayflow.testing.TestCategories
import app.dayflow.lists.AlreadyScheduled
import app.dayflow.lists.ItemScheduled
import app.dayflow.lists.ItemsImported
import app.dayflow.lists.ListKind
import app.dayflow.task.Category
import app.dayflow.task.ChangeScope
import app.dayflow.task.RepeatEnd
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.Task
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.TaskUpdated
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Tasks read through [ListRepository] carry the repeat end [TaskRepository] gives the same occurrence (owner review
 * F001 F2, P-38 item 6): Never, an end date, a count with the slots left, and a counted chain split in two pieces.
 */
@RunWith(RobolectricTestRunner::class)
class ListRepeatEndTest {

    private val harness = ListHarness()
    private val today = date("2026-12-07") // a Monday

    @AfterTest
    fun tearDown() = harness.close()

    private val daily = RepeatSchedule(RepeatRule.DAILY)

    private fun draft(title: String, end: RepeatEnd, repeat: RepeatSchedule? = daily) = TaskDraft(
        title = title,
        categoryId = TestCategories.FITNESS.id,
        notes = null,
        weekStart = weekOf("2026-12-07"),
        dueDate = date("2026-12-07"),
        repeat = repeat,
        repeatEnd = end,
    )

    private suspend fun create(title: String, end: RepeatEnd): Task =
        assertIs<TaskCreated>(harness.tasks.createTask(draft(title, end), today, TaskId.random())).task

    private suspend fun candidates(): List<Task> = awaitMatching(harness.lists.observeImportCandidates()) { true }

    /** The fixture: Never, On 10 Dec, After 5, and After 10 split on 10 Dec with its count unchanged (two pieces). */
    private suspend fun fixture() {
        create("Open", RepeatEnd.Never)
        create("Dated", RepeatEnd.OnDate(date("2026-12-10")))
        create("Counted", RepeatEnd.AfterCount(5))
        create("Split", RepeatEnd.AfterCount(10))
        harness.tasks.prepareOccurrences(today, date("2026-12-20"))
        val thursday = candidates().single { it.title == "Split" && it.occurrence?.occurrenceDate == date("2026-12-10") }
        assertEquals(RepeatEnd.AfterCount(7), thursday.occurrence?.end)
        assertIs<TaskUpdated>(
            harness.tasks.editTask(
                thursday.id,
                draft("Split later", RepeatEnd.AfterCount(7)).copy(dueDate = date("2026-12-10")),
                ChangeScope.THIS_AND_FOLLOWING,
                today,
            ),
        )
        harness.tasks.prepareOccurrences(today, date("2026-12-20"))
    }

    @Test
    fun candidatesMatchTaskReads() = runTest {
        fixture()

        val read = candidates()

        read.forEach { candidate -> assertEquals(harness.tasks.getTask(candidate.id), candidate, "candidate ${candidate.title}") }
        fun ends(title: String) = read.filter { it.title == title }.sortedBy { it.occurrence?.occurrenceDate }.map { it.occurrence?.end }
        assertTrue(ends("Open").all { it == RepeatEnd.Never })
        assertEquals(List(4) { RepeatEnd.OnDate(date("2026-12-10")) }, ends("Dated"))
        assertEquals((5 downTo 1).map { RepeatEnd.AfterCount(it) }, ends("Counted"))
        assertEquals((10 downTo 8).map { RepeatEnd.AfterCount(it) }, ends("Split"), "the first piece counts through the second")
        assertEquals((7 downTo 1).map { RepeatEnd.AfterCount(it) }, ends("Split later"))
        assertEquals(setOf(date("2026-12-16")), read.filter { it.title.startsWith("Split") }.map { it.occurrence?.endDate }.toSet())
    }

    @Test
    fun alreadyScheduledHasTheEnd() = runTest {
        val (_, items) = harness.listWith(ListKind.LIST, "Stretch", name = "Habits")
        val scheduled = assertIs<ItemScheduled>(harness.lists.scheduleItem(items.single().id, TestCategories.FITNESS.id, weekOf("2026-12-07"))).task
        val repeated = assertIs<TaskUpdated>(
            harness.tasks.editTask(
                scheduled.id,
                draft("Stretch", RepeatEnd.AfterCount(3)).copy(dueDate = null),
                ChangeScope.THIS_OCCURRENCE,
                today,
            ),
        ).task
        assertEquals(RepeatEnd.AfterCount(3), repeated.occurrence?.end)

        val again = assertIs<AlreadyScheduled>(harness.lists.scheduleItem(items.single().id, TestCategories.RANDOM.id, weekOf("2026-12-14")))

        assertEquals(harness.tasks.getTask(scheduled.id), again.task)
        assertEquals(RepeatEnd.AfterCount(3), again.task.occurrence?.end)
    }

    @Test
    fun importTakesCountedTasks() = runTest {
        fixture()
        val (list, _) = harness.listWith(ListKind.CHECKLIST, "Open", name = "Routine")
        val ids = candidates().filter { it.occurrence?.end is RepeatEnd.AfterCount }.map { it.id }.toSet()

        val imported = assertIs<ItemsImported>(harness.lists.addFromTasks(list.id, ids + candidates().first { it.title == "Open" }.id))

        assertEquals("Open", harness.titles(list.id).first())
        assertEquals(listOf("Counted", "Split", "Split later"), harness.titles(list.id).drop(1).sorted(), "one item per title")
        assertEquals(1, imported.skippedAlreadyOnList)
    }
}
