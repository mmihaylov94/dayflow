package app.dayflow.live

import app.dayflow.data.GroupKind
import app.dayflow.data.WriteIntent
import app.dayflow.lists.ItemAdded
import app.dayflow.lists.ItemUpdated
import app.dayflow.lists.ItemsImported
import app.dayflow.lists.ListCreated
import app.dayflow.lists.ListKind
import app.dayflow.sync.RowKey
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.conflict.ConflictAction
import app.dayflow.sync.conflict.ConflictEntry
import app.dayflow.sync.conflict.ConflictKind
import app.dayflow.sync.conflict.IntendedChange
import app.dayflow.sync.conflict.IntendedOp
import app.dayflow.sync.push.UnitChange
import app.dayflow.task.CategoryId
import app.dayflow.task.CategoryWriteResult
import app.dayflow.task.ChecklistItemDeleted
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.ChecklistItemUpdated
import app.dayflow.task.ConversionSource
import app.dayflow.task.SubtaskConverted
import app.dayflow.task.TaskId
import app.dayflow.task.TasksMoved
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.uuid.Uuid
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.put
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Open point of the plan: the server takes an `edit` group for every kind of write that can exceed one transaction. The
 * limit is lowered to one change, and one test has more than the real 400. `occurrence_generate` is in [SeriesLiveTest].
 */
@RunWith(RobolectricTestRunner::class)
class LargeWriteLiveTest : LiveTest() {
    /** Two devices of which the first puts at most one change into a transaction. */
    private fun small(block: suspend LiveScene.() -> Unit) = live("user1", isJoined = false) {
        a = device("A", transactionLimit = 1)
        join(a)
        join(b)
        block()
    }

    /** That what waits is one `edit` group of [type], and that the server and the other device take it. */
    private suspend fun LiveScene.assertTaken(type: String) {
        assertEquals(setOf(type), a.waitingGroups("edit"))
        converge()
        assertNoEntries()
    }

    @Test
    fun aNewTaskAndASavedOne() = small {
        val task = a.create(draft("Move house", items = arrayOf("Boxes", "Van", "Keys")))
        assertTaken("task_create")
        a.edit(task) { copy(title = "Move", checklist = checklist.drop(1) + subtask("Tape") + subtask("Lunch")) }
        assertTaken("task_save")
        assertEquals(listOf("Van", "Keys", "Tape", "Lunch"), b.titles(task))
    }

    @Test
    fun aSubtaskThatBecomesATaskAfterItWasRemoved() = small {
        val parent = a.create(draft("Party", items = arrayOf("Cake")))
        converge()
        val source = a.item(parent, "Cake").id
        a.tick()
        assertIs<ChecklistItemDeleted>(a.tasks.deleteChecklistItem(source))
        converge()
        val id = TaskId(Uuid.random().toString())
        a.tick()
        val converted = a.tasks.convertSubtaskToTask(
            ConversionSource(source, parent), draft("Bake a cake", items = arrayOf("Flour", "Eggs", "Sugar")), a.today, id,
        )
        assertFalse(assertIs<SubtaskConverted>(converted).sourceRemoved)
        assertTaken("subtask_convert")
        assertEquals(listOf("Flour", "Eggs", "Sugar"), b.titles(id))
    }

    @Test
    fun tasksAddedToAListAndItemsThatShareAPlace() = small {
        val tasks = listOf("Soap", "Paper", "Salt").map { a.create(draft(it)) }
        val list = assertIs<ListCreated>(a.lists.createList("Household", ListKind.LIST)).list.id
        converge()
        a.tick()
        assertIs<ItemsImported>(a.lists.addFromTasks(list, tasks.toSet()))
        assertTaken("items_import")

        // Both devices add items at the end, so those get the same places.
        for (device in listOf(a, b)) {
            repeat(3) {
                device.tick()
                assertIs<ItemAdded>(device.lists.addItem(list, "${device.name} $it"))
            }
        }
        converge()
        val items = assertNotNull(a.lists.observeList(list).first()).items
        val last = items.last()
        a.tick()
        // Between the two that share a place, all of the rows there need new ones.
        assertIs<ItemUpdated>(a.lists.moveItem(last.id, 4))
        assertTaken("reorder")
        val (here, there) = listOf(a, b).map { device -> assertNotNull(device.lists.observeList(list).first()).items.map { it.title } }
        assertEquals(here, there)
    }

