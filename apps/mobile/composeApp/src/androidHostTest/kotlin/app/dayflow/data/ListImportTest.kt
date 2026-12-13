package app.dayflow.data

import app.dayflow.testing.TestCategories
import app.dayflow.lists.ItemScheduled
import app.dayflow.lists.ItemsImported
import app.dayflow.lists.ListId
import app.dayflow.lists.ListKind
import app.dayflow.lists.ListNotFound
import app.dayflow.task.Category
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.Task
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.TaskUpdated
import app.dayflow.task.WeekStart
import app.dayflow.testing.today
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Adding task titles to a list (AC-71, AC-60): every task is a candidate, titles are copied once, and the original
 * tasks keep every field.
 *
 * The task fixture, created one minute apart so the candidate order is by creation time:
 * Inbox: "Inbox open", "Inbox done" (completed). Week of 14 Dec: "Dec 14 task". Week of 7 Dec: "Dec 7 open A",
 * "Dec 7 done" (completed), "Dec 7 open B". Week of 30 Nov: "Nov 30 task".
 */
@RunWith(RobolectricTestRunner::class)
class ListImportTest {

    private val harness = ListHarness()
    private val clock = harness.clock
    private val lists get() = harness.lists
    private val tasks get() = harness.tasks
    private val dec14 = weekOf("2026-12-14")
    private val dec7 = weekOf("2026-12-07")
    private val nov30 = weekOf("2026-11-30")

    @AfterTest
    fun tearDown() {
        harness.close()
    }

    private suspend fun task(title: String, week: WeekStart?, done: Boolean = false): Task {
        val created = harness.task(title, week)
        clock.advanceBy(1.minutes)
        if (!done) return created
        val completed = assertIs<TaskUpdated>(tasks.completeTask(created.id)).task
        clock.advanceBy(1.minutes)
        return completed
    }

    private class Fixture(
        val inboxOpen: Task,
        val inboxDone: Task,
        val dec14Task: Task,
        val dec7OpenA: Task,
        val dec7Done: Task,
        val dec7OpenB: Task,
        val nov30Task: Task,
    ) {
        val all: List<Task> get() = listOf(inboxOpen, inboxDone, dec14Task, dec7OpenA, dec7Done, dec7OpenB, nov30Task)
        val ids: Set<TaskId> get() = all.map { it.id }.toSet()
    }

    private suspend fun fixture() = Fixture(
        inboxOpen = task("Inbox open", null),
        inboxDone = task("Inbox done", null, done = true),
        dec14Task = task("Dec 14 task", dec14),
        dec7OpenA = task("Dec 7 open A", dec7),
        dec7Done = task("Dec 7 done", dec7, done = true),
        dec7OpenB = task("Dec 7 open B", dec7),
        nov30Task = task("Nov 30 task", nov30),
    )

    private suspend fun candidates(): List<Task> = awaitMatching(lists.observeImportCandidates()) { true }

    private suspend fun import(listId: ListId, ids: Set<TaskId>): ItemsImported = assertIs<ItemsImported>(lists.addFromTasks(listId, ids))

    // The candidate list

    @Test
    fun everyTaskIsACandidateUnfinishedOrCompletedInTheInboxAndEveryWeek() = runTest {
        val f = fixture()

        assertEquals(f.ids, candidates().map { it.id }.toSet())
        assertEquals(7, candidates().size)
        assertTrue(candidates().any { it.isCompleted } && candidates().any { !it.isCompleted })
        assertTrue(candidates().any { it.weekStart == null } && candidates().any { it.weekStart != null })
    }

    @Test
    fun candidatesAreGroupedInboxFirstThenWeeksNewestFirstUnfinishedBeforeCompleted() = runTest {
        fixture()

        assertEquals(
            listOf("Inbox open", "Inbox done", "Dec 14 task", "Dec 7 open A", "Dec 7 open B", "Dec 7 done", "Nov 30 task"),
            candidates().map { it.title },
        )
    }

