package app.dayflow.sync.pull

import app.dayflow.data.DataEpoch
import app.dayflow.data.DataSupersededException
import app.dayflow.data.TestDatabases
import app.dayflow.data.WriteScope
import app.dayflow.data.exec
import app.dayflow.data.rawRows
import app.dayflow.sync.RowKey
import app.dayflow.sync.SyncEntity.CATEGORY
import app.dayflow.sync.SyncEntity.TASK
import app.dayflow.sync.SyncEntity.TASK_ITEM
import app.dayflow.sync.SyncEntity.TASK_SERIES
import app.dayflow.sync.SyncRuntime
import app.dayflow.sync.push.ApplyReport
import app.dayflow.sync.rows.BUY
import app.dayflow.sync.rows.CHECKLIST_TASK
import app.dayflow.sync.rows.NOTES_TASK
import app.dayflow.sync.rows.Refusal
import app.dayflow.sync.rows.SUBTASK
import app.dayflow.sync.rows.ServerRowReport
import app.dayflow.sync.rows.ServerRowWriter
import app.dayflow.sync.rows.ServerRows
import app.dayflow.sync.rows.gone
import app.dayflow.sync.rows.key
import app.dayflow.sync.rows.live
import app.dayflow.sync.wire.SyncReply
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.withContext
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** When a staged pull may be applied, what stays staged after it, and what it reports. */
@RunWith(RobolectricTestRunner::class)
class PullApplierTest {
    private val databases = TestDatabases()

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private val quiet = ApplyReport(remindersChanged = false, newEntries = 0, resyncRequested = false)

    private suspend fun PullScene.assertNothingChanges(block: suspend () -> Unit) {
        suspend fun all() = Triple(planner.everything(), device.staging(), planner.database.rawRows("SELECT * FROM sync_state"))
        val before = all()
        block()
        assertEquals(before, all())
    }

    @Test
    fun aStaleEpochChangesNothing() = databases.scene {
        server.edit(NOTES_TASK, "title" to "Theirs")
        device.stage()
        val run = DataEpoch(device.epoch.value.value)
        device.epoch.advance()
        assertNothingChanges { assertFailsWith<DataSupersededException> { withContext(run) { device.apply() } } }
        assertEquals(SyncRuntime(), device.runtime.value)
    }

    @Test
    fun nothingIsAppliedWhileABatchIsFrozen() = databases.scene {
        planner.edit(CHECKLIST_TASK, "title" to "Mine")
        device.database.exec("UPDATE sync_outbox SET batch_id = 'batch'")
        server.edit(NOTES_TASK, "title" to "Theirs")
        device.stage()
        assertNothingChanges { assertFailsWith<IllegalStateException> { device.apply() } }
    }

    @Test
    fun anIncompletePullIsNotApplied() = databases.scene {
        assertNothingChanges { assertFailsWith<IllegalStateException> { device.apply() } }
        server.edit(NOTES_TASK, "title" to "One")
        server.edit(CHECKLIST_TASK, "title" to "Two")
        server.intercept = { if (it.upTo == null) null else SyncReply.NoAnswer }
        device.stage()
        assertNothingChanges { assertFailsWith<IllegalStateException> { device.apply() } }
    }

    /** The rows, the staging and the cursor are one transaction. */
    @Test
    fun aFailureInTheApplyLeavesThePullStaged() = databases.scene {
        server.edit(NOTES_TASK, "title" to "Theirs")
        device.stage()
        val failing = object : ServerRowWriter {
            override suspend fun apply(scope: WriteScope, input: ServerRows): ServerRowReport {
                device.rowWriter.apply(scope, input)
                error("The process ends here")
            }

            override suspend fun rebase(scope: WriteScope, refusals: List<Refusal>) = Unit
        }
        assertNothingChanges { assertFailsWith<IllegalStateException> { device.apply(failing) } }
        device.apply()
        assertConverged()
    }

    @Test
    fun aPullWithoutChangesStillMovesTheCursor() = databases.scene {
        server.commit()
        assertEquals(quiet, device.pull())
        assertEquals(2, device.cursor())
    }

    @Test
    fun aRevisionLargerThanAStatementComesWhole() = databases.scene {
        server.commit(*(1000 until 1700).map { live(key(TASK, it), 0, "title" to "Task $it") }.toTypedArray())
        server.edit(NOTES_TASK, "title" to "Last")
        device.pull()
        assertConverged()
        assertEquals(emptyMap(), device.staged())
    }

    @Test
    fun theReportSaysWhetherRemindersChanged() = databases.scene {
        server.edit(CHECKLIST_TASK, "title" to "Theirs")
        assertFalse(device.pull().remindersChanged)
        server.edit(NOTES_TASK, "reminder_at" to "2027-01-04T09:00")
        assertTrue(device.pull().remindersChanged)
        server.commit(gone(NOTES_TASK, 0))
        assertTrue(device.pull().remindersChanged)
    }

    // Held rows.

    private val parent = key(TASK, 30)
    private val step = key(TASK_ITEM, 31)

    /** Both are created in one revision, and the parent changes again while the pages come (C8). */
    private suspend fun PullScene.stageChildWithoutParent() {
        server.edit(NOTES_TASK, "title" to "Early")
        server.commit(live(parent, 0, "content_mode" to "checklist", "title" to "Parent"), live(step, 0, "task_id" to parent.id))
        server.intercept = {
            if (server.requests.size == 2) server.edit(parent, "title" to "Parent edited")
            null
        }
        assertEquals(StageOutcome.Complete(moreWaiting = true), device.stage())
        server.intercept = { null }
    }

