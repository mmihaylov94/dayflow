package app.dayflow.data

import app.dayflow.backup.BackupSnapshot
import app.dayflow.backup.populatedSnapshot
import app.dayflow.lists.ItemUnchanged
import app.dayflow.lists.ItemUpdated
import app.dayflow.lists.ListId
import app.dayflow.lists.ListItemId
import app.dayflow.lists.ListKind
import app.dayflow.task.CategoryId
import app.dayflow.task.CategoryWriteResult
import app.dayflow.task.ChecklistDraftItem
import app.dayflow.task.ChecklistItemDeleted
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.ChecklistItemUpdated
import app.dayflow.task.ConversionSource
import app.dayflow.task.SortKeys
import app.dayflow.task.Task
import app.dayflow.task.TaskId
import app.dayflow.task.TaskUnchanged
import app.dayflow.task.TaskUpdated
import app.dayflow.testing.today
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * AC-SY13 (local), AC-MG7: which rows an ordering change writes, counted by SQLite triggers on the four ordered tables, so
 * a statement that rewrites a row with the same values counts too; and the ranks an export writes and a restore reads.
 */
@RunWith(RobolectricTestRunner::class)
class SortKeyWritesTest {
    private val harness = RepositoryHarness()
    private val database get() = harness.database
    private val tasks get() = harness.repository
    private val lists get() = ListRepository(database, harness.clock)
    private val categories get() = CategoryRepository(database, harness.clock)

    @AfterTest
    fun tearDown() = harness.close()

    /** The writes [block] makes to the ordered tables, as `table operation id`. */
    private suspend fun writesOf(block: suspend () -> Unit): List<String> {
        database.rawExecute("CREATE TABLE IF NOT EXISTS write_log (entry TEXT NOT NULL)")
        for (table in ORDERED_TABLES.keys) for ((operation, row) in listOf("INSERT" to "NEW", "UPDATE" to "NEW", "DELETE" to "OLD")) {
            database.rawExecute(
                "CREATE TRIGGER IF NOT EXISTS log_${table}_$operation AFTER $operation ON $table BEGIN " +
                    "INSERT INTO write_log (entry) VALUES ('$table $operation ' || $row.id); END",
            )
        }
        database.rawExecute("DELETE FROM write_log")
        harness.clock.advanceBy(1.minutes)
        block()
        return database.rawRows("SELECT entry FROM write_log ORDER BY rowid").map { it.single()!! }
    }

    private suspend fun catalog() = categories.observeCategories().first()

    private suspend fun items(list: ListId) = assertNotNull(lists.observeList(list).first()).items

    private suspend fun checklistTask(vararg titles: String): Task = harness.create(harness.draft().withChecklist(*titles))

    private suspend fun Task.titles() = harness.checklist(id).map { it.title }

    private suspend fun save(task: Task, change: (List<ChecklistDraftItem>) -> List<ChecklistDraftItem>) = tasks.editTask(
        task.id,
        harness.checklistDraftOf(task).let { it.copy(checklist = change(it.checklist)) },
        today = harness.clock.today(),
    )

    @Test
    fun aCategoryMoveWritesOneRowAndADeleteOnlyItsOwn() = runTest {
        for ((id, to) in listOf("random" to 0, "random" to 5, "events" to 2, "work_tasks" to 1)) {
            val moved = categories.let { repository ->
                writesOf { assertEquals(to, assertIs<CategoryWriteResult.Saved>(repository.moveCategory(CategoryId(id), to)).category.position) }
            }
            assertEquals(listOf("categories UPDATE $id"), moved)
            assertEquals(id, catalog()[to].id.value)
        }
        assertEquals(emptyList(), writesOf { assertIs<CategoryWriteResult.Unchanged>(categories.moveCategory(catalog()[3].id, 3)) })
        val usage = assertNotNull(categories.categoryUsage(CategoryId("events")))
        assertEquals(listOf("categories DELETE events"), writesOf { categories.deleteCategory(CategoryId("events"), usage, null) })
        assertEquals((0..4).toList(), catalog().map { it.position })
        assertEquals(listOf("categories INSERT new"), writesOf { categories.createCategory(CategoryId("new"), "Garden") })
        assertEquals("new", catalog().last().id.value)
    }

