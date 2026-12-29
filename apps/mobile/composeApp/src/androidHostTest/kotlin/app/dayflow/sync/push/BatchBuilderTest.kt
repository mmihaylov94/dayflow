package app.dayflow.sync.push

import app.dayflow.data.GroupKind
import app.dayflow.data.TestDatabases
import app.dayflow.data.WriteOrigin
import app.dayflow.data.exec
import app.dayflow.data.outbox
import app.dayflow.data.rawRows
import app.dayflow.sync.SyncEntity.CATEGORY
import app.dayflow.sync.SyncEntity.TASK
import app.dayflow.sync.SyncEntity.TASK_ITEM
import app.dayflow.sync.conflict.ConflictKind
import app.dayflow.sync.conflict.IntendedChange
import app.dayflow.sync.rows.BUY
import app.dayflow.sync.rows.CHECKLIST_TASK
import app.dayflow.sync.rows.ERRANDS
import app.dayflow.sync.rows.NOTES_TASK
import app.dayflow.sync.rows.SEND
import app.dayflow.sync.rows.SERIES
import app.dayflow.sync.rows.SUBTASK
import app.dayflow.sync.rows.category
import app.dayflow.sync.rows.generatedKey
import app.dayflow.sync.rows.json
import app.dayflow.sync.rows.key
import app.dayflow.sync.rows.live
import app.dayflow.sync.rules.text
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Freezing, limits, releasing and the identity of a frozen batch. */
@RunWith(RobolectricTestRunner::class)
class BatchBuilderTest {
    private val databases = TestDatabases()
    private val task = key(TASK, 101)
    private val occurrence = generatedKey(TASK, 91)

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private fun device(block: suspend PushDevice.() -> Unit) = runBlocking { PushDevice.open(databases).block() }

    private suspend fun PushDevice.generate() = planner.write(WriteOrigin.GENERATED) {
        create(occurrence, "series_id" to SERIES.id, "occurrence_date" to "2027-01-05", "due_date" to "2027-01-05")
    }

    @Test
    fun aRequestNamesTheDeviceTheCursorAndTheGeneration() = device {
        planner.edit(NOTES_TASK, "title" to "A")
        val batch = freeze()
        assertEquals(
            """{"deviceId":"device-a","batchId":"${batch.request.batchId}","cursor":1,"changes":[{"opId":"1","entity":"task",""" +
                """"id":"${NOTES_TASK.id}","kind":"update","baseRevision":1,"fields":{"title":{"from":"Prepare","to":"A"}}}]}""",
            batch.request.body,
        )
        assertEquals(1L, batch.request.generation)
        assertTrue(batch.isSingleTransaction)
    }

    @Test
    fun anEmptyOutboxHasNothingToFreeze() = device {
        assertEquals(FreezeOutcome.Nothing, builder.freezeNext(BatchLimits()))
        assertNull(builder.frozen())
    }

    // Limits

    @Test
    fun aTransactionIsNeverSplit() = device {
        planner.edit(NOTES_TASK, "title" to "A")
        planner.write {
            edit(CHECKLIST_TASK, "title" to "B")
            edit(BUY, "title" to "C")
            edit(SEND, "title" to "D")
        }
        val first = freeze(THREE)
        assertEquals(listOf("update 1 title @1"), first.summary)
        applied(first, 2)
        val second = freeze(THREE)
        assertEquals(3, second.changeCount)
        assertTrue(second.isSingleTransaction)
    }

    /** The outbox is read in pages of 500 entries, and a statement takes 300 IDs. */
    @Test
    fun aTransactionLongerThanAPageIsReadWhole() = device {
        planner.write {
            repeat(499) { edit(NOTES_TASK, "title" to "A$it") }
            create(task, "title" to "Gym")
            repeat(20) { edit(NOTES_TASK, "title" to "B$it") }
        }
        planner.edit(BUY, "title" to "C")
        val first = freeze(BatchLimits(maxChanges = 2))
        assertEquals(listOf("update 1 title @1", "create 101"), first.summary)
        assertEquals(json("B19"), first.operation(NOTES_TASK).field("title")["to"])
        assertEquals(json("Gym"), first.operation(task).value("title"))
        assertEquals(520, first.changes.sumOf { it.seqs.size })
        applied(first, 2)
        assertEquals(listOf("update 11 title @1"), freeze().summary)
    }

    /** The halved target of the engine must not set a change aside that the server takes. */
    @Test
    fun aTransactionOverTheTargetButNotOverTheFloorIsSentAlone() = device {
        planner.write { listOf(CHECKLIST_TASK, BUY, SEND, SUBTASK).forEach { edit(it, "title" to "A") } }
        planner.edit(NOTES_TASK, "title" to "B")
        assertEquals(4, freeze(THREE).changeCount)
    }

