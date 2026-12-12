package app.dayflow.data

import app.dayflow.task.ChangeScope
import app.dayflow.task.ChecklistDraftItem
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.DeadlineChoice
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.Task
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskDeleted
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskUpdated
import app.dayflow.task.TasksMoved
import app.dayflow.testing.today
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Checklists in recurring series (AC-89, plan 003 sections 7 and 8): the series template and the four places a series
 * is created, what "This occurrence" and "This and following" do to it, that a split discards ticks made in advance,
 * and that no `task_checklist_items` row is ever left without its task.
 *
 * The fixture is a weekly Friday series from 4 Dec 2026 with the template Bread, Eggs, Milk; "today" is Sat 5 Dec.
 * Generated through 25 Dec, its rows are due 4, 11, 18 and 25 Dec.
 */
@RunWith(RobolectricTestRunner::class)
class TaskChecklistRecurrenceTest {

    private val harness = RepositoryHarness()
    private val repository get() = harness.repository
    private val template = listOf("Bread", "Eggs", "Milk")

    @AfterTest
    fun tearDown() {
        harness.close()
    }

    private suspend fun weeklyChecklist(due: String = "2026-12-04"): Task =
        harness.create(harness.draft(title = "Shopping", due = due, repeat = RepeatRule.WEEKLY).withChecklist(*template.toTypedArray()))

    private suspend fun generate(through: String = "2026-12-25") = harness.prepare("2026-12-05", through)

    private suspend fun rows(): List<Task> =
        harness.tasks("2026-11-30", "2027-03-01").filter { it.occurrence != null }.sortedBy { it.occurrence!!.occurrenceDate }

    private suspend fun rowOn(due: String): Task = rows().single { it.dueDate == date(due) }

    private suspend fun titlesOf(task: Task): List<String> = harness.database.rawItemTitles(task.id)

    private suspend fun templateOf(task: Task): List<String> =
        harness.database.rawSeriesChecklistItems().filter { it.seriesId == task.occurrence!!.seriesId.value }.sortedBy { it.position }.map { it.title }

    private suspend fun assertNoOrphans(stage: String) {
        assertEquals(emptyList(), harness.database.orphanedChecklistItems(), "$stage: no task_checklist_items without a task")
        val perTask = harness.database.rawChecklistItems().groupBy { it.taskId }
        val taskIds = harness.rawTasks().keys
        assertTrue(perTask.keys.all { it in taskIds }, "$stage: every item belongs to a stored task")
    }

    private suspend fun edit(row: Task, scope: ChangeScope, change: (TaskDraft) -> TaskDraft): Task =
        assertIs<TaskUpdated>(repository.editTask(row.id, change(harness.checklistDraftOf(row)), scope, harness.clock.today())).task

    // Creation point 1: a repeating create

    @Test
    fun aRepeatingChecklistCreateWritesTheSeriesTemplateWithItsOwnIdsAndSourceIds() = runTest {
        val draft = harness.draft(title = "Shopping", due = "2026-12-04", repeat = RepeatRule.WEEKLY).copy(
            contentMode = TaskContentMode.CHECKLIST,
            checklist = listOf(
                ChecklistDraftItem(ChecklistItemId.random(), " Bread ", "list-1", "item-1"),
                ChecklistDraftItem(ChecklistItemId.random(), "Eggs"),
            ),
        )

        val first = harness.create(draft)

        assertEquals(mapOf(first.occurrence!!.seriesId.value to "checklist"), harness.database.rawSeriesModes())
        val templateRows = harness.database.rawSeriesChecklistItems()
        assertEquals(listOf("Bread", "Eggs"), templateRows.map { it.title })
        assertEquals(listOf(0, 1), templateRows.map { it.position })
        assertEquals(listOf("list-1" to "item-1", null to null), templateRows.map { it.sourceListId to it.sourceItemId })
        assertEquals(listOf("Bread", "Eggs"), titlesOf(first), "the first row has its own items")
        val seriesItemIds = harness.database.rawRows("SELECT id FROM series_checklist_items").map { it[0] }
        assertTrue(seriesItemIds.intersect(harness.database.rawChecklistItems().map { it.id }.toSet()).isEmpty(), "template ids are never task item ids")
    }

