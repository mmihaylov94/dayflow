package app.dayflow.sync.push

import app.dayflow.data.DataEpoch
import app.dayflow.data.DataSupersededException
import app.dayflow.data.GroupKind
import app.dayflow.data.PlannerWriter
import app.dayflow.data.TestDatabases
import app.dayflow.data.WriteScope
import app.dayflow.sync.SyncEntity.TASK
import app.dayflow.sync.SyncEntity.TASK_ITEM
import app.dayflow.sync.conflict.ConflictKind
import app.dayflow.sync.conflict.IntendedChange
import app.dayflow.sync.conflict.RoomConflictStore
import app.dayflow.sync.pull.OTHER_ACCOUNT
import app.dayflow.sync.rows.CHECKLIST_TASK
import app.dayflow.sync.rows.NOTES_TASK
import app.dayflow.sync.rows.RoomServerRowWriter
import app.dayflow.sync.rows.SUBTASK
import app.dayflow.sync.rows.ServerRowWriter
import app.dayflow.sync.rows.ServerRows
import app.dayflow.sync.rows.json
import app.dayflow.sync.rows.key
import app.dayflow.sync.rows.values
import app.dayflow.sync.wire.PushResponse
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.withContext
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The answer applies whole and once, and a change the server refuses for good stays visible (C4). */
@RunWith(RobolectricTestRunner::class)
class AppliedAnswerTest {
    private val databases = TestDatabases()
    private val task = key(TASK, 101)
    private val item = key(TASK_ITEM, 102)

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    /** A batch with something of each kind: a conflict, a refused group, a refused create and an applied change. */
    private suspend fun PushScene.mixedBatch(): Pair<FrozenBatch, PushResponse> {
        account.edit(NOTES_TASK, "title" to "Theirs")
        account.edit(CHECKLIST_TASK, "reopened_at" to "2027-01-04T10:00:00.000Z")
        planner.edit(NOTES_TASK, "title" to "Mine", "priority" to "high")
        planner.write(intent = intent(GroupKind.COMPLETION)) {
            edit(CHECKLIST_TASK, "completed_at" to 1_799_082_000_000L)
            edit(SUBTASK, "checked_at" to 1_799_082_000_000L)
        }
        planner.create(task, "title" to "Refused")
        server.force = { if (it["id"] == json(task.id)) values("code" to "invalid") else null }
        val batch = device.freeze()
        planner.edit(NOTES_TASK, "priority" to "low")
        return (batch to answer(batch)).also { server.force = { null } }
    }

    private suspend fun PushScene.assertUntouched(block: suspend () -> Unit) {
        val before = planner.everything()
        val runtimeBefore = runtime.value
        block()
        assertEquals(before, planner.everything())
        assertEquals(runtimeBefore, runtime.value)
    }

    @Test
    fun theSameAnswerAppliesOnce() = databases.push {
        val (batch, answer) = mixedBatch()
        assertTrue(apply(batch, answer).newEntries > 0)
        assertUntouched { assertEquals(ApplyReport(remindersChanged = false, newEntries = 0, resyncRequested = false), apply(batch, answer)) }
    }

    /** The process ends in the middle of the transaction; the stored answer is applied after the restart. */
    @Test
    fun aCrashBeforeTheCommitLeavesNothingBehind() = databases.push {
        val (batch, answer) = mixedBatch()
        val conflicts = RoomConflictStore(device.database)
        val rows = RoomServerRowWriter(device.database, conflicts, planner.clock)
        val failing = object : ServerRowWriter by rows {
            override suspend fun apply(scope: WriteScope, input: ServerRows) = rows.apply(scope, input).let { error("The process ends") }
        }
        val crashing = RoomResultApplier(device.database, PlannerWriter(device.database, epoch), failing, conflicts, runtime, planner.clock)
        assertUntouched { assertFailsWith<IllegalStateException> { crashing.apply(batch, answer) } }
        val again = checkNotNull(device.builder.frozen())
        apply(again, answer)
        assertNull(device.builder.frozen())
        assertEquals("Theirs", planner.value(NOTES_TASK, "title"))
    }

    @Test
    fun aStaleEpochChangesNothing() = databases.push {
        val (batch, answer) = mixedBatch()
        val old = epoch.value.value
        epoch.advance()
        assertUntouched { assertFailsWith<DataSupersededException> { withContext(DataEpoch(old)) { apply(batch, answer) } } }
        assertNotNull(device.builder.frozen())
    }

    @Test
    fun anAnswerThatDoesNotFitChangesNothing() = databases.push {
        val (batch, answer) = mixedBatch()
        listOf(
            answer.copy(accountId = OTHER_ACCOUNT),
            answer.copy(dataGeneration = answer.dataGeneration + 1),
            answer.copy(results = answer.results.drop(1)),
            answer.copy(results = answer.results.reversed()),
        ).forEach { wrong -> assertUntouched { assertFailsWith<IllegalArgumentException> { apply(batch, wrong) } } }
    }

    // Changes that are wrong for the server (C4).

