package app.dayflow.sync.push

import app.dayflow.data.toChecklistItems
import app.dayflow.data.TaskRepository
import app.dayflow.data.TestDatabases
import app.dayflow.data.rawRows
import app.dayflow.sync.RowKey
import app.dayflow.sync.SyncEntity.TASK
import app.dayflow.sync.SyncEntity.TASK_ITEM
import app.dayflow.sync.rows.key
import app.dayflow.sync.rows.live
import app.dayflow.task.ChangeScope
import app.dayflow.task.ChecklistDraftItem
import app.dayflow.task.ChecklistItemDeleted
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.ChecklistItemUpdated
import app.dayflow.task.ConversionSource
import app.dayflow.task.ConvertSubtaskResult
import app.dayflow.task.DeletedSubtask
import app.dayflow.task.EditContext
import app.dayflow.task.EditTaskResult
import app.dayflow.task.TaskBaseline
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.taskBaseline
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate

internal val pack = key(TASK, 101)
internal val socks = key(TASK_ITEM, 102)
internal val lamp = key(TASK_ITEM, 103)
internal val map = key(TASK_ITEM, 104)

/** One device with the app's own repository. */
internal class Phone(val scene: PushScene) {
    var tasks = TaskRepository(scene.device.database, scene.planner.clock)
        private set
    val database get() = scene.device.database

    suspend fun delete(id: RowKey = lamp): DeletedSubtask {
        scene.planner.clock.advanceBy(1.minutes)
        return assertIs<ChecklistItemDeleted>(tasks.deleteChecklistItem(ChecklistItemId(id.id))).deleted
    }

    suspend fun undo(deleted: DeletedSubtask): RowKey {
        scene.planner.clock.advanceBy(1.minutes)
        return RowKey(TASK_ITEM, assertIs<ChecklistItemUpdated>(tasks.restoreChecklistItem(deleted)).item.id.value)
    }

    suspend fun check(id: RowKey, checked: Boolean = true) {
        scene.planner.clock.advanceBy(1.minutes)
        assertIs<ChecklistItemUpdated>(tasks.setChecklistItemChecked(ChecklistItemId(id.id), checked))
    }

    /** As the engine runs: what waits goes first, then the account's changes come. */
    suspend fun sync() {
        scene.pushAll()
        scene.pull()
        scene.pushAll()
    }

    /** Ends the process: only the file is left. */
    suspend fun restart() {
        scene.device.reopen()
        tasks = TaskRepository(database, scene.planner.clock)
    }

    /** What the editor of the task opens with. */
    suspend fun open(): Editor {
        val task = checkNotNull(tasks.getTask(TaskId(pack.id)))
        val items = database.taskChecklistDao().findItems(pack.id).toChecklistItems()
        val draft = TaskDraft(
            title = task.title, categoryId = task.categoryId, notes = null, weekStart = task.weekStart, dueDate = task.dueDate,
            contentMode = task.contentMode, checklist = items.map { ChecklistDraftItem(it.id, it.title, it.sourceListId, it.sourceItemId) },
            priority = task.priority, plannedTime = task.plannedTime, goalId = task.goalId,
        )
        return Editor(draft, EditContext(taskBaseline(task, items)))
    }

    suspend fun save(editor: Editor): EditTaskResult {
        scene.planner.clock.advanceBy(1.minutes)
        return tasks.editTask(TaskId(pack.id), editor.draft, ChangeScope.THIS_OCCURRENCE, LocalDate(2027, 1, 4), editor.edit)
    }

    /** "Convert to task" of [item], up to its save. */
    suspend fun convert(item: RowKey, title: String = "Lamp"): ConvertSubtaskResult {
        scene.planner.clock.advanceBy(1.minutes)
        val task = checkNotNull(tasks.getTask(TaskId(pack.id)))
        val draft = TaskDraft(title = title, categoryId = task.categoryId, notes = null, weekStart = task.weekStart)
        return tasks.convertSubtaskToTask(ConversionSource(ChecklistItemId(item.id), task.id), draft, LocalDate(2027, 1, 4), TaskId(LAMP_TASK.id))
    }

    /** The subtasks in order: title and tick. */
    suspend fun items(): List<Pair<String, Boolean>> =
        database.rawRows("SELECT title, checked_at FROM task_checklist_items WHERE task_id = '${pack.id}' ORDER BY sort_key, id").map { it[0]!! to (it[1] != null) }

    suspend fun titles(): List<String> = items().map { it.first }

    suspend fun id(title: String): RowKey =
        RowKey(TASK_ITEM, database.rawRows("SELECT id FROM task_checklist_items WHERE title = '$title'").single().single()!!)

    suspend fun tombstones(): Set<String> =
        database.rawRows("SELECT id FROM sync_tombstones WHERE entity = 'task_checklist_item'").map { it.single()!! }.toSet()
}

internal class Phones(val a: Phone, val b: Phone) {
    val account get() = a.scene.account
    val all get() = listOf(a, b)

    /** Until nobody has anything left to say. Nothing waits, and both show what the account holds. */
    suspend fun converge() {
        repeat(2) { all.forEach { it.sync() } }
        all.forEach { it.scene.assertConverged() }
        assertEquals(a.items(), b.items())
        assertEquals(a.tombstones(), b.tombstones())
    }

    suspend fun assertNoEntries() = all.forEach { assertEquals(emptyList(), it.scene.entries()) }
}

/** "Socks", "Lamp" and "Map" of the task "Pack", on both devices. */
internal fun TestDatabases.phones(block: suspend Phones.() -> Unit) = runBlocking {
    val first = PushScene.open(this@phones)
    first.account.commit(live(pack, 0, "title" to "Pack", "content_mode" to "checklist", "notes" to null))
    first.account.commit(
        live(socks, 0, "task_id" to pack.id, "title" to "Socks", "sort_key" to "b"),
        live(lamp, 0, "task_id" to pack.id, "title" to "Lamp", "sort_key" to "d"),
        live(map, 0, "task_id" to pack.id, "title" to "Map", "sort_key" to "f"),
    )
    val second = PushScene.open(this@phones, existing = first.account)
    listOf(first, second).forEach { it.pull() }
    Phones(Phone(first), Phone(second)).block()
}

/** An open editor: what was typed, and what it opened with. */
internal data class Editor(val draft: TaskDraft, val edit: EditContext<TaskBaseline>) {
    fun change(items: List<ChecklistDraftItem>.() -> List<ChecklistDraftItem>) = copy(draft = draft.copy(checklist = draft.checklist.items()))
}

/** The task that a conversion makes. */
internal val LAMP_TASK = key(TASK, 190)
