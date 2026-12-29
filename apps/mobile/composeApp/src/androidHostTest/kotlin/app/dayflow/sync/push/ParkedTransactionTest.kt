package app.dayflow.sync.push

import app.dayflow.data.DataEpochCounter
import app.dayflow.data.PlannerWriter
import app.dayflow.data.TestDatabases
import app.dayflow.data.WriteOrigin
import app.dayflow.data.exec
import app.dayflow.sync.SyncEntity.LIST
import app.dayflow.sync.SyncEntity.LIST_ITEM
import app.dayflow.sync.conflict.ConflictEntry
import app.dayflow.sync.conflict.ConflictKind
import app.dayflow.sync.conflict.IntendedChange
import app.dayflow.sync.rows.BUY
import app.dayflow.sync.rows.CHECKLIST_TASK
import app.dayflow.sync.rows.ERRANDS
import app.dayflow.sync.rows.NOTES_TASK
import app.dayflow.sync.rows.key
import app.dayflow.sync.rules.text
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Changes the server refuses for good wait with everything that depends on them, and nothing overtakes them (C12). */
@RunWith(RobolectricTestRunner::class)
class ParkedTransactionTest {
    private val databases = TestDatabases()
    private val list = key(LIST, 101)
    private val item = key(LIST_ITEM, 102)

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private fun device(block: suspend PushDevice.() -> Unit) = runBlocking { PushDevice.open(databases).block() }

    /** Freezes the first transaction alone and lets the server refuse it. */
    private suspend fun PushDevice.refuse(mode: FreezeMode = FreezeMode.NORMAL): String {
        assertEquals(true, freeze(BatchLimits(maxChanges = 1), mode).isSingleTransaction)
        return builder.parkFrozen("too_large").also { assertNull(builder.frozen()) }
    }

    private suspend fun PushDevice.close(id: String) =
        PlannerWriter(database, DataEpochCounter()).write(WriteOrigin.REMOTE) { conflicts.close(this, id) }

    @Test
    fun theHoldIsTransitiveOverRows() = device {
        planner.edit(NOTES_TASK, "title" to "A")
        planner.write {
            edit(NOTES_TASK, "priority" to "high")
            edit(CHECKLIST_TASK, "title" to "B")
        }
        planner.edit(CHECKLIST_TASK, "priority" to "low")
        planner.edit(BUY, "title" to "C")
        val id = refuse()

        val entry = assertNotNull(conflicts.find(id))
        assertEquals(Triple(ConflictKind.INVALID, "too_large", NOTES_TASK), Triple(entry.kind, entry.code, entry.key))
        assertEquals(pendingTransactions().take(1).toSet(), IntendedChange.from(entry.intent)?.txSeqs)
        val batch = freeze()
        assertEquals(listOf("update 11 title @1"), batch.summary)
        applied(batch, 2)
        assertEquals(FreezeOutcome.Nothing, builder.freezeNext(BatchLimits()))
        assertEquals(3, pendingTransactions().size, "everything that waits is kept")
    }

    @Test
    fun aRowThatRefersToAParkedCreateWaits() = device {
        planner.create(list, "name" to "New")
        planner.create(item, "list_id" to list.id)
        planner.edit(item, "title" to "A")
        planner.edit(BUY, "list_id" to list.id)
        planner.edit(ERRANDS, "name" to "B")
        refuse()
        assertEquals(listOf("update 9 name @1"), freeze().summary)
    }

    @Test
    fun aRetrySendsTheParkedChangeAloneAndSuccessFreesTheRest() = device {
        planner.create(list, "name" to "New")
        planner.create(item, "list_id" to list.id)
        val id = refuse()
        assertEquals(FreezeOutcome.Nothing, builder.freezeNext(BatchLimits()))

        val retry = freeze(mode = FreezeMode.RETRY_PARKED)
        assertEquals(listOf("create 101"), retry.summary)
        applied(retry, 5)
        close(id)
        assertEquals(FreezeOutcome.Nothing, builder.freezeNext(BatchLimits(), FreezeMode.RETRY_PARKED))
        assertEquals(listOf("create 102"), freeze().summary)
    }

    @Test
    fun aRoundTriesEachParkedChangeOnceAndARefusalKeepsItsEntry() = device {
        planner.edit(NOTES_TASK, "title" to "A")
        planner.edit(CHECKLIST_TASK, "title" to "B")
        val ids = listOf(refuse(), refuse())
        repeat(2) {
            assertEquals(ids, listOf(refuse(FreezeMode.RETRY_PARKED), refuse(FreezeMode.RETRY_PARKED)))
            assertEquals(FreezeOutcome.Nothing, builder.freezeNext(BatchLimits(), FreezeMode.RETRY_PARKED))
        }
        assertEquals(ids.toSet(), conflicts.parkedTxSeqs().keys)
    }

    /** The builder's part of Discard: the parked transaction and what refers to its rows are gone, the rest is free. */
    @Test
    fun discardingFreesWhatOnlyWaited() = device {
        planner.edit(NOTES_TASK, "title" to "A")
        planner.write {
            edit(NOTES_TASK, "priority" to "high")
            edit(CHECKLIST_TASK, "title" to "B")
        }
        val id = refuse()
        database.exec("DELETE FROM sync_outbox WHERE tx_seq = ${pendingTransactions().first()}")
        close(id)
        assertEquals(listOf("update 1 priority @1", "update 2 title @1"), freeze().summary)
    }

    @Test
    fun aParkedChangeThatWasUndoneClosesItsEntry() = device {
        planner.create(item)
        val id = refuse()
        val tx = pendingTransactions().single()
        // Its delete joined the same transaction's rows, as when the user discards the row itself.
        database.exec(
            "INSERT INTO sync_outbox (tx_seq, entity, entity_id, kind, origin) VALUES ($tx, 'list_item', '${item.id}', 'delete', 'user')",
        )
        database.exec("INSERT INTO sync_row_images (seq, column_name, value) VALUES ((SELECT MAX(seq) FROM sync_outbox), 'title', 'x')")
        assertEquals(FreezeOutcome.Nothing, builder.freezeNext(BatchLimits(), FreezeMode.RETRY_PARKED))
        assertNull(conflicts.find(id))
        assertEquals(emptyList(), pendingTransactions())
    }

    /** M14: the row waits for the user's answer, and so does what is written on it. */
    @Test
    fun aRowWithAnOpenEndedEntryWaits() = device {
        planner.edit(NOTES_TASK, "title" to "A")
        planner.edit(BUY, "title" to "B")
        PlannerWriter(database, DataEpochCounter()).write(WriteOrigin.REMOTE) {
            conflicts.put(this, ConflictEntry("ended", ConflictKind.ENDED, "series_ended", NOTES_TASK, null, null, null, null, null, null, planner.clock.now()))
        }
        assertEquals(listOf("update 11 title @1"), freeze().summary)
        assertEquals("series_ended", conflicts.find("ended")?.code)
    }

    @Test
    fun theEntryOfAGroupShowsWhatWasAskedFor() = device {
        planner.write(intent = deleteGroup()) { delete(NOTES_TASK) }
        val entry = assertNotNull(conflicts.find(refuse()))
        val change = assertNotNull(IntendedChange.from(entry.intent))
        assertEquals("task_delete", change.declared?.text("type"))
        assertNotNull(entry.groupId)
    }
}
