package app.dayflow.sync.rows

import app.dayflow.data.GroupKind
import app.dayflow.data.TestDatabases
import app.dayflow.data.WriteIntent
import app.dayflow.data.WriteOrigin
import app.dayflow.sync.SyncEntity.TASK
import app.dayflow.sync.SyncEntity.TASK_ITEM
import app.dayflow.sync.TombstoneReason
import app.dayflow.sync.conflict.ConflictKind
import app.dayflow.sync.conflict.IntendedChange
import app.dayflow.sync.rules.text
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.put
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Pending changes that do not fit the incoming rows (M34), or whose rows an account replace removed (M22). */
@RunWith(RobolectricTestRunner::class)
class KeptChangeTest {
    private val databases = TestDatabases()

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private fun device(block: suspend RowWriterHarness.() -> Unit) = runBlocking { RowWriterHarness.open(databases).block() }

    private val noDay = arrayOf<Pair<String, Any?>>("week_start" to null, "due_date" to null, "planned_time" to null)
    private val repeating = live(NOTES_TASK, 5, "series_id" to SERIES.id, "occurrence_date" to "2027-01-04")

    /** One device moves the task to the Backlog, another adds its repeat. */
    @Test
    fun aChangeThatBreaksARuleBecomesAnInvariantEntry() = device {
        edit(NOTES_TASK, *noDay)

        val report = apply(repeating)

        assertEquals(ServerRowReport(emptySet(), emptySet(), false, 1), report)
        val entry = entries().single()
        assertEquals(Triple(ConflictKind.INVARIANT, "T3", NOTES_TASK), Triple(entry.kind, entry.code, entry.key))
        val change = assertNotNull(IntendedChange.from(entry.intent))
        assertEquals(values(*noDay), change.ops.single().units.getValue("schedule").to)
        assertEquals(listOf("2027-01-04", "10:00", SERIES.id), listOf("week_start", "planned_time", "series_id").map { value(NOTES_TASK, it) })
        assertEquals(emptyList(), pending(NOTES_TASK))
        assertEquals(5, known(NOTES_TASK))
    }

    @Test
    fun aGroupIsTakenBackWhole() = device {
        write(intent = WriteIntent(GroupKind.SCHEDULE, "move_tasks")) {
            edit(NOTES_TASK, *noDay)
            edit(CHECKLIST_TASK, "title" to "Mine")
        }
        val group = pending(NOTES_TASK).first().group

        val report = apply(repeating)

        assertTrue(report.needsResync, "the other row's server value did not come with the set")
        val entry = entries().single()
        assertEquals(group, entry.groupId)
        val change = assertNotNull(IntendedChange.from(entry.intent))
        assertEquals("move_tasks", change.declared?.text("type"))
        assertEquals(setOf(NOTES_TASK, CHECKLIST_TASK), change.ops.map { it.key }.toSet())
        assertEquals("Confirm", value(CHECKLIST_TASK, "title"))
        assertEquals(emptyList(), pending(NOTES_TASK) + pending(CHECKLIST_TASK))
    }

    @Test
    fun aSubtaskAddedToATaskThatBecameNotesKeepsItsText() = device {
        val step = key(TASK_ITEM, 91)
        create(step, "task_id" to CHECKLIST_TASK.id, "title" to "First")
        edit(step, "title" to "Mine")

        apply(live(CHECKLIST_TASK, 5, "content_mode" to "notes", "notes" to "Theirs"), gone(SUBTASK, 5))

        assertNull(row(step))
        assertEquals(emptyList(), pending(step))
        val entry = entries().single()
        assertEquals(ConflictKind.INVARIANT to "C1", entry.kind to entry.code)
        assertEquals("Mine", IntendedChange.from(entry.intent)?.ops?.single()?.values?.text("title"))
        assertExports()
    }

