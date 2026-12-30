package app.dayflow.sync.pull

import app.dayflow.data.TestDatabases
import app.dayflow.data.WriteOrigin
import app.dayflow.sync.SyncEntity.CATEGORY
import app.dayflow.sync.SyncEntity.TASK
import app.dayflow.sync.TombstoneReason
import app.dayflow.sync.conflict.ConflictKind
import app.dayflow.sync.rows.CHECKLIST_TASK
import app.dayflow.sync.rows.NOTES_TASK
import app.dayflow.sync.rows.SERIES
import app.dayflow.sync.rows.SUBTASK
import app.dayflow.sync.rows.gone
import app.dayflow.sync.rows.key
import app.dayflow.sync.rows.live
import app.dayflow.sync.rules.text
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Changes of this device against pulled ones, through a real staged pull (the conflict matrix of SYNC_PROTOCOL section 10). */
@RunWith(RobolectricTestRunner::class)
class PulledConflictTest {
    private val databases = TestDatabases()

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    /** This device caused the last revision, and the row still holds a change it has never seen (C1). */
    @Test
    fun aRowThisDeviceChangedLastStillBringsTheOthersTitle() = databases.scene {
        server.edit(NOTES_TASK, "title" to "Theirs")
        planner.edit(NOTES_TASK, "priority" to "high")
        server.edit(NOTES_TASK, "priority" to "high")
        planner.acknowledge(NOTES_TASK)

        assertEquals(0, device.pull().newEntries)

        assertEquals("Theirs" to "high", planner.value(NOTES_TASK, "title") to planner.value(NOTES_TASK, "priority"))
        assertEquals(emptyList(), planner.pending(NOTES_TASK))
        assertConverged()
    }

    @Test
    fun editsMadeBetweenTwoPagesSurvive() = databases.scene {
        server.edit(NOTES_TASK, "title" to "Theirs", "priority" to "high")
        server.edit(CHECKLIST_TASK, "title" to "Theirs too")
        val created = key(TASK, 60)
        server.intercept = {
            if (server.requests.size == 2) {
                planner.edit(NOTES_TASK, "title" to "Mine")
                planner.edit(CHECKLIST_TASK, "priority" to "low")
                planner.create(created, "title" to "New")
            }
            null
        }
        device.pull()

        assertEquals("Mine" to "high", planner.value(NOTES_TASK, "title") to planner.value(NOTES_TASK, "priority"))
        assertEquals("Theirs too" to "low", planner.value(CHECKLIST_TASK, "title") to planner.value(CHECKLIST_TASK, "priority"))
        assertEquals("New", planner.value(created, "title"))
        assertEquals("Prepare" to "Mine", planner.pending(NOTES_TASK).single().let { it.from to it.to })
        assertEquals("create", planner.pending(created).single().kind)
    }

    /** M22: another device replaced the account's data. */
    @Test
    fun anEditOfAReplacedRowBecomesAnEntry() = databases.scene {
        planner.edit(NOTES_TASK, "title" to "Mine")
        planner.delete(SUBTASK)
        server.commit(gone(NOTES_TASK, 0, reason = TombstoneReason.REPLACED), gone(SUBTASK, 0, reason = TombstoneReason.REPLACED))

        assertEquals(1, device.pull().newEntries)

        val entry = planner.entries().single()
        assertEquals(Triple(ConflictKind.DELETED, "replaced", NOTES_TASK), Triple(entry.kind, entry.code, entry.key))
        assertEquals("Mine", entry.snapshot?.rows?.get(NOTES_TASK)?.text("title"))
        assertEquals(emptyList(), planner.pending(NOTES_TASK) + planner.pending(SUBTASK))
    }

    /** M26: the delete must still say which state it was based on, or it would remove a change nobody here has seen. */
    @Test
    fun aPendingDeleteKeepsItsBase() = databases.scene {
        planner.delete(NOTES_TASK)
        server.edit(NOTES_TASK, "title" to "Theirs")
        val before = planner.pending(NOTES_TASK)

        assertEquals(0, device.pull().newEntries)

        assertNull(planner.row(NOTES_TASK))
        assertEquals(before, planner.pending(NOTES_TASK))
        assertEquals("$SEED", before.single().base)
        assertEquals(emptyMap(), device.staged())
    }

    /** M27. */
    @Test
    fun anEditOfADeletedRowBecomesAnEntry() = databases.scene {
        planner.edit(SUBTASK, "title" to "Mine")
        server.commit(gone(CHECKLIST_TASK, 0), gone(SUBTASK, 0))

        assertEquals(1, device.pull().newEntries)

        val entry = planner.entries().single()
        assertEquals(ConflictKind.DELETED to CHECKLIST_TASK, entry.kind to entry.key)
        assertEquals("Mine", entry.snapshot?.rows?.get(SUBTASK)?.text("title"))
        assertEquals(emptyList(), planner.pending(SUBTASK))
        assertConverged()
    }

    /** M29. */
    @Test
    fun aPendingCategoryGivesWayToThePulledName() = databases.scene {
        val mine = key(CATEGORY, 61)
        planner.create(mine, "name" to "Garden")
        server.commit(live(key(CATEGORY, 62), 0, "name" to "GARDEN"))

        assertEquals(1, device.pull().newEntries)

        assertEquals("Garden (2)", planner.value(mine, "name"))
        assertEquals("user" to "Garden (2)", planner.pending(mine).last().let { it.origin to it.to })
        assertEquals("name_taken", planner.entries().single().code)
    }

    /** M31, in both directions. */
    @Test
    fun generatedThroughOnlyAdvances() = databases.scene {
        planner.write(WriteOrigin.GENERATED) { edit(SERIES, "generated_through" to "2027-01-10") }
        server.edit(SERIES, "generated_through" to "2027-01-07", "title" to "Theirs")
        assertEquals(0, device.pull().newEntries)
        assertEquals("2027-01-10" to "Theirs", planner.value(SERIES, "generated_through") to planner.value(SERIES, "title"))

        server.edit(SERIES, "generated_through" to "2027-01-14")
        assertEquals(0, device.pull().newEntries)
        assertEquals("2027-01-14", planner.value(SERIES, "generated_through"))
    }

    /** Moving the day here moved the reminder with it; another device changed the time. Neither side is mixed. */
    @Test
    fun aReminderShiftKeepsItsDayAgainstAChangedTime() = databases.scene {
        server.edit(NOTES_TASK, "reminder_at" to "2027-01-04T09:00")
        device.pull()
        planner.edit(NOTES_TASK, "due_date" to "2027-01-05", "reminder_at" to "2027-01-05T09:00")
        val before = planner.pending(NOTES_TASK)
        server.edit(NOTES_TASK, "planned_time" to "11:00")

        assertEquals(0, device.pull().newEntries, "the push asks, with both values")

        assertEquals(
            listOf("2027-01-04", "2027-01-05", "10:00", "2027-01-05T09:00"),
            listOf("week_start", "due_date", "planned_time", "reminder_at").map { planner.value(NOTES_TASK, it) },
        )
        assertEquals(before, planner.pending(NOTES_TASK), "the change still says what it started from")
        assertEquals(2, planner.known(NOTES_TASK), "the new time was not seen, so a later delete must not cover it")
    }
}
