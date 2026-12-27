package app.dayflow.data

import app.dayflow.testing.TestCategories
import app.dayflow.lists.AlreadyScheduled
import app.dayflow.lists.ItemDeleted
import app.dayflow.lists.ItemNeedsSubtaskChoice
import app.dayflow.lists.ItemNotFound
import app.dayflow.lists.ItemScheduled
import app.dayflow.lists.ItemUnchanged
import app.dayflow.lists.ItemUpdated
import app.dayflow.lists.LinkedTask
import app.dayflow.lists.ListId
import app.dayflow.lists.ListItemId
import app.dayflow.lists.ListKind
import app.dayflow.task.Category
import app.dayflow.task.ChangeScope
import app.dayflow.task.ChecklistDraftItem
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskDeleted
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
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Items linked to tasks (AC-62 to AC-65, AC-60, AC-77): scheduling creates exactly one plain task, scheduling again
 * returns the existing one, completion shows both ways, and deleting either side leaves the other intact.
 */
@RunWith(RobolectricTestRunner::class)
class ListLinkedTaskTest {

    private val harness = ListHarness()
    private val clock = harness.clock
    private val lists get() = harness.lists
    private val tasks get() = harness.tasks
    private val currentWeek = weekOf("2026-12-07")
    private val nextWeek = weekOf("2026-12-14")

    @AfterTest
    fun tearDown() {
        harness.close()
    }

    private suspend fun features() = harness.listWith(ListKind.LIST, "Write roadmap", "Other idea", name = "Dayflow features")

    private suspend fun schedule(id: ListItemId, category: Category = TestCategories.WORK_TASKS, week: WeekStart = nextWeek): ItemScheduled =
        assertIs<ItemScheduled>(lists.scheduleItem(id, category.id, week))

    private suspend fun itemOf(listId: ListId, id: ListItemId) = harness.items(listId).single { it.id == id }

    // AC-62: scheduling

    @Test
    fun schedulingCreatesExactlyOneTaskWithOnlyTheTitleCategoryAndWeek() = runTest {
        val (list, items) = features()

        val scheduled = schedule(items[0].id)

        val task = scheduled.task
        assertEquals("Write roadmap", task.title)
        assertEquals(TestCategories.WORK_TASKS.id, task.categoryId)
        assertEquals(nextWeek, task.weekStart)
        assertNull(task.notes)
        assertNull(task.dueDate)
        assertNull(task.occurrence)
        assertNull(task.reminderAt)
        assertNull(task.completedAt)
        assertNull(task.reopenedAt)
        assertEquals(clock.now, task.createdAt)
        assertEquals(task, tasks.getTask(task.id), "the returned task is the stored one")
        assertEquals(1, harness.database.count("tasks"))
        assertEquals(listOf(task), awaitMatching(tasks.observeWeek(nextWeek)) { true }, "the count for that week goes up by one")
        assertEquals(emptyList(), awaitMatching(tasks.observeWeek(currentWeek)) { true })
        assertEquals(emptyList(), awaitMatching(tasks.observeInbox()) { true })
        assertEquals(LinkedTask(task.id, nextWeek, null), scheduled.item.link)
        assertEquals(scheduled.item, itemOf(list.id, items[0].id))
    }

    @Test
    fun theOtherIdeaStaysListOnly() = runTest {
        val (list, items) = features()

        schedule(items[0].id)

        val other = itemOf(list.id, items[1].id)
        assertNull(other.link)
        assertFalse(other.isChecked)
        assertEquals(1, harness.database.count("tasks"), "exactly one planner task exists")
    }

    @Test
    fun aScheduledTaskIsTheSameRowAsOneCreatedByThePlanner() = runTest {
        val (_, items) = features()
        val scheduled = schedule(items[0].id)

        val plain = assertIs<TaskCreated>(
            tasks.createTask(TaskDraft("Write roadmap", TestCategories.WORK_TASKS.id, null, nextWeek), clock.today(), TaskId.random()),
        ).task

        assertEquals(plain.copy(id = scheduled.task.id), scheduled.task)
    }

    @Test
    fun schedulingTakesTheCategoryAndWeekItIsGiven() = runTest {
        val (_, items) = features()

        val task = schedule(items[1].id, TestCategories.SHOPPING, currentWeek).task

        assertEquals(TestCategories.SHOPPING.id, task.categoryId)
        assertEquals(currentWeek, task.weekStart)
    }

