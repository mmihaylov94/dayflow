package app.dayflow.sync.rows

import app.dayflow.data.TestDatabases
import app.dayflow.data.WriteOrigin
import app.dayflow.data.rawRows
import app.dayflow.data.untouched
import app.dayflow.sync.SyncEntity.TASK
import app.dayflow.sync.SyncEntity.TASK_ITEM
import app.dayflow.sync.TombstoneReason
import app.dayflow.sync.conflict.ConflictKind
import app.dayflow.sync.rules.text
import app.dayflow.sync.wire.Tombstone
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** One incoming row against each local state: a cell of the row writer's table per test. */
@RunWith(RobolectricTestRunner::class)
class RowTableTest {
    private val databases = TestDatabases()

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private fun device(block: suspend RowWriterHarness.() -> Unit) = runBlocking { RowWriterHarness.open(databases).block() }

    private val quiet = ServerRowReport(emptySet(), emptySet(), remindersChanged = false, newEntries = 0)

    // Nothing pending.

    @Test
    fun aLiveRowIsWrittenWhole() = device {
        val report = apply(
            live(NOTES_TASK, 5, "title" to "Elsewhere", "priority" to "high", "completed_at" to "2027-01-04T07:00:00.000Z", "goal_id" to GOAL.id),
            live(key(TASK, 20), 6, "title" to "New", "content_mode" to "checklist"),
            live(key(TASK_ITEM, 21), 7, "task_id" to key(TASK, 20).id, "title" to "New step"),
        )

        assertEquals(quiet, report)
        assertEquals(
            listOf("Elsewhere", "high", "1799046000000", GOAL.id),
            listOf("title", "priority", "completed_at", "goal_id").map { value(NOTES_TASK, it) },
        )
        assertEquals("New step", value(key(TASK_ITEM, 21), "title"))
        assertEquals(listOf<Long?>(5, 6, 7), listOf(NOTES_TASK, key(TASK, 20), key(TASK_ITEM, 21)).map { known(it) })
        assertEquals(emptyList(), pending(NOTES_TASK), "a server row is never captured")
        // Derived columns follow the values.
        assertEquals(setOf("elsewhere", "confirm", "new"), database.rawRows("SELECT title_key FROM tasks").map { it.single() }.toSet())
        assertExports()
    }

    @Test
    fun aTombstoneRemovesTheRowWithItsChildren() = device {
        val report = apply(gone(CHECKLIST_TASK, 6))

        assertEquals(quiet, report)
        assertNull(row(CHECKLIST_TASK))
        assertNull(row(SUBTASK))
        assertNull(known(CHECKLIST_TASK))
        assertNull(known(SUBTASK))
        assertEquals(Tombstone(TombstoneReason.DELETED, 6, null), tombstone(CHECKLIST_TASK))
        assertEquals(emptyList(), entries())
    }

    // A pending update.

    @Test
    fun aPendingUnitKeepsItsValueAndItsStart() = device {
        edit(NOTES_TASK, "title" to "Mine")

        val report = apply(live(NOTES_TASK, 5, "title" to "Theirs", "priority" to "high"))

        assertEquals(quiet, report)
        assertEquals("Mine", value(NOTES_TASK, "title"))
        assertEquals("high", value(NOTES_TASK, "priority"))
        val entry = pending(NOTES_TASK).single()
        assertEquals("Prepare" to "Mine", entry.from to entry.to)
        assertEquals(1, known(NOTES_TASK), "the title that hides here was not seen, so a later delete must not pass for one that saw it")
    }

    @Test
    fun aPendingUnitTheServerDidNotTouchHidesNothing() = device {
        edit(NOTES_TASK, "title" to "Mine")
        apply(live(NOTES_TASK, 5, "priority" to "high"))
        assertEquals("Mine", value(NOTES_TASK, "title"))
        assertEquals(5, known(NOTES_TASK))
    }

    /** A unit of several columns stays whole, also the columns the user left as they were. */
    @Test
    fun aPendingUnitIsNeverMixed() = device {
        edit(NOTES_TASK, "planned_time" to "18:00")
        apply(live(NOTES_TASK, 5, "due_date" to "2027-01-12", "week_start" to "2027-01-11", "planned_time" to null, "title" to "Theirs"))
        assertEquals(listOf("2027-01-04", "2027-01-04", "18:00"), listOf("week_start", "due_date", "planned_time").map { value(NOTES_TASK, it) })
        assertEquals("Theirs", value(NOTES_TASK, "title"))
    }

