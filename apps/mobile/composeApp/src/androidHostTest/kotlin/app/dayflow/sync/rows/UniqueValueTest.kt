package app.dayflow.sync.rows

import app.dayflow.data.TestDatabases
import app.dayflow.data.WriteOrigin
import app.dayflow.sync.SyncEntity.CATEGORY
import app.dayflow.sync.SyncEntity.TASK
import app.dayflow.sync.SyncEntity.TASK_ITEM
import app.dayflow.sync.conflict.ConflictKind
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Incoming rows that need a value only one row can have. */
@RunWith(RobolectricTestRunner::class)
class UniqueValueTest {
    private val databases = TestDatabases()

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private fun device(block: suspend RowWriterHarness.() -> Unit) = runBlocking { RowWriterHarness.open(databases).block() }

    // The date of a series (M28).

    private val own = generatedKey(TASK, 1)
    private val ownStep = generatedKey(TASK_ITEM, 2)
    private val theirs = key(TASK, 80)

    private fun slot(date: String) = arrayOf<Pair<String, Any?>>("series_id" to SERIES.id, "occurrence_date" to date, "content_mode" to "checklist")

    private suspend fun RowWriterHarness.generate() = write(WriteOrigin.GENERATED) {
        create(own, *slot("2027-01-05"))
        create(ownStep, "task_id" to own.id)
    }

    @Test
    fun anUntouchedOccurrenceYieldsItsDate() = device {
        generate()
        assertEquals(0, apply(live(theirs, 5, *slot("2027-01-05"))).newEntries)
        assertNull(row(own))
        assertNull(row(ownStep))
        assertEquals(emptyList(), pending(own) + pending(ownStep))
        assertEquals(SERIES.id, value(theirs, "series_id"))
    }

    @Test
    fun aTouchedOccurrenceIsDetachedAsTheUsersOwnChange() = device {
        generate()
        edit(own, "title" to "Mine")

        assertEquals(1, apply(live(theirs, 5, *slot("2027-01-05"))).newEntries)

        assertEquals(listOf("Mine", null, null), listOf("title", "series_id", "occurrence_date").map { value(own, it) })
        assertNotNull(row(ownStep))
        assertEquals(
            setOf<Pair<String?, String?>>("series_id" to null, "occurrence_date" to null),
            pending(own).filter { it.kind == "update" && it.column != "title" }.onEach { assertEquals("user", it.origin) }.map { it.column to it.to }.toSet(),
        )
        assertEquals(ConflictKind.COPY to own, entries().single().let { it.kind to it.key })
        assertEquals(SERIES.id, value(theirs, "series_id"))
        assertExports()
    }

    @Test
    fun twoOccurrencesExchangeTheirDates() = device {
        val other = key(TASK, 81)
        apply(live(theirs, 5, *slot("2027-01-05")), live(other, 5, *slot("2027-01-06")))
        assertEquals(emptySet(), apply(live(theirs, 6, *slot("2027-01-06")), live(other, 6, *slot("2027-01-05"))).held)
        assertEquals("2027-01-06" to "2027-01-05", value(theirs, "occurrence_date") to value(other, "occurrence_date"))
    }

    // Category names (M29).

    @Test
    fun aPendingCategoryIsRenamedAsTheUsersOwnChange() = device {
        val mine = key(CATEGORY, 82)
        create(mine, "name" to "Garden")

        assertEquals(1, apply(live(key(CATEGORY, 83), 5, "name" to "GARDEN")).newEntries)

        assertEquals("Garden (2)", value(mine, "name"))
        assertEquals("GARDEN", value(key(CATEGORY, 83), "name"))
        assertEquals(listOf("create" to null, "update" to "Garden (2)"), pending(mine).map { it.kind to it.to })
        assertEquals("user", pending(mine).last().origin)
        val notice = entries().single()
        assertEquals(ConflictKind.NOTICE to "name_taken", notice.kind to notice.code)
        assertEquals(json("Garden") to json("Garden (2)"), notice.local to notice.server)
        assertExports()
    }

    @Test
    fun aPendingRenameGivesWay() = device {
        edit(category("fitness"), "name" to "Garden")
        apply(live(key(CATEGORY, 83), 5, "name" to "Garden"))
        assertEquals("Garden (2)", value(category("fitness"), "name"))
        assertEquals("Garden (2)", pending(category("fitness")).last().to)
    }

    @Test
    fun twoCategoriesExchangeTheirNames() = device {
        val report = apply(live(category("fitness"), 5, "name" to "Events"), live(category("events"), 5, "name" to "Fitness"))
        assertEquals(ServerRowReport(emptySet(), emptySet(), false, 0), report)
        assertEquals("Events" to "Fitness", value(category("fitness"), "name") to value(category("events"), "name"))
    }

    /** The server's names are unique, so the present holder has another one by now. */
    @Test
    fun aNameThatAnUnchangedCategoryStillHasIsWaitedFor() = device {
        val new = live(key(CATEGORY, 84), 6, "name" to "Fitness")
        val before = everything()
        assertEquals(setOf(new.key), apply(new, mayDefer = true).held)
        assertEquals(before, everything())

        assertEquals(emptySet(), apply(new, live(category("fitness"), 5, "name" to "Sport")).held)
        assertEquals("Fitness" to "Sport", value(new.key, "name") to value(category("fitness"), "name"))
    }

    // The link of a list item.

    @Test
    fun aLinkMovesBetweenItemsInEitherOrder() = device {
        apply(live(BUY, 5, "linked_task_id" to NOTES_TASK.id))
        apply(live(SEND, 6, "linked_task_id" to NOTES_TASK.id), live(BUY, 6))
        assertEquals(null to NOTES_TASK.id, value(BUY, "linked_task_id") to value(SEND, "linked_task_id"))
        apply(live(SEND, 7), live(BUY, 7, "linked_task_id" to NOTES_TASK.id))
        assertEquals(NOTES_TASK.id to null, value(BUY, "linked_task_id") to value(SEND, "linked_task_id"))
        assertEquals(emptyList(), entries())
    }

    /** The first link wins; the server answers the pending one (M17). */
    @Test
    fun aLocalHolderGivesUpTheLinkAndKeepsItsPendingChange() = device {
        edit(BUY, "linked_task_id" to NOTES_TASK.id)
        apply(live(SEND, 5, "linked_task_id" to NOTES_TASK.id))
        assertEquals(null to NOTES_TASK.id, value(BUY, "linked_task_id") to value(SEND, "linked_task_id"))
        assertEquals(NOTES_TASK.id, pending(BUY).single { it.column == "linked_task_id" }.to)
        assertEquals(emptyList(), entries())
    }
}