    @Test
    fun theItemKeepsItsTitleWhenTheTaskIsEditedOrMoved() = runTest {
        val (list, items) = features()
        val task = schedule(items[0].id).task

        tasks.editTask(task.id, draftOf(task).copy(title = "Write the v2 roadmap", notes = "with owners"), today = clock.today())
        tasks.moveTasks(setOf(task.id), currentWeek)

        val item = itemOf(list.id, items[0].id)
        assertEquals("Write roadmap", item.title)
        assertEquals(currentWeek, item.link?.weekStart, "the item shows the task's current week")
        tasks.moveTasks(setOf(task.id), null)
        assertNull(itemOf(list.id, items[0].id).link?.weekStart, "moved to the Inbox")
        assertEquals(task.id, itemOf(list.id, items[0].id).link?.taskId)
    }

    @Test
    fun onlyAListSchedulesItsItemsAndNothingIsWrittenOtherwise() = runTest {
        listOf(ListKind.CHECKLIST).forEach { kind ->
            val (_, items) = harness.listWith(kind, "Bread", name = kind.id)
            harness.assertNothingWritten("schedule in a ${kind.id}") {
                assertFailsWith<IllegalArgumentException> { lists.scheduleItem(items.single().id, TestCategories.RANDOM.id, nextWeek) }
            }
        }
    }

    @Test
    fun schedulingAMissingItemIsNotFoundAndWritesNothing() = runTest {
        val missing = ListItemId("11111111-0000-4000-8000-0000000000f1")

        harness.assertNothingWritten("schedule a missing item") {
            assertEquals(ItemNotFound(missing), lists.scheduleItem(missing, TestCategories.RANDOM.id, nextWeek))
        }
    }

    @Test
    fun theLinkSurvivesARestart() = runTest {
        val (list, items) = features()
        val scheduled = schedule(items[0].id)

        harness.reopen()

        assertEquals(scheduled.item, itemOf(list.id, items[0].id))
        assertEquals(scheduled.task, harness.tasks.getTask(scheduled.task.id))
    }

    // AC-63: duplicate scheduling

    @Test
    fun schedulingALinkedItemAgainReturnsTheExistingTaskAndWritesNothing() = runTest {
        val (_, items) = features()
        val first = schedule(items[0].id)
        clock.advanceBy(5.minutes)

        harness.assertNothingWritten("second schedule") {
            val second = assertIs<AlreadyScheduled>(lists.scheduleItem(items[0].id, TestCategories.FITNESS.id, currentWeek))
            assertEquals(first.task, second.task, "the first task, not one in the new category or week")
            assertEquals(first.item, second.item)
        }
        assertEquals(1, harness.database.count("tasks"))
    }

    @Test
    fun repeatedConfirmsNeverCreateASecondTask() = runTest {
        val (_, items) = features()
        val first = schedule(items[0].id)

        repeat(5) {
            assertEquals(first.task.id, assertIs<AlreadyScheduled>(lists.scheduleItem(items[0].id, TestCategories.RANDOM.id, nextWeek)).task.id)
        }

        assertEquals(1, harness.database.count("tasks"))
    }

    @Test
    fun concurrentSchedulingCreatesOneTaskAndEveryOtherCallGetsIt() = runTest {
        val (list, items) = features()
        val categories = TestCategories.all

        val results = List(8) { index ->
            async(Dispatchers.Default) {
                lists.scheduleItem(items[0].id, categories[index % categories.size].id, if (index % 2 == 0) nextWeek else currentWeek)
            }
        }.awaitAll()

        val scheduled = results.filterIsInstance<ItemScheduled>()
        val already = results.filterIsInstance<AlreadyScheduled>()
        assertEquals(1, scheduled.size, "exactly one call created the task")
        assertEquals(7, already.size)
        assertTrue(already.all { it.task == scheduled.single().task }, "every other call returned that task")
        assertEquals(1, harness.database.count("tasks"))
        assertEquals(scheduled.single().task, tasks.getTask(scheduled.single().task.id))
        assertEquals(scheduled.single().task.id, itemOf(list.id, items[0].id).link?.taskId)
    }

