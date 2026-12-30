package app.dayflow.sync.push

import app.dayflow.data.AndroidSha1Digest
import app.dayflow.data.CategoryRepository
import app.dayflow.data.EditorDraft
import app.dayflow.data.EditorDraftTab
import app.dayflow.data.EditorReturn
import app.dayflow.data.GoalRepository
import app.dayflow.data.ListRepository
import app.dayflow.data.OccurrenceIds
import app.dayflow.data.RoomEditorDraftStore
import app.dayflow.data.TaskRepository
import app.dayflow.data.TestDatabases
import app.dayflow.data.TransactionBudget
import app.dayflow.data.rawRows
import app.dayflow.sync.RowKey
import app.dayflow.sync.SyncEntity.TASK_ITEM
import app.dayflow.sync.conflict.ConflictAction
import app.dayflow.sync.conflict.ConflictKind
import app.dayflow.sync.conflict.PlannerRepositories
import app.dayflow.sync.conflict.ResolveOutcome
import app.dayflow.sync.conflict.RoomConflictResolver
import app.dayflow.sync.rows.json
import app.dayflow.sync.rows.key
import app.dayflow.sync.rows.live
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.ChecklistItemUnchanged
import app.dayflow.task.ChecklistItemUpdated
import app.dayflow.task.ConversionSource
import app.dayflow.task.DeletedSubtask
import app.dayflow.task.Keep
import app.dayflow.task.RemovedSubtask
import app.dayflow.task.Resolution
import app.dayflow.task.SubtaskConverted
import app.dayflow.task.TaskEditConflicts
import app.dayflow.task.TaskId
import app.dayflow.task.TaskUpdated
import app.dayflow.task.WeekStart
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlinx.datetime.LocalDate
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The ID that Undo gives a subtask is provisional until the server has answered the removal. When the old one stays, whatever
 * still knows the new ID, or was done with the subtask before, means the old one: a further removal and its Undo, an open
 * editor, a stored draft, a conversion, and the changes that the removal took with it.
 */
@RunWith(RobolectricTestRunner::class)
class RestoredSubtaskTest {
    private val databases = TestDatabases()

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private fun phones(block: suspend Phones.() -> Unit) = databases.phones(block)

    private suspend fun Phones.renamedThere() {
        b.scene.planner.edit(lamp, "title" to "Head lamp")
        b.sync()
    }

    /** A removes "Lamp" and brings it back while the removal is on its way. Returns the batch and the provisional ID. */
    private suspend fun Phones.undoneOnTheWay(): Pair<FrozenBatch, RowKey> {
        val deleted = a.delete()
        val batch = a.scene.device.freeze()
        return batch to a.undo(deleted)
    }

    private suspend fun Phone.answer(batch: FrozenBatch) = scene.apply(batch, scene.answer(batch))

    // F001-S1: removed and brought back more than once.

    @Test
    fun aSecondUndoFindsTheSubtaskThatStayed() {
        for (between in listOf("answer", "everything", "restart")) phones {
            renamedThere()
            val (batch, copy) = undoneOnTheWay()
            val again = a.delete(copy)
            a.answer(batch)
            if (between != "answer") a.sync()
            if (between == "restart") a.restart()
            a.tasks.restoreChecklistItem(again)
            repeat(2) { listOf(a, b).forEach { it.sync() } }
            listOf(a, b).forEach { assertEquals(listOf("Socks", "Head lamp", "Map"), it.titles(), between) }
            assertEquals(listOf(lamp, lamp), listOf(a, b).map { it.id("Head lamp") })
            assertEquals(listOf(listOf<String?>("0")), a.database.rawRows("SELECT COUNT(*) FROM sync_conflicts"), between)
            assertEquals(emptyList(), a.scene.device.pendingTransactions())
        }
    }

