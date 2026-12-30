package app.dayflow.sync.push

import app.dayflow.data.TestDatabases
import app.dayflow.data.rawRows
import app.dayflow.sync.SyncEntity.TASK_ITEM
import app.dayflow.sync.bootstrap.BootstrapScene
import app.dayflow.sync.conflict.ConflictKind
import app.dayflow.sync.rows.gone
import app.dayflow.sync.rows.json
import app.dayflow.sync.rows.key
import app.dayflow.sync.rows.live
import app.dayflow.sync.rules.text
import app.dayflow.task.ChecklistItemNotFound
import app.dayflow.task.ChecklistItemUnchanged
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.TaskId
import app.dayflow.task.TaskUpdated
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.time.Duration.Companion.minutes
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A subtask that is removed and brought back with Undo stays one subtask on every device, however far the removal was sent
 * and whatever another device did with the subtask meanwhile.
 */
@RunWith(RobolectricTestRunner::class)
class SubtaskUndoSyncTest {
    private val databases = TestDatabases()

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private fun phones(block: suspend Phones.() -> Unit) = databases.phones(block)

    // Nothing of the removal was sent.

    @Test
    fun anUndoBeforeTheFirstSyncKeepsWhatTheOtherDeviceChanged() {
        for (isFirst in listOf(true, false)) phones {
            b.scene.planner.edit(lamp, "title" to "Head lamp")
            a.undo(a.delete())
            assertEquals(listOf("Socks", "Lamp", "Map"), a.titles())
            (if (isFirst) listOf(a, b) else listOf(b, a)).forEach { it.sync() }
            converge()
            assertEquals(listOf("Socks", "Head lamp", "Map"), a.titles(), "A first: $isFirst")
            assertNoEntries()
        }
    }

    /** The account's change came while the subtask was away, so it was not shown. */
    @Test
    fun anUndoAfterThePullOfAnotherDevicesChangeBringsItsValues() = phones {
        b.scene.planner.edit(lamp, "title" to "Head lamp")
        b.sync()
        val deleted = a.delete()
        a.scene.pull()
        a.undo(deleted)
        a.sync()
        assertEquals(listOf("Socks", "Head lamp", "Map"), a.titles())
        converge()
        assertNoEntries()
    }

    @Test
    fun anUndoWithNothingElseChangedLeavesTheAccountAsItWas() = phones {
        val before = account.rows.getValue(lamp)
        a.undo(a.delete())
        converge()
        assertEquals(before, account.rows.getValue(lamp))
        assertEquals(listOf("Socks", "Lamp", "Map"), b.titles())
        assertNoEntries()
    }

    /** What the user did before the removal and after the Undo is all theirs, and the other device's title stands beside it. */
    @Test
    fun changesAroundTheUndoStayAndMerge() {
        for (isFirst in listOf(true, false)) phones {
            b.scene.planner.edit(lamp, "title" to "Head lamp")
            a.check(lamp)
            val copy = a.undo(a.delete())
            a.scene.planner.edit(copy, "sort_key" to "a")
            (if (isFirst) listOf(a, b) else listOf(b, a)).forEach { it.sync() }
            converge()
            assertEquals(listOf("Head lamp" to true, "Socks" to false, "Map" to false), a.items(), "A first: $isFirst")
            assertNoEntries()
        }
    }

    // The removal is on its way.

    @Test
    fun aRefusedRemovalAfterAnUndoLeavesOneSubtask() = phones {
        b.scene.planner.edit(lamp, "title" to "Head lamp")
        b.sync()
        val deleted = a.delete()
        val batch = a.scene.device.freeze()
        a.undo(deleted)
        a.scene.apply(batch, a.scene.answer(batch))
        assertEquals(listOf("Socks", "Head lamp", "Map"), a.titles())
        assertIs<ChecklistItemUnchanged>(a.tasks.restoreChecklistItem(deleted))
        converge()
        assertEquals(listOf("Socks", "Head lamp", "Map"), a.titles())
        assertNoEntries()
    }