    @Test
    fun candidatesFollowTaskChangesWithoutResubscribing() = runTest {
        val f = fixture()
        val recorder = FlowRecorder(this, lists.observeImportCandidates())
        try {
            assertEquals(7, recorder.awaitMatching { true }.size)
            val added = harness.task("Fresh", dec14)
            assertEquals(8, recorder.awaitMatching { it.size == 8 }.size)
            tasks.completeTask(f.dec7OpenA.id)
            val reordered = recorder.awaitMatching { list ->
                val titles = list.map { it.title }
                titles.indexOf("Dec 7 open A") > titles.indexOf("Dec 7 open B")
            }
            assertEquals(
                listOf("Dec 7 open B", "Dec 7 open A", "Dec 7 done"),
                reordered.map { it.title }.filter { it.startsWith("Dec 7") },
                "the completed one moves behind the unfinished one in its week",
            )
            tasks.deleteTask(added.id)
            assertEquals(7, recorder.awaitMatching { it.size == 7 }.size)
        } finally {
            recorder.cancel()
        }
    }

    // AC-71: adding titles

    @Test
    fun selectedTitlesAreAppendedInCandidateOrderAsPlainUnlinkedItems() = runTest {
        val f = fixture()
        val (list, existing) = harness.listWith(ListKind.LIST, "Old idea", name = "Ideas")

        val result = import(list.id, setOf(f.nov30Task.id, f.dec7Done.id, f.inboxOpen.id, f.dec14Task.id))

        assertEquals(listOf("Inbox open", "Dec 14 task", "Dec 7 done", "Nov 30 task"), result.added.map { it.title })
        assertEquals(0, result.skippedAlreadyOnList)
        assertEquals(0, result.skippedRepeatedInSelection)
        assertEquals(emptySet(), result.missing)
        assertCountsAddUp(4, result)
        assertEquals(listOf(1, 2, 3, 4), result.added.map { it.position })
        assertEquals(
            listOf("Old idea", "Inbox open", "Dec 14 task", "Dec 7 done", "Nov 30 task"),
            harness.titles(list.id),
            "appended after the existing items",
        )
        assertEquals(existing.single(), harness.items(list.id).first(), "the existing item is untouched")
        assertTrue(harness.items(list.id).all { it.link == null && !it.isChecked })
        assertEquals(
            0,
            harness.database.rawRows("SELECT COUNT(*) FROM list_items WHERE linked_task_id IS NOT NULL OR checked_at IS NOT NULL").single().single()!!.toInt(),
        )
    }

    @Test
    fun completedTasksAreImportedLikeUnfinishedOnes() = runTest {
        val f = fixture()
        val (list, _) = harness.listWith(ListKind.CHECKLIST, name = "Packing")

        val result = import(list.id, setOf(f.inboxDone.id, f.dec7Done.id))

        assertEquals(listOf("Inbox done", "Dec 7 done"), result.added.map { it.title })
    }

    /** The counts count selected tasks (AC-103): every selected task is exactly one of added, skipped or missing. */
    private fun assertCountsAddUp(selected: Int, result: ItemsImported) {
        assertEquals(
            selected,
            result.added.size + result.skippedAlreadyOnList + result.skippedRepeatedInSelection + result.missing.size,
            "added + already on the list + repeated in the selection + missing must equal the selected tasks: $result",
        )
    }

    @Test
    fun identicalTitlesInOneSelectionCollapseToOneItemAndTheRepeatIsCounted() = runTest {
        val open = task("Bread", dec7)
        val done = task("Bread", nov30, done = true)
        val other = task("Eggs", dec7)
        val (list, _) = harness.listWith(ListKind.CHECKLIST, name = "Shop")

        val result = import(list.id, setOf(open.id, done.id, other.id))

        assertEquals(listOf("Bread", "Eggs"), result.added.map { it.title })
        assertEquals(0, result.skippedAlreadyOnList, "a collapse within the selection is not 'already on the list'")
        assertEquals(1, result.skippedRepeatedInSelection)
        assertCountsAddUp(3, result)
        assertEquals(listOf("Bread", "Eggs"), harness.titles(list.id))
    }

