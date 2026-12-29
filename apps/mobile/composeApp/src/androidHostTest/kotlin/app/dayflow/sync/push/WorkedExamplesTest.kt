package app.dayflow.sync.push

import app.dayflow.data.GroupKind
import app.dayflow.data.TestDatabases
import app.dayflow.data.WriteOrigin
import app.dayflow.sync.SyncEntity.TASK
import app.dayflow.sync.SyncEntity.TASK_ITEM
import app.dayflow.sync.SyncEntity.TASK_SERIES
import app.dayflow.sync.rows.BUY
import app.dayflow.sync.rows.CHECKLIST_TASK
import app.dayflow.sync.rows.ERRANDS
import app.dayflow.sync.rows.GOAL
import app.dayflow.sync.rows.NOTES_TASK
import app.dayflow.sync.rows.SEND
import app.dayflow.sync.rows.SERIES
import app.dayflow.sync.rows.generatedKey
import app.dayflow.sync.rows.json
import app.dayflow.sync.rows.key
import app.dayflow.sync.rules.text
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The worked examples of `docs/SYNC_PROTOCOL.md` section 5, by number, with at most three changes in a batch. */
@RunWith(RobolectricTestRunner::class)
class WorkedExamplesTest {
    private val databases = TestDatabases()
    private val task = key(TASK, 101)
    private val occurrence = generatedKey(TASK, 91)
    private val copied = generatedKey(TASK_ITEM, 92)

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private fun device(block: suspend PushDevice.() -> Unit) = runBlocking { PushDevice.open(databases).block() }

    private suspend fun PushDevice.generate(withItem: Boolean = false) = planner.write(WriteOrigin.GENERATED) {
        create(
            occurrence, "title" to "Repeat", "series_id" to SERIES.id, "occurrence_date" to "2027-01-05", "due_date" to "2027-01-05",
            "content_mode" to if (withItem) "checklist" else "notes",
        )
        if (withItem) create(copied, "task_id" to occurrence.id)
    }

    @Test
    fun example1CreateUpdateAndDeleteAcrossThreeBatches() = device {
        planner.create(task, "title" to "Gym")
        planner.edit(NOTES_TASK, "title" to "A")
        planner.edit(CHECKLIST_TASK, "title" to "B")
        planner.edit(ERRANDS, "name" to "C")
        planner.edit(task, "title" to "Gym 45m")
        planner.edit(BUY, "title" to "D")
        planner.edit(SEND, "title" to "E")
        planner.edit(GOAL, "name" to "F")
        planner.write(intent = deleteGroup()) { delete(task) }
        assertNull(planner.row(task))

        val first = freeze(THREE)
        assertEquals(listOf("create 101", "update 1 title @1", "update 2 title @1"), first.summary)
        assertEquals(json("Gym"), first.operation(task).value("title"))
        applied(first, 501)

        val second = freeze(THREE)
        assertEquals(listOf("update 9 name @1", "update 101 title @501", "update 11 title @1"), second.summary)
        assertEquals(json("Gym") to json("Gym 45m"), second.operation(task).field("title").let { it["from"] to it["to"] })
        applied(second, 502)

        val third = freeze(THREE)
        assertEquals(listOf("update 12 title @1", "update 13 name @1", "delete{delete 101 @502}"), third.summary)
        applied(third, 503)
        assertEquals(FreezeOutcome.Nothing, builder.freezeNext(THREE))
    }

    @Test
    fun example2TheRowIsGoneBeforeTheFirstBuild() = device {
        planner.create(task, "title" to "Gym")
        listOf(NOTES_TASK, CHECKLIST_TASK, BUY).forEach { planner.edit(it, "title" to "Other") }
        planner.write(intent = deleteGroup()) { delete(task) }

        val first = freeze(THREE)
        assertEquals("create 101", first.summary.first())
        applied(first, 501)

        assertEquals(listOf("update 11 title @1", "delete{delete 101 @501}"), freeze(THREE).summary)
    }

    @Test
    fun example3TheCreateHasNoValuesOfLaterBatches() = device {
        planner.create(task, "title" to "Gym")
        planner.edit(NOTES_TASK, "title" to "A")
        planner.edit(CHECKLIST_TASK, "title" to "B")
        planner.edit(task, "title" to "Gym 45m")

        val first = freeze(THREE)
        // The rename folds into the create of the same batch without a new change, so the batch is cut by a change before it.
        assertEquals(json("Gym 45m"), first.operation(task).value("title"))
        applied(first, 501)

        val later = key(TASK, 102)
        planner.create(later, "title" to "Swim")
        listOf(NOTES_TASK, CHECKLIST_TASK, BUY).forEach { planner.edit(it, "title" to "Other") }
        planner.edit(later, "title" to "Swim 1h")
        val second = freeze(THREE)
        assertEquals(json("Swim"), second.operation(later).value("title"))
        applied(second, 502)
        val third = freeze(THREE)
        assertEquals(listOf("update 11 title @1", "update 102 title @502"), third.summary)
        assertEquals(json("Swim") to json("Swim 1h"), third.operation(later).field("title").let { it["from"] to it["to"] })
    }