    /** The tick and the title from before the removal went with it. The tick merges, and the title is a question. */
    @Test
    fun aRefusedRemovalKeepsTheChangesItWasSentWith() = phones {
        b.scene.planner.edit(lamp, "title" to "Head lamp")
        b.sync()
        a.check(lamp)
        a.scene.planner.edit(lamp, "title" to "Torch")
        val deleted = a.delete()
        val batch = a.scene.device.freeze()
        a.undo(deleted)
        a.scene.apply(batch, a.scene.answer(batch))
        converge()
        assertEquals(listOf("Socks" to false, "Head lamp" to true, "Map" to false), a.items())
        val entry = a.scene.entry()
        assertEquals(ConflictKind.FIELD to "title", entry.kind to entry.unit)
        assertEquals(json("Torch") to json("Head lamp"), entry.local to entry.server)
        assertEquals(emptyList(), b.scene.entries())
    }

    /** The same when the title was sent before the removal, and its refusal came while the subtask was away. */
    @Test
    fun aRefusedTitleComesBackAsAQuestion() = phones {
        b.scene.planner.edit(lamp, "title" to "Head lamp")
        b.sync()
        a.scene.planner.edit(lamp, "title" to "Torch")
        val batch = a.scene.device.freeze()
        val deleted = a.delete()
        a.undo(deleted)
        a.scene.apply(batch, a.scene.answer(batch))
        converge()
        assertEquals(listOf("Socks", "Head lamp", "Map"), a.titles())
        val entry = a.scene.entry()
        assertEquals(Triple(ConflictKind.FIELD, json("Torch"), json("Head lamp")), Triple(entry.kind, entry.local, entry.server))
    }

    /** Ticked, moved and renamed after the Undo, also with a group. The other device's title stands beside it. */
    @Test
    fun changesOfTheRestoredSubtaskMoveOntoTheOneThatStayed() = phones {
        b.scene.planner.edit(lamp, "title" to "Head lamp")
        b.sync()
        val deleted = a.delete()
        val batch = a.scene.device.freeze()
        val copy = a.undo(deleted)
        a.scene.planner.edit(copy, "sort_key" to "a")
        a.scene.planner.clock.advanceBy(1.minutes)
        assertIs<TaskUpdated>(a.tasks.completeTask(TaskId(pack.id), OpenSubtaskChoice.COMPLETE_ALL))
        a.scene.apply(batch, a.scene.answer(batch))
        assertEquals(listOf("Head lamp" to true, "Socks" to true, "Map" to true), a.items())
        converge()
        assertEquals(listOf("Head lamp" to true, "Socks" to true, "Map" to true), b.items())
        assertNoEntries()
    }

    @Test
    fun aRestoredSubtaskThatWasRenamedOnBothSidesIsAQuestion() = phones {
        b.scene.planner.edit(lamp, "title" to "Head lamp")
        b.sync()
        val deleted = a.delete()
        val batch = a.scene.device.freeze()
        a.scene.planner.edit(a.undo(deleted), "title" to "Torch")
        a.scene.apply(batch, a.scene.answer(batch))
        converge()
        assertEquals(listOf("Socks", "Head lamp", "Map"), a.titles())
        val entry = a.scene.entry()
        assertEquals(Triple(ConflictKind.FIELD, json("Torch"), json("Head lamp")), Triple(entry.kind, entry.local, entry.server))
    }

    @Test
    fun aRestoredSubtaskThatWasRemovedAgainStaysTheOldQuestion() = phones {
        b.scene.planner.edit(lamp, "title" to "Head lamp")
        b.sync()
        val deleted = a.delete()
        val batch = a.scene.device.freeze()
        a.delete(a.undo(deleted))
        a.scene.apply(batch, a.scene.answer(batch))
        a.sync()
        assertEquals(ConflictKind.NOTICE to CHANGED, a.scene.entry().let { it.kind to it.code })
        converge()
        assertEquals(listOf("Socks", "Head lamp", "Map"), a.titles())
    }

    // The server has removed it.