    @Test
    fun everyGeneratedOccurrenceGetsItsOwnUncheckedCopyOfTheTemplate() = runTest {
        val first = weeklyChecklist()
        generate()

        val all = rows()
        assertEquals(listOf("2026-12-04", "2026-12-11", "2026-12-18", "2026-12-25"), all.map { it.dueDate.toString() })
        all.forEach {
            assertEquals(TaskContentMode.CHECKLIST, it.contentMode, "${it.dueDate}")
            assertEquals(template, titlesOf(it), "${it.dueDate}")
        }
        val items = harness.database.rawChecklistItems()
        assertEquals(12, items.size)
        assertEquals(12, items.map { it.id }.toSet().size, "no two rows share an item id")
        assertTrue(items.all { it.checkedAt == null && !it.checkedByCompletion }, "copies start unchecked")
        assertEquals(listOf(0, 1, 2), items.filter { it.taskId == all[2].id.value }.map { it.position })
        harness.weekTasks(first.weekStart!!).let { week -> assertTrue(week.all { it.checklistProgress?.total == 3 }) }
        assertNoOrphans("after generation")
    }

    @Test
    fun generatedCopiesKeepTheSourceIdsOfTheTemplate() = runTest {
        val draft = harness.draft(title = "Shopping", due = "2026-12-04", repeat = RepeatRule.WEEKLY).copy(
            contentMode = TaskContentMode.CHECKLIST,
            checklist = listOf(ChecklistDraftItem(ChecklistItemId.random(), "Bread", "list-1", "item-1")),
        )
        harness.create(draft)
        generate()

        val sources = harness.database.rawChecklistItems().map { it.sourceListId to it.sourceItemId }

        assertEquals(List(4) { "list-1" to "item-1" }, sources)
    }

    @Test
    fun generatingAgainAfterBrowsingOrARestartCreatesNoSecondRowAndNoExtraItems() = runTest {
        weeklyChecklist()
        generate()
        val before = harness.database.rawChecklistItems()

        generate()
        generate("2026-12-18")
        harness.reopen()
        generate()

        assertEquals(before, harness.database.rawChecklistItems(), "copies are made only for rows that were really inserted")
        assertEquals(4, rows().size)
        assertNoOrphans("after repeated generation")
    }

    @Test
    fun aTickOnOneOccurrenceChangesNeitherTheTemplateNorAnyOtherRow() = runTest {
        weeklyChecklist()
        generate()
        val second = rowOn("2026-12-11")
        val templateBefore = harness.database.rawSeriesChecklistItems()

        repository.setChecklistItemChecked(harness.checklist(second.id)[0].id, true)

        assertEquals(templateBefore, harness.database.rawSeriesChecklistItems())
        val ticked = harness.database.rawChecklistItems().filter { it.checkedAt != null }
        assertEquals(listOf(second.id.value), ticked.map { it.taskId }.distinct())
        assertEquals(1, ticked.size)
    }

    @Test
    fun aNotesSeriesIsUnchangedAndGeneratesNoItems() = runTest {
        harness.createWeekly("2026-12-04", notes = "Water the ficus")
        generate()

        assertEquals(emptyList(), harness.database.rawChecklistItems())
        assertEquals(emptyList(), harness.database.rawSeriesChecklistItems())
        assertTrue(rows().all { it.contentMode == TaskContentMode.NOTES && it.notes == "Water the ficus" })
        assertEquals(setOf("notes"), harness.database.rawSeriesModes().values.toSet())
    }

    // Creation point 2: adding a repeat to a task that never had a series

