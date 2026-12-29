package app.dayflow.sync.rows

import app.dayflow.data.GroupKind
import app.dayflow.data.TestDatabases
import app.dayflow.data.WriteIntent
import app.dayflow.sync.SyncEntity.TASK
import app.dayflow.sync.conflict.ConflictKind
import app.dayflow.sync.rules.text
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Answers to a batch, applied with the refused changes while later ones wait. */
@RunWith(RobolectricTestRunner::class)
class RefusedChangeTest {
    private val databases = TestDatabases()

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private fun device(block: suspend RowWriterHarness.() -> Unit) = runBlocking { RowWriterHarness.open(databases).block() }

    @Test
    fun anEditOfAnotherUnitWhileABatchIsInFlightSurvivesTheAnswer() = device {
        edit(NOTES_TASK, "title" to "Sent")
        acknowledge(NOTES_TASK)
        edit(NOTES_TASK, "priority" to "high")

        apply(live(NOTES_TASK, 5, "title" to "Sent"))

        assertEquals("Sent" to "high", value(NOTES_TASK, "title") to value(NOTES_TASK, "priority"))
        assertEquals("medium" to "high", pending(NOTES_TASK).single().let { it.from to it.to })
        assertEquals(5, known(NOTES_TASK))
    }

    /** M3: both values stay, and the row shows the server's until the user decides. */
    @Test
    fun aRefusedUnitGivesOneFieldEntry() = device {
        edit(NOTES_TASK, "title" to "Mine")
        acknowledge(NOTES_TASK)

        val report = apply(live(NOTES_TASK, 5, "title" to "Theirs"), refusals = listOf(refusal(NOTES_TASK, FIELD_CONFLICT, "title" to ("Prepare" to "Mine"))))

        assertEquals(1, report.newEntries)
        val entry = entries().single()
        assertEquals(ConflictKind.FIELD, entry.kind)
        assertEquals(Triple("title", json("Mine"), json("Theirs")), Triple(entry.unit, entry.local, entry.server))
        assertEquals("Theirs", value(NOTES_TASK, "title"))
        assertEquals(5, known(NOTES_TASK))
    }

    @Test
    fun aSecondEditOfTheRefusedUnitCarriesTheConflict() = device {
        edit(NOTES_TASK, "title" to "First")
        acknowledge(NOTES_TASK)
        edit(NOTES_TASK, "title" to "Second")

        val report = apply(live(NOTES_TASK, 5, "title" to "Theirs"), refusals = listOf(refusal(NOTES_TASK, FIELD_CONFLICT, "title" to ("Prepare" to "First"))))

        assertEquals(0, report.newEntries)
        assertEquals(emptyList(), entries())
        assertEquals("Prepare" to "Second", pending(NOTES_TASK).single().let { it.from to it.to }, "the refused value never reached the server")
        assertEquals("Second", value(NOTES_TASK, "title"))
    }

    @Test
    fun anEditBackToTheOriginalValueLeavesTheServersValue() = device {
        edit(NOTES_TASK, "title" to "First")
        acknowledge(NOTES_TASK)
        edit(NOTES_TASK, "title" to "Prepare")

        apply(live(NOTES_TASK, 5, "title" to "Theirs"), refusals = listOf(refusal(NOTES_TASK, FIELD_CONFLICT, "title" to ("Prepare" to "First"))))

        assertEquals(emptyList(), pending(NOTES_TASK))
        assertEquals(emptyList(), entries(), "the user withdrew the change")
        assertEquals("Theirs", value(NOTES_TASK, "title"))
        assertEquals(5, known(NOTES_TASK))
    }

    @Test
    fun aNewConflictUpdatesTheOpenEntryAndSoDoesALaterServerValue() = device {
        suspend fun refuse(revision: Long, from: String, mine: String, theirs: String) = apply(
            live(NOTES_TASK, revision, "title" to theirs), refusals = listOf(refusal(NOTES_TASK, FIELD_CONFLICT, "title" to (from to mine))),
        )
        refuse(5, "Prepare", "Mine", "Theirs")
        val first = entries().single()
        refuse(6, "Theirs", "Mine again", "Theirs again")
        entries().single().let {
            assertEquals(first.id, it.id)
            assertEquals(json("Mine again") to json("Theirs again"), it.local to it.server)
        }

        apply(live(NOTES_TASK, 7, "title" to "Last"))

        entries().single().let {
            assertEquals(first.id, it.id)
            assertEquals(json("Mine again") to json("Last"), it.local to it.server)
        }
    }

