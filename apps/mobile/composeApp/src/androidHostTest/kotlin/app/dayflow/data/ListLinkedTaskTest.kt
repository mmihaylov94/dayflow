package app.dayflow.data

import app.dayflow.lists.AlreadyScheduled
import app.dayflow.lists.ItemDeleted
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
import app.dayflow.task.RepeatRule
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskDeleted
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskUpdated
import app.dayflow.task.WeekStart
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

    private suspend fun schedule(id: ListItemId, category: Category = Category.WORK_TASKS, week: WeekStart = nextWeek): ItemScheduled =
        assertIs<ItemScheduled>(lists.scheduleItem(id, category, week))

    private suspend fun itemOf(listId: ListId, id: ListItemId) = harness.items(listId).single { it.id == id }

    // AC-62: scheduling

    @Test
    fun schedulingCreatesExactlyOneTaskWithOnlyTheTitleCategoryAndWeek() = runTest {
        val (list, items) = features()

        val scheduled = schedule(items[0].id)

        val task = scheduled.task
        assertEquals("Write roadmap", task.title)
        assertEquals(Category.WORK_TASKS, task.category)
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
            tasks.createTask(TaskDraft("Write roadmap", Category.WORK_TASKS.id, null, nextWeek)),
        ).task

        assertEquals(plain.copy(id = scheduled.task.id), scheduled.task)
    }

    @Test
    fun schedulingTakesTheCategoryAndWeekItIsGiven() = runTest {
        val (_, items) = features()

        val task = schedule(items[1].id, Category.SHOPPING, currentWeek).task

        assertEquals(Category.SHOPPING, task.category)
        assertEquals(currentWeek, task.weekStart)
    }

    @Test
    fun theItemKeepsItsTitleWhenTheTaskIsEditedOrMoved() = runTest {
        val (list, items) = features()
        val task = schedule(items[0].id).task

        tasks.editTask(task.id, draftOf(task).copy(title = "Write the v2 roadmap", notes = "with owners"))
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
        listOf(ListKind.SHOPPING, ListKind.CHECKLIST).forEach { kind ->
            val (_, items) = harness.listWith(kind, "Bread", name = kind.id)
            harness.assertNothingWritten("schedule in a ${kind.id}") {
                assertFailsWith<IllegalArgumentException> { lists.scheduleItem(items.single().id, Category.RANDOM, nextWeek) }
            }
        }
    }

    @Test
    fun schedulingAMissingItemIsNotFoundAndWritesNothing() = runTest {
        val missing = ListItemId("11111111-0000-4000-8000-0000000000f1")

        harness.assertNothingWritten("schedule a missing item") {
            assertEquals(ItemNotFound(missing), lists.scheduleItem(missing, Category.RANDOM, nextWeek))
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
            val second = assertIs<AlreadyScheduled>(lists.scheduleItem(items[0].id, Category.FITNESS, currentWeek))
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
            assertEquals(first.task.id, assertIs<AlreadyScheduled>(lists.scheduleItem(items[0].id, Category.RANDOM, nextWeek)).task.id)
        }

        assertEquals(1, harness.database.count("tasks"))
    }

    @Test
    fun concurrentSchedulingCreatesOneTaskAndEveryOtherCallGetsIt() = runTest {
        val (list, items) = features()
        val categories = Category.entries

        val results = List(8) { index ->
            async(Dispatchers.Default) {
                lists.scheduleItem(items[0].id, categories[index % categories.size], if (index % 2 == 0) nextWeek else currentWeek)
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

        assertEquals(first.task, assertIs<AlreadyScheduled>(harness.lists.scheduleItem(items[0].id, Category.RANDOM, currentWeek)).task)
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
        tasks.editTask(task.id, draftOf(task).copy(reminderAt = at("2026-12-15T09:00")))
        assertEquals(listOf(task.id), tasks.reminderCandidates().map { it.id })

        lists.setItemChecked(items[0].id, true)

        assertEquals(emptyList(), tasks.reminderCandidates().map { it.id }, "a completed task has no reminder to deliver")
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
        tasks.editTask(task.id, draftOf(task).copy(dueDate = date("2026-12-09"), repeat = RepeatRule.WEEKLY))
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
        tasks.editTask(task.id, draftOf(task).copy(notes = "Draft", dueDate = date("2026-12-16"), reminderAt = at("2026-12-15T09:00")))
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
        schedule(items[1].id, Category.FITNESS, currentWeek)
        lists.setItemChecked(items[1].id, true)
        val before = harness.database.rawTaskTables()

        lists.deleteList(list.id)

        assertEquals(before, harness.database.rawTaskTables())
        assertEquals(2, harness.database.count("tasks"))
        assertEquals(first, tasks.getTask(first.id))
        assertEquals(0, harness.database.count("list_items"))
    }

    // AC-65: a link whose task row does not exist (tolerant read), seeded directly in the database

    private suspend fun seedDanglingItem(listId: ListId, id: String, position: Int, taskId: String) {
        harness.database.rawExecute(
            "INSERT INTO list_items (id, list_id, title, position, checked_at, linked_task_id, created_at, updated_at) " +
                "VALUES ('$id', '${listId.value}', 'Orphan $position', $position, NULL, '$taskId', 1, 1)",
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

        val scheduled = schedule(orphan, Category.PERSONAL_DEVELOPMENT, nextWeek)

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
