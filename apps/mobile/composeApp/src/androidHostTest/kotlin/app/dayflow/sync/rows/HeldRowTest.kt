package app.dayflow.sync.rows

import app.dayflow.data.TestDatabases
import app.dayflow.sync.RowKey
import app.dayflow.sync.ServerRow
import app.dayflow.sync.SyncEntity.CATEGORY
import app.dayflow.sync.SyncEntity.GOAL as GOAL_ENTITY
import app.dayflow.sync.SyncEntity.LIST
import app.dayflow.sync.SyncEntity.LIST_ITEM
import app.dayflow.sync.SyncEntity.SERIES_ITEM
import app.dayflow.sync.SyncEntity.TASK
import app.dayflow.sync.SyncEntity.TASK_ITEM
import app.dayflow.sync.SyncEntity.TASK_SERIES
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Rows that refer to a row that has not arrived. */
@RunWith(RobolectricTestRunner::class)
class HeldRowTest {
    private val databases = TestDatabases()

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private fun device(block: suspend RowWriterHarness.() -> Unit) = runBlocking { RowWriterHarness.open(databases).block() }

    /** A row for each kind of reference that a row must have, with the row it waits for. */
    private val waiting: Map<ServerRow.Live, ServerRow.Live> = mapOf(
        live(key(TASK, 30), 5, "category_id" to key(CATEGORY, 31).id) to live(key(CATEGORY, 31), 6, "name" to "Garden"),
        live(key(TASK, 32), 5, "goal_id" to key(GOAL_ENTITY, 33).id) to live(key(GOAL_ENTITY, 33), 6),
        live(key(TASK, 34), 5, "series_id" to key(TASK_SERIES, 35).id, "occurrence_date" to "2027-01-04") to live(key(TASK_SERIES, 35), 6, "chain_id" to "c"),
        live(key(TASK_SERIES, 36), 5, "category_id" to key(CATEGORY, 37).id, "chain_id" to "d") to live(key(CATEGORY, 37), 6, "name" to "House"),
        live(key(TASK_ITEM, 38), 5, "task_id" to key(TASK, 39).id) to live(key(TASK, 39), 6, "content_mode" to "checklist"),
        live(key(SERIES_ITEM, 40), 5, "series_id" to key(TASK_SERIES, 41).id) to live(key(TASK_SERIES, 41), 6, "chain_id" to "e"),
        live(key(LIST_ITEM, 42), 5, "list_id" to key(LIST, 43).id) to live(key(LIST, 43), 6),
    )

    @Test
    fun aRowWaitsForEachKindOfReference() = device {
        waiting.forEach { (row, reference) ->
            val before = everything()

            val report = apply(row, mayDefer = true)

            assertEquals(ServerRowReport(setOf(row.key), emptySet(), false, 0), report, "${row.key}")
            assertEquals(before, everything(), "${row.key} is neither written nor rewritten")
            assertEquals(setOf(row.key), apply(row, mayDefer = false).unresolved, "nothing more will come")

            assertEquals(emptySet(), apply(row, reference, mayDefer = true).held)
            assertEquals(storedOf(row.key.entity, row.values), row(row.key)?.values)
            assertNotNull(row(reference.key))
        }
    }

    /** An item without its task is no loss, so only the link may dangle, and only when nothing more comes. */
    @Test
    fun aLinkWaitsOnlyWhileMoreCanCome() = device {
        val task = key(TASK, 50)
        val row = live(BUY, 5, "linked_task_id" to task.id)

        assertEquals(ServerRowReport(setOf(BUY), emptySet(), false, 0), apply(row, mayDefer = true))
        assertNull(value(BUY, "linked_task_id"))

        assertEquals(emptySet(), apply(row, mayDefer = false).held)
        assertEquals(task.id, value(BUY, "linked_task_id"))
        assertEquals(5, known(BUY))
    }

    @Test
    fun aHeldRowLeavesTheLocalRowAsItWas() = device {
        edit(NOTES_TASK, "priority" to "high")
        val before = everything()
        val report = apply(live(NOTES_TASK, 5, "title" to "Theirs", "category_id" to key(CATEGORY, 51).id), mayDefer = true)
        assertEquals(setOf(NOTES_TASK), report.held)
        assertEquals(before, everything())
    }

    @Test
    fun aRowThatRefersToAHeldRowWaitsWithIt() = device {
        val category = live(key(CATEGORY, 60), 7, "name" to "Garden")
        val series = live(key(TASK_SERIES, 61), 5, "category_id" to category.key.id, "chain_id" to key(TASK_SERIES, 61).id)
        val task = live(key(TASK, 62), 6, "series_id" to series.key.id, "occurrence_date" to "2027-01-04")
        val step = live(key(TASK_ITEM, 63), 6, "task_id" to task.key.id)
        val chain = listOf(step, task, series)

        assertEquals(chain.map { it.key }.toSet(), apply(chain, mayDefer = true).held)
        assertEquals(listOf(null, null, null), chain.map { row(it.key) })

        assertEquals(emptySet(), apply(chain + category).held)
        assertTrue(chain.all { row(it.key) != null })
        assertEquals(category.key.id, value(series.key, "category_id"), "it was never moved to another category")
    }

    /** The delete is answered first; its refusal brings the children back with the parent. */
    @Test
    fun aChildOfARowBeingDeletedIsNeitherWrittenNorHeld() = device {
        delete(SUBTASK, CHECKLIST_TASK)
        val before = everything()
        val report = apply(live(key(TASK_ITEM, 70), 5, "task_id" to CHECKLIST_TASK.id), live(SUBTASK, 5, "title" to "Theirs"))
        assertEquals(ServerRowReport(emptySet(), emptySet(), false, 0), report)
        assertEquals(before, everything())
    }

    /** Nothing more would arrive for it either, so no snapshot is asked for. */
    @Test
    fun aRowMovedToACategoryBeingDeletedWaitsForTheAnswer() = device {
        delete(category("fitness"))
        val report = apply(live(NOTES_TASK, 5, "category_id" to "fitness"))
        assertEquals(setOf(NOTES_TASK), report.held)
        assertEquals(emptySet(), report.unresolved)
        assertEquals(WORK.id, value(NOTES_TASK, "category_id"))
    }

    /** A tombstone settles a reference, so nothing waits for the row. */
    @Test
    fun aReferenceToARemovedRowIsNotWaitedFor() = device {
        apply(gone(GOAL, 5))
        val report = apply(live(NOTES_TASK, 6, "goal_id" to GOAL.id), mayDefer = true)
        assertEquals(emptySet(), report.held)
        assertNull(value(NOTES_TASK, "goal_id"))
    }

    /** The occurrences go before their series or with it; until then the series stays. */
    @Test
    fun aRemovedSeriesWaitsForItsOccurrences() = device {
        val task: RowKey = key(TASK, 71)
        val linked = arrayOf<Pair<String, Any?>>("series_id" to SERIES.id, "occurrence_date" to "2027-01-04")
        apply(live(task, 5, *linked))

        assertEquals(setOf(SERIES), apply(gone(SERIES, 6), mayDefer = true).held)
        assertNotNull(row(SERIES))
        assertEquals(SERIES.id, value(task, "series_id"))

        assertEquals(emptySet(), apply(gone(SERIES, 6), live(task, 6)).held)
        assertNull(row(SERIES))
        assertNull(row(TEMPLATE_ITEM))
        assertNull(value(task, "series_id"))
    }
}
