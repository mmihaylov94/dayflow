package app.dayflow.live

import app.dayflow.data.rawRows
import app.dayflow.goals.GoalDraft
import app.dayflow.goals.GoalId
import app.dayflow.goals.GoalKind
import app.dayflow.sync.conflict.ConflictAction
import app.dayflow.sync.conflict.ConflictKind
import app.dayflow.sync.rules.text
import app.dayflow.sync.RowKey
import app.dayflow.sync.SyncEntity
import app.dayflow.task.CategoryId
import app.dayflow.task.ChangeScope
import app.dayflow.task.DeleteCategoryResult
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.TaskDeleted
import app.dayflow.task.TaskId
import app.dayflow.task.ChecklistItemUpdated
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.uuid.Uuid
import kotlinx.datetime.LocalDate
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Scenario 20: a delete on one device against a change on the other (M4, M5, M12, M15, M16), and what the user can choose then. */
@RunWith(RobolectricTestRunner::class)
class DeleteLiveTest : LiveTest() {
    // Their own names, because the account keeps what an earlier run left.
    private val run = Uuid.random()
    private val far = "Run far $run"
    private val home = "Run home $run"
    private val aloud = "Read aloud $run"
    private val paint = "Paint $run"
    private val build = "Build $run"

    private suspend fun LiveDevice.delete(id: TaskId, scope: ChangeScope = ChangeScope.THIS_OCCURRENCE) {
        tick()
        assertIs<TaskDeleted>(tasks.deleteTask(id, scope))
    }

    private suspend fun LiveScene.daily(title: String): Map<String, TaskId> {
        val first = a.create(draft(title).copy(repeat = RepeatSchedule(RepeatRule.DAILY)))
        converge()
        val series = checkNotNull(a.task(first).occurrence).seriesId.value
        return a.database.rawRows("SELECT occurrence_date, id FROM tasks WHERE series_id = '$series'").associate { it[0]!! to TaskId(it[1]!!) }
    }

    /** The entry has the whole row, with what the user made of it. */
    private suspend fun assertKept(device: LiveDevice, id: TaskId, title: String) {
        val entry = device.entries().single()
        assertEquals(ConflictKind.DELETED to RowKey(SyncEntity.TASK, id.value), entry.kind to entry.key)
        assertEquals(title, entry.snapshot?.rows?.get(entry.key)?.text("title"))
    }

    /** The tasks with [title], which are the same on both devices. */
    private suspend fun LiveScene.titled(title: String): List<TaskId> {
        converge()
        val (here, there) = listOf(a, b).map { device ->
            device.rows().filter { (key, values) -> key.entity == SyncEntity.TASK && values.text("title") == title }.keys.map { TaskId(it.id) }
        }
        assertEquals(here.toSet(), there.toSet())
        assertNoEntries()
        return here
    }

    @Test
    fun aDeletedOccurrenceAgainstAnEdit() = live("user4") {
        val days = daily("Run")
        val day = days.getValue("2027-01-06")
        a.delete(day)
        b.edit(day) { copy(title = far) }
        converge()
        assertKept(b, day, far)
        assertNoEntries(a)
        assertNull(b.tasks.getTask(day))
        b.choose(ConflictAction.RESTORE_ONE_OFF)
        val restored = titled(far).single()
        assertEquals(LocalDate(2027, 1, 6) to null, a.task(restored).let { it.dueDate to it.occurrence })

        // The other way around, the edit is there first and the delete is taken back.
        val other = days.getValue("2027-01-07")
        b.edit(other) { copy(title = home) }
        b.sync()
        a.delete(other)
        converge()
        assertEquals(home, a.task(other).title)
        assertEquals(ConflictKind.NOTICE to "changed", a.entries().single().let { it.kind to it.code })
        a.choose(ConflictAction.DELETE_AGAIN)
        assertEquals(emptyList(), titled(home))
    }

    @Test
    fun aDeletedRestOfASeriesAgainstAnEdit() = live("user4") {
        val days = daily("Read")
        val day = days.getValue("2027-01-08")
        a.delete(days.getValue("2027-01-06"), ChangeScope.THIS_AND_FOLLOWING)
        b.edit(day) { copy(title = aloud) }
        converge()
        assertKept(b, day, aloud)
        assertNoEntries(a)
        listOf(a, b).forEach { device ->
            assertEquals(listOf("2027-01-04", "2027-01-05"), days.filterValues { device.tasks.getTask(it) != null }.keys.sorted(), device.name)
        }
        b.choose(ConflictAction.DISCARD)
        assertEquals(emptyList(), titled(aloud))
    }

    @Test
    fun aDeletedCategoryAgainstANewTaskInIt() = live("user4") {
        val garden = CategoryId(Uuid.random().toString())
        a.categories.createCategory(garden, "Garden ${garden.value.take(4)}")
        val old = a.create(draft("Weed").copy(categoryId = garden))
        converge()

        a.tick()
        val usage = assertNotNull(a.categories.categoryUsage(garden))
        assertIs<DeleteCategoryResult.CategoryDeleted>(a.categories.deleteCategory(garden, usage, category))
        val new = b.create(draft("Water").copy(categoryId = garden))
        converge()

        listOf(a, b).forEach { device -> listOf(old, new).forEach { assertEquals(category, device.task(it).categoryId, device.name) } }
        assertNoEntries(a)
        assertTrue(b.entries().isNotEmpty() && b.entries().all { it.kind == ConflictKind.NOTICE && it.code == "category_replaced" })
    }

    @Test
    fun aDeletedGoalAgainstANewLink() = live("user4") {
        val goal = GoalId.random()
        a.goals.createGoal(GoalDraft("Read more", GoalKind.LINKED_TASKS, "5"), goal)
        val task = a.create(draft("Library"))
        converge()

        a.goals.deleteGoal(goal)
        b.goals.linkTask(goal, task)
        assertEquals(goal, b.task(task).goalId)
        converge()

        assertEquals(listOf(null, null), listOf(a, b).map { it.task(task).goalId })
        assertNoEntries(a)
        assertEquals(ConflictKind.NOTICE to "goal_deleted", b.entries().single().let { it.kind to it.code })
    }

    @Test
    fun aDeletedTaskAgainstAChangedSubtask() = live("user4") {
        val first = a.create(draft(paint, items = arrayOf("Brush", "Tape")))
        val second = a.create(draft(build, items = arrayOf("Wood", "Glue")))
        converge()

        a.delete(first)
        b.tick()
        assertIs<ChecklistItemUpdated>(b.tasks.setChecklistItemChecked(b.item(first, "Tape").id, true))
        converge()
        assertNoEntries(a)
        assertNull(b.tasks.getTask(first))
        val entry = b.entries().single()
        assertEquals(ConflictKind.DELETED to RowKey(SyncEntity.TASK, first.value), entry.kind to entry.key)
        val kept = assertNotNull(entry.snapshot).rows.values.single { it.text("title") == "Tape" }
        assertNotNull(kept.text("checked_at"))
        b.choose(ConflictAction.RESTORE)
        val restored = titled(paint).single()
        assertEquals(listOf("Brush" to false, "Tape" to true), a.items(restored).map { it.title to it.isChecked })

        b.tick()
        b.edit(second) { copy(checklist = checklist + subtask("Nails")) }
        b.sync()
        a.delete(second)
        converge()
        assertEquals(listOf("Wood", "Glue", "Nails"), a.titles(second))
        assertEquals(ConflictKind.NOTICE to "changed", a.entries().single().let { it.kind to it.code })
        a.choose(ConflictAction.DELETE_AGAIN)
        assertEquals(emptyList(), titled(build))
    }
}