    @Test
    fun aGroupLargerThanEveryLimitIsSentAlone() = device {
        planner.write(intent = intent(GroupKind.COMPLETION)) { listOf(CHECKLIST_TASK, BUY, SEND, SUBTASK).forEach { edit(it, "title" to "A") } }
        planner.edit(NOTES_TASK, "title" to "B")
        val batch = freeze(BatchLimits(maxChanges = 1, maxTransactionChanges = 3))
        assertEquals(1, batch.sent.size)
        assertEquals(4, batch.changeCount)
    }

    @Test
    fun theBodyStaysUnderItsLimit() = device {
        planner.edit(NOTES_TASK, "title" to "Ж".repeat(200))
        planner.edit(CHECKLIST_TASK, "title" to "Ж".repeat(200))
        val limit = BatchLimits(maxBodyBytes = 1200)
        val batch = freeze(limit)
        assertEquals(listOf("update 1 title @1"), batch.summary)
        assertTrue(batch.request.body.encodeToByteArray().size <= limit.maxBodyBytes)
        applied(batch, 2)
        assertEquals(listOf("update 2 title @1"), freeze(limit).summary)
    }

    @Test
    fun aTransactionOverTheFloorIsSetAsideWhole() = device {
        planner.write { listOf(CHECKLIST_TASK, BUY, SEND).forEach { edit(it, "title" to "A") } }
        planner.edit(NOTES_TASK, "title" to "B")
        val limits = BatchLimits(maxChanges = 2, maxTransactionChanges = 2)

        val parked = assertIs<FreezeOutcome.Parked>(builder.freezeNext(limits))
        val entry = assertNotNull(conflicts.find(parked.conflictId))
        assertEquals(ConflictKind.INVALID to UNSYNCABLE, entry.kind to entry.code)
        val change = assertNotNull(IntendedChange.from(entry.intent))
        assertEquals(listOf(CHECKLIST_TASK, BUY, SEND), change.ops.map { it.key })
        assertEquals(pendingTransactions().take(1).toSet(), change.txSeqs)
        assertEquals(listOf("update 1 title @1"), freeze(limits).summary)
        assertEquals(2, pendingTransactions().size)
    }

    @Test
    fun aChangeOverTheBodyLimitOrAnIntentOverItsLimitIsSetAside() = device {
        planner.edit(NOTES_TASK, "notes" to "x".repeat(2000))
        assertIs<FreezeOutcome.Parked>(builder.freezeNext(BatchLimits(maxBodyBytes = 1500)))
        planner.write(intent = intent(GroupKind.EDIT) { put("padding", "x".repeat(65 * 1024)) }) { edit(BUY, "title" to "A") }
        assertIs<FreezeOutcome.Parked>(builder.freezeNext(BatchLimits()))
        assertEquals(FreezeOutcome.Nothing, builder.freezeNext(BatchLimits()))
        assertEquals(2, pendingTransactions().size)
    }

    // The frozen batch

    /** Every kind of operation whose request names something a later write changes. */
    private suspend fun PushDevice.freezeEveryKind(): FrozenBatch {
        generate()
        planner.create(task, "title" to "Gym")
        planner.edit(task, "title" to "Gym 45m")
        planner.edit(NOTES_TASK, "title" to "A")
        planner.write(intent = deleteGroup()) { delete(BUY) }
        return freeze()
    }

    @Test
    fun aFrozenBatchStaysTheSameAfterLaterWritesAndARestart() = device {
        val batch = freezeEveryKind()
        assertEquals(listOf("create 91", "create 101", "update 1 title @1", "delete{delete 11 @1}"), batch.summary)
        assertEquals(json(true), batch.operation(occurrence)["untouched"])

        // This edit clears the occurrence's untouched flag.
        planner.edit(occurrence, "title" to "Mine")
        planner.edit(task, "title" to "Later")
        planner.edit(NOTES_TASK, "title" to "Later")
        planner.write(intent = deleteGroup()) { delete(NOTES_TASK) }
        planner.write(intent = deleteGroup()) { delete(occurrence) }
        assertUnchanged(batch)

        reopen()
        assertUnchanged(batch)
        assertEquals(batch.wire, freeze(THREE).wire)
    }

    @Test
    fun aWriteDuringTheFreezeIsLeftForTheNextBatch() = device {
        planner.edit(NOTES_TASK, "title" to "A")
        var write: Job? = null
        val scope = this@device
        runBlocking {
            onNewId = { if (write == null) write = launch(Dispatchers.IO) { scope.planner.edit(NOTES_TASK, "title" to "B") } }
            val batch = freeze()
            assertNotNull(write).join()
            assertUnchanged(batch)
            assertEquals(json("A"), batch.operation(NOTES_TASK).field("title")["to"])
            assertEquals(listOf(false, true), database.rawRows("SELECT batch_id FROM sync_outbox ORDER BY seq").map { it[0] == null })
            applied(batch, 2)
            assertEquals(json("A") to json("B"), freeze().operation(NOTES_TASK).field("title").let { it["from"] to it["to"] })
        }
    }