    @Test
    fun example4ParentAndChildren() = device {
        val (one, two) = key(TASK_ITEM, 102) to key(TASK_ITEM, 103)
        planner.write {
            create(task, "content_mode" to "checklist")
            create(one, "task_id" to task.id, "sort_key" to "F")
            create(two, "task_id" to task.id, "sort_key" to "G")
        }
        val first = freeze(THREE)
        assertEquals(listOf("create 101", "create 102", "create 103"), first.summary)
        applied(first, 501)

        planner.delete(one)
        planner.write(intent = deleteGroup()) {
            delete(two)
            delete(task)
        }
        assertEquals(listOf("delete 102 @501", "delete{delete 103 @501, delete 101 @501}"), freeze(THREE).summary)
    }

    @Test
    fun example5ADeletedOccurrenceFollowsTheAnswerToItsCreate() {
        // Applied: the create's revision is the base. A noop or already_generated: the row as it was generated is.
        listOf<Pair<suspend PushDevice.(FrozenBatch) -> Unit, String>>(
            Pair({ applied(it, 501) }, "delete{delete 91 @501}"),
            Pair({ answered(it) }, "delete{delete 91 base}"),
        ).forEach { (answer, expected) ->
            device {
                generate()
                val first = freeze(THREE)
                val create = first.operation(occurrence)
                assertEquals(listOf("generated", "true"), listOf("origin", "untouched").map { create.getValue(it).toString().trim('"') })
                assertFalse("base" in create)
                planner.write(intent = deleteGroup()) { delete(occurrence) }
                answer(first)

                val second = freeze(THREE)
                assertEquals(listOf(expected), second.summary)
                second.operation(occurrence)["base"]?.let { assertEquals(create["values"], it) }
            }
        }
    }

    @Test
    fun example6NothingIsBuiltWhileABatchIsUnanswered() = device {
        planner.edit(NOTES_TASK, "title" to "A")
        val sent = freeze(THREE)
        planner.edit(NOTES_TASK, "title" to "B")
        planner.edit(CHECKLIST_TASK, "title" to "C")

        assertEquals(sent.wire, freeze(THREE).wire)
        applied(sent, 610)
        val next = freeze(THREE)
        assertEquals(listOf("update 1 title @610", "update 2 title @1"), next.summary)
        assertTrue(next.request.batchId != sent.request.batchId)
    }

    @Test
    fun example7AGroupAfterAnOrdinaryCreateStaysItsOwn() = device {
        val series = key(TASK_SERIES, 104)
        planner.create(task, "title" to "Gym")
        planner.write(intent = intent(GroupKind.SERIES)) {
            create(series, "chain_id" to series.id)
            edit(task, "series_id" to series.id, "occurrence_date" to "2027-01-04")
        }

        val batch = freeze(THREE)
        assertEquals(listOf("create 101", "series{create 104, update 101 series_link}"), batch.summary)
        assertEquals(json(null), batch.sent.first().value("series_id"))
    }

    @Test
    fun example8ADeleteGroupWaitsForTheCreateOfItsRow() = device {
        planner.create(task)
        planner.write(intent = deleteGroup()) { delete(task) }

        val first = freeze(THREE)
        assertEquals(listOf("create 101"), first.summary)
        applied(first, 701)
        assertEquals(listOf("delete{delete 101 @701}"), freeze(THREE).summary)
    }

    @Test
    fun example8AnOccurrenceIsCutTooButItsCopiedItemIsNot() = device {
        generate(withItem = true)
        val image = planner.row(copied)?.values
        planner.delete(copied)
        planner.write(intent = deleteGroup()) { delete(occurrence) }

        val first = freeze(THREE)
        assertEquals(listOf("create 91 base", "delete 92 base"), first.summary)
        assertEquals(json(false), first.operation(occurrence)["untouched"])
        val delete = first.operation(copied)
        assertEquals(json(null), delete["baseRevision"])
        assertEquals(image?.get("title"), delete.getValue("base").jsonObject.text("title"))
        applied(first, 701)
        assertEquals(listOf("delete{delete 91 @701}"), freeze(THREE).summary)
    }
}