    @Test
    fun schedulingAgainAfterARestartStillFindsTheTask() = runTest {
        val (_, items) = features()
        val first = schedule(items[0].id)
        harness.reopen()

        assertEquals(first.task, assertIs<AlreadyScheduled>(harness.lists.scheduleItem(items[0].id, TestCategories.RANDOM.id, currentWeek)).task)
        assertEquals(1, harness.database.count("tasks"))
    }

    @Test
    fun schedulingACheckedItemWorksAndClearsItsCheck() = runTest {
        val (list, items) = features()
        lists.setItemChecked(items[0].id, true)
        assertTrue(itemOf(list.id, items[0].id).isChecked)

        val scheduled = schedule(items[0].id)

        assertFalse(scheduled.item.isChecked, "the item leaves Done and shows its linked week")
        assertNull(scheduled.item.checkedAt)
        assertNull(scheduled.task.completedAt, "scheduling does not complete the task")
        assertEquals(
            listOf(listOf<String?>(null, scheduled.task.id.value)),
            harness.database.rawRows("SELECT checked_at, linked_task_id FROM list_items WHERE id = '${items[0].id.value}'"),
        )
    }

    // AC-64: completion both ways

    @Test
    fun completingTheTaskShowsTheItemCheckedAndReopeningShowsItUnchecked() = runTest {
        val (list, items) = features()
        val task = schedule(items[0].id).task
        clock.advanceBy(10.minutes)

        val done = assertIs<TaskUpdated>(tasks.completeTask(task.id)).task
        val checked = itemOf(list.id, items[0].id)
        assertTrue(checked.isChecked)
        assertEquals(done.completedAt, checked.link?.completedAt)

        clock.advanceBy(10.minutes)
        assertIs<TaskUpdated>(tasks.reopenTask(task.id))
        assertFalse(itemOf(list.id, items[0].id).isChecked)
        assertEquals(listOf(false, false), harness.items(list.id).map { it.isChecked })
    }

    @Test
    fun theDetailFlowFollowsTheTaskWithoutBeingResubscribed() = runTest {
        val (list, items) = features()
        val task = schedule(items[0].id).task
        val recorder = FlowRecorder(this, lists.observeList(list.id))
        try {
            assertFalse(recorder.awaitMatching { true }!!.items[0].isChecked)
            tasks.completeTask(task.id)
            assertTrue(recorder.awaitMatching { it?.items?.get(0)?.isChecked == true }!!.items[0].isChecked)
            tasks.reopenTask(task.id)
            assertFalse(recorder.awaitMatching { it?.items?.get(0)?.isChecked == false }!!.items[0].isChecked)
        } finally {
            recorder.cancel()
        }
    }

    @Test
    fun checkingTheItemCompletesTheTaskAndAddsAHistoryEntry() = runTest {
        val (list, items) = features()
        val task = schedule(items[0].id).task
        clock.advanceBy(10.minutes)

        val updated = assertIs<ItemUpdated>(lists.setItemChecked(items[0].id, true)).item

        assertTrue(updated.isChecked)
        val stored = assertNotNull(tasks.getTask(task.id))
        assertEquals(clock.now, stored.completedAt)
        assertEquals(listOf(task.id), awaitMatching(tasks.observeCompleted()) { true }.map { it.id }, "a History entry appears")
        assertEquals(
            listOf<String?>(null),
            harness.database.rawRows("SELECT checked_at FROM list_items WHERE id = '${items[0].id.value}'").single(),
            "a linked item's state lives on the task, not on the item",
        )
        assertTrue(itemOf(list.id, items[0].id).isChecked)
    }

    @Test
    fun uncheckingTheItemReopensTheTaskAndRecordsTheReopen() = runTest {
        val (_, items) = features()
        val task = schedule(items[0].id).task
        lists.setItemChecked(items[0].id, true)
        clock.advanceBy(10.minutes)

        val updated = assertIs<ItemUpdated>(lists.setItemChecked(items[0].id, false)).item

        assertFalse(updated.isChecked)
        val stored = assertNotNull(tasks.getTask(task.id))
        assertNull(stored.completedAt)
        assertEquals(clock.now, stored.reopenedAt, "reopenedAt is set as the planner's reopen sets it")
        assertEquals(emptyList(), awaitMatching(tasks.observeCompleted()) { true })
    }