    /** The answer to the first removal comes after each step in turn. A tick made on the way belongs to the subtask. */
    @Test
    fun threeRemovalsAndUndosLeaveOneSubtask() {
        for (isRefused in listOf(true, false)) for (answerAfter in 1..6) phones {
            val name = "refused $isRefused, answered after step $answerAfter"
            if (isRefused) renamedThere()
            var deleted: DeletedSubtask? = null
            var batch: FrozenBatch? = null
            var id = lamp
            for (step in 1..6) {
                if (step % 2 == 1) {
                    if (step == 3) a.check(id)
                    deleted = a.delete(id)
                    if (step == 1) batch = a.scene.device.freeze()
                } else {
                    a.scene.planner.clock.advanceBy(1.minutes)
                    id = when (val result = a.tasks.restoreChecklistItem(checkNotNull(deleted))) {
                        is ChecklistItemUpdated -> RowKey(TASK_ITEM, result.item.id.value)
                        is ChecklistItemUnchanged -> RowKey(TASK_ITEM, result.item.id.value)
                        else -> error(name)
                    }
                }
                if (step == answerAfter) a.answer(checkNotNull(batch))
                if (step % 2 == 0) id = RowKey(TASK_ITEM, a.database.rawRows("SELECT id FROM task_checklist_items WHERE title LIKE '%amp'").single().single()!!)
            }
            converge()
            assertEquals(listOf("Socks" to false, (if (isRefused) "Head lamp" else "Lamp") to true, "Map" to false), b.items(), name)
            assertNoEntries()
        }
    }

    /** The first removal is taken, the second is refused, and the third is taken back before it was sent. */
    @Test
    fun removalsWithDifferentAnswersLeaveOneSubtask() = phones {
        var deleted = a.delete()
        a.sync()
        a.undo(deleted)
        a.sync()
        b.sync()
        val second = a.id("Lamp")
        b.scene.planner.edit(second, "title" to "Head lamp")
        b.sync()
        deleted = a.delete(second)
        val batch = a.scene.device.freeze()
        val copy = a.undo(deleted)
        a.answer(batch)
        assertEquals(second, a.id("Head lamp"))
        assertIs<ChecklistItemUnchanged>(a.tasks.restoreChecklistItem(deleted))
        deleted = a.delete(second)
        assertTrue(copy != a.undo(deleted))
        converge()
        assertEquals(listOf("Socks", "Head lamp", "Map"), b.titles())
        assertEquals(second, b.id("Head lamp"))
        assertNoEntries()
    }

    // F001-S2: what was changed before a removal that the server refuses.

    private enum class Undo { NEVER, BEFORE, AFTER }

    private suspend fun Phones.assertNotice(undo: Undo) {
        val notices = a.scene.entries().filter { it.kind == ConflictKind.NOTICE }.map { it.code to it.key }
        assertEquals(if (undo == Undo.NEVER) listOf<Pair<String?, RowKey>>(CHANGED to lamp) else emptyList(), notices, "$undo")
    }

    /** The tick and the place merge with the other device's title. The notice stays only where nobody asked for the subtask back. */
    @Test
    fun aTickAndAPlaceFromBeforeARefusedRemovalStay() {
        for (undo in Undo.entries) phones {
            renamedThere()
            a.check(lamp)
            a.scene.planner.edit(lamp, "sort_key" to "a")
            val deleted = a.delete()
            val batch = a.scene.device.freeze()
            if (undo == Undo.BEFORE) a.undo(deleted)
            a.answer(batch)
            assertEquals(listOf("Head lamp" to true, "Socks" to false, "Map" to false), a.items(), "$undo")
            if (undo == Undo.AFTER) assertIs<ChecklistItemUnchanged>(a.tasks.restoreChecklistItem(deleted))
            converge()
            assertEquals(listOf("Head lamp" to true, "Socks" to false, "Map" to false), b.items(), "$undo")
            assertNotice(undo)
            assertEquals(emptyList(), b.scene.entries())
        }
    }