    @Test
    fun aListItemMoveWritesOneRowAndADeleteOnlyItsOwn() = runTest {
        val list = assertIs<app.dayflow.lists.ListCreated>(lists.createList("Ideas", ListKind.LIST)).list.id
        repeat(12) { lists.addItem(list, "Item $it") }
        assertEquals((0 until 12).map { "Item $it" }, items(list).map { it.title })

        for ((from, to) in listOf(11 to 0, 0 to 11, 3 to 7, 7 to 6)) {
            val before = items(list).map { it.id }
            val writes = writesOf { assertEquals(to, assertIs<ItemUpdated>(lists.moveItem(before[from], to)).item.position) }
            assertEquals(listOf("list_items UPDATE ${before[from]}"), writes)
            assertEquals(before.toMutableList().apply { add(to, removeAt(from)) }, items(list).map { it.id })
        }
        val third = items(list)[3].id
        assertEquals(emptyList(), writesOf { assertIs<ItemUnchanged>(lists.moveItem(third, 3)) })
        assertEquals(listOf("list_items DELETE $third"), writesOf { lists.deleteItem(third) })
        assertEquals((0 until 11).toList(), items(list).map { it.position })
    }

    @Test
    fun aSubtaskMoveInTheEditorWritesOneRow() = runTest {
        val task = checklistTask("A", "B", "C", "D", "E")
        val b = harness.checklist(task.id)[1].id

        val writes = writesOf { assertIs<TaskUpdated>(save(task) { it.toMutableList().apply { add(4, removeAt(1)) } }) }

        assertEquals(listOf("task_checklist_items UPDATE $b"), writes)
        assertEquals(listOf("A", "C", "D", "E", "B"), task.titles())
    }

    /** F001-1: the same order from two different moves writes two different rows, also with other edits in the save. */
    @Test
    fun aSubtaskMoveWritesTheRowTheUserMoved() = runTest {
        for (moved in listOf(0, 1)) {
            val task = checklistTask("A", "B", "C", "D")
            val rows = harness.checklist(task.id).map { it.id }
            val draft = harness.checklistDraftOf(task).let { it.copy(checklist = listOf(1, 0, 2, 3).map(it.checklist::get), movedItems = listOf(rows[moved])) }
            assertEquals(
                listOf("task_checklist_items UPDATE ${rows[moved]}"),
                writesOf { assertIs<TaskUpdated>(tasks.editTask(task.id, draft, today = harness.clock.today())) },
            )
            assertEquals(listOf("B", "A", "C", "D"), task.titles())
        }
        val task = checklistTask("A", "B", "C", "D")
        val (_, b, c) = harness.checklist(task.id).map { it.id }
        val new = checklistDraftItem("New")
        val several = harness.checklistDraftOf(task).let {
            it.copy(checklist = listOf(it.checklist[1], it.checklist[0], new, it.checklist[3]), movedItems = listOf(b, c))
        }
        assertEquals(
            listOf("DELETE $c", "UPDATE $b", "INSERT ${new.id}").map { "task_checklist_items $it" },
            writesOf { assertIs<TaskUpdated>(tasks.editTask(task.id, several, today = harness.clock.today())) },
        )
        assertEquals(listOf("B", "A", "New", "D"), task.titles())
    }

    /** A merge of two devices left A, B and C with one key: the moved row is written, and no tied row it can spare. */
    @Test
    fun aMoveAmongTiedSubtasksGivesTheWantedOrder() = runTest {
        for ((order, expected) in listOf(listOf(2, 0, 1, 3) to 1, listOf(0, 3, 1, 2) to 2)) {
            val task = checklistTask("A", "B", "C", "D")
            database.rawExecute("UPDATE task_checklist_items SET sort_key = 'V' WHERE task_id = '${task.id}' AND title <> 'D'")
            database.rawExecute("UPDATE task_checklist_items SET sort_key = 'k' WHERE task_id = '${task.id}' AND title = 'D'")
            // The tied rows stand in id order.
            val opened = harness.checklistDraftOf(task)
            val moved = opened.checklist[if (expected == 1) 2 else 3]
            val draft = opened.copy(checklist = order.map(opened.checklist::get), movedItems = listOf(moved.id))
            val writes = writesOf { assertIs<TaskUpdated>(tasks.editTask(task.id, draft, today = harness.clock.today())) }
            assertEquals(expected, writes.size, "$writes")
            assertEquals(true, "task_checklist_items UPDATE ${moved.id}" in writes)
            assertEquals(draft.checklist.map { it.id }, harness.checklist(task.id).map { it.id })
        }
    }

