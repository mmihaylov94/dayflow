package app.dayflow.live

import app.dayflow.lists.ItemAdded
import app.dayflow.lists.ListCreated
import app.dayflow.lists.ListId
import app.dayflow.lists.ListItemId
import app.dayflow.lists.ListKind
import app.dayflow.sync.RowKey
import app.dayflow.sync.RunOutcome
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.conflict.ConflictAction
import app.dayflow.sync.conflict.ConflictKind
import app.dayflow.task.ChecklistItemDeleted
import app.dayflow.task.ChecklistItemNotFound
import app.dayflow.task.ChecklistItemUnchanged
import app.dayflow.task.ChecklistItemUpdated
import app.dayflow.task.DeletedSubtask
import app.dayflow.task.TaskDeleted
import app.dayflow.task.TaskId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.minutes
import kotlin.uuid.Uuid
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonPrimitive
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

    // One Undo brings back one subtask, whatever became of its removal and whatever the other device did with it.

    private suspend fun LiveDevice.remove(task: TaskId, title: String): DeletedSubtask {
        tick()
        return assertIs<ChecklistItemDeleted>(tasks.deleteChecklistItem(item(task, title).id)).deleted
    }

    private suspend fun LiveDevice.undo(deleted: DeletedSubtask): String {
        tick()
        return assertIs<ChecklistItemUpdated>(tasks.restoreChecklistItem(deleted)).item.id.value
    }

    private suspend fun LiveDevice.rename(task: TaskId, title: String, to: String) {
        edit(task) { copy(checklist = checklist.map { if (it.title == title) it.copy(title = to) else it }) }
    }

    /** "Socks", the rope and "Map" on both devices, and the rope's ID. */
    private suspend fun LiveScene.packed(): Pair<TaskId, String> {
        val pack = a.create(draft("Pack", items = arrayOf("Socks", rope, "Map")))
        converge()
        return pack to a.item(pack, rope).id.value
    }

    /** Both devices and the server have exactly these subtasks of [task], and nobody is asked anything. */
    private suspend fun LiveScene.assertItems(task: TaskId, vararg titles: String) {
        listOf(a, b).forEach { assertEquals(titles.toList(), it.titles(task), it.name) }
        assertEquals(a.items(task).map { it.id }, b.items(task).map { it.id })
        assertNoEntries()
    }

    @Test
    fun anUndoBeforeTheFirstSyncKeepsTheOtherDevicesTitleInBothOrders() = live("user2") {
        for (isFirst in listOf(true, false)) {
            val (pack, id) = packed()
            b.rename(pack, rope, lamp)
            a.undo(a.remove(pack, rope))
            if (isFirst) converge() else converge(b, a)
            assertItems(pack, "Socks", lamp, "Map")
            assertEquals(id, a.item(pack, lamp).id.value)
        }
    }

    /** The other device's title is in the account, so the server refuses the removal while its answer is awaited. */
    @Test
    fun anUndoWhileTheRemovalIsRefusedKeepsOneSubtaskAndItsChanges() = live("user2") {
        val (pack, id) = packed()
        b.rename(pack, rope, lamp)
        b.sync()
        val deleted = a.remove(pack, rope)
        a.network.requests.clear()
        a.network.onAnswer = { sent ->
            if (sent.isPush) {
                a.network.onAnswer = {}
                val copy = a.undo(deleted)
                assertNotEquals(id, copy)
                a.tick()
                assertIs<ChecklistItemUpdated>(a.tasks.setChecklistItemChecked(a.item(pack, rope).id, true))
            }
        }
        converge()
        assertItems(pack, "Socks", lamp, "Map")
        listOf(a, b).forEach { assertEquals(id to true, it.item(pack, lamp).let { item -> item.id.value to item.isChecked }) }
        assertEquals(1, a.network.pushes.flatMap { it.operations }.count { it.string("kind") == "delete" })
        assertEquals(0, a.network.pushes.flatMap { it.operations }.count { it.string("kind") == "create" })
        assertIs<ChecklistItemUnchanged>(a.tasks.restoreChecklistItem(deleted))
    }

    @Test
    fun anUndoAfterTheRemovalWasRefusedAddsNothing() = live("user2") {
        val (pack, id) = packed()
        b.rename(pack, rope, lamp)
        b.sync()
        val deleted = a.remove(pack, rope)
        a.sync()
        assertEquals(listOf("Socks", lamp, "Map"), a.titles(pack))
        // Reported until the user takes the removal back.
        assertEquals(ConflictKind.NOTICE, a.entries().single().kind)
        assertEquals(id, assertIs<ChecklistItemUnchanged>(a.tasks.restoreChecklistItem(deleted)).item.id.value)
        converge()
        assertItems(pack, "Socks", lamp, "Map")
    }

    /** F001-S1: removed, restored and removed again before the server refuses the first removal, then restored once more. */
    @Test
    fun aSecondUndoAfterARefusedRemovalAddsNothing() = live("user2") {
        val (pack, id) = packed()
        b.rename(pack, rope, lamp)
        b.sync()
        val first = a.remove(pack, rope)
        var second: DeletedSubtask? = null
        a.network.onAnswer = { sent ->
            if (sent.isPush) {
                a.network.onAnswer = {}
                a.undo(first)
                second = a.remove(pack, rope)
            }
        }
        a.sync()
        a.restart()
        a.tick()
        assertEquals(id, assertIs<ChecklistItemUnchanged>(a.tasks.restoreChecklistItem(assertNotNull(second))).item.id.value)
        converge()
        assertItems(pack, "Socks", lamp, "Map")
        assertEquals(id, a.item(pack, lamp).id.value)
    }

    /** F001-S2: the tick was made just before the removal, and nobody presses Undo. */
    @Test
    fun aTickFromBeforeARefusedRemovalReachesTheOtherDevice() = live("user2") {
        val (pack, id) = packed()
        b.rename(pack, rope, lamp)
        b.sync()
        a.tick()
        assertIs<ChecklistItemUpdated>(a.tasks.setChecklistItemChecked(a.item(pack, rope).id, true))
        a.remove(pack, rope)
        converge()
        listOf(a, b).forEach { device ->
            assertEquals(listOf("Socks", lamp, "Map"), device.titles(pack), device.name)
            assertEquals(id to true, device.item(pack, lamp).let { it.id.value to it.isChecked }, device.name)
        }
        assertEquals(ConflictKind.NOTICE, a.entries().single().kind)
        assertNoEntries(b)
    }

    /** F001-N1: the server refuses the title while the deletion of its task waits, then the deletion, and takes it the second time. */
    @Test
    fun aTitleRefusedBeforeItsTaskIsDeletedIsAskedAbout() = live("user2") {
        val (pack, id) = packed()
        b.rename(pack, rope, lamp)
        b.sync()
        val torch = "Torch ${Uuid.random()}"
        a.rename(pack, rope, torch)
        a.network.onAnswer = { sent ->
            if (sent.isPush) {
                a.network.onAnswer = {}
                a.tick()
                assertIs<TaskDeleted>(a.tasks.deleteTask(pack))
            }
        }
        converge()
        listOf(a, b).forEach { assertEquals(listOf("Socks", lamp, "Map"), it.titles(pack), it.name) }
        assertEquals(setOf(ConflictKind.FIELD to id, ConflictKind.NOTICE to pack.value), a.entries().map { it.kind to it.key.id }.toSet())
        val question = a.entries().single { it.kind == ConflictKind.FIELD }
        assertEquals(listOf(JsonPrimitive(torch), JsonPrimitive(lamp)), listOf(question.local, question.server))
        assertEquals(listOf(ConflictAction.KEEP_MINE, ConflictAction.KEEP_OTHER), a.conflicts().single { it.id == question.id }.actions)
        assertNoEntries(b)

        a.tick()
        assertIs<TaskDeleted>(a.tasks.deleteTask(pack))
        converge()
        listOf(a, b).forEach { assertNull(it.tasks.getTask(pack), it.name) }
        assertEquals(ConflictKind.NOTICE, a.entries().single().kind, "nothing of the refused title is left to decide")
        a.choose(ConflictAction.DISMISS)
        assertNoEntries()
    }

    /** F001-R1: renamed, removed and then deleted with its task, all offline. The server refuses both deletions. */
    @Test
    fun aTitleInARefusedRemovalUnderADeletedTaskIsAskedAbout() = live("user2") {
        val (pack, id) = packed()
        b.rename(pack, rope, lamp)
        b.sync()
        val torch = "Torch ${Uuid.random()}"
        a.rename(pack, rope, torch)
        a.remove(pack, torch)
        a.tick()
        assertIs<TaskDeleted>(a.tasks.deleteTask(pack))
        converge()
        listOf(a, b).forEach { assertEquals(listOf("Socks", lamp, "Map"), it.titles(pack), it.name) }
        val question = a.entries().single { it.kind == ConflictKind.FIELD }
        assertEquals(listOf(id, JsonPrimitive(torch), JsonPrimitive(lamp)), listOf(question.key.id, question.local, question.server))
        assertEquals(listOf(ConflictAction.KEEP_MINE, ConflictAction.KEEP_OTHER), a.conflicts().single { it.id == question.id }.actions)
        assertNoEntries(b)
    }

    /** The app ends before the answer to the removal, which the server took or refused. The next start sends the same bytes. */
    @Test
    fun anUndoAfterALostAnswerAndARestartMakesOneSubtask() = live("user2") {
        for (isRefused in listOf(true, false)) {
            val (pack, id) = packed()
            if (isRefused) {
                b.rename(pack, rope, lamp)
                b.sync()
            }
            val deleted = a.remove(pack, rope)
            a.network.requests.clear()
            a.dieBeforeAnswer { it.isPush }
            val copy = a.undo(deleted)
            a.restart()
            a.sync()
            val (first, second) = a.network.pushes
            assertEquals(first.batchId to first.bytes.toList(), second.batchId to second.bytes.toList())
            converge()
            assertItems(pack, "Socks", if (isRefused) lamp else rope, "Map")
            assertEquals(if (isRefused) id else copy, a.items(pack)[1].id.value)
            assertEquals(if (isRefused) null else "deleted", b.tombstones()[RowKey(SyncEntity.TASK_ITEM, id)])
        }
    }

    @Test
    fun anUndoSurvivesALostAnswerAndAReset() = live("user2") {
        val (pack, id) = packed()
        val deleted = a.remove(pack, rope)
        backend.post("/sync/drop-response", "email" to persona.email, "installationId" to a.installationId)
        assertEquals(RunOutcome.OFFLINE, a.run())
        val copy = a.undo(deleted)
        backend.post("/generation/raise", "email" to persona.email)
        a.clock.advanceBy(1.minutes)
        converge()
        assertItems(pack, "Socks", rope, "Map")
        assertEquals(copy, b.item(pack, rope).id.value)
        assertEquals("deleted", b.tombstones()[RowKey(SyncEntity.TASK_ITEM, id)])
    }

    @Test
    fun twoSubtasksWithOneTitleStayTwoAfterAnUndo() = live("user2") {
        val pack = a.create(draft("Pack", items = arrayOf("Socks", rope, rope, "Map")))
        converge()
        val (first, twin) = a.items(pack).filter { it.title == rope }
        b.tick()
        assertIs<ChecklistItemUpdated>(b.tasks.setChecklistItemChecked(first.id, true))
        b.sync()
        a.tick()
        val deleted = assertIs<ChecklistItemDeleted>(a.tasks.deleteChecklistItem(first.id)).deleted
        a.undo(deleted)
        converge()
        assertItems(pack, "Socks", rope, rope, "Map")
        assertEquals(listOf(first.id to true, twin.id to false), b.items(pack).filter { it.title == rope }.map { it.id to it.isChecked })
    }

    /** Undo was used, and then the subtask was removed again: that is the last word. */
    @Test
    fun aSubtaskRemovedAgainAfterAnUndoStaysRemoved() = live("user2") {
        val (pack, _) = packed()
        val deleted = a.remove(pack, rope)
        a.undo(deleted)
        a.sync()
        a.remove(pack, rope)
        assertIs<ChecklistItemNotFound>(a.tasks.restoreChecklistItem(deleted))
        converge()
        assertIs<ChecklistItemNotFound>(a.tasks.restoreChecklistItem(deleted))
        converge()
        assertItems(pack, "Socks", "Map")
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