    @Test
    fun titlesAlreadyOnTheListAreSkippedAndCountedPerSelectedTask() = runTest {
        val bread = task("Bread", dec7)
        val breadAgain = task("Bread", dec14, done = true)
        val eggs = task("Eggs", dec7)
        val milk = task("Milk", dec7)
        val (list, _) = harness.listWith(ListKind.CHECKLIST, "Bread", "Eggs", name = "Shop")

        val result = import(list.id, setOf(bread.id, breadAgain.id, eggs.id, milk.id))

        assertEquals(listOf("Milk"), result.added.map { it.title })
        assertEquals(3, result.skippedAlreadyOnList, "both Bread tasks and Eggs match an item that was on the list")
        assertEquals(0, result.skippedRepeatedInSelection, "already-on-list takes precedence over repeated-in-selection")
        assertCountsAddUp(4, result)
        assertEquals(listOf("Bread", "Eggs", "Milk"), harness.titles(list.id))
    }

    @Test
    fun theWorkedExampleCountsOneAlreadyOneRepeatedAndOneMissing() = runTest {
        // Plan 003 section 10: Bread on the list; selecting Bread, Eggs, Eggs, Milk and a task that was deleted.
        val bread = task("Bread", dec7)
        val eggs = task("Eggs", dec7)
        val eggsAgain = task("Eggs", dec14)
        val milk = task("Milk", dec7)
        val deleted = task("Cheese", dec7)
        tasks.deleteTask(deleted.id)
        val (list, _) = harness.listWith(ListKind.CHECKLIST, "Bread", name = "Shop")

        val result = import(list.id, setOf(bread.id, eggs.id, eggsAgain.id, milk.id, deleted.id))

        assertEquals(listOf("Eggs", "Milk"), result.added.map { it.title })
        assertEquals(1, result.skippedAlreadyOnList)
        assertEquals(1, result.skippedRepeatedInSelection)
        assertEquals(setOf(deleted.id), result.missing)
        assertCountsAddUp(5, result)
        assertEquals(listOf("Bread", "Eggs", "Milk"), harness.titles(list.id))
    }

    @Test
    fun twoSelectedTasksWithATitleAlreadyOnTheListAreBothAlreadyOnTheListAndNoneIsRepeated() = runTest {
        val first = task("Eggs", dec7)
        val second = task("Eggs", dec14)
        val (list, _) = harness.listWith(ListKind.CHECKLIST, "Eggs", name = "Shop")

        val result = import(list.id, setOf(first.id, second.id))

        assertEquals(emptyList(), result.added)
        assertEquals(2, result.skippedAlreadyOnList)
        assertEquals(0, result.skippedRepeatedInSelection)
        assertCountsAddUp(2, result)
    }

    @Test
    fun importingTheSameTasksAgainAddsNothingAndReportsThemAllAlreadyOnTheList() = runTest {
        val f = fixture()
        val (list, _) = harness.listWith(ListKind.LIST, name = "Ideas")
        import(list.id, f.ids)
        val after = harness.items(list.id)

        val again = import(list.id, f.ids)

        assertEquals(emptyList(), again.added)
        assertEquals(7, again.skippedAlreadyOnList)
        assertEquals(0, again.skippedRepeatedInSelection)
        assertCountsAddUp(7, again)
        assertEquals(after, harness.items(list.id))
    }