    @Test
    fun addingARepeatTakesTheTemplateFromTheDraftAndKeepsTicks() = runTest {
        val task = harness.create(harness.draft(title = "Shopping").withChecklist("Bread", "Eggs"))
        repository.setChecklistItemChecked(harness.checklist(task.id)[0].id, true)

        val draft = harness.checklistDraftOf(task).let {
            it.copy(
                dueDate = date("2026-12-09"),
                repeat = RepeatSchedule(RepeatRule.WEEKLY),
                checklist = listOf(it.checklist[0], it.checklist[1].copy(title = "Free-range eggs"), ChecklistDraftItem(ChecklistItemId.random(), "Milk")),
            )
        }
        val saved = assertIs<TaskUpdated>(repository.editTask(task.id, draft, today = harness.clock.today())).task
        harness.prepare("2026-12-05", "2026-12-23")

        assertEquals(listOf("Bread", "Free-range eggs", "Milk"), templateOf(saved), "the draft's structure, not the row's old items")
        assertEquals(listOf("Bread:x", "Free-range eggs:-", "Milk:-"), harness.checklist(saved.id).map { "${it.title}:${if (it.isChecked) "x" else "-"}" })
        val generated = rows().filter { it.id != saved.id }
        assertTrue(generated.isNotEmpty())
        generated.forEach {
            assertEquals(listOf("Bread", "Free-range eggs", "Milk"), titlesOf(it))
            assertTrue(harness.checklist(it.id).none { item -> item.isChecked })
        }
        assertNoOrphans("after adding a repeat")
    }

    @Test
    fun addingARepeatToANotesTaskCreatesANotesSeries() = runTest {
        val task = harness.create(harness.draft(title = "Plain", notes = "text"))

        val saved = assertIs<TaskUpdated>(
            repository.editTask(task.id, harness.draft(title = "Plain", notes = "text", due = "2026-12-09", repeat = RepeatRule.WEEKLY), today = harness.clock.today()),
        ).task

        assertEquals(mapOf(saved.occurrence!!.seriesId.value to "notes"), harness.database.rawSeriesModes())
        assertEquals(emptyList(), harness.database.rawSeriesChecklistItems())
    }

    // Creation point 3: restart

    @Test
    fun reEnablingARepeatTakesTheTemplateFromTheDraft() = runTest {
        weeklyChecklist()
        generate()
        val second = rowOn("2026-12-11")
        edit(second, ChangeScope.THIS_AND_FOLLOWING) { it.copy(repeat = null) } // stop here: the later rows go
        val stopped = checkNotNull(repository.getTask(second.id))
        assertNoOrphans("after the stop")
        val oldTemplate = templateOf(rowOn("2026-12-04"))

        // Edit the stopped row, then re-enable the repeat in the same save.
        val draft = harness.checklistDraftOf(stopped).let {
            it.copy(repeat = RepeatSchedule(RepeatRule.WEEKLY), checklist = listOf(it.checklist[0].copy(title = "Sourdough"), ChecklistDraftItem(ChecklistItemId.random(), "Coffee")))
        }
        val restarted = assertIs<TaskUpdated>(repository.editTask(stopped.id, draft, today = harness.clock.today())).task
        generate("2026-12-31")

        assertEquals(listOf("Sourdough", "Coffee"), templateOf(restarted), "the draft's structure")
        assertEquals(template, oldTemplate, "the stopped piece keeps its own template")
        rows().filter { it.dueDate!! > date("2026-12-11") }.forEach {
            assertEquals(listOf("Sourdough", "Coffee"), titlesOf(it), "${it.dueDate}")
        }
        assertEquals(template, titlesOf(rowOn("2026-12-04")), "history before the restart is unchanged")
        assertNoOrphans("after the restart")
    }

    // Creation point 4: split

    @Test
    fun aChecklistOnlySplitUpdatesTemplateAndLaterOccurrences() = runTest {
        weeklyChecklist()
        generate()
        val first = rowOn("2026-12-04")
        val second = rowOn("2026-12-11")
        repository.completeTask(first.id, OpenSubtaskChoice.COMPLETE_ALL)

        val saved = edit(second, ChangeScope.THIS_AND_FOLLOWING) {
            it.copy(checklist = it.checklist + ChecklistDraftItem(ChecklistItemId.random(), "Coffee"))
        }
        generate()

        val expected = template + "Coffee"
        assertEquals(expected, templateOf(saved), "the new piece's template")
        assertEquals(expected, titlesOf(saved))
        rows().filter { it.dueDate!! >= date("2026-12-11") }.forEach { assertEquals(expected, titlesOf(it), "${it.dueDate}") }
        assertEquals(template, titlesOf(rowOn("2026-12-04")), "the earlier completed row keeps its checklist")
        assertEquals(template, templateOf(rowOn("2026-12-04")), "and its piece keeps its template")
        assertEquals(4, rows().size, "one row per occurrence date")
        assertNoOrphans("after the checklist-only split")
    }