    @Test
    fun checkingAnAlreadyCompletedLinkedItemChangesNothing() = runTest {
        val (_, items) = features()
        val task = schedule(items[0].id).task
        tasks.completeTask(task.id)
        clock.advanceBy(10.minutes)

        harness.assertNothingWritten("check a completed task's item") {
            assertIs<ItemUnchanged>(lists.setItemChecked(items[0].id, true))
        }
    }

    @Test
    fun uncheckingAnOpenLinkedItemChangesNothing() = runTest {
        val (_, items) = features()
        schedule(items[0].id)
        clock.advanceBy(10.minutes)

        harness.assertNothingWritten("uncheck an open task's item") {
            assertIs<ItemUnchanged>(lists.setItemChecked(items[0].id, false))
        }
    }

    @Test
    fun completingTheLinkedTaskDropsItsReminderCandidate() = runTest {
        val (_, items) = features()
        val task = schedule(items[0].id).task
        tasks.editTask(task.id, draftOf(task).copy(reminderAt = at("2026-12-15T09:00")), today = clock.today())
        assertEquals(listOf(task.id), tasks.reminderCandidates().map { it.id })

        lists.setItemChecked(items[0].id, true)

        assertEquals(emptyList(), tasks.reminderCandidates().map { it.id }, "a completed task has no reminder to deliver")
    }

    // AC-92 (U-1): a linked item of a checklist task completes and reopens the task by the checklist rules

    /** Schedules [index] of the features list, then makes its task a checklist task with [titles]. */
    private suspend fun linkedChecklistTask(titles: List<String>, index: Int = 0): Triple<ListId, ListItemId, TaskId> {
        val (list, items) = features()
        val task = schedule(items[index].id, week = currentWeek).task
        assertIs<TaskUpdated>(
            tasks.editTask(
                task.id,
                draftOf(task).copy(contentMode = TaskContentMode.CHECKLIST, notes = null, checklist = titles.map { checklistDraftItem(it) }),
                today = clock.today(),
            ),
        )
        return Triple(list.id, items[index].id, task.id)
    }

    private suspend fun checklistOf(task: TaskId) = checkNotNull(awaitMatching(tasks.observeTaskChecklist(task)) { true }).items

    private suspend fun tickByTitle(task: TaskId, title: String, checked: Boolean = true) =
        tasks.setChecklistItemChecked(checklistOf(task).single { it.title == title }.id, checked)

    @Test
    fun checkingTheItemOfAChecklistTaskTicksAndFlagsEveryOutstandingItemAndCompletesTheTask() = runTest {
        val (list, itemId, taskId) = linkedChecklistTask(listOf("Bread", "Eggs", "Milk"))
        tickByTitle(taskId, "Bread")
        clock.advanceBy(10.minutes)
        val before = harness.everything() + mapOf("task_checklist_items" to harness.database.rawRows("SELECT * FROM task_checklist_items ORDER BY id"))

        // D-91: with open items and no choice the check asks first and writes nothing.
        val asked = assertIs<ItemNeedsSubtaskChoice>(lists.setItemChecked(itemId, true))
        assertEquals(Triple(taskId, 2, 3), Triple(asked.taskId, asked.open, asked.total))
        assertEquals(before, harness.everything() + mapOf("task_checklist_items" to harness.database.rawRows("SELECT * FROM task_checklist_items ORDER BY id")))

        val updated = assertIs<ItemUpdated>(lists.setItemChecked(itemId, true, OpenSubtaskChoice.COMPLETE_ALL)).item

        assertTrue(updated.isChecked)
        val stored = assertNotNull(tasks.getTask(taskId))
        assertEquals(clock.now, stored.completedAt)
        assertEquals(listOf(taskId), awaitMatching(tasks.observeCompleted()) { true }.map { it.id }, "one History entry")
        val rows = harness.database.rawChecklistItems().filter { it.taskId == taskId.value }
        assertEquals(listOf("Bread", "Eggs", "Milk"), rows.map { it.title })
        assertTrue(rows.all { it.checkedAt != null }, "a completed task has every item checked")
        assertEquals(listOf(false, true, true), rows.map { it.checkedByCompletion }, "only the items this completion ticked are flagged")
        assertTrue(itemOf(list, itemId).isChecked)
    }