    @Test
    fun cancelledEntriesGoWithTheFreeze() = device {
        val item = key(TASK_ITEM, 102)
        planner.create(item, "task_id" to CHECKLIST_TASK.id, "sort_key" to "F")
        planner.delete(item)
        planner.edit(NOTES_TASK, "title" to "A", "priority" to "high")
        planner.edit(NOTES_TASK, "title" to "Prepare")
        val batch = freeze()
        assertEquals(listOf("update 1 priority @1"), batch.summary)
        assertEquals(listOf("priority"), database.outbox().map { it.column })
        assertEquals("0", database.rawRows("SELECT COUNT(*) FROM sync_row_images").single().single())
    }

    @Test
    fun aRunThatCancelsOutIsSkipped() = device {
        planner.edit(NOTES_TASK, "title" to "A")
        planner.edit(NOTES_TASK, "title" to "Prepare")
        assertEquals(FreezeOutcome.Nothing, builder.freezeNext(BatchLimits()))
        assertEquals(emptyList(), database.outbox())
    }

    // Creates and deletes

    @Test
    fun aTouchedOccurrenceIsSentWithWhatWasGenerated() = device {
        generate()
        planner.edit(occurrence, "title" to "Mine")
        val create = freeze().operation(occurrence)
        assertEquals(json(false), create["untouched"])
        assertEquals("Prepare" to json("Mine"), create.getValue("base").jsonObject.text("title") to create.value("title"))
    }

    @Test
    fun aSeedCategoryAcrossBatches() = device {
        val seeded = category("fitness")
        // The bootstrap of an empty account enqueues it, because no trigger captures the seed.
        database.exec("INSERT INTO sync_outbox (tx_seq, entity, entity_id, kind, origin) VALUES (0, 'category', 'fitness', 'create', 'seed')")
        val values = checkNotNull(planner.row(seeded)).values
        values.forEach { (column, value) ->
            database.exec("INSERT INTO sync_row_images (seq, column_name, value) VALUES ((SELECT MAX(seq) FROM sync_outbox), '$column', '$value')")
        }
        planner.write(intent = intent(GroupKind.DELETE) { put("replacementId", "work_tasks") }) { delete(seeded) }

        val first = freeze()
        assertEquals(listOf("create fitness base"), first.summary)
        assertEquals("seed", first.operation(seeded).text("origin"))
        assertEquals(first.operation(seeded)["values"], first.operation(seeded)["base"])
        answered(first)
        assertEquals(listOf("delete{delete fitness base}"), freeze().summary)
    }

    @Test
    fun aCategoryDeleteAlwaysNamesALiveReplacement() = device {
        val spare = category("spare")
        planner.write(WriteOrigin.REMOTE) { create(spare, "name" to "Spare", "sort_key" to "F") }
        know(spare, 1)
        planner.write(intent = intent(GroupKind.DELETE) {
            put("replacementId", JsonNull)
            put("fallbackId", "work_tasks")
        }) { delete(spare) }
        val unused = freeze()
        assertEquals(json("work_tasks"), unused.operation(spare).value("replaced_by"))
        assertEquals(CATEGORY, unused.changes.single().ops.single().key.entity)
        applied(unused, 2)

        planner.write(WriteOrigin.REMOTE) { create(spare, "name" to "Spare", "sort_key" to "F") }
        planner.write(intent = intent(GroupKind.DELETE) {
            put("replacementId", "chosen")
            put("fallbackId", "work_tasks")
        }) { delete(spare) }
        assertEquals(json("chosen"), freeze().operation(spare).value("replaced_by"))
    }

    /** M5 must see what the user saw, not what arrived later. */
    @Test
    fun aPullDoesNotMoveTheBaseOfADelete() = device {
        planner.write(intent = deleteGroup()) { delete(NOTES_TASK) }
        planner.apply(live(NOTES_TASK, 5, "title" to "Theirs"))
        assertEquals(listOf("delete{delete 1 @1}"), freeze().summary)
    }

    @Test
    fun anEditAndALaterDeleteAcrossBatchesNameTheOwnRevision() = device {
        planner.edit(NOTES_TASK, "title" to "A")
        val first = freeze()
        planner.write(intent = deleteGroup()) { delete(NOTES_TASK) }
        applied(first, 7)
        assertEquals(listOf("delete{delete 1 @7}"), freeze().summary)
    }