    @Test
    fun aSplitAfterADueDateOnlyChangeKeepsTheOldTemplate() = runTest {
        weeklyChecklist()
        generate()
        val second = rowOn("2026-12-11")
        // An individual change: only this row calls the item "Duck eggs"; the series template stays Bread, Eggs, Milk.
        val individual = edit(second, ChangeScope.THIS_OCCURRENCE) {
            it.copy(checklist = listOf(it.checklist[0], it.checklist[1].copy(title = "Duck eggs"), it.checklist[2]))
        }
        assertEquals(template, templateOf(individual))

        // Now change only the due date (Fri 11 Dec to Sat 12 Dec) for this and following.
        val moved = assertIs<TaskUpdated>(
            repository.editTask(
                individual.id,
                harness.checklistDraftOf(individual).copy(dueDate = date("2026-12-12")),
                ChangeScope.THIS_AND_FOLLOWING,
                harness.clock.today(),
            ),
        ).task
        harness.prepare("2026-12-05", "2027-01-02")

        assertEquals(listOf("Bread", "Duck eggs", "Milk"), titlesOf(moved), "the edited row keeps its own items")
        assertEquals(template, templateOf(moved), "the split piece copies the old piece's template")
        val later = rows().filter { it.dueDate!! > date("2026-12-12") }
        assertTrue(later.isNotEmpty())
        later.forEach { assertEquals(template, titlesOf(it), "${it.dueDate}: generated from the old template") }
        assertNoOrphans("after the due-date-only split")
    }

    @Test
    fun switchingTheSeriesToNotesStoresANotesTemplate() = runTest {
        weeklyChecklist()
        generate()
        val second = rowOn("2026-12-11")

        val saved = assertIs<TaskUpdated>(
            repository.editTask(
                second.id,
                harness.checklistDraftOf(second).copy(contentMode = TaskContentMode.NOTES, checklist = emptyList(), notes = "Just buy it"),
                ChangeScope.THIS_AND_FOLLOWING,
                harness.clock.today(),
            ),
        ).task
        generate()

        assertEquals(TaskContentMode.NOTES, saved.contentMode)
        assertEquals(emptyList(), templateOf(saved))
        rows().filter { it.dueDate!! >= date("2026-12-11") }.forEach {
            assertEquals(TaskContentMode.NOTES, it.contentMode, "${it.dueDate}")
            assertEquals("Just buy it", it.notes)
            assertEquals(emptyList(), titlesOf(it))
        }
        assertEquals(template, titlesOf(rowOn("2026-12-04")), "earlier occurrences are not touched")
        assertNoOrphans("after switching to notes")
    }

    @Test
    fun aThisOccurrenceEditChangesOnlyThatRowNotTheTemplate() = runTest {
        weeklyChecklist()
        generate("2026-12-18")
        val second = rowOn("2026-12-11")
        val templateBefore = harness.database.rawSeriesChecklistItems()

        edit(second, ChangeScope.THIS_OCCURRENCE) { it.copy(checklist = it.checklist.drop(1)) }
        generate("2027-01-08")

        assertEquals(listOf("Eggs", "Milk"), titlesOf(second))
        assertEquals(templateBefore, harness.database.rawSeriesChecklistItems(), "the template is unchanged")
        rows().filter { it.id != second.id }.forEach { assertEquals(template, titlesOf(it), "${it.dueDate}") }
        assertNoOrphans("after the individual edit")
    }