    @Test
    fun anEditorSaveWritesTheFewestRows() = runTest {
        val task = checklistTask("A", "B", "C", "D", "E")
        val (a, b, c) = harness.checklist(task.id).map { it.id }
        val new = checklistDraftItem("New")

        assertEquals(emptyList(), writesOf { assertIs<TaskUnchanged>(save(task) { it }) })
        // E is moved to the front and renamed (one statement), B is removed and an item is added after C.
        val e = harness.checklist(task.id)[4].id
        val writes = writesOf {
            assertIs<TaskUpdated>(save(task) { (listOf(it[4].copy(title = "E2"), it[0], it[2], new, it[3])) })
        }
        assertEquals(
            listOf("DELETE $b", "UPDATE $e", "INSERT ${new.id}").map { "task_checklist_items $it" },
            writes,
        )
        assertEquals(listOf("E2", "A", "C", "New", "D"), task.titles())
        assertEquals(listOf(a, c), harness.checklist(task.id).slice(1..2).map { it.id })
        assertEquals(listOf("task_checklist_items UPDATE $c"), writesOf { save(task) { rows -> rows.map { if (it.id == c) it.copy(title = "C2") else it } } })
    }

    @Test
    fun removeAndUndoCloneAndConvertWriteOneRowEach() = runTest {
        val task = checklistTask("A", "B", "C", "D")
        val b = harness.checklist(task.id)[1].id
        lateinit var deleted: ChecklistItemDeleted
        assertEquals(listOf("task_checklist_items DELETE $b"), writesOf { deleted = assertIs(tasks.deleteChecklistItem(b)) })
        assertEquals(1, deleted.deleted.item.position)
        assertEquals(listOf("A", "C", "D"), task.titles())

        val undo = writesOf { assertEquals(1, assertIs<ChecklistItemUpdated>(tasks.restoreChecklistItem(deleted.deleted)).item.position) }
        val back = deleted.deleted.restoredId
        assertEquals(listOf("task_checklist_items INSERT $back"), undo)
        assertEquals(listOf("A", "B", "C", "D"), task.titles())

        val copy = ChecklistItemId.random()
        assertEquals(listOf("task_checklist_items INSERT $copy"), writesOf { tasks.cloneChecklistItem(back, copy) })
        assertEquals(listOf("A", "B", "B", "C", "D"), task.titles())
        assertEquals(
            listOf("task_checklist_items DELETE $copy"),
            writesOf { tasks.convertSubtaskToTask(ConversionSource(copy, task.id), harness.draft(title = "B"), harness.clock.today(), TaskId.random()) },
        )

        // The last item, and an old position past the shortened list, go to the end.
        val d = harness.checklist(task.id)[3].id
        deleted = assertIs(tasks.deleteChecklistItem(d))
        tasks.deleteChecklistItem(harness.checklist(task.id)[0].id)
        tasks.restoreChecklistItem(deleted.deleted)
        assertEquals(listOf("B", "C", "D"), task.titles())
    }