    @Test
    fun titleMatchingIsExactAndCaseSensitiveAfterTrimming() = runTest {
        // [AD] default recorded in the plan: "Bread" and "bread" are two items.
        val upper = task("Bread", dec7)
        val lower = task("bread", dec7)
        val (list, _) = harness.listWith(ListKind.LIST, name = "Ideas")

        val result = import(list.id, setOf(upper.id, lower.id))

        assertEquals(setOf("Bread", "bread"), result.added.map { it.title }.toSet())
        assertEquals(0, result.skippedAlreadyOnList)
    }

    @Test
    fun missingTaskIdsAreReportedAndTheRestIsStillImported() = runTest {
        val f = fixture()
        val ghost = TaskId("00000000-0000-4000-8000-0000000000ee")
        val (list, _) = harness.listWith(ListKind.LIST, name = "Ideas")

        val result = import(list.id, setOf(f.inboxOpen.id, ghost))

        assertEquals(listOf("Inbox open"), result.added.map { it.title })
        assertEquals(setOf(ghost), result.missing)
        assertCountsAddUp(2, result)
    }

    @Test
    fun anEmptySelectionWritesNothing() = runTest {
        fixture()
        val (list, _) = harness.listWith(ListKind.LIST, "Idea", name = "Ideas")

        harness.assertNothingWritten("empty import") {
            assertEquals(ItemsImported(added = emptyList(), skippedAlreadyOnList = 0, skippedRepeatedInSelection = 0, missing = emptySet()), lists.addFromTasks(list.id, emptySet()))
        }
    }

    @Test
    fun anUnknownListIsNotFoundAndNothingIsWritten() = runTest {
        val f = fixture()
        val missing = ListId("11111111-0000-4000-8000-0000000000f0")

        harness.assertNothingWritten("import into a missing list") {
            assertEquals(ListNotFound(missing), lists.addFromTasks(missing, f.ids))
        }
    }

    @Test
    fun theImportIsOneTransactionSoAFailureLeavesTheListUntouched() = runTest {
        val f = fixture()
        val (list, _) = harness.listWith(ListKind.LIST, "Existing", name = "Ideas")
        // Every generated id is the same, so the second inserted item collides with the first mid-import.
        harness.idFactory = { "44444444-0000-4000-8000-000000000001" }

        harness.assertNothingWritten("failed import") {
            assertFailsWith<Exception> { lists.addFromTasks(list.id, setOf(f.inboxOpen.id, f.dec14Task.id, f.nov30Task.id)) }
        }
        assertEquals(listOf("Existing"), harness.titles(list.id))
    }

    @Test
    fun importedItemsAreOrdinaryItemsThatCanBeCheckedAndScheduled() = runTest {
        val f = fixture()
        val (list, _) = harness.listWith(ListKind.LIST, name = "Ideas")
        val added = import(list.id, setOf(f.nov30Task.id, f.inboxOpen.id)).added

        lists.setItemChecked(added[0].id, true)
        val scheduled = assertIs<ItemScheduled>(lists.scheduleItem(added[1].id, TestCategories.RANDOM.id, dec14))

        assertEquals(listOf("Inbox open", "Nov 30 task"), added.map { it.title })
        assertEquals("Nov 30 task", scheduled.task.title)
        assertEquals(dec14, scheduled.task.weekStart)
        assertTrue(harness.items(list.id)[0].isChecked)
        assertTrue(scheduled.task.id !in f.ids, "scheduling creates a new task and does not reuse the source task")
        assertEquals(8, harness.database.count("tasks"))
    }

    @Test
    fun editingASourceTaskAfterwardsDoesNotChangeTheCopiedTitle() = runTest {
        val f = fixture()
        val (list, _) = harness.listWith(ListKind.LIST, name = "Ideas")
        import(list.id, setOf(f.dec14Task.id))

        tasks.editTask(f.dec14Task.id, draftOf(f.dec14Task).copy(title = "Renamed"), today = clock.today())
        tasks.deleteTask(f.dec14Task.id)

        assertEquals(listOf("Dec 14 task"), harness.titles(list.id))
    }