    @Test
    fun checkingTheItemOfAChecklistTaskAndKeepingItemsOpenCompletesItAndChangesNoItem() = runTest {
        val (list, itemId, taskId) = linkedChecklistTask(listOf("Bread", "Eggs", "Milk"))
        tickByTitle(taskId, "Bread")
        val itemsBefore = harness.database.rawChecklistItems()

        assertIs<ItemUpdated>(lists.setItemChecked(itemId, true, OpenSubtaskChoice.KEEP_OPEN))

        assertNotNull(tasks.getTask(taskId)?.completedAt)
        assertTrue(itemOf(list, itemId).isChecked)
        assertEquals(itemsBefore, harness.database.rawChecklistItems(), "no item row is written")
    }

    @Test
    fun uncheckingTheItemReopensTheTaskAndUnticksOnlyTheItemsTheCompletionTicked() = runTest {
        val (list, itemId, taskId) = linkedChecklistTask(listOf("Bread", "Eggs", "Milk"))
        tickByTitle(taskId, "Bread")
        lists.setItemChecked(itemId, true, OpenSubtaskChoice.COMPLETE_ALL)
        clock.advanceBy(10.minutes)

        val updated = assertIs<ItemUpdated>(lists.setItemChecked(itemId, false)).item

        assertFalse(updated.isChecked)
        val stored = assertNotNull(tasks.getTask(taskId))
        assertNull(stored.completedAt)
        assertEquals(clock.now, stored.reopenedAt)
        assertEquals(listOf(true, false, false), checklistOf(taskId).map { it.isChecked }, "the hand-made tick on Bread stays")
        assertTrue(harness.database.rawChecklistItems().none { it.checkedByCompletion }, "no flag survives a reopen")
        assertFalse(itemOf(list, itemId).isChecked)
        assertEquals(emptyList(), awaitMatching(tasks.observeCompleted()) { true })
    }

    @Test
    fun theCheckAndTheUncheckRoundTripLeavesTheTaskAsItWasBeforeTheCheck() = runTest {
        val (_, itemId, taskId) = linkedChecklistTask(listOf("Bread", "Eggs"))
        val before = checklistOf(taskId)

        lists.setItemChecked(itemId, true, OpenSubtaskChoice.COMPLETE_ALL)
        lists.setItemChecked(itemId, false)

        assertEquals(before.map { it.title to it.isChecked }, checklistOf(taskId).map { it.title to it.isChecked })
        assertEquals(before.map { it.id }, checklistOf(taskId).map { it.id })
        assertNull(tasks.getTask(taskId)?.completedAt)
    }

    @Test
    fun aTaskCompletedByItsLastTickShowsItsLinkedItemCheckedAndAnUntickShowsItUnchecked() = runTest {
        val (list, itemId, taskId) = linkedChecklistTask(listOf("Bread", "Eggs"))
        tickByTitle(taskId, "Bread")
        assertFalse(itemOf(list, itemId).isChecked)

        tickByTitle(taskId, "Eggs")
        assertTrue(itemOf(list, itemId).isChecked, "I1 completed the task")
        assertNotNull(tasks.getTask(taskId)?.completedAt)

        tickByTitle(taskId, "Eggs", checked = false)
        assertFalse(itemOf(list, itemId).isChecked, "I2 reopened the task")
        assertNull(tasks.getTask(taskId)?.completedAt)
    }

    @Test
    fun checkingAnAlreadyCompletedChecklistTasksItemChangesNothing() = runTest {
        val (_, itemId, taskId) = linkedChecklistTask(listOf("Bread", "Eggs"))
        tickByTitle(taskId, "Bread")
        tickByTitle(taskId, "Eggs")
        clock.advanceBy(10.minutes)

        harness.assertNothingWritten("check a completed checklist task's item") {
            assertIs<ItemUnchanged>(lists.setItemChecked(itemId, true))
        }
    }

    @Test
    fun uncheckingTheItemOfAnOpenChecklistTaskChangesNothingAndKeepsItsTicks() = runTest {
        val (_, itemId, taskId) = linkedChecklistTask(listOf("Bread", "Eggs"))
        tickByTitle(taskId, "Bread")
        clock.advanceBy(10.minutes)

        harness.assertNothingWritten("uncheck an open checklist task's item") {
            assertIs<ItemUnchanged>(lists.setItemChecked(itemId, false))
        }
    }