    /** Equal keys can only come from a merge of two devices; the order stays (key, id) and an insert between them fits. */
    @Test
    fun tiedRowsStayOrderedByIdAndAnInsertBetweenThemStillLands() = runTest {
        val task = checklistTask("A")
        database.rawExecute("DELETE FROM task_checklist_items")
        for (id in listOf("c", "a", "b")) {
            database.rawExecute(
                "INSERT INTO task_checklist_items (id, task_id, title, sort_key, created_at, updated_at) VALUES ('$id', '${task.id}', '$id', 'V', 1, 1)",
            )
        }
        assertEquals(listOf("a", "b", "c"), task.titles())
        assertEquals(listOf(0, 1, 2), harness.checklist(task.id).map { it.position })

        val writes = writesOf { tasks.cloneChecklistItem(ChecklistItemId("a"), ChecklistItemId("copy")) }

        assertEquals(listOf("task_checklist_items UPDATE a", "task_checklist_items INSERT copy"), writes)
        assertEquals(listOf("a", "copy", "b", "c"), harness.checklist(task.id).map { it.id.value })
    }

    @Test
    fun generatedOccurrencesCopyTheSeriesKeys() = runTest {
        val first = harness.create(
            harness.draft(due = "2026-12-07", repeat = app.dayflow.task.RepeatRule.WEEKLY).withChecklist("A", "B", "C"),
        )
        harness.prepare("2026-12-07", "2026-12-20")

        val series = database.rawRows("SELECT title, sort_key FROM series_checklist_items ORDER BY sort_key, id")
        assertEquals(listOf("A", "B", "C").zip(SortKeys.initial(3)) { title, key -> listOf<String?>(title, key) }, series)
        val next = database.rawRows("SELECT id FROM tasks WHERE occurrence_date = '2026-12-14'").single().single()
        listOf(first.id.value, next).forEach { id ->
            assertEquals(series, database.rawRows("SELECT title, sort_key FROM task_checklist_items WHERE task_id = '$id' ORDER BY sort_key, id"))
        }
    }

    @Test
    fun anExportWritesRanksAndARestoreKeepsTheOrder() = runTest {
        val list = assertIs<app.dayflow.lists.ListCreated>(lists.createList("Ideas", ListKind.LIST)).list.id
        repeat(5) { lists.addItem(list, "Item $it") }
        lists.moveItem(items(list)[4].id, 1)
        lists.deleteItem(items(list)[2].id)
        categories.moveCategory(CategoryId("random"), 2)
        val task = checklistTask("A", "B", "C")
        save(task) { it.reversed() }

        val exported = RoomBackupStore(database).readSnapshot()

        assertEquals(listOf(0, 1, 2, 3), exported.listItems.map { it.position }.sorted())
        assertEquals(listOf("Item 0", "Item 4", "Item 2", "Item 3"), exported.listItems.sortedBy { it.position }.map { it.title })
        assertEquals(catalog().map { it.id.value }, exported.categories.sortedBy { it.position }.map { it.id })
        assertEquals((0..5).toList(), exported.categories.map { it.position })
        assertEquals(listOf("C", "B", "A"), exported.taskChecklistItems.sortedBy { it.position }.map { it.title })

        val restored = harness.databases.open(harness.databases.newName()).also { it.disableCapture() }
        RoomBackupStore(restored).replaceAll(exported, 1L)
        assertEquals(exported, RoomBackupStore(restored).readSnapshot())
        assertEquals(SortKeys.initial(4), restored.rawRows("SELECT sort_key FROM list_items ORDER BY 1").map { it.single() })
    }

    /** Files from older builds may hold gaps and ties: they restore in (position, id) order and export as 0..n-1. */
    @Test
    fun aRestoreOrdersTiesByIdAndClosesGaps() = runTest {
        val snapshot: BackupSnapshot = populatedSnapshot()
        val first = snapshot.listItems.first()
        val odd = listOf("b" to 7, "a" to 7, "z" to 2, "B" to 7).map { (id, position) ->
            first.copy(id = id, title = id, position = position, linkedTaskId = null)
        }
        val target = harness.databases.open(harness.databases.newName()).also { it.disableCapture() }

        RoomBackupStore(target).replaceAll(snapshot.copy(listItems = odd), 1L)

        assertEquals(listOf("z", "B", "a", "b"), target.rawRows("SELECT id FROM list_items ORDER BY sort_key, id").map { it.single() })
        assertEquals(
            listOf("z" to 0, "B" to 1, "a" to 2, "b" to 3),
            RoomBackupStore(target).readSnapshot().listItems.sortedBy { it.position }.map { it.id to it.position },
        )
    }
}