    /** The title was sent with the removal, or before it and refused while the subtask was away. */
    @Test
    fun aTitleFromBeforeARefusedRemovalIsAQuestion() {
        for (undo in Undo.entries) for (isSentFirst in listOf(true, false)) phones {
            val name = "$undo, title sent first: $isSentFirst"
            renamedThere()
            a.scene.planner.edit(lamp, "title" to "Torch")
            val first = if (isSentFirst) a.scene.device.freeze() else null
            val deleted = a.delete()
            val batch = first ?: a.scene.device.freeze()
            if (undo == Undo.BEFORE) a.undo(deleted)
            a.answer(batch)
            a.sync()
            if (undo == Undo.AFTER) assertIs<ChecklistItemUnchanged>(a.tasks.restoreChecklistItem(deleted), name)
            converge()
            assertEquals(listOf("Socks", "Head lamp", "Map"), b.titles(), name)
            val entry = a.scene.entries().single { it.kind == ConflictKind.FIELD }
            assertEquals(Triple("title", json("Torch"), json("Head lamp")), Triple(entry.unit, entry.local, entry.server), name)
            assertNotice(undo)
        }
    }

    // F001-S3: an editor, a draft or a conversion that began with the provisional ID.

    /**
     * The swap comes with the answer to the removal, or before the next batch when nothing of it was sent. A scene cannot be
     * compared any more once [then] has [ended] the process.
     */
    private fun swapped(open: suspend Phones.(RowKey) -> Unit, ended: Boolean = false, then: suspend Phones.(RowKey) -> Unit) {
        for (isSent in listOf(true, false)) phones {
            if (isSent) renamedThere()
            val deleted = a.delete()
            val batch = if (isSent) a.scene.device.freeze() else null
            val copy = a.undo(deleted)
            open(copy)
            if (batch != null) a.answer(batch) else a.sync()
            assertEquals(1, a.database.rawRows("SELECT id FROM task_checklist_items WHERE id = '${lamp.id}'").size)
            then(copy)
            if (!ended) converge()
        }
    }

    private lateinit var editor: Editor

    /** The other device's title was never seen in this editor, so it asks, in the IDs that it knows. The user keeps the own values. */
    private suspend fun Phones.saveMine(editor: Editor, copy: RowKey) {
        val result = a.save(editor)
        if (result is TaskUpdated) return
        val asked = assertIs<TaskEditConflicts>(result)
        val unit = asked.units.single()
        assertEquals(copy.id, unit.ref.itemId)
        assertTrue(asked.stored.items.orEmpty().any { it.id.value == copy.id })
        val mine = Resolution(unit.ref, unit.mine, unit.stored, Keep.MINE)
        assertIs<TaskUpdated>(a.save(editor.copy(edit = editor.edit.copy(resolutions = listOf(mine)))))
    }

    @Test
    fun aRowRemovedInAnOpenEditorIsRemoved() = swapped({ editor = a.open() }) { copy ->
        saveMine(editor.change { filterNot { it.id.value == copy.id } }, copy)
        converge()
        assertEquals(listOf("Socks", "Map"), b.titles())
    }

    @Test
    fun aRowRenamedInAnOpenEditorIsTheSameRow() = swapped({ editor = a.open() }) { copy ->
        val renamed = editor.change { map { if (it.id.value == copy.id) it.copy(title = "Torch") else it } }
        saveMine(renamed, copy)
        converge()
        assertEquals(listOf("Socks", "Torch", "Map"), b.titles())
        assertEquals(lamp, b.id("Torch"))
    }

    @Test
    fun rowsMovedInAnOpenEditorGetTheirOrder() = swapped({ editor = a.open() }) { copy ->
        val moved = editor.change { sortedByDescending { it.id.value == copy.id } }.let { it.copy(draft = it.draft.copy(movedItems = listOf(ChecklistItemId(copy.id)))) }
        assertIs<TaskUpdated>(a.save(moved))
        converge()
        assertEquals(lamp.id, a.database.rawRows("SELECT id FROM task_checklist_items WHERE task_id = '${pack.id}' ORDER BY sort_key").first().single())
        assertEquals(3, b.titles().size)
    }

    private fun drafts(phone: Phone) = RoomEditorDraftStore(phone.database)