    @Test
    fun checkingTheItemOfAChecklistTaskWithNoItemsJustCompletesIt() = runTest {
        val (_, itemId, taskId) = linkedChecklistTask(emptyList())

        assertIs<ItemUpdated>(lists.setItemChecked(itemId, true))
        assertNotNull(tasks.getTask(taskId)?.completedAt)
        assertIs<ItemUpdated>(lists.setItemChecked(itemId, false))

        assertNull(tasks.getTask(taskId)?.completedAt)
        assertEquals(emptyList(), harness.database.rawChecklistItems())
    }

    @Test
    fun savingANewItemIntoTheCompletedTaskKeepsItCompletedAndTheLinkedItemChecked() = runTest {
        val (list, itemId, taskId) = linkedChecklistTask(listOf("Bread", "Eggs"))
        tickByTitle(taskId, "Bread")
        lists.setItemChecked(itemId, true, OpenSubtaskChoice.COMPLETE_ALL) // completes the task and ticks and flags Eggs
        val stored = assertNotNull(tasks.getTask(taskId))
        val draft = draftOf(stored).copy(
            contentMode = TaskContentMode.CHECKLIST,
            notes = null,
            checklist = checklistOf(taskId).map { ChecklistDraftItem(it.id, it.title, it.sourceListId, it.sourceItemId) },
        )

        assertIs<TaskUpdated>(tasks.editTask(taskId, draft.copy(checklist = draft.checklist + checklistDraftItem("Milk")), today = clock.today()))

        // D-91 withdraws I5: the task stays completed and only the new item is open.
        assertEquals(stored.completedAt, tasks.getTask(taskId)?.completedAt)
        assertTrue(itemOf(list, itemId).isChecked)
        assertEquals(listOf(true, true, false), checklistOf(taskId).map { it.isChecked })
    }

    @Test
    fun aFailedLinkedCheckWritesNothingAndARetrySucceeds() = runTest {
        val (_, itemId, taskId) = linkedChecklistTask(listOf("Bread", "Eggs"))
        tickByTitle(taskId, "Bread")
        harness.database.rawExecute(
            "CREATE TRIGGER refuse_complete BEFORE UPDATE OF completed_at ON tasks BEGIN SELECT RAISE(ABORT, 'refused'); END",
        )
        val before = harness.everything() + mapOf("task_checklist_items" to harness.database.rawRows("SELECT * FROM task_checklist_items ORDER BY id"))

        assertFailsWith<Exception> { lists.setItemChecked(itemId, true, OpenSubtaskChoice.COMPLETE_ALL) }

        assertEquals(
            before,
            harness.everything() + mapOf("task_checklist_items" to harness.database.rawRows("SELECT * FROM task_checklist_items ORDER BY id")),
            "the tick and the completion are one transaction",
        )
        harness.database.rawExecute("DROP TRIGGER refuse_complete")
        assertIs<ItemUpdated>(lists.setItemChecked(itemId, true, OpenSubtaskChoice.COMPLETE_ALL))
        assertNotNull(tasks.getTask(taskId)?.completedAt)
        assertEquals(listOf(true, true), checklistOf(taskId).map { it.isChecked })
    }

    @Test
    fun theLinkedChecklistStateSurvivesARestart() = runTest {
        val (list, itemId, taskId) = linkedChecklistTask(listOf("Bread", "Eggs"))
        tickByTitle(taskId, "Bread")
        lists.setItemChecked(itemId, true, OpenSubtaskChoice.COMPLETE_ALL)

        harness.reopen()

        assertTrue(harness.items(list).single { it.id == itemId }.isChecked)
        assertEquals(listOf(true, true), awaitMatching(harness.tasks.observeTaskChecklist(taskId)) { true }!!.items.map { it.isChecked })
        assertIs<ItemUpdated>(harness.lists.setItemChecked(itemId, false))
        assertEquals(listOf(true, false), awaitMatching(harness.tasks.observeTaskChecklist(taskId)) { true }!!.items.map { it.isChecked })
    }