    // AC-71 and AC-60: the originals are not touched

    @Test
    fun everyOriginalTaskKeepsEveryFieldIncludingSeriesReminderAndCompletionHistory() = runTest {
        val f = fixture()
        // A weekly series with a reminder template, generated ahead, a reopened task and an Inbox task with a deadline and reminder.
        val series = assertIs<TaskCreated>(
            tasks.createTask(
                TaskDraft("Water plants", TestCategories.RANDOM.id, "Ficus", dec7, date("2026-12-09"), RepeatSchedule(RepeatRule.WEEKLY), at("2026-12-08T18:30")),
                clock.today(),
                TaskId.random(),
            ),
        ).task
        clock.advanceBy(1.minutes)
        tasks.prepareOccurrences(date("2026-12-07"), date("2026-12-31"))
        val inbox = harness.task("Call the bank", week = null, due = "2026-12-20")
        tasks.editTask(inbox.id, draftOf(inbox).copy(reminderAt = at("2026-12-19T09:00")), today = clock.today())
        tasks.completeTask(f.dec7OpenB.id)
        clock.advanceBy(1.minutes)
        tasks.reopenTask(f.dec7OpenB.id)
        clock.advanceBy(1.minutes)

        val everyId = candidates().map { it.id }.toSet()
        val tasksBefore = harness.database.rawTaskTables()
        val reminderBefore = tasks.reminderCandidates().map { it.id to it.reminderAt }
        val templateBefore = tasks.hasActiveReminderTemplate(date("2026-12-07"))
        val reopenedBefore = harness.database.rawRows("SELECT id, reopened_at FROM tasks ORDER BY id")
        val (list, _) = harness.listWith(ListKind.LIST, "Existing", name = "Ideas")
        assertTrue(everyId.size > 10, "the fixture includes the generated occurrences")

        val result = import(list.id, everyId)
        import(list.id, everyId)

        assertTrue(result.added.isNotEmpty())
        assertEquals(tasksBefore, harness.database.rawTaskTables(), "every task and series row, every column, including updated_at")
        assertEquals(reminderBefore, tasks.reminderCandidates().map { it.id to it.reminderAt }, "the scheduled reminders are unchanged")
        assertEquals(templateBefore, tasks.hasActiveReminderTemplate(date("2026-12-07")))
        assertEquals(reopenedBefore, harness.database.rawRows("SELECT id, reopened_at FROM tasks ORDER BY id"))
        assertEquals(series, tasks.getTask(series.id))
        assertEquals(everyId, candidates().map { it.id }.toSet(), "no task was deleted or added")
        assertEquals(0, harness.database.rawRows("SELECT COUNT(*) FROM list_items WHERE linked_task_id IS NOT NULL").single().single()!!.toInt())
    }

    @Test
    fun importingChangesNoPlannerListOrCount() = runTest {
        val f = fixture()
        val inboxBefore = awaitMatching(tasks.observeInbox()) { true }
        val completedBefore = awaitMatching(tasks.observeCompleted()) { true }
        val weekBefore = awaitMatching(tasks.observeWeek(dec7)) { true }
        val unfinishedBefore = awaitMatching(tasks.observeUnfinishedBefore(dec14)) { true }
        val (list, _) = harness.listWith(ListKind.LIST, name = "Ideas")

        import(list.id, f.ids)

        assertEquals(inboxBefore, awaitMatching(tasks.observeInbox()) { true })
        assertEquals(completedBefore, awaitMatching(tasks.observeCompleted()) { true })
        assertEquals(weekBefore, awaitMatching(tasks.observeWeek(dec7)) { true })
        assertEquals(unfinishedBefore, awaitMatching(tasks.observeUnfinishedBefore(dec14)) { true })
        assertFalse(harness.items(list.id).isEmpty())
        assertNull(harness.items(list.id).firstOrNull { it.link != null })
    }
}