    private suspend fun Phone.draft(editor: Editor, removed: List<RemovedSubtask> = emptyList(), conversion: ConversionSource? = null): EditorDraft {
        val task = checkNotNull(tasks.getTask(TaskId(pack.id)))
        return EditorDraft(
            targetTaskId = task.id.takeIf { conversion == null },
            newTaskId = TaskId(LAMP_TASK.id).takeIf { conversion != null },
            editorReturn = EditorReturn.WEEK, detailReturn = null, listId = null, tab = EditorDraftTab.WEEK,
            viewedWeek = WeekStart.containing(LocalDate(2027, 1, 4)), title = "Pack", category = checkNotNull(task.categoryId), notes = "",
            contentMode = task.contentMode, weekStart = task.weekStart, dueDate = null, repeatRule = null, weekdays = emptySet(), reminderAt = null,
            moreExpanded = false, initialCategory = checkNotNull(task.categoryId), initialWeekStart = task.weekStart,
            updatedAt = scene.planner.clock.now(), items = editor.draft.checklist.takeIf { conversion == null }.orEmpty(), removedItems = removed,
            baseline = editor.edit.baseline.takeIf { conversion == null }, movedItems = editor.draft.movedItems, conversion = conversion,
        )
    }

    /** Stored before the swap, or a moment after it by the delayed save of the open editor. After a restart only the draft is left. */
    @Test
    fun aStoredDraftKnowsTheSubtaskThatStayed() {
        for (isLate in listOf(true, false)) {
            lateinit var draft: EditorDraft
            swapped({ copy ->
                val open = a.open()
                val row = open.draft.checklist.single { it.id.value == copy.id }
                val changed = open.change { map { if (it.id == row.id) it.copy(title = "Torch") else it } }
                draft = a.draft(changed.copy(draft = changed.draft.copy(movedItems = listOf(row.id))))
                if (!isLate) drafts(a).save(draft)
            }, ended = true) {
                if (isLate) drafts(a).save(draft)
                a.restart()
                val stored = assertNotNull(drafts(a).load())
                assertEquals(draft.items.map { it.title }, stored.items.map { it.title })
                assertEquals(listOf(socks.id, lamp.id, map.id), stored.items.map { it.id.value })
                assertEquals(listOf(socks.id, lamp.id, map.id), stored.baseline?.items.orEmpty().map { it.id.value })
                assertEquals(listOf(lamp.id), stored.movedItems.map { it.value })
            }
        }
    }

    @Test
    fun aStoredRemovalAndConversionKnowTheSubtaskThatStayed() {
        for (isConversion in listOf(true, false)) for (isLate in listOf(true, false)) {
            lateinit var draft: EditorDraft
            swapped({ copy ->
                val open = a.open()
                val index = open.draft.checklist.indexOfFirst { it.id.value == copy.id }
                val row = open.draft.checklist[index]
                draft = if (isConversion) a.draft(open, conversion = ConversionSource(row.id, TaskId(pack.id)))
                else a.draft(open.change { this - row }, removed = listOf(RemovedSubtask(row, index)))
                if (!isLate) drafts(a).save(draft)
            }, ended = true) {
                if (isLate) drafts(a).save(draft)
                a.restart()
                val stored = assertNotNull(drafts(a).load())
                val known = if (isConversion) stored.conversion?.itemId else stored.removedItems.single().item.id
                assertEquals(lamp.id, known?.value)
            }
        }
    }

    /** F001-S8: the editor of the new task was opened before the swap and saved after it. */
    @Test
    fun aConversionThatSpansTheSwapTakesTheSubtaskWithIt() = swapped({}) { copy ->
        assertTrue(assertIs<SubtaskConverted>(a.convert(copy)).sourceRemoved)
        converge()
        assertEquals(listOf("Socks", "Map"), b.titles())
        assertEquals("Lamp", b.scene.planner.value(LAMP_TASK, "title"))
        assertNoEntries()
    }