    @Test
    fun theDetailFlowFollowsAChecklistTaskCompletedByItsLastTick() = runTest {
        val (list, itemId, taskId) = linkedChecklistTask(listOf("Bread"))
        val recorder = FlowRecorder(this, lists.observeList(list))
        try {
            assertFalse(recorder.awaitMatching { true }!!.items.single { it.id == itemId }.isChecked)
            tickByTitle(taskId, "Bread")
            assertTrue(recorder.awaitMatching { d -> d?.items?.single { it.id == itemId }?.isChecked == true } != null)
            tickByTitle(taskId, "Bread", checked = false)
            assertTrue(recorder.awaitMatching { d -> d?.items?.single { it.id == itemId }?.isChecked == false } != null)
        } finally {
            recorder.cancel()
        }
    }

    // AC-65: deletion

    @Test
    fun deletingAnOpenLinkedTaskLeavesTheItemUnlinkedAndUnchecked() = runTest {
        val (list, items) = features()
        val task = schedule(items[0].id).task

        assertEquals(TaskDeleted(task.id), tasks.deleteTask(task.id))

        val item = itemOf(list.id, items[0].id)
        assertEquals("Write roadmap", item.title)
        assertNull(item.link)
        assertFalse(item.isChecked)
        assertEquals(
            listOf<String?>(null),
            harness.database.rawRows("SELECT linked_task_id FROM list_items WHERE id = '${items[0].id.value}'").single(),
            "the stored link is cleared at delete time",
        )
    }

    @Test
    fun deletingACompletedLinkedTaskLeavesTheItemUnlinkedAndStillChecked() = runTest {
        val (list, items) = features()
        val task = schedule(items[0].id).task
        clock.advanceBy(10.minutes)
        val done = assertIs<TaskUpdated>(tasks.completeTask(task.id)).task

        tasks.deleteTask(task.id)

        val item = itemOf(list.id, items[0].id)
        assertNull(item.link)
        assertTrue(item.isChecked, "it keeps the state it last showed")
        assertEquals(done.completedAt, item.checkedAt)
        harness.reopen()
        assertEquals(item, itemOf(list.id, items[0].id))
    }

    @Test
    fun anItemUnlinkedByADeletedTaskCanBeScheduledAgainWhetherCheckedOrNot() = runTest {
        val (list, items) = features()
        val open = schedule(items[0].id).task
        val done = schedule(items[1].id).task
        tasks.completeTask(done.id)
        tasks.deleteTask(open.id)
        tasks.deleteTask(done.id)
        assertEquals(listOf(false, true), harness.items(list.id).map { it.isChecked })

        val again = schedule(items[0].id, week = currentWeek)
        val againChecked = schedule(items[1].id, week = currentWeek)

        assertNotEquals(open.id, again.task.id)
        assertNotEquals(done.id, againChecked.task.id)
        assertEquals(listOf(false, false), harness.items(list.id).map { it.isChecked }, "scheduling clears the old check")
        assertEquals(2, harness.database.count("tasks"))
    }

    @Test
    fun deletingAnotherTaskLeavesTheLinkAlone() = runTest {
        val (list, items) = features()
        val linked = schedule(items[0].id).task
        val unrelated = harness.task("Unrelated")

        tasks.deleteTask(unrelated.id)

        assertEquals(linked.id, itemOf(list.id, items[0].id).link?.taskId)
    }

    @Test
    fun deletingARecurringLinkedTaskWithFollowingOccurrencesUnlinksTheItem() = runTest {
        val (list, items) = features()
        val task = schedule(items[0].id, week = currentWeek).task
        tasks.editTask(task.id, draftOf(task).copy(dueDate = date("2026-12-09"), repeat = RepeatSchedule(RepeatRule.WEEKLY)), today = clock.today())
        tasks.prepareOccurrences(date("2026-12-07"), date("2026-12-31"))

        assertIs<TaskDeleted>(tasks.deleteTask(task.id, ChangeScope.THIS_AND_FOLLOWING))

        val item = itemOf(list.id, items[0].id)
        assertNull(item.link)
        assertFalse(item.isChecked)
        assertEquals("Write roadmap", item.title)
    }

    @Test
    fun deletingALinkedItemLeavesEveryFieldOfTheTaskUnchanged() = runTest {
        val (_, items) = features()
        val task = schedule(items[0].id).task
        tasks.editTask(task.id, draftOf(task).copy(notes = "Draft", dueDate = date("2026-12-16"), reminderAt = at("2026-12-15T09:00")), today = clock.today())
        tasks.completeTask(task.id)
        val before = harness.database.rawTaskTables()
        val stored = tasks.getTask(task.id)

        assertIs<ItemDeleted>(lists.deleteItem(items[0].id))

        assertEquals(before, harness.database.rawTaskTables(), "no task row changed, including updated_at")
        assertEquals(stored, tasks.getTask(task.id))
        assertEquals(0, harness.database.rawRows("SELECT COUNT(*) FROM list_items WHERE linked_task_id IS NOT NULL").single().single()!!.toInt())
    }