    @Test
    fun aTombstoneKeepsPendingEditsInOneDeletedEntry() = device {
        edit(CHECKLIST_TASK, "title" to "Mine")
        edit(SUBTASK, "title" to "My step")

        val report = apply(gone(CHECKLIST_TASK, 6))

        assertEquals(1, report.newEntries)
        val entry = entries().single()
        assertEquals(ConflictKind.DELETED, entry.kind)
        assertEquals(CHECKLIST_TASK, entry.key)
        assertEquals(mapOf(CHECKLIST_TASK to "Mine", SUBTASK to "My step"), entry.snapshot?.rows?.mapValues { it.value.text("title") })
        assertNull(row(CHECKLIST_TASK))
        assertNull(row(SUBTASK))
        assertEquals(emptyList(), pending(CHECKLIST_TASK) + pending(SUBTASK))
        assertEquals(Tombstone(TombstoneReason.DELETED, 6, null), tombstone(CHECKLIST_TASK))
    }

    /** The server still has the subtask under its own task, so only the move is lost, with an entry that says so. */
    @Test
    fun aSubtaskMovedToARemovedTaskGoesBack() = device {
        val target = key(TASK, 20)
        apply(live(target, 5, "content_mode" to "checklist"))
        edit(SUBTASK, "task_id" to target.id)

        val report = apply(gone(target, 6))

        assertEquals(CHECKLIST_TASK.id, value(SUBTASK, "task_id"))
        assertEquals(emptyList(), pending(SUBTASK))
        assertEquals(setOf(target, SUBTASK), entries().single().snapshot?.rows?.keys)
        assertTrue(report.needsResync, "its newest server value did not come with the set")
    }

    /** M10: a moved row that is gone is nothing to ask about. */
    @Test
    fun aPendingMoveOfARemovedRowIsDroppedSilently() = device {
        edit(SUBTASK, "sort_key" to "x")
        assertEquals(quiet, apply(gone(SUBTASK, 6)))
        assertNull(row(SUBTASK))
        assertEquals(emptyList(), pending(SUBTASK))
    }

    // A pending create that generation made and nobody touched.

    private val occurrence = generatedKey(TASK, 1)
    private val ownStep = generatedKey(TASK_ITEM, 2)

    private suspend fun RowWriterHarness.generate() = write(WriteOrigin.GENERATED) {
        create(occurrence, "series_id" to SERIES.id, "occurrence_date" to "2027-01-05", "due_date" to "2027-01-05", "content_mode" to "checklist")
        create(ownStep, "task_id" to occurrence.id)
    }

    private fun serverOccurrence(vararg changes: Pair<String, Any?>) = live(
        occurrence, 5, "series_id" to SERIES.id, "occurrence_date" to "2027-01-05", "due_date" to "2027-01-05", "content_mode" to "checklist", *changes,
    )

    @Test
    fun anotherDevicesCopyReplacesAnUntouchedOccurrence() = device {
        generate()
        assertEquals(true, database.untouched(occurrence.id))
        val theirStep = generatedKey(TASK_ITEM, 3)

        val report = apply(serverOccurrence("title" to "Theirs"), live(theirStep, 6, "task_id" to occurrence.id))

        assertEquals(quiet, report)
        assertEquals("Theirs", value(occurrence, "title"))
        assertNull(row(ownStep), "its own copies of the subtasks go")
        assertEquals(occurrence.id, value(theirStep, "task_id"))
        assertEquals(emptyList(), pending(occurrence) + pending(ownStep))
        assertEquals(5, known(occurrence))
        assertEquals(false, database.untouched(occurrence.id))
    }

    @Test
    fun aRemovedUntouchedOccurrenceGoesSilently() = device {
        generate()
        assertEquals(quiet, apply(gone(occurrence, 5)))
        assertNull(row(occurrence))
        assertNull(row(ownStep))
        assertEquals(emptyList(), pending(occurrence) + pending(ownStep))
        assertEquals(TombstoneReason.DELETED, tombstone(occurrence)?.reason)
    }

    // Any other pending create.