    @Test
    fun aChildWaitsForAParentThatChangedAgain() = databases.scene {
        stageChildWithoutParent()
        assertEquals(quiet, device.apply())
        assertNull(planner.row(step))
        assertEquals(mapOf(step to 3L), device.staged())
        assertEquals(3, device.cursor())

        device.pull()
        assertConverged()
        assertEquals(emptyMap(), device.staged())
        assertEquals(SyncRuntime(), device.runtime.value)
    }

    @Test
    fun aHeldRowSurvivesARestart() = databases.scene {
        stageChildWithoutParent()
        device.apply()
        val name = File(checkNotNull(device.database.rawRows("PRAGMA database_list").first()[2])).name
        databases.close(device.database)

        val restarted = PullDevice(databases.open(name), server)
        assertEquals(setOf(step), restarted.staged().keys)
        restarted.pull()
        assertEquals(listOf(listOf<String?>(parent.id)), restarted.database.rawRows("SELECT task_id FROM task_checklist_items WHERE id = '${step.id}'"))
        assertEquals(listOf(listOf<String?>("Parent edited")), restarted.database.rawRows("SELECT title FROM tasks WHERE id = '${parent.id}'"))
        assertEquals(emptyMap(), restarted.staged())
    }

    @Test
    fun aNewerStateReplacesAHeldRow() = databases.scene {
        stageChildWithoutParent()
        device.apply()
        server.edit(step, "title" to "Newer")
        device.pull()
        assertEquals("Newer", planner.value(step, "title"))
        assertConverged()
    }

    /** A group is whole except for the member that changed again, which keeps its state until the next run. */
    @Test
    fun aGroupMemberThatChangedAgainArrivesWithTheNextRun() = databases.scene {
        server.edit(BUY, "title" to "Early")
        server.commit(live(NOTES_TASK, 0, "title" to "G1"), live(CHECKLIST_TASK, 0, "priority" to "high"))
        server.intercept = {
            if (server.requests.size == 2) server.edit(NOTES_TASK, "title" to "G2")
            null
        }
        assertEquals(StageOutcome.Complete(moreWaiting = true), device.stage())
        device.apply()
        assertEquals("Prepare" to "high", planner.value(NOTES_TASK, "title") to planner.value(CHECKLIST_TASK, "priority"))
        device.pull()
        assertEquals("G2", planner.value(NOTES_TASK, "title"))
        assertConverged()
    }

    /** One resynchronization is asked for, and a reference that it does not bring asks for no second one. */
    @Test
    fun aReferenceThatNeverComesAsksOnceForAResynchronization() = databases.scene {
        val lost = key(CATEGORY, 40)
        server.edit(NOTES_TASK, "category_id" to lost.id)
        assertEquals(quiet.copy(resyncRequested = true), device.pull())
        assertEquals(SyncRuntime(resync = true, resyncTried = true), device.runtime.value)
        assertEquals(setOf(NOTES_TASK), device.staged().keys)

        device.runtime.update { it.copy(resync = false) } // The engine ran it.
        assertEquals(quiet, device.pull())
        assertEquals(SyncRuntime(resyncTried = true), device.runtime.value)

        server.commit(live(lost, 0, "name" to "Garden"))
        assertEquals(quiet, device.pull())
        assertEquals(SyncRuntime(), device.runtime.value)
        assertConverged()
    }

    @Test
    fun twoHeldRowsWaitForOneReference() = databases.scene {
        val lost = key(CATEGORY, 41)
        val series = key(TASK_SERIES, 42)
        val occurrence = key(TASK, 43)
        server.commit(
            live(series, 0, "category_id" to lost.id, "chain_id" to series.id),
            live(occurrence, 0, "series_id" to series.id, "occurrence_date" to "2027-01-04"),
        )
        assertTrue(device.pull().resyncRequested)
        assertEquals(setOf(series, occurrence), device.staged().keys)
        server.commit(live(lost, 0, "name" to "Garden"))
        device.pull()
        assertConverged()
    }

    @Test
    fun aLinkToAMissingTaskIsWrittenAtTheEnd() = databases.scene {
        val lost: RowKey = key(TASK, 44)
        server.edit(BUY, "linked_task_id" to lost.id)
        assertEquals(quiet, device.pull())
        assertEquals(lost.id, planner.value(BUY, "linked_task_id"))
        assertEquals(emptyMap(), device.staged())
    }

    /** The answer to the delete settles the children, so there is nothing to wait for or to ask for. */
    @Test
    fun aChildOfAParentBeingDeletedIsNotHeld() = databases.scene {
        planner.delete(SUBTASK, CHECKLIST_TASK)
        server.commit(live(key(TASK_ITEM, 45), 0, "task_id" to CHECKLIST_TASK.id))
        assertEquals(quiet, device.pull())
        assertEquals(1, server.requests.size)
        assertEquals(emptyMap(), device.staged())
        assertEquals(SyncRuntime(), device.runtime.value)
        assertNotNull(planner.pending(CHECKLIST_TASK).singleOrNull())
    }
}