    @Test
    fun aChangeThatFitsStays() = device {
        edit(NOTES_TASK, "planned_time" to "18:00")
        assertEquals(0, apply(repeating).newEntries)
        assertEquals("18:00", value(NOTES_TASK, "planned_time"))
        assertFalse(pending(NOTES_TASK).isEmpty())
    }

    // M22.

    private fun replaced(key: app.dayflow.sync.RowKey) = gone(key, 5, reason = TombstoneReason.REPLACED)

    @Test
    fun anEditOfAReplacedRowBecomesADeletedEntry() = device {
        edit(NOTES_TASK, "title" to "Mine")
        apply(replaced(NOTES_TASK))
        val entry = entries().single()
        assertEquals(ConflictKind.DELETED to "replaced", entry.kind to entry.code)
        assertEquals("Mine", entry.snapshot?.rows?.get(NOTES_TASK)?.text("title"))
    }

    /** The ID may be used again, so the create still applies. */
    @Test
    fun aPendingCreateSurvivesAReplace() = device {
        val task = key(TASK, 95)
        create(task, "title" to "Mine")
        assertEquals(0, apply(replaced(task)).newEntries)
        assertEquals("Mine", value(task, "title"))
        assertEquals("create", pending(task).single().kind)
    }

    @Test
    fun aChildCreatedUnderAReplacedParentJoinsItsEntry() = device {
        val step = key(TASK_ITEM, 96)
        create(step, "task_id" to CHECKLIST_TASK.id, "title" to "Mine")
        apply(replaced(CHECKLIST_TASK))
        val entry = entries().single()
        assertEquals(CHECKLIST_TASK, entry.key)
        assertEquals("Mine", entry.snapshot?.rows?.get(step)?.text("title"))
        assertNull(row(step))
        assertEquals(emptyList(), pending(step))
    }

    /** A generated ID still has to become `deleted` on the server, or the occurrence would come back. */
    @Test
    fun aDeleteOfAReplacedRowIsDroppedUnlessItsIdIsGenerated() = device {
        val occurrence = generatedKey(TASK, 97)
        apply(live(occurrence, 4, "series_id" to SERIES.id, "occurrence_date" to "2027-01-04"))
        delete(NOTES_TASK, occurrence)
        assertEquals(0, apply(replaced(NOTES_TASK), replaced(occurrence)).newEntries)
        assertEquals(emptyList(), pending(NOTES_TASK))
        assertEquals("delete", pending(occurrence).single().kind)
    }

    /** The server takes the delete of a default category that only an account replace removed. */
    @Test
    fun aDeleteOfAReplacedDefaultCategoryKeepsItsReplacement() = device {
        val fitness = category("fitness")
        write(intent = WriteIntent(GroupKind.DELETE, "category_delete") { put("replacementId", WORK.id) }) { delete(fitness) }

        repeat(2) { assertEquals(0, apply(replaced(fitness)).newEntries) }

        assertEquals(emptyList(), entries())
        assertNull(row(fitness))
        assertEquals("delete", pending(fitness).single().kind)
    }

    @Test
    fun touchedOccurrencesOfAReplacedSeriesShareOneEntry() = device {
        val touched = generatedKey(TASK, 98)
        val untouched = generatedKey(TASK, 99)
        write(WriteOrigin.GENERATED) {
            create(touched, "series_id" to SERIES.id, "occurrence_date" to "2027-01-05")
            create(untouched, "series_id" to SERIES.id, "occurrence_date" to "2027-01-06")
        }
        edit(touched, "title" to "Mine")

        apply(replaced(SERIES))

        val entry = entries().single()
        assertEquals(SERIES, entry.key)
        assertEquals(values("reason" to "replaced", "oneOff" to true), entry.intent)
        assertEquals(setOf(SERIES, TEMPLATE_ITEM, touched), entry.snapshot?.rows?.keys)
        assertEquals(listOf(null, null, null), listOf(SERIES, touched, untouched).map { row(it) })
        assertEquals(emptyList(), pending(touched) + pending(untouched))
    }
}