    /** What came in while the edit waited is not overwritten with the value the edit started from. */
    @Test
    fun aRefusedUpdateLeavesTheOutboxAndAsksForEverything() = databases.push {
        planner.edit(NOTES_TASK, "title" to "Mine")
        val batch = device.freeze()
        server.force = { values("code" to "invalid") }
        val report = apply(batch, answer(batch))
        assertEquals(ApplyReport(remindersChanged = false, newEntries = 1, resyncRequested = true), report)
        val entry = entry()
        assertEquals(ConflictKind.INVALID to "invalid", entry.kind to entry.code)
        assertEquals(UnitChange(json("Prepare"), json("Mine")), IntendedChange.from(entry.intent)?.ops?.single()?.units?.get("title"))
        assertEquals("Mine", planner.value(NOTES_TASK, "title"), "nothing local says what the server has")
        assertEquals(emptyList(), device.pendingTransactions())
        assertTrue(runtime.value.resync)
        resynchronize()
        assertConverged()
    }

    @Test
    fun aLaterEditStartsWhereTheRefusedOneDid() = databases.push {
        planner.edit(NOTES_TASK, "title" to "B")
        val batch = device.freeze()
        planner.edit(NOTES_TASK, "title" to "C")
        server.force = { values("code" to "invalid") }
        apply(batch, answer(batch))
        server.force = { null }
        assertEquals("Prepare" to "C", planner.pending(NOTES_TASK).single().let { it.from to it.to })
        push()
        assertEquals(json("C"), onServer(NOTES_TASK, "title"))
        assertEquals("invalid", entry().code)
    }

    @Test
    fun aRefusedDeleteIsKeptAsAnEntry() = databases.push {
        planner.delete(NOTES_TASK)
        server.force = { values("code" to "invalid") }
        assertTrue(push().resyncRequested)
        assertEquals(ConflictKind.INVALID to NOTES_TASK, entry().let { it.kind to it.key })
        assertEquals(emptyList(), device.pendingTransactions())
        resynchronize()
        assertConverged()
        assertNotNull(planner.row(NOTES_TASK))
    }

    private suspend fun PushScene.refuseNewTask(): FrozenBatch {
        planner.create(task, "title" to "New", "content_mode" to "checklist")
        planner.create(item, "task_id" to task.id)
        server.force = { values("code" to "invalid") }
        return device.freeze().also { apply(it, answer(it)) }
    }

    /** One entry for the task and its subtasks, which stay visible and wait. */
    @Test
    fun aRefusedCreateIsParkedWithItsSubtasks() = databases.push {
        refuseNewTask()
        val entry = entry()
        assertEquals(listOf(ConflictKind.INVALID, "invalid", task), listOf(entry.kind, entry.code, entry.key))
        assertEquals(device.pendingTransactions().toSet(), IntendedChange.txSeqsOf(entry.intent))
        assertNotNull(planner.row(task))
        assertNotNull(planner.row(item))
        server.force = { null }
        planner.edit(task, "title" to "Newer")
        assertEquals(FreezeOutcome.Nothing, device.builder.freezeNext(BatchLimits()), "nothing overtakes it")
    }

    /** Every parked change once more, as Sync now does it. Returns the number of new entries. */
    private suspend fun PushScene.retryRound(): Int {
        var entries = 0
        while (true) {
            val batch = (device.builder.freezeNext(BatchLimits(), FreezeMode.RETRY_PARKED) as? FreezeOutcome.Frozen)?.batch ?: return entries
            entries += apply(batch, answer(batch)).newEntries
        }
    }

    @Test
    fun aRetryClosesTheEntryWhenItSucceeds() = databases.push {
        refuseNewTask()
        assertEquals(0, retryRound())
        val again = entry()
        assertEquals("invalid" to device.pendingTransactions().toSet(), again.code to IntendedChange.txSeqsOf(again.intent))
        server.force = { null }
        retryRound()
        assertEquals(emptyList(), entries())
        pushAll()
        assertConverged()
        assertNotNull(account.rows[item])
    }

    @Test
    fun anUnknownCodeKeepsTheChangeVisible() = databases.push {
        planner.edit(NOTES_TASK, "title" to "Mine")
        planner.create(task, "title" to "New")
        planner.delete(SUBTASK)
        server.force = { values("code" to "from_the_future") }
        push()
        assertEquals(setOf(NOTES_TASK, task, SUBTASK), entries().map { it.key }.toSet())
        assertTrue(entries().all { it.kind == ConflictKind.INVALID && it.code == "from_the_future" })
        assertNotNull(planner.row(task))
    }

    @Test
    fun aReleasedChangeSurvivesARestart() = databases.push {
        val batch = refuseNewTask()
        val before = planner.everything()
        val answer = answer(batch)
        device.reopen()
        val conflicts = RoomConflictStore(device.database)
        val again = RoomResultApplier(
            device.database, PlannerWriter(device.database, epoch), RoomServerRowWriter(device.database, conflicts, planner.clock), conflicts, runtime, planner.clock,
        )
        assertEquals(0, again.apply(batch, answer).newEntries)
        assertEquals(before.getValue("sync_outbox").size, device.pendingTransactions().size)
    }
}