    @Test
    fun anUndoAfterTheRemovalWasTakenMakesOneNewSubtask() = phones {
        val deleted = a.delete()
        a.sync()
        val restored = a.undo(deleted)
        assertNotEquals(lamp, restored)
        converge()
        assertEquals(listOf("Socks", "Lamp", "Map"), b.titles())
        assertEquals(restored, b.id("Lamp"))
        assertEquals(setOf(lamp.id), b.tombstones())
        assertNoEntries()
    }

    /** The other device's title meets a removed subtask. It is kept as a question there, and the restored one stays alone. */
    @Test
    fun aChangeOfTheRemovedSubtaskIsAQuestionOnTheOtherDevice() = phones {
        b.scene.planner.edit(lamp, "title" to "Head lamp")
        val deleted = a.delete()
        a.sync()
        a.undo(deleted)
        a.sync()
        b.sync()
        converge()
        assertEquals(listOf("Socks", "Lamp", "Map"), b.titles())
        val entry = b.scene.entry()
        assertEquals(ConflictKind.DELETED to "Head lamp", entry.kind to entry.snapshot?.rows?.get(lamp)?.text("title"))
        assertEquals(emptyList(), a.scene.entries())
    }

    @Test
    fun anUndoAfterTheRemovalWasRefusedAddsNothing() = phones {
        b.scene.planner.edit(lamp, "title" to "Head lamp")
        b.sync()
        val deleted = a.delete()
        a.sync()
        assertEquals(listOf("Socks", "Head lamp", "Map"), a.titles())
        assertEquals(lamp.id, assertIs<ChecklistItemUnchanged>(a.tasks.restoreChecklistItem(deleted)).item.id.value)
        converge()
        assertEquals(listOf("Socks", "Head lamp", "Map"), b.titles())
    }

    // Lost answers, restarts and resets.

    @Test
    fun anUndoAfterALostAnswerMakesOneSubtask() {
        for (isRefused in listOf(true, false)) phones {
            if (isRefused) {
                b.scene.planner.edit(lamp, "title" to "Head lamp")
                b.sync()
            }
            val deleted = a.delete()
            val batch = a.scene.device.freeze()
            val lost = a.scene.answer(batch)
            a.undo(deleted)
            // The same bytes, and the server repeats what it said.
            a.scene.device.assertUnchanged(batch)
            a.scene.apply(batch, lost)
            converge()
            assertEquals(listOf("Socks", if (isRefused) "Head lamp" else "Lamp", "Map"), a.titles())
            assertNoEntries()
        }
    }

    @Test
    fun anUndoSurvivesARestart() {
        for (isRefused in listOf(true, false)) for (isFrozen in listOf(true, false)) phones {
            if (isRefused) {
                b.scene.planner.edit(lamp, "title" to "Head lamp")
                b.sync()
            }
            val deleted = a.delete()
            val batch = if (isFrozen) a.scene.device.freeze() else null
            a.undo(deleted)
            a.restart()
            if (batch != null) {
                a.scene.device.assertUnchanged(batch)
                a.scene.apply(batch, a.scene.answer(batch))
            }
            a.sync()
            b.sync()
            val name = "refused $isRefused, frozen $isFrozen"
            assertEquals(listOf("Socks", if (isRefused) "Head lamp" else "Lamp", "Map"), b.titles(), name)
            assertEquals(b.items(), a.items(), name)
            assertEquals(b.id("Socks") to b.tombstones(), a.id("Socks") to a.tombstones(), name)
            assertEquals(emptyList(), a.scene.device.pendingTransactions(), name)
            assertEquals(listOf(listOf<String?>("0")), a.database.rawRows("SELECT COUNT(*) FROM sync_conflicts"), name)
        }
    }

    @Test
    fun anUndoSurvivesAReset() {
        for (isRefused in listOf(true, false)) for (sent in 0..2) phones {
            if (isRefused) {
                b.scene.planner.edit(lamp, "title" to "Head lamp")
                b.sync()
            }
            val deleted = a.delete()
            val batch = if (sent > 0) a.scene.device.freeze() else null
            // The server took it, or never got it.
            if (sent == 2) a.scene.answer(checkNotNull(batch))
            a.undo(deleted)
            account.generation++
            all.forEach { BootstrapScene(it.scene).replay() }
            converge()
            assertEquals(listOf("Socks", if (isRefused) "Head lamp" else "Lamp", "Map"), b.titles(), "refused $isRefused, sent $sent")
            assertNoEntries()
        }
    }