    @Test
    fun aSplitDiscardsFutureTicksAndReplacementsStartUnchecked() = runTest {
        weeklyChecklist()
        generate()
        val first = rowOn("2026-12-04")
        val third = rowOn("2026-12-18")
        val thirdItems = harness.checklist(third.id)
        repository.setChecklistItemChecked(thirdItems[0].id, true)
        repository.setChecklistItemChecked(thirdItems[1].id, true)
        val doneFuture = rowOn("2026-12-25")
        repository.completeTask(doneFuture.id, OpenSubtaskChoice.COMPLETE_ALL) // a completed later row is not deleted by a split
        assertEquals(2, harness.database.rawChecklistItems().count { it.taskId == third.id.value && it.checkedAt != null })

        val renamed = edit(first, ChangeScope.THIS_AND_FOLLOWING) {
            it.copy(checklist = listOf(it.checklist[0].copy(title = "Sourdough"), it.checklist[1], it.checklist[2]))
        }
        generate()

        assertNull(repository.getTask(third.id), "the unfinished future row was deleted with its progress")
        assertTrue(harness.database.rawChecklistItems().none { it.taskId == third.id.value }, "and its items")
        val replacement = rowOn("2026-12-18")
        assertNotEquals(third.id, replacement.id)
        assertEquals(listOf("Sourdough", "Eggs", "Milk"), titlesOf(replacement))
        assertTrue(harness.database.rawChecklistItems().filter { it.taskId == replacement.id.value }.none { it.checkedAt != null }, "starts unchecked")
        assertEquals(template, titlesOf(doneFuture), "the completed row kept its checklist")
        assertTrue(harness.checklist(doneFuture.id).all { it.isChecked }, "and its ticks")
        assertEquals("Sourdough", harness.checklist(renamed.id)[0].title)
        assertNoOrphans("after the split")
    }

    // Deletes and the orphan sweep

    @Test
    fun everyDeletePathLeavesNoOrphanItems() = runTest {
        weeklyChecklist()
        generate("2027-01-29")
        val perRow = template.size
        assertEquals(9 * perRow, harness.database.rawChecklistItems().size)

        assertEquals(TaskDeleted(rowOn("2026-12-11").id), repository.deleteTask(rowOn("2026-12-11").id, ChangeScope.THIS_OCCURRENCE))
        assertNoOrphans("delete this occurrence")
        assertEquals(8 * perRow, harness.database.rawChecklistItems().size)

        val stopAt = rowOn("2026-12-25")
        edit(stopAt, ChangeScope.THIS_AND_FOLLOWING) { it.copy(repeat = null) } // stop: later unfinished rows go
        assertNoOrphans("stop")
        // The stopped row stays as a one-off, so count every stored task, not only series rows.
        assertEquals(listOf("2026-12-04", "2026-12-18", "2026-12-25"), harness.dueDates("2026-11-30", "2027-03-01").map { it.toString() })
        assertEquals(3 * perRow, harness.database.rawChecklistItems().size)

        val deleteFrom = rowOn("2026-12-18")
        assertIs<TaskDeleted>(repository.deleteTask(deleteFrom.id, ChangeScope.THIS_AND_FOLLOWING))
        assertNoOrphans("delete this and following")
        val remaining = harness.tasks("2026-11-30", "2027-03-01")
        assertEquals(
            remaining.size * perRow,
            harness.database.rawChecklistItems().size,
            "every remaining row still has exactly its own items: ${remaining.map { it.dueDate }}",
        )
    }

    @Test
    fun deletingAStandaloneTaskAmongSeriesRowsKeepsEveryOtherRowsItems() = runTest {
        weeklyChecklist()
        generate()
        val single = harness.create(harness.draft(title = "One-off").withChecklist("X", "Y"))
        val before = harness.database.rawChecklistItems().filter { it.taskId != single.id.value }

        repository.deleteTask(single.id)

        assertEquals(before, harness.database.rawChecklistItems())
        assertNoOrphans("after deleting the one-off")
    }

    // A moved occurrence

    @Test
    fun aMovedOccurrenceKeepsItsItemsAndGenerationDoesNotCopyTheTemplateAgain() = runTest {
        weeklyChecklist()
        generate()
        val second = rowOn("2026-12-11")
        val moved = assertIs<TasksMoved>(
            repository.moveTasks(setOf(second.id), weekOf("2026-12-14"), mapOf(second.id to DeadlineChoice.SetTo(date("2026-12-15")))),
        ).moved.single()
        val before = harness.database.rawChecklistItems()

        generate("2026-12-25")
        harness.reopen()
        generate("2026-12-25")

        assertEquals(before, harness.database.rawChecklistItems(), "no row was inserted for 11 Dec, so no copy was made")
        assertEquals(template, titlesOf(moved))
        assertEquals(4, rows().size)
        assertNoOrphans("after moving an occurrence")
    }
}
