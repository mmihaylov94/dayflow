package app.dayflow.data

import app.dayflow.lists.ItemAdded
import app.dayflow.lists.ItemScheduled
import app.dayflow.lists.ListCreated
import app.dayflow.lists.ListKind
import app.dayflow.task.ChangeScope
import app.dayflow.task.ChecklistItemDeleted
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.ChecklistItemUpdated
import app.dayflow.task.ConversionSource
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.SubtaskConverted
import app.dayflow.task.Task
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.TaskUpdated
import app.dayflow.task.searchKey
import app.dayflow.testing.today
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Every write path keeps `tasks.title_key`, `tasks.notes_key` and `task_checklist_items.title_key` equal to
 * `searchKey` of their source column (V2 section 3, AC-CS19): Unicode lowercase, which SQLite's ASCII-only `lower()`
 * cannot produce for Cyrillic. [assertKeys] reads every row past the mapping after each path.
 */
@RunWith(RobolectricTestRunner::class)
class SearchKeyInvariantTest {

    private val harness = RepositoryHarness()
    private val repository get() = harness.repository
    private val today get() = harness.clock.today()

    @AfterTest
    fun tearDown() {
        harness.close()
    }

    /** Asserts every stored key equals the key of its source, and returns the number of rows checked. */
    private suspend fun assertKeys(stage: String): Int {
        val tasks = harness.database.rawRows("SELECT id, title, title_key, notes, notes_key FROM tasks")
        tasks.forEach { (id, title, titleKey, notes, notesKey) ->
            assertEquals(searchKey(title!!), titleKey, "$stage: title_key of task $id ($title)")
            assertEquals(notes?.let(::searchKey), notesKey, "$stage: notes_key of task $id (notes $notes)")
        }
        val items = harness.database.rawRows("SELECT id, title, title_key FROM task_checklist_items")
        items.forEach { (id, title, titleKey) ->
            assertEquals(searchKey(title!!), titleKey, "$stage: title_key of item $id ($title)")
        }
        return tasks.size + items.size
    }

    private suspend fun keyOf(id: TaskId): String? = harness.database.rawRows("SELECT title_key FROM tasks WHERE id = '${id.value}'").single().single()

    @Test
    fun createStoresUnicodeLowercaseKeysAndANullNotesKeyForNoNotes() = runTest {
        val withNotes = harness.create(harness.draft(title = "РАБОТА Проект İstanbul", notes = "Бележки: ВАЖНО\nвтори ред"))
        val noNotes = harness.create(harness.draft(title = "Plain TITLE"))

        assertEquals(2, assertKeys("create"))
        assertEquals("работа проект i̇stanbul", keyOf(withNotes.id), "Cyrillic is folded, which SQLite lower() would not do")
        assertEquals(
            listOf(null, null),
            harness.database.rawRows("SELECT notes, notes_key FROM tasks WHERE id = '${noNotes.id.value}'").single(),
        )
        assertEquals("бележки: важно\nвтори ред", harness.database.rawRows("SELECT notes_key FROM tasks WHERE id = '${withNotes.id.value}'").single().single())
    }

    @Test
    fun createWithAChecklistStoresItemKeys() = runTest {
        val task = harness.create(harness.draft(title = "Пазар").withChecklist("ХЛЯБ", "Milk 2%", "  Яйца  "))

        assertEquals(4, assertKeys("create checklist"))
        assertEquals(
            listOf("хляб", "milk 2%", "яйца"),
            harness.database.rawRows("SELECT title_key FROM task_checklist_items WHERE task_id = '${task.id.value}' ORDER BY sort_key, id").map { it.single() },
        )
    }

    @Test
    fun editRewritesTheKeysWhenTheTitleOrNotesChange() = runTest {
        val task = harness.create(harness.draft(title = "Old", notes = "Old NOTES"))

        assertIs<TaskUpdated>(repository.editTask(task.id, draftOf(task).copy(title = "НОВО Заглавие", notes = "НОВИ Бележки"), today = today))
        assertEquals(1, assertKeys("edit title and notes"))
        assertEquals("ново заглавие", keyOf(task.id))

        val stored = checkNotNull(repository.getTask(task.id))
        assertIs<TaskUpdated>(repository.editTask(task.id, draftOf(stored).copy(notes = null), today = today))
        assertKeys("edit notes removed")
        assertEquals(listOf(null), harness.database.rawRows("SELECT notes_key FROM tasks").map { it.single() })
    }

    @Test
    fun editThatOnlyChangesTheCategoryOrWeekLeavesTheKeysCorrect() = runTest {
        val task = harness.create(harness.draft(title = "Keep ТИТЛА", notes = "Keep НОТЕС"))

        assertIs<TaskUpdated>(repository.editTask(task.id, draftOf(task).copy(categoryId = app.dayflow.task.CategoryId("fitness")), today = today))
        assertKeys("edit category")
        assertIs<TaskUpdated>(repository.editTask(task.id, draftOf(task).copy(weekStart = null, dueDate = null), today = today))
        assertKeys("edit to the Backlog")
    }