    @Test
    fun deletingAListLeavesItsLinkedTasksUnchanged() = runTest {
        val (list, items) = features()
        val first = schedule(items[0].id).task
        schedule(items[1].id, TestCategories.FITNESS, currentWeek)
        lists.setItemChecked(items[1].id, true)
        val before = harness.database.rawTaskTables()

        lists.deleteList(list.id)

        assertEquals(before, harness.database.rawTaskTables())
        assertEquals(2, harness.database.count("tasks"))
        assertEquals(first, tasks.getTask(first.id))
        assertEquals(0, harness.database.count("list_items"))
    }

    // AC-65: a link whose task row does not exist (tolerant read), seeded directly in the database

    /** [position] is after every item the test added: a key of one more digit than theirs. */
    private suspend fun seedDanglingItem(listId: ListId, id: String, position: Int, taskId: String) {
        harness.database.rawExecute(
            "INSERT INTO list_items (id, list_id, title, sort_key, checked_at, linked_task_id, created_at, updated_at) " +
                "VALUES ('$id', '${listId.value}', 'Orphan $position', 'z\$position', NULL, '$taskId', 1, 1)",
        )
    }

    @Test
    fun aLinkToAMissingTaskReadsAsUnlinkedAndUnchecked() = runTest {
        val (list, _) = features()
        seedDanglingItem(list.id, "22222222-0000-4000-8000-000000000001", 2, "33333333-0000-4000-8000-0000000000aa")

        val orphan = harness.items(list.id).last()

        assertEquals("Orphan 2", orphan.title)
        assertNull(orphan.link)
        assertFalse(orphan.isChecked)
        assertNull(orphan.checkedAt)
        assertEquals(3, harness.summaries().single().itemCount, "the item still counts")
    }

    @Test
    fun anItemWithADanglingLinkAcceptsSchedulingAndTheNewTaskReplacesTheLink() = runTest {
        val (list, _) = features()
        seedDanglingItem(list.id, "22222222-0000-4000-8000-000000000002", 2, "33333333-0000-4000-8000-0000000000ab")
        val orphan = ListItemId("22222222-0000-4000-8000-000000000002")

        val scheduled = schedule(orphan, TestCategories.PERSONAL_DEVELOPMENT, nextWeek)

        assertEquals("Orphan 2", scheduled.task.title)
        assertEquals(scheduled.task.id, itemOf(list.id, orphan).link?.taskId)
        assertEquals(
            listOf<String?>(scheduled.task.id.value),
            harness.database.rawRows("SELECT linked_task_id FROM list_items WHERE id = '${orphan.value}'").single(),
        )
        assertEquals(1, harness.database.count("tasks"))
    }

    @Test
    fun checkingAnItemWithADanglingLinkChecksTheItemAndClearsTheStoredLink() = runTest {
        val (list, _) = features()
        seedDanglingItem(list.id, "22222222-0000-4000-8000-000000000003", 2, "33333333-0000-4000-8000-0000000000ac")
        val orphan = ListItemId("22222222-0000-4000-8000-000000000003")

        val checked = assertIs<ItemUpdated>(lists.setItemChecked(orphan, true)).item

        assertTrue(checked.isChecked)
        assertNull(checked.link)
        assertEquals(
            listOf<String?>(null),
            harness.database.rawRows("SELECT linked_task_id FROM list_items WHERE id = '${orphan.value}'").single(),
            "the next write to the item clears the stale link",
        )
        assertEquals(0, harness.database.count("tasks"), "checking never creates or completes a task")
    }

    @Test
    fun readingADanglingItemWritesNothing() = runTest {
        val (list, _) = features()
        seedDanglingItem(list.id, "22222222-0000-4000-8000-000000000004", 2, "33333333-0000-4000-8000-0000000000ad")

        harness.assertNothingWritten("reading a dangling item") {
            harness.items(list.id)
            harness.detail(list.id)
            harness.summaries()
        }
    }
}