    @Test
    fun aTouchedCreateKeepsItsValues() = device {
        generate()
        edit(occurrence, "title" to "Mine")

        assertEquals(quiet, apply(serverOccurrence("title" to "Theirs")))

        assertEquals("Mine", value(occurrence, "title"))
        assertEquals(listOf("create", "update"), pending(occurrence).map { it.kind })
        assertEquals("create", pending(ownStep).single().kind)
        assertNull(known(occurrence), "the server's row was not seen")
    }

    @Test
    fun aRemovedTouchedCreateBecomesADeletedEntry() = device {
        generate()
        edit(occurrence, "title" to "Mine")

        assertEquals(1, apply(gone(occurrence, 5)).newEntries)

        val entry = entries().single()
        assertEquals(ConflictKind.DELETED to occurrence, entry.kind to entry.key)
        assertEquals("Mine", entry.snapshot?.rows?.get(occurrence)?.text("title"))
        assertTrue(ownStep in entry.snapshot!!.rows)
        assertNull(row(occurrence))
        assertEquals(emptyList(), pending(occurrence) + pending(ownStep))
    }

    // A pending delete.

    /** M26: the delete meets the other edit on the server, with the base it was captured with. */
    @Test
    fun aDeletedRowIsNotWrittenBack() = device {
        delete(NOTES_TASK)
        val before = pending(NOTES_TASK)

        assertEquals(quiet, apply(live(NOTES_TASK, 5, "title" to "Theirs")))

        assertNull(row(NOTES_TASK))
        assertEquals(before, pending(NOTES_TASK))
        assertEquals("1", before.single().base)
    }

    /** M6: both sides removed it. */
    @Test
    fun aTombstoneSettlesAPendingDelete() = device {
        delete(SUBTASK, CHECKLIST_TASK)
        assertEquals(quiet, apply(gone(CHECKLIST_TASK, 5), gone(SUBTASK, 5)))
        assertEquals(emptyList(), pending(CHECKLIST_TASK) + pending(SUBTASK))
        assertEquals(TombstoneReason.DELETED, tombstone(CHECKLIST_TASK)?.reason)
        assertFalse(entries().isNotEmpty())
    }

    // The rest of what a row brings with it.

    @Test
    fun aRowThatReturnsLosesItsTombstone() = device {
        apply(gone(NOTES_TASK, 5, reason = TombstoneReason.REPLACED))
        apply(live(NOTES_TASK, 6, "title" to "Back"))
        assertNull(tombstone(NOTES_TASK))
        assertEquals("Back", value(NOTES_TASK, "title"))
    }

    @Test
    fun changedRemindersAreReported() = device {
        assertTrue(apply(live(NOTES_TASK, 5, "reminder_at" to "2027-01-04T09:00")).remindersChanged)
        assertFalse(apply(live(CHECKLIST_TASK, 6, "title" to "No reminder")).remindersChanged)
        assertTrue(apply(gone(NOTES_TASK, 7)).remindersChanged)
        assertTrue(apply(live(SERIES, 8, "reminder_offset_days" to 0, "reminder_time" to "08:00")).remindersChanged)
    }

    /** M31, in both directions, with and without a pending advance. */
    @Test
    fun generationOnlyAdvances() = device {
        apply(live(SERIES, 5, "generated_through" to "2027-01-10"))
        assertEquals("2027-01-10", value(SERIES, "generated_through"))
        apply(live(SERIES, 6, "generated_through" to "2027-01-08"))
        assertEquals("2027-01-10", value(SERIES, "generated_through"))
        write(WriteOrigin.GENERATED) { edit(SERIES, "generated_through" to "2027-01-12") }
        apply(live(SERIES, 7, "generated_through" to "2027-01-20"))
        assertEquals("2027-01-20", value(SERIES, "generated_through"))
        assertEquals(emptyList(), entries())
    }

    /** A value of a later version is not stored in part or guessed. */
    @Test
    fun aRowThisVersionCannotStoreIsHeld() = device {
        val before = everything()
        val report = apply(live(NOTES_TASK, 5, "title" to "Theirs", "priority" to "someday"))
        assertEquals(setOf(NOTES_TASK), report.held)
        assertEquals(setOf(NOTES_TASK), report.unresolved)
        assertEquals(before, everything())
    }
}