    /** F001-S8: saved before the answer. The subtask is a task here, so the other device's change of it is a question. */
    @Test
    fun aConversionBeforeTheAnswerMovesOntoTheSubtaskThatStayed() {
        for (isRefused in listOf(true, false)) phones {
            if (isRefused) renamedThere()
            val (batch, copy) = undoneOnTheWay()
            assertTrue(assertIs<SubtaskConverted>(a.convert(copy)).sourceRemoved)
            a.answer(batch)
            converge()
            if (isRefused) {
                assertEquals(listOf("Socks", "Head lamp", "Map"), b.titles())
                assertEquals(1, a.scene.entries().size, "the conversion is asked about")
            } else {
                assertEquals(listOf("Socks", "Map"), b.titles())
                assertEquals("Lamp", b.scene.planner.value(LAMP_TASK, "title"))
                assertNoEntries()
            }
        }
    }

    /** F001-S8: without room between its neighbors the restored subtask gives them new places, in one group. */
    @Test
    fun anUndoThatMovesItsNeighborsKeepsOneSubtask() {
        for (isRefused in listOf(true, false)) phones {
            val twins = listOf(key(TASK_ITEM, 90), key(TASK_ITEM, 105))
            account.commit(*twins.mapIndexed { i, it -> live(it, 0, "task_id" to pack.id, "title" to "Twin $i", "sort_key" to "d") }.toTypedArray())
            all.forEach { it.scene.pull() }
            if (isRefused) renamedThere()
            val before = a.titles()
            val deleted = a.delete()
            val batch = a.scene.device.freeze()
            val small = TaskRepository(a.database, a.scene.planner.clock, OccurrenceIds(AndroidSha1Digest), budget = TransactionBudget(1))
            a.scene.planner.clock.advanceBy(1.minutes)
            assertIs<ChecklistItemUpdated>(small.restoreChecklistItem(deleted))
            assertTrue(a.database.rawRows("SELECT DISTINCT intent FROM sync_outbox WHERE group_id IS NOT NULL").single().single()!!.contains("reorder"))
            assertEquals(before, a.titles())
            a.answer(batch)
            converge()
            val expected = before.map { if (isRefused && it == "Lamp") "Head lamp" else it }
            assertEquals(expected, b.titles())
            assertNoEntries()
        }
    }

    // F001-S6: a removal that is set aside.

    private fun Phone.resolver() = RoomConflictResolver(
        database, scene.epoch,
        PlannerRepositories(tasks, ListRepository(database, scene.planner.clock), CategoryRepository(database, scene.planner.clock), GoalRepository(database, scene.planner.clock)),
        scene.planner.clock, { LocalDate(2027, 1, 4) }, runtime = scene.runtime,
    )

    @Test
    fun aDiscardedRemovalAfterAnUndoLeavesOneSubtask() = phones {
        val deleted = a.delete()
        a.scene.device.freeze()
        val entry = a.scene.device.builder.parkFrozen(UNSYNCABLE)
        a.undo(deleted)
        assertEquals(ResolveOutcome.Done, a.resolver().resolve(entry, ConflictAction.DISCARD, null))
        assertTrue(a.scene.runtime.value.resync)
        a.scene.resynchronize()
        converge()
        assertEquals(listOf("Socks", "Lamp", "Map"), a.titles())
        assertEquals(lamp, a.id("Lamp"))
        assertNoEntries()
    }

    @Test
    fun aRemovalThatWasSetAsideAndTakenBackLeavesNoEntry() = phones {
        val deleted = a.delete()
        a.scene.device.freeze()
        a.scene.device.builder.parkFrozen(UNSYNCABLE)
        a.undo(deleted)
        a.sync()
        assertEquals(listOf("Socks", "Lamp", "Map"), a.titles())
        assertEquals(lamp, a.id("Lamp"))
        converge()
        assertNoEntries()
    }

    // F001-S7.

    /** Both removed it. The Undo that comes before the pull took nothing back in the account, and the one after it makes a new subtask. */
    @Test
    fun anUndoOfASubtaskThatIsGoneThereDependsOnTheOrder() {
        for (isPulledFirst in listOf(true, false)) phones {
            val deleted = a.delete()
            b.delete()
            b.sync()
            if (isPulledFirst) a.scene.pull()
            a.undo(deleted)
            converge()
            assertEquals(if (isPulledFirst) listOf("Socks", "Lamp", "Map") else listOf("Socks", "Map"), a.titles())
            assertNoEntries()
        }
    }
}