    @Test
    fun switchingBetweenNotesAndChecklistKeepsTheKeysRight() = runTest {
        val task = harness.create(harness.draft(title = "Режим", notes = "Бележка"))
        val toChecklist = draftOf(task).withChecklist("ПЪРВО", "Второ").copy(notes = null)

        assertIs<TaskUpdated>(repository.editTask(task.id, toChecklist, today = today))
        assertKeys("notes to checklist")

        val stored = checkNotNull(repository.getTask(task.id))
        assertIs<TaskUpdated>(repository.editTask(task.id, draftOf(stored).copy(notes = "Пак БЕЛЕЖКА", contentMode = app.dayflow.task.TaskContentMode.NOTES), today = today))
        assertKeys("checklist to notes")
    }

    @Test
    fun checklistAddRenameAndReorderKeepEveryItemKey() = runTest {
        val task = harness.create(harness.draft(title = "Списък").withChecklist("Едно", "Две", "Три"))
        val base = harness.checklistDraftOf(task)

        val renamed = base.copy(checklist = base.checklist.mapIndexed { i, item -> if (i == 1) item.copy(title = "ДВЕ Преименувано") else item })
        assertIs<TaskUpdated>(repository.editTask(task.id, renamed, today = today))
        assertKeys("rename")
        assertEquals("две преименувано", harness.database.rawRows("SELECT title_key, ${positionSql("task_checklist_items")} FROM task_checklist_items WHERE position = 1").single().first())

        val reordered = harness.checklistDraftOf(checkNotNull(repository.getTask(task.id))).let { it.copy(checklist = it.checklist.reversed()) }
        assertIs<TaskUpdated>(repository.editTask(task.id, reordered, today = today))
        assertKeys("reorder")

        val added = harness.checklistDraftOf(checkNotNull(repository.getTask(task.id))).let {
            it.copy(checklist = it.checklist + checklistDraftItem("НОВ Елемент"))
        }
        assertIs<TaskUpdated>(repository.editTask(task.id, added, today = today))
        assertEquals(5, assertKeys("add"))
    }

    @Test
    fun generatedOccurrencesAndTheirSubtasksCarryTheKeys() = runTest {
        harness.create(
            harness.draft(title = "ЕжеДневно Задание", notes = "Всеки ДЕН", due = "2026-12-07", repeat = RepeatRule.DAILY)
                .withChecklist("Сутрин", "ВЕЧЕР").copy(notes = null),
            today = date("2026-12-07"),
        )
        harness.create(harness.draft(title = "Седмично ПОВТОРЕНИЕ", notes = "Бележки ПОВТОР", due = "2026-12-07", repeat = RepeatRule.WEEKLY))

        harness.prepare("2026-12-07", "2026-12-28")

        val checked = assertKeys("generation")
        assertTrue(checked > 20, "many generated rows were checked: $checked")
        assertTrue(harness.database.rawRows("SELECT 1 FROM task_checklist_items").size >= 14, "generated occurrences carry subtasks")
    }

    @Test
    fun splittingASeriesAtAnOccurrenceKeepsTheKeysOfBothPieces() = runTest {
        val first = harness.create(
            harness.draft(title = "Серия ЗАГЛАВИЕ", notes = "Серия БЕЛЕЖКА", due = "2026-12-07", repeat = RepeatRule.DAILY),
            today = date("2026-12-07"),
        )
        harness.prepare("2026-12-07", "2026-12-20")
        val second = harness.tasks().first { it.occurrence?.occurrenceDate == date("2026-12-09") }

        val edit = repository.editTask(
            second.id,
            draftOf(second).copy(title = "РАЗДЕЛЕНО Заглавие", notes = "Ново БЕЛЕЖКА"),
            ChangeScope.THIS_AND_FOLLOWING,
            date("2026-12-09"),
        )

        assertIs<TaskUpdated>(edit)
        harness.prepare("2026-12-09", "2026-12-30")
        assertKeys("split")
        assertEquals(
            setOf("серия заглавие", "разделено заглавие"),
            harness.database.rawRows("SELECT DISTINCT title_key FROM tasks").map { it.single() }.toSet(),
        )
        assertEquals("серия заглавие", keyOf(first.id))
    }