    /** A rejected create leaves its delete without a revision. */
    @Test
    fun theDeleteOfARejectedCreateIsComparedByValue() = device {
        planner.create(task, "title" to "Gym")
        val first = freeze()
        planner.write(intent = deleteGroup()) { delete(task) }
        answered(first)
        val delete = freeze().operation(task)
        assertEquals(JsonNull, delete["baseRevision"])
        assertEquals("Gym", delete.getValue("base").jsonObject.text("title"))
    }

    // Releasing

    @Test
    fun aReleasedBatchIsBuiltAgainWithWhatWasWrittenSince() = device {
        val batch = freezeEveryKind()
        builder.release(ReleaseReason.REBATCH)
        assertNull(builder.frozen())
        planner.edit(NOTES_TASK, "title" to "B")
        val again = freeze()
        assertTrue(again.request.batchId != batch.request.batchId)
        assertEquals(json("B"), again.operation(NOTES_TASK).field("title")["to"])
        assertEquals(batch.operation(task), again.operation(task))
        assertEquals(batch.summary, again.summary)
    }

    /** The first push may have been stored, so an edit since then must not vanish in a noop. */
    @Test
    fun aCreateReleasedByAResetIsComparedWithWhatItWasSentWith() = device {
        planner.create(task, "title" to "Gym")
        planner.edit(task, "title" to "Gym 45m")
        val sent = freeze().operation(task)
        assertFalse("base" in sent)
        builder.release(ReleaseReason.RESET)
        planner.edit(task, "title" to "Gym 1h")

        val create = freeze().operation(task)
        assertEquals(sent["values"], create["base"])
        assertEquals(json("Gym 1h"), create.value("title"))
        // A second reset keeps the first base: the server holds the one or the other.
        builder.release(ReleaseReason.RESET)
        assertEquals(create, freeze().operation(task))
    }

    @Test
    fun aTouchedCreateKeepsItsOwnBaseThroughAReset() = device {
        generate()
        planner.edit(occurrence, "title" to "Mine")
        val base = freeze().operation(occurrence)["base"]
        builder.release(ReleaseReason.RESET)
        planner.edit(occurrence, "title" to "Again")
        assertEquals(base, freeze().operation(occurrence)["base"])
    }

    @Test
    fun aDeleteWithoutARevisionIsReleasedToItsImage() = device {
        planner.create(task, "title" to "Gym")
        val first = freeze()
        planner.write(intent = deleteGroup()) { delete(task) }
        answered(first)
        val sent = freeze().sent
        builder.release(ReleaseReason.RESET)
        assertEquals(null, database.outbox().single().from)
        assertEquals(sent, freeze().sent)
    }

    // Where the values come from

    @Test
    fun theSameRequestIsBuiltWhateverThePlannerTablesHold() = device {
        val expected = freezeEveryKind().sent
        builder.release(ReleaseReason.REBATCH)
        planner.write(WriteOrigin.REMOTE) {
            edit(task, "title" to "Elsewhere")
            edit(NOTES_TASK, "title" to "Elsewhere", "priority" to "low")
            edit(ERRANDS, "name" to "Elsewhere")
            delete(occurrence)
        }
        assertEquals(expected, freeze().sent)
    }

    /** No statement the builder can run reads a planner table, except the one that lists the known pieces of a chain. */
    @Test
    fun noStatementOfTheBuilderReadsAPlannerTable() {
        val main = File("src/commonMain/kotlin/app/dayflow")
        val builder = listOf("RoomBatchBuilder.kt", "BatchCoalescer.kt", "PendingChanges.kt", "BatchBuilder.kt")
            .joinToString("\n") { File(main, "sync/push/$it").readText() }
        assertEquals(listOf("database.outboxDao"), Regex("database\\.\\w+").findAll(builder).map { it.value }.toList())
        assertFalse("useReaderConnection" in builder || "useWriterConnection" in builder)

        val statements = Regex("@Query\\(\\s*(\"\"\"[\\s\\S]*?\"\"\"|\"[^\"]*\")[\\s\\S]*?fun (\\w+)").findAll(File(main, "data/OutboxDao.kt").readText())
            .associate { it.groupValues[2] to it.groupValues[1] }
        assertTrue(statements.size > 10)
        val planner = statements.filterValues { sql ->
            Regex("\\b(?:FROM|JOIN|UPDATE|INTO)\\s+(\\w+)").findAll(sql).any { !it.groupValues[1].startsWith("sync_") }
        }
        assertEquals(setOf("findSeenChainPieces"), planner.keys)
        assertTrue(Regex("SELECT s\\.id FROM task_series s ").containsMatchIn(planner.values.single()))
    }
}