    @Test
    fun categoriesAndSubtasksThatShareAPlace() = small {
        val names = listOf("Attic", "Barn", "Cellar").map { "$it ${Uuid.random().toString().take(4)}" }
        for (device in listOf(a, b)) {
            names.forEach {
                assertIs<CategoryWriteResult.Saved>(device.categories.createCategory(CategoryId(Uuid.random().toString()), "$it ${device.name}"))
            }
        }
        converge()
        val catalog = a.catalog()
        val first = catalog.indexOfFirst { it.name.startsWith("Attic") && it.name.contains(names[0]) }
        assertIs<CategoryWriteResult.Saved>(a.categories.moveCategory(catalog.last().id, first + 1))
        assertTaken("reorder")
        assertEquals(a.catalog().map { it.id }, b.catalog().map { it.id })

        val task = a.create(draft("Fix", items = arrayOf("Door")))
        converge()
        for (device in listOf(a, b)) {
            device.edit(task) { copy(checklist = checklist + subtask("${device.name} hinge")) }
            device.edit(task) { copy(checklist = checklist + subtask("${device.name} lock")) }
        }
        converge()
        a.tick()
        val shared = a.items(task)[1]
        assertIs<ChecklistItemUpdated>(a.tasks.cloneChecklistItem(shared.id, ChecklistItemId.random()))
        assertTaken("reorder")
        assertEquals(a.titles(task), b.titles(task))
    }

    /** A move is no group: each transaction holds as many tasks as fit, so one that stays behind does not stop the others. */
    @Test
    fun aMoveInSeveralTransactions() = small {
        val tasks = listOf("Sweep", "Mop", "Dust").map { a.create(draft(it, due = null)) }
        converge()
        a.tick()
        assertIs<TasksMoved>(a.tasks.moveTasks(tasks.toSet(), THIS_WEEK.next()))
        assertEquals(emptySet(), a.waitingGroups("edit"))
        converge()
        tasks.forEach { assertEquals(THIS_WEEK.next(), b.task(it).weekStart) }
        assertNoEntries()
    }

    /**
     * The server keeps no completion flag on an unfinished task, so the app's own untick finds none to clear and never gets
     * this large. The transaction it would make is written here with plain ticks.
     */
    @Test
    fun manySubtasksUntickedTogether() = small {
        val task = a.create(draft("Check", items = arrayOf("Oil", "Tyres", "Lights", "Brakes")))
        val ticked = a.items(task).take(3)
        ticked.forEach {
            a.tick()
            assertIs<ChecklistItemUpdated>(a.tasks.setChecklistItemChecked(it.id, true))
        }
        converge()
        a.tick()
        a.write(WriteIntent(GroupKind.EDIT, "items_untick") { put("taskId", task.value) }) {
            ticked.forEach { a.database.taskChecklistDao().updateChecked(it.id.value, null, false, a.clock.now().toEpochMilliseconds()) }
        }
        assertTaken("items_untick")
        assertEquals(listOf(false, false, false, false), b.items(task).map { it.isChecked })
    }

    /**
     * A choice that writes several rows at once. The entry is put there: the changes that lead to one without a type of its own
     * are those of a rule only the server knows.
     */
    @Test
    fun aChangeKeptInAConflict() = small {
        val task = a.create(draft("Bake", items = arrayOf("Flour", "Sugar")))
        converge()
        val (flour, sugar) = a.items(task).map { RowKey(SyncEntity.TASK_ITEM, it.id.value) }
        val rows = a.rows()
        val added = RowKey(SyncEntity.TASK_ITEM, Uuid.random().toString())
        val change = IntendedChange(
            declared = null,
            ops = listOf(
                IntendedOp(RowKey(SyncEntity.TASK, task.value), "update", mapOf("title" to UnitChange(JsonPrimitive("Bake"), JsonPrimitive("Bake bread")))),
                IntendedOp(added, "create", values = JsonObject(rows.getValue(sugar) + mapOf("title" to JsonPrimitive("Yeast"), "sort_key" to JsonPrimitive("z")))),
                IntendedOp(flour, "delete", base = rows.getValue(flour)),
            ),
        )
        a.put(
            ConflictEntry(
                Uuid.random().toString(), ConflictKind.INVARIANT, "rule", RowKey(SyncEntity.TASK, task.value), null, null, null, null, null,
                change.toJson(), a.clock.now(),
            ),
        )
        a.choose(ConflictAction.KEEP_MINE)
        assertTaken("restore")
        assertEquals("Bake bread", b.task(task).title)
        assertEquals(listOf("Sugar", "Yeast"), b.titles(task))
    }

    /** More changes than any ordinary batch may have, with the real limit. */
    @Test
    fun aTaskWithMoreThanFourHundredSubtasks() = live("user1") {
        val titles = (1..401).map { "Step $it" }
        val task = a.create(draft("Long", items = titles.toTypedArray()))
        assertEquals(setOf("task_create"), a.waitingGroups("edit"))
        a.sync()
        val push = a.network.pushes.single()
        assertEquals(1, push.body.getValue("changes").jsonArray.size)
        converge()
        assertEquals(titles, b.titles(task))
        assertNoEntries()
    }
}
