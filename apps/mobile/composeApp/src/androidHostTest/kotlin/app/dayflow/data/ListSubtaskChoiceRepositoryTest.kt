package app.dayflow.data

import app.dayflow.testing.TestCategories
import app.dayflow.lists.ItemNeedsSubtaskChoice
import app.dayflow.lists.ItemScheduled
import app.dayflow.lists.ItemUnchanged
import app.dayflow.lists.ItemUpdated
import app.dayflow.lists.ListId
import app.dayflow.lists.ListItemId
import app.dayflow.lists.ListKind
import app.dayflow.task.Category
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskId
import app.dayflow.task.TaskUpdated
import app.dayflow.testing.today
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Checking a linked List item with open subtasks on the real repositories (D-91, AC-TA42): storage asks only for an
 * existing, incomplete linked task with open items; a completed, dangling or plain link behaves as before.
 */
@RunWith(RobolectricTestRunner::class)
class ListSubtaskChoiceRepositoryTest {

    private val harness = ListHarness()
    private val lists get() = harness.lists
    private val tasks get() = harness.tasks
    private val week = weekOf("2026-12-07")

    @AfterTest
    fun tearDown() {
        harness.close()
    }

    private suspend fun linked(vararg titles: String): Triple<ListId, ListItemId, TaskId> {
        val (list, items) = harness.listWith(ListKind.LIST, "Write roadmap")
        val task = assertIs<ItemScheduled>(lists.scheduleItem(items[0].id, TestCategories.WORK_TASKS.id, week)).task
        if (titles.isNotEmpty()) {
            assertIs<TaskUpdated>(
                tasks.editTask(
                    task.id,
                    draftOf(task).copy(contentMode = TaskContentMode.CHECKLIST, notes = null, checklist = titles.map { checklistDraftItem(it) }),
                    today = harness.clock.today(),
                ),
            )
        }
        return Triple(list.id, items[0].id, task.id)
    }

    private suspend fun subtasks(task: TaskId) = checkNotNull(awaitMatching(tasks.observeTaskChecklist(task)) { true }).items

    private suspend fun snapshot() = harness.everything() +
        mapOf("task_checklist_items" to harness.database.rawRows("SELECT * FROM task_checklist_items ORDER BY id"))

    @Test
    fun anIncompleteLinkedTaskWithOpenItemsAsksAndWritesNothing() = runTest {
        val (_, item, task) = linked("A", "B")
        val before = snapshot()

        val asked = assertIs<ItemNeedsSubtaskChoice>(lists.setItemChecked(item, true))

        assertEquals(Triple(task, 2, 2), Triple(asked.taskId, asked.open, asked.total))
        assertEquals(before, snapshot())
    }

    @Test
    fun aCompletedLinkedTaskNeverAsks() = runTest {
        val (list, item, task) = linked("A", "B")
        lists.setItemChecked(item, true, OpenSubtaskChoice.KEEP_OPEN)
        assertNotNull(tasks.getTask(task)?.completedAt)

        val again = lists.setItemChecked(item, true)

        assertIs<ItemUnchanged>(again)
        assertTrue(harness.items(list).single().isChecked)
        assertEquals(listOf(false, false), subtasks(task).map { it.isChecked })
    }

    @Test
    fun aCompletedTaskWithOpenItemsReopensWithoutAskingWhenUnchecked() = runTest {
        val (list, item, task) = linked("A", "B")
        lists.setItemChecked(item, true, OpenSubtaskChoice.KEEP_OPEN)

        assertIs<ItemUpdated>(lists.setItemChecked(item, false))

        assertNull(tasks.getTask(task)?.completedAt)
        assertFalse(harness.items(list).single().isChecked)
        assertEquals(listOf(false, false), subtasks(task).map { it.isChecked })
    }

    @Test
    fun aNotesTaskAnEmptyChecklistAndAFullChecklistDoNotAsk() = runTest {
        val (_, notesItem, notesTask) = linked()
        assertIs<ItemUpdated>(lists.setItemChecked(notesItem, true))
        assertNotNull(tasks.getTask(notesTask)?.completedAt)

        val empty = harness.run {
            val (_, items) = listWith(ListKind.LIST, "Empty one", name = "Second")
            val task = assertIs<ItemScheduled>(lists.scheduleItem(items[0].id, TestCategories.RANDOM.id, week)).task
            tasks.editTask(
                task.id,
                draftOf(task).copy(contentMode = TaskContentMode.CHECKLIST, notes = null, checklist = emptyList()),
                today = clock.today(),
            )
            items[0].id
        }
        assertIs<ItemUpdated>(lists.setItemChecked(empty, true))
    }

    @Test
    fun aDanglingLinkChecksLikeAPlainItem() = runTest {
        val (list, _) = harness.listWith(ListKind.LIST, "Plain")
        harness.database.rawExecute(
            "INSERT INTO list_items (id, list_id, title, sort_key, checked_at, linked_task_id, created_at, updated_at) " +
                "VALUES ('22222222-0000-4000-8000-000000000009', '${list.id.value}', 'Orphan', 'k', NULL, " +
                "'33333333-0000-4000-8000-0000000000ff', 1, 1)",
        )

        val result = lists.setItemChecked(ListItemId("22222222-0000-4000-8000-000000000009"), true)

        assertIs<ItemUpdated>(result)
    }

    @Test
    fun aDeletedLinkedTaskBeforeTheCheckBehavesAsBefore() = runTest {
        val (_, item, task) = linked("A")
        tasks.deleteTask(task)

        val result = lists.setItemChecked(item, true)

        assertIs<ItemUpdated>(result)
    }

    @Test
    fun completeAllAndKeepOpenWriteTheTaskCompletionOnceAndReadCheckedBack() = runTest {
        val (list, item, task) = linked("A", "B", "C")
        tasks.setChecklistItemChecked(subtasks(task)[0].id, true)

        assertIs<ItemUpdated>(lists.setItemChecked(item, true, OpenSubtaskChoice.COMPLETE_ALL))

        val stored = assertNotNull(tasks.getTask(task))
        assertNotNull(stored.completedAt)
        assertEquals(listOf(false, true, true), subtasks(task).map { it.checkedByCompletion })
        assertTrue(harness.items(list).single().isChecked, "a linked List item reads checked")
        assertEquals(listOf(task), awaitMatching(tasks.observeCompleted()) { true }.map { it.id })
        val rawBefore = harness.database.rawTasks().getValue(task.value)

        assertIs<ItemUnchanged>(lists.setItemChecked(item, true, OpenSubtaskChoice.COMPLETE_ALL))

        assertEquals(rawBefore, harness.database.rawTasks().getValue(task.value), "a repeated request writes nothing")
    }
}