    @Test
    fun aConflictOfAUnitOfSeveralColumnsKeepsThemTogether() = device {
        val mine = values("week_start" to "2027-01-04", "due_date" to "2027-01-04", "planned_time" to "18:00")
        val before = values("week_start" to "2027-01-04", "due_date" to "2027-01-04", "planned_time" to "10:00")
        apply(
            live(NOTES_TASK, 5, "week_start" to "2027-01-11", "due_date" to "2027-01-12", "planned_time" to null),
            refusals = listOf(refusal(NOTES_TASK, FIELD_CONFLICT, "schedule" to (before to mine))),
        )
        val entry = entries().single()
        assertEquals("schedule", entry.unit)
        assertEquals(mine, entry.local)
        assertEquals(values("week_start" to "2027-01-11", "due_date" to "2027-01-12", "planned_time" to null), entry.server)
        assertEquals("2027-01-12", value(NOTES_TASK, "due_date"))
    }

    /** The change made on both sides is no conflict, whoever reported one. */
    @Test
    fun aConflictWithTheSameValueIsNone() = device {
        apply(live(NOTES_TASK, 5, "title" to "Same"), refusals = listOf(refusal(NOTES_TASK, FIELD_CONFLICT, "title" to ("Prepare" to "Same"))))
        assertEquals(emptyList(), entries())
    }

    // The server does not have the row.

    @Test
    fun aRefusedEditOfARowTheServerLostBecomesADeletedEntry() = device {
        edit(CHECKLIST_TASK, "title" to "Mine")
        acknowledge(CHECKLIST_TASK)

        apply(refusals = listOf(refusal(CHECKLIST_TASK, "not_found", "title" to ("Confirm" to "Mine"))))

        val entry = entries().single()
        assertEquals(ConflictKind.DELETED to "not_found", entry.kind to entry.code)
        assertEquals("Mine", entry.snapshot?.rows?.get(CHECKLIST_TASK)?.text("title"))
        assertTrue(SUBTASK in entry.snapshot!!.rows)
        assertNull(row(CHECKLIST_TASK))
        assertNull(row(SUBTASK))
        assertNull(tombstone(CHECKLIST_TASK), "the answer named none")
    }

    @Test
    fun aRefusedEditWithATombstoneInTheAnswer() = device {
        edit(NOTES_TASK, "title" to "Mine")
        acknowledge(NOTES_TASK)
        apply(gone(NOTES_TASK, 5), refusals = listOf(refusal(NOTES_TASK, "deleted", "title" to ("Prepare" to "Mine"))))
        assertEquals("Mine", entries().single().snapshot?.rows?.get(NOTES_TASK)?.text("title"))
        assertEquals(5, tombstone(NOTES_TASK)?.revision)
    }

    // `rebase` on its own.

    @Test
    fun rebaseGivesTheNextChangeTheRefusedStart() = device {
        edit(NOTES_TASK, "title" to "Second", "priority" to "high")
        edit(NOTES_TASK, "title" to "Third")
        rebase(refusal(NOTES_TASK, "invalid", "title" to ("Original" to "Prepare")))
        assertEquals(
            listOf("title" to "Original", "priority" to "medium", "title" to "Second").toSet(),
            pending(NOTES_TASK).map { it.column to it.from }.toSet(),
        )
    }

    @Test
    fun rebaseDropsAnEmptyChangeButNeverPartOfAGroup() = device {
        edit(NOTES_TASK, "title" to "Mine")
        rebase(refusal(NOTES_TASK, "invalid", "title" to ("Mine" to "Prepare")))
        assertEquals(emptyList(), pending(NOTES_TASK))

        write(intent = WriteIntent(GroupKind.EDIT, "task_save")) { edit(CHECKLIST_TASK, "title" to "Mine", "priority" to "high") }
        rebase(refusal(CHECKLIST_TASK, "invalid", "title" to ("Mine" to "Confirm")))
        assertEquals(2, pending(CHECKLIST_TASK).size)
        assertFalse(pending(CHECKLIST_TASK).any { it.group == null })
    }

    @Test
    fun rebaseOfAWholeUnitChangesEveryColumnTheChangeHas() = device {
        edit(NOTES_TASK, "planned_time" to "18:00")
        val sent = values("week_start" to "2027-01-04", "due_date" to "2027-01-04", "planned_time" to "10:00")
        rebase(refusal(NOTES_TASK, "invalid", "schedule" to (values("week_start" to null, "due_date" to null, "planned_time" to null) to sent)))
        assertEquals(setOf<String?>(null), pending(NOTES_TASK).map { it.from }.toSet())
    }

    /** A refused create has no row on the server; the caller parks it, and the row stays visible. */
    @Test
    fun aRefusedCreateWithAnotherCodeStays() = device {
        create(key(TASK, 20), "title" to "Mine")
        assertEquals(0, apply(refusals = listOf(refusal(key(TASK, 20), "invalid"))).newEntries)
        assertEquals("Mine", value(key(TASK, 20), "title"))
        assertEquals("create", pending(key(TASK, 20)).single().kind)
    }
}
