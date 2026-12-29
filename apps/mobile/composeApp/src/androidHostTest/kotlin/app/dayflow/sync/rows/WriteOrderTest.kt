package app.dayflow.sync.rows

import app.dayflow.data.DataEpochCounter
import app.dayflow.data.PlannerWriter
import app.dayflow.data.TestDatabases
import app.dayflow.data.WriteOrigin
import app.dayflow.data.WriteScope
import app.dayflow.sync.SyncEntity.TASK
import app.dayflow.sync.conflict.ConflictEntry
import app.dayflow.sync.conflict.ConflictKind
import app.dayflow.sync.conflict.ConflictStore
import app.dayflow.sync.conflict.IntendedChange
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class WriteOrderTest {
    private val databases = TestDatabases()

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private fun device(block: suspend RowWriterHarness.() -> Unit) = runBlocking { RowWriterHarness.open(databases).block() }

    /** A set with an entry of each cause: a removed row, a broken rule and a name that is taken. */
    private suspend fun RowWriterHarness.prepare() {
        edit(CHECKLIST_TASK, "title" to "Mine")
        edit(NOTES_TASK, "week_start" to null, "due_date" to null, "planned_time" to null)
        edit(category("fitness"), "name" to "Garden")
    }

    private val set = listOf(
        gone(CHECKLIST_TASK, 5),
        live(NOTES_TASK, 6, "series_id" to SERIES.id, "occurrence_date" to "2027-01-04"),
        live(category("events"), 7, "name" to "Garden"),
        live(BUY, 8, "title" to "Theirs"),
    )

    @Test
    fun everySnapshotIsStoredBeforeAnyRowChanges() = device {
        prepare()
        suspend fun planner() = everything() - "sync_conflicts"
        val before = planner()
        val kinds = mutableListOf<ConflictKind>()
        val store = object : ConflictStore by conflicts {
            override suspend fun put(scope: WriteScope, entry: ConflictEntry): String {
                assertEquals(before, planner())
                kinds += entry.kind
                return conflicts.put(scope, entry)
            }
        }
        assertEquals(3, apply(set, store = store).newEntries)
        assertEquals(setOf(ConflictKind.DELETED, ConflictKind.INVARIANT, ConflictKind.NOTICE), kinds.toSet())
        assertEquals("Theirs", value(BUY, "title"))
    }

    @Test
    fun aFailureLeavesEverythingAsItWas() = device {
        prepare()
        val before = everything()
        var left = 3
        val store = object : ConflictStore by conflicts {
            override suspend fun put(scope: WriteScope, entry: ConflictEntry): String {
                if (--left == 0) error("synthetic")
                return conflicts.put(scope, entry)
            }
        }
        assertFailsWith<IllegalStateException> { apply(set, store = store) }
        assertEquals(before, everything())
    }

    /** A pull can bring rows that the answer to a push already wrote. */
    @Test
    fun applyingASetTwiceChangesNothingMore() = device {
        prepare()
        apply(set)
        suspend fun rows() = everything() - "sync_tombstones"
        val once = rows()
        assertEquals(0, apply(set).newEntries)
        assertEquals(once, rows())
    }

    /** A chain row and a member can be the same row; the newest state counts, wherever it stands. */
    @Test
    fun theNewestStateOfARowCounts() = device {
        apply(live(NOTES_TASK, 6, "title" to "Newer"), live(NOTES_TASK, 5, "title" to "Older"))
        assertEquals("Newer", value(NOTES_TASK, "title"))
        assertEquals(6, known(NOTES_TASK))
    }

    @Test
    fun aParkedEntryClosesWithItsLastTransaction() = device {
        val task = key(TASK, 20)
        create(task)
        edit(task, "title" to "Mine")
        val parked = pending(task).map { it.tx }.toSet()
        PlannerWriter(database, DataEpochCounter()).write(WriteOrigin.REMOTE) {
            conflicts.put(
                this,
                ConflictEntry(
                    "parked", ConflictKind.INVALID, "too_large", task, null, null, null, null, null,
                    IntendedChange(null, emptyList(), parked).toJson(), clock.now(),
                ),
            )
        }
        assertEquals(mapOf("parked" to parked), conflicts.parkedTxSeqs())

        apply(gone(task, 5))

        assertEquals(ConflictKind.DELETED, entries().single().kind)
    }
}
