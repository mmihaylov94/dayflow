package app.dayflow.live

import app.dayflow.lists.ItemAdded
import app.dayflow.lists.ListCreated
import app.dayflow.lists.ListId
import app.dayflow.lists.ListItemId
import app.dayflow.lists.ListKind
import app.dayflow.sync.conflict.ConflictAction
import app.dayflow.sync.conflict.ConflictKind
import app.dayflow.task.ChecklistItemDeleted
import app.dayflow.task.ChecklistItemUpdated
import app.dayflow.task.TaskId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.uuid.Uuid
import kotlinx.coroutines.flow.first
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Scenarios 17 and 18: subtasks that move between tasks, and rows that move within a list. */
@RunWith(RobolectricTestRunner::class)
class SubtaskLiveTest : LiveTest() {
    // Their own names, because the account keeps what an earlier run left.
    private val lamp = "Lamp ${Uuid.random()}"
    private val rope = "Rope ${Uuid.random()}"

    /** The editor's way to move a subtask: it leaves one task and joins another with the ID it had. */
    private suspend fun LiveDevice.move(title: String, from: TaskId, to: TaskId, index: Int = 0) {
        val moved = draft(from).checklist.single { it.title == title }
        edit(from) { copy(checklist = checklist - moved) }
        edit(to) { copy(checklist = checklist.toMutableList().apply { add(index.coerceAtMost(size), moved) }) }
    }

    /** [title] is once in the whole account, under [task], on both devices. */
    private suspend fun LiveScene.assertOnlyIn(task: TaskId, title: String, vararg on: LiveDevice = arrayOf(a, b)) = on.forEach { device ->
        val holders = device.rows().filter { (_, values) -> values["title"]?.toString() == "\"$title\"" }
            .map { (_, values) -> values["task_id"].toString().trim('"') }
        assertEquals(listOf(task.value), holders, "where ${device.name} has $title")
    }

    @Test
    fun aSubtaskThatMovesOutBackAndOutAgainStaysOne() = live("user2") {
        val pack = a.create(draft("Pack", items = arrayOf("Socks", lamp, "Map")))
        val load = a.create(draft("Load", items = arrayOf("Tent")))
        converge()

        a.move(lamp, pack, load)
        a.sync()
        b.sync()
        assertOnlyIn(load, lamp)

        b.move(lamp, load, pack, index = 1)
        // A does not know that yet and changes the subtask where it still has it.
        a.edit(load) { copy(title = "Load the car") }
        b.sync()
        a.sync()
        converge()
        assertOnlyIn(pack, lamp)
        assertEquals(listOf("Socks", lamp, "Map"), a.titles(pack))

        // Removed here, moved again there.
        a.tick()
        assertIs<ChecklistItemDeleted>(a.tasks.deleteChecklistItem(a.item(pack, lamp).id))
        b.move(lamp, pack, load)
        a.sync()
        b.sync()
        converge()
        assertOnlyIn(load, lamp)

        // The move is undone, which is a move back.
        b.move(lamp, load, pack, index = 1)
        converge(b, a)
        assertOnlyIn(pack, lamp)
        assertNoEntries()
    }

    @Test
    fun aRemovedSubtaskThatIsRestoredStaysOneHoweverFarTheRemovalWasSent() = live("user2") {
        val pack = a.create(draft("Pack", items = arrayOf("Socks", rope, "Map")))
        converge()

        a.tick()
        val unsent = assertIs<ChecklistItemDeleted>(a.tasks.deleteChecklistItem(a.item(pack, rope).id)).deleted
        assertIs<ChecklistItemUpdated>(a.tasks.restoreChecklistItem(unsent))
        converge()
        assertOnlyIn(pack, rope)

        a.tick()
        val sent = assertIs<ChecklistItemDeleted>(a.tasks.deleteChecklistItem(a.item(pack, rope).id)).deleted
        converge()
        assertEquals(listOf("Socks", "Map"), b.titles(pack))
        a.tick()
        assertIs<ChecklistItemUpdated>(a.tasks.restoreChecklistItem(sent))
        converge()
        assertEquals(listOf("Socks", rope, "Map"), b.titles(pack))
        assertOnlyIn(pack, rope)
        assertNoEntries()
    }

    private suspend fun LiveScene.groceries(): Pair<ListId, Map<String, ListItemId>> {
        val list = assertIs<ListCreated>(a.lists.createList("Groceries", ListKind.LIST)).list.id
        val items = listOf("Bread", "Milk", "Eggs", "Rice", "Tea").associateWith { title ->
            a.tick()
            assertIs<ItemAdded>(a.lists.addItem(list, title)).item.id
        }
        converge()
        return list to items
    }

    private suspend fun LiveDevice.order(list: ListId) = assertNotNull(lists.observeList(list).first()).items.map { it.title }

    @Test
    fun differentRowsThatMoveConvergeWithoutAQuestion() = live("user2") {
        val (list, items) = groceries()
        a.lists.moveItem(items.getValue("Bread"), 4)
        b.lists.moveItem(items.getValue("Tea"), 0)
        converge()
        assertEquals(listOf("Tea", "Milk", "Eggs", "Rice", "Bread"), a.order(list))
        assertEquals(a.order(list), b.order(list))
        assertNoEntries()
    }

    @Test
    fun theSameRowMovedTwiceAsksOnTheSecondDevice() = live("user2") {
        val (list, items) = groceries()
        a.lists.moveItem(items.getValue("Milk"), 4)
        b.lists.moveItem(items.getValue("Milk"), 0)
        converge()
        assertEquals(listOf("Bread", "Eggs", "Rice", "Tea", "Milk"), b.order(list))
        assertNoEntries(a)
        val entry = b.entries().single()
        assertEquals(ConflictKind.FIELD to "sort_key", entry.kind to entry.unit)

        b.choose(ConflictAction.KEEP_MINE)
        converge(b, a)
        assertEquals(listOf("Milk", "Bread", "Eggs", "Rice", "Tea"), a.order(list))
        assertNoEntries()
    }
}