    @Test
    fun addingARepeatToAPlainTaskAndRestartingAStoppedSeriesKeepsTheKeys() = runTest {
        val task = harness.create(harness.draft(title = "Еднократна ЗАДАЧА", notes = "ЕДНА бележка", due = "2026-12-08"))

        val added = repository.editTask(task.id, draftOf(task).copy(repeat = RepeatSchedule(RepeatRule.WEEKLY)), ChangeScope.THIS_AND_FOLLOWING, today)
        assertIs<TaskUpdated>(added)
        assertKeys("repeat added")

        val stored = checkNotNull(repository.getTask(task.id))
        val stopped = repository.editTask(stored.id, draftOf(stored).copy(repeat = null, title = "СПРЯНА"), ChangeScope.THIS_AND_FOLLOWING, today)
        assertIs<TaskUpdated>(stopped)
        assertKeys("repeat stopped")

        val stoppedTask = checkNotNull(repository.getTask(task.id))
        val restarted = repository.editTask(stoppedTask.id, draftOf(stoppedTask).copy(repeat = RepeatSchedule(RepeatRule.DAILY), title = "РЕСТАРТ"), ChangeScope.THIS_AND_FOLLOWING, today)
        assertIs<TaskUpdated>(restarted)
        harness.prepare("2026-12-07", "2026-12-20")
        assertKeys("repeat restarted")
    }

    @Test
    fun cloningAndRestoringASubtaskKeepTheItemKeys() = runTest {
        val task = harness.create(harness.draft(title = "Клон").withChecklist("ПЪРВИ", "Втори"))
        val items = harness.checklist(task.id)

        val clone = assertIs<ChecklistItemUpdated>(repository.cloneChecklistItem(items[0].id, ChecklistItemId.random()))
        assertEquals(3, harness.checklist(task.id).size)
        assertKeys("clone")
        assertEquals(clone.item.title, harness.database.rawRows("SELECT title FROM task_checklist_items WHERE id = '${clone.item.id.value}'").single().single())

        val deleted = assertIs<ChecklistItemDeleted>(repository.deleteChecklistItem(items[1].id)).deleted
        assertKeys("delete")
        assertIs<ChecklistItemUpdated>(repository.restoreChecklistItem(deleted))
        assertEquals(4, assertKeys("restore"))
        assertEquals("втори", harness.database.rawRows("SELECT title_key FROM task_checklist_items WHERE id = '${deleted.restoredId.value}'").single().single())
    }

    @Test
    fun convertingASubtaskToATaskStoresKeysForTheNewTask() = runTest {
        val parent = harness.create(harness.draft(title = "Родител").withChecklist("Купи ХЛЯБ", "Друго"))
        val item = harness.checklist(parent.id).first()
        val id = TaskId.random()

        val converted = repository.convertSubtaskToTask(
            ConversionSource(item.id, parent.id),
            harness.draft(title = "Купи ХЛЯБ", notes = "От ПЕКАРНАТА"),
            today,
            id,
        )

        assertIs<SubtaskConverted>(converted)
        assertKeys("conversion")
        assertEquals("купи хляб", keyOf(id))
        assertEquals("от пекарната", harness.database.rawRows("SELECT notes_key FROM tasks WHERE id = '${id.value}'").single().single())
    }

    @Test
    fun schedulingAListItemStoresTheTitleKeyAndNoNotesKey() = runTest {
        val lists = ListRepository(harness.database, harness.clock)
        val list = assertIs<ListCreated>(lists.createList("Идеи", ListKind.LIST)).list
        val item = assertIs<ItemAdded>(lists.addItem(list.id, "Йога СУТРИН")).item

        val scheduled = assertIs<ItemScheduled>(lists.scheduleItem(item.id, app.dayflow.task.CategoryId("fitness"), weekOf("2026-12-07")))

        assertKeys("scheduleItem")
        assertEquals("йога сутрин", keyOf(scheduled.task.id))
        assertEquals(listOf(null), harness.database.rawRows("SELECT notes_key FROM tasks WHERE id = '${scheduled.task.id.value}'").map { it.single() })
    }

    @Test
    fun completingMovingAndReopeningNeverTouchTheKeys() = runTest {
        val task = harness.create(harness.draft(title = "Движение ТЕСТ", notes = "Движение НОТЕС"))
        val before = harness.database.rawRows("SELECT id, title_key, notes_key FROM tasks")

        repository.completeTask(task.id, OpenSubtaskChoice.KEEP_OPEN)
        repository.reopenTask(task.id)
        repository.moveTasks(setOf(task.id), null)

        assertEquals(before, harness.database.rawRows("SELECT id, title_key, notes_key FROM tasks"))
        assertKeys("complete, reopen and move")
    }

    @Test
    fun theKeysSurviveReopeningTheFile() = runTest {
        harness.create(harness.draft(title = "Рестарт ПРОЦЕС", notes = "ПРОЦЕС бележка"))
        val before = harness.database.rawRows("SELECT id, title_key, notes_key FROM tasks")

        harness.reopen()

        assertEquals(before, harness.database.rawRows("SELECT id, title_key, notes_key FROM tasks"))
        assertKeys("after reopen")
    }
}