    // The account's other changes of the subtask and its task.

    /** Both removed it, and only this user wants it back. */
    @Test
    fun anUndoOfASubtaskThatIsRemovedOnBothDevicesKeepsOne() = phones {
        b.delete()
        b.sync()
        val deleted = a.delete()
        a.scene.pull()
        a.undo(deleted)
        converge()
        assertEquals(listOf("Socks", "Lamp", "Map"), b.titles())
        assertNoEntries()
    }

    /** The other device's removal is the later intention: an Undo of an unsent removal is no change of the subtask. */
    @Test
    fun aSubtaskRemovedThereAfterTheUndoHereIsGone() = phones {
        a.undo(a.delete())
        a.sync()
        b.delete()
        b.sync()
        converge()
        assertEquals(listOf("Socks", "Map"), a.titles())
        assertNoEntries()
    }

    @Test
    fun aTaskDeletedMeanwhileKeepsTheRestoredSubtaskInItsEntry() = phones {
        val deleted = a.delete()
        val batch = a.scene.device.freeze()
        a.undo(deleted)
        account.commit(gone(pack, 0), gone(socks, 0), gone(lamp, 0), gone(map, 0))
        a.scene.apply(batch, a.scene.answer(batch))
        a.sync()
        val entry = a.scene.entry()
        assertEquals(ConflictKind.DELETED, entry.kind)
        assertEquals(1, entry.snapshot?.rows?.values.orEmpty().count { it.text("title") == "Lamp" })
        a.scene.assertConverged()
    }

    @Test
    fun aTaskCompletedThereMeanwhileKeepsOneSubtask() = phones {
        val deleted = a.delete()
        val batch = a.scene.device.freeze()
        a.undo(deleted)
        assertIs<TaskUpdated>(b.tasks.completeTask(TaskId(pack.id), OpenSubtaskChoice.COMPLETE_ALL))
        b.sync()
        a.scene.apply(batch, a.scene.answer(batch))
        converge()
        assertEquals(listOf("Socks" to true, "Lamp" to true, "Map" to true), a.items())
        assertNoEntries()
    }

    // What an Undo must not do.

    @Test
    fun twoSubtasksWithOneTitleStayTwo() = phones {
        val twin = key(TASK_ITEM, 105)
        account.commit(live(twin, 0, "task_id" to pack.id, "title" to "Lamp", "sort_key" to "e"))
        all.forEach { it.scene.pull() }
        b.scene.planner.edit(lamp, "checked_at" to MORNING)
        b.sync()
        val deleted = a.delete()
        val batch = a.scene.device.freeze()
        a.undo(deleted)
        a.scene.apply(batch, a.scene.answer(batch))
        converge()
        assertEquals(listOf("Socks" to false, "Lamp" to true, "Lamp" to false, "Map" to false), a.items())
        assertNoEntries()
    }

    /** The first Undo was used, and the subtask was removed again since. */
    @Test
    fun aUsedUndoDoesNotBringTheSubtaskBack() = phones {
        val first = a.delete()
        a.undo(first)
        a.sync()
        a.delete(a.id("Lamp"))
        assertIs<ChecklistItemNotFound>(a.tasks.restoreChecklistItem(first))
        a.sync()
        assertIs<ChecklistItemNotFound>(a.tasks.restoreChecklistItem(first))
        converge()
        assertEquals(listOf("Socks", "Map"), b.titles())
        assertNoEntries()
    }

    @Test
    fun removingAndRestoringTwiceKeepsOne() = phones {
        b.scene.planner.edit(lamp, "title" to "Head lamp")
        val copy = a.undo(a.delete())
        a.undo(a.delete(copy))
        b.sync()
        a.sync()
        converge()
        assertEquals(listOf("Socks", "Head lamp", "Map"), a.titles())
        assertNoEntries()
    }

    private companion object {
        /** 2027-01-04T07:00Z */
        const val MORNING = 1_799_046_000_000L
    }
}
