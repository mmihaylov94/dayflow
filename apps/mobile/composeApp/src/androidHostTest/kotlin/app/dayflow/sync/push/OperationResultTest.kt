package app.dayflow.sync.push

import app.dayflow.contract.PlannerFixtures
import app.dayflow.data.TestDatabases
import app.dayflow.data.WriteOrigin
import app.dayflow.data.exec
import app.dayflow.sync.SyncEntity.CATEGORY
import app.dayflow.sync.SyncEntity.LIST_ITEM
import app.dayflow.sync.SyncEntity.TASK
import app.dayflow.sync.SyncEntity.TASK_ITEM
import app.dayflow.sync.conflict.ConflictKind
import app.dayflow.sync.conflict.IntendedChange
import app.dayflow.sync.rows.BUY
import app.dayflow.sync.rows.CHECKLIST_TASK
import app.dayflow.sync.rows.GOAL
import app.dayflow.sync.rows.NOTES_TASK
import app.dayflow.sync.rows.SEND
import app.dayflow.sync.rows.SERIES
import app.dayflow.sync.rows.SUBTASK
import app.dayflow.sync.rows.WORK
import app.dayflow.sync.rows.category
import app.dayflow.sync.rows.generatedKey
import app.dayflow.sync.rows.gone
import app.dayflow.sync.rows.json
import app.dayflow.sync.rows.key
import app.dayflow.sync.rows.live
import app.dayflow.sync.rows.values
import app.dayflow.sync.rules.text
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What the answer to a single operation does on the device, by the scenarios M1 to M28 of `docs/SYNC_PROTOCOL.md`. */
@RunWith(RobolectricTestRunner::class)
class OperationResultTest {
    private val databases = TestDatabases()
    private val occurrence = generatedKey(TASK, 1)
    private val step = generatedKey(TASK_ITEM, 2)

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private suspend fun PushScene.generate(date: String = "2027-01-05") = planner.write(WriteOrigin.GENERATED) {
        create(occurrence, *slot(date))
        create(step, "task_id" to occurrence.id)
    }

    private fun slot(date: String) = arrayOf<Pair<String, Any?>>("series_id" to SERIES.id, "occurrence_date" to date, "due_date" to date, "content_mode" to "checklist")

    private suspend fun PushScene.assertQuiet() {
        assertEquals(emptyList(), entries())
        assertFalse(runtime.value.resync)
    }

    // Edits of one row on both sides.

    /** M1 and C1: the own revision does not hide the title of the other device, which only the pull brings. */
    @Test
    fun differentUnitsBothApply() = databases.push {
        account.edit(NOTES_TASK, "title" to "Theirs")
        planner.edit(NOTES_TASK, "priority" to "high")
        push()
        assertEquals(1, planner.known(NOTES_TASK))
        assertConverged()
        assertEquals("Theirs" to "high", planner.value(NOTES_TASK, "title") to planner.value(NOTES_TASK, "priority"))
        assertQuiet()
    }

    @Test
    fun anOwnChangeOfAKnownRowMovesItsRevision() = databases.push {
        planner.edit(NOTES_TASK, "title" to "Mine")
        assertEquals(ApplyReport(remindersChanged = false, newEntries = 0, resyncRequested = false), push())
        assertEquals(2, planner.known(NOTES_TASK))
        assertEquals(emptyList(), planner.pending(NOTES_TASK))
    }

    @Test
    fun theSameValueIsNothingToAskAbout() = databases.push {
        account.edit(NOTES_TASK, "title" to "Same", "priority" to "high")
        planner.edit(NOTES_TASK, "title" to "Same")
        push()
        assertEquals("high", planner.value(NOTES_TASK, "priority"), "the row came with the answer")
        assertEquals(2, planner.known(NOTES_TASK))
        assertQuiet()
    }

    /** M3: only the unit both changed is a question. */
    @Test
    fun aConflictKeepsBothValuesOfItsUnit() = databases.push {
        account.edit(NOTES_TASK, "title" to "Theirs")
        planner.edit(NOTES_TASK, "title" to "Mine", "priority" to "high")
        assertEquals(1, push().newEntries)
        assertEquals("Theirs" to "high", planner.value(NOTES_TASK, "title") to planner.value(NOTES_TASK, "priority"))
        val entry = entry()
        assertEquals(listOf(ConflictKind.FIELD, NOTES_TASK, "title", json("Mine"), json("Theirs")), listOf(entry.kind, entry.key, entry.unit, entry.local, entry.server))
        assertFalse(runtime.value.resync)
        assertConverged()
    }

    /** A later change of the unit started from a value the server never had. It asks instead of the refused one. */
    @Test
    fun aLaterChangeOfTheUnitTakesTheQuestionOver() = databases.push {
        account.edit(NOTES_TASK, "title" to "Theirs")
        planner.edit(NOTES_TASK, "title" to "Mine")
        val batch = device.freeze()
        planner.edit(NOTES_TASK, "title" to "Mine too")
        apply(batch, answer(batch))
        assertEquals(emptyList(), entries())
        assertEquals("Mine too", planner.value(NOTES_TASK, "title"))
        assertEquals("Prepare" to "Mine too", planner.pending(NOTES_TASK).single().let { it.from to it.to })
        push()
        assertEquals(json("Mine too") to json("Theirs"), entry().let { it.local to it.server })
        assertConverged()
    }

    @Test
    fun aLaterChangeOfAnotherUnitStays() = databases.push {
        account.edit(NOTES_TASK, "title" to "Theirs")
        planner.edit(NOTES_TASK, "title" to "Mine")
        val batch = device.freeze()
        planner.edit(NOTES_TASK, "priority" to "high")
        apply(batch, answer(batch))
        assertEquals("Theirs" to "high", planner.value(NOTES_TASK, "title") to planner.value(NOTES_TASK, "priority"))
        pushAll()
        assertConverged()
        assertEquals("title", entry().unit)
    }

    private val withReminder = PlannerFixtures.state(null).rows.let {
        it + (NOTES_TASK to JsonObject(it.getValue(NOTES_TASK) + ("reminder_at" to json("2027-01-04T09:00"))))
    }

    private suspend fun PushScene.moveADay() =
        planner.edit(NOTES_TASK, "due_date" to "2027-01-05", "reminder_at" to "2027-01-05T09:00")

    /** M20: the reminder that moved along belongs to the question about the day. */
    @Test
    fun aReminderFollowsItsRefusedDay() = runBlocking {
        PushScene.open(databases, withReminder).run {
            account.edit(NOTES_TASK, "planned_time" to "12:00")
            moveADay()
            assertTrue(push().remindersChanged)
            assertEquals(listOf("2027-01-04", "12:00", "2027-01-04T09:00"), listOf("due_date", "planned_time", "reminder_at").map { planner.value(NOTES_TASK, it) })
            val entry = entry()
            assertEquals(SCHEDULE, entry.unit)
            assertEquals(json("2027-01-05T09:00"), IntendedChange.from(entry.intent)?.ops?.single()?.units?.get(REMINDER)?.to)
            assertConverged()
        }
    }

    @Test
    fun aReminderConflictIsAQuestionOfItsOwn() = runBlocking {
        PushScene.open(databases, withReminder).run {
            account.edit(NOTES_TASK, "reminder_at" to "2027-01-04T08:00")
            planner.edit(NOTES_TASK, "reminder_at" to "2027-01-04T09:30")
            assertTrue(push().remindersChanged)
            assertEquals(REMINDER to json("2027-01-04T08:00"), entry().let { it.unit to it.server })
            assertEquals("2027-01-04T08:00", planner.value(NOTES_TASK, "reminder_at"))
        }
    }

    // Order.

    /** M9 and M11. */
    @Test
    fun ordersMergeByRow() = databases.push {
        account.edit(BUY, "sort_key" to "M")
        planner.edit(SEND, "sort_key" to "C")
        planner.create(key(LIST_ITEM, 101), "sort_key" to "M")
        push()
        assertConverged()
        assertQuiet()
        account.edit(BUY, "sort_key" to "P")
        planner.edit(BUY, "sort_key" to "R")
        push()
        assertEquals("sort_key", entry().unit)
    }

    /** M10. */
    @Test
    fun aMoveOfADeletedRowIsLostSilently() = databases.push {
        account.commit(gone(BUY, 0))
        planner.edit(BUY, "sort_key" to "R")
        push()
        assertConverged()
        assertNull(planner.row(BUY))
        assertQuiet()
    }

    // Rows that are gone.

    /** M4: the entry has the whole row as the user left it. */
    @Test
    fun anEditOfADeletedRowKeepsTheRowInAnEntry() = databases.push {
        account.commit(gone(CHECKLIST_TASK, 0), gone(SUBTASK, 0))
        planner.edit(CHECKLIST_TASK, "title" to "Mine")
        push()
        assertNull(planner.row(CHECKLIST_TASK))
        val entry = entry()
        assertEquals(ConflictKind.DELETED to CHECKLIST_TASK, entry.kind to entry.key)
        assertEquals("Mine", entry.snapshot?.rows?.get(CHECKLIST_TASK)?.text("title"))
        assertTrue(SUBTASK in entry.snapshot!!.rows)
        assertConverged()
        assertEquals(1, entries().size)
    }

    @Test
    fun anEditOfASubtaskOfADeletedTaskKeepsBothInOneEntry() = databases.push {
        account.commit(gone(CHECKLIST_TASK, 0), gone(SUBTASK, 0))
        planner.edit(SUBTASK, "title" to "Mine")
        push()
        assertConverged()
        val entry = entry()
        assertEquals(ConflictKind.DELETED to CHECKLIST_TASK, entry.kind to entry.key)
        assertEquals("Mine", entry.snapshot?.rows?.get(SUBTASK)?.text("title"))
        assertEquals("Confirm", entry.snapshot?.rows?.get(CHECKLIST_TASK)?.text("title"))
    }

    /** Only the subtask is gone, so only the subtask is asked about. */
    @Test
    fun anEditOfADeletedSubtaskLeavesItsTaskAlone() = databases.push {
        account.commit(gone(SUBTASK, 0))
        planner.edit(SUBTASK, "title" to "Mine")
        push()
        assertConverged()
        assertEquals(ConflictKind.DELETED to SUBTASK, entry().let { it.kind to it.key })
        account.edit(CHECKLIST_TASK, "title" to "Theirs")
        assertConverged()
        assertEquals(ConflictKind.DELETED to SUBTASK, entry().let { it.kind to it.key })
    }

    @Test
    fun anEditOfARowTheAccountNeverHadKeepsIt() = databases.push {
        account.rows.remove(NOTES_TASK)
        planner.edit(NOTES_TASK, "title" to "Mine")
        push()
        assertNull(planner.row(NOTES_TASK))
        assertNull(planner.tombstone(NOTES_TASK), "the server has none")
        assertEquals("Mine", entry().snapshot?.rows?.get(NOTES_TASK)?.text("title"))
    }

    /** M12: the series was changed from this day on, which removes unfinished occurrences only. */
    @Test
    fun editsOfOccurrencesASeriesChangeRemoved() = databases.push {
        val done = key(TASK, 80)
        val open = key(TASK, 81)
        account.commit(
            live(done, 0, "series_id" to SERIES.id, "occurrence_date" to "2027-01-05", "completed_at" to theirMorning),
            live(open, 0, "series_id" to SERIES.id, "occurrence_date" to "2027-01-06"),
        )
        pull()
        account.commit(gone(open, 0), live(SERIES, 0, "until_date" to "2027-01-05"))
        planner.edit(done, "title" to "Done")
        planner.edit(open, "title" to "Open")
        push()
        assertEquals(json("Done"), onServer(done, "title"))
        assertEquals(ConflictKind.DELETED to open, entry().let { it.kind to it.key })
        assertConverged()
    }

    /** M5. */
    @Test
    fun aDeleteOfAChangedRowBringsItBack() = databases.push {
        account.edit(NOTES_TASK, "title" to "Theirs")
        planner.delete(NOTES_TASK)
        assertEquals(1, push().newEntries)
        assertEquals("Theirs", planner.value(NOTES_TASK, "title"))
        assertEquals(listOf(ConflictKind.NOTICE, CHANGED, NOTES_TASK), entry().let { listOf(it.kind, it.code, it.key) })
        assertConverged()
    }

    /** C1: the own later revision says nothing about the title the user never saw. */
    @Test
    fun anOwnChangeDoesNotHideAForeignOneFromALaterDelete() = databases.push {
        account.edit(NOTES_TASK, "title" to "Theirs")
        planner.edit(NOTES_TASK, "priority" to "high")
        val batch = device.freeze()
        planner.delete(NOTES_TASK)
        apply(batch, answer(batch))
        assertEquals("1", planner.pending(NOTES_TASK).single().base)
        push()
        assertEquals(CHANGED, entry().code)
        assertEquals("Theirs", planner.value(NOTES_TASK, "title"))
    }

    @Test
    fun aDeleteFollowsTheOwnChangeBeforeIt() = databases.push {
        planner.edit(NOTES_TASK, "priority" to "high")
        val batch = device.freeze()
        planner.delete(NOTES_TASK)
        apply(batch, answer(batch))
        assertEquals("2", planner.pending(NOTES_TASK).single().base)
        push()
        assertTrue(isDeletedOnServer(NOTES_TASK))
        assertNotNull(planner.tombstone(NOTES_TASK))
        assertConverged()
        assertQuiet()
    }

    /** M6. */
    @Test
    fun deletesOnBothSidesAgree() = databases.push {
        account.commit(gone(NOTES_TASK, 0))
        planner.delete(NOTES_TASK)
        push()
        assertNotNull(planner.tombstone(NOTES_TASK))
        assertConverged()
        assertQuiet()
    }

    // Creates.

    /** M7: the other device generated the same occurrence, without the copied subtask. */
    @Test
    fun anUntouchedOccurrenceTakesTheServersValues() = databases.push {
        account.commit(live(occurrence, 0, *slot("2027-01-05"), "title" to "Theirs"))
        generate()
        push()
        assertEquals("Theirs", planner.value(occurrence, "title"))
        assertNull(planner.row(step))
        assertConverged()
        assertQuiet()
    }

    /** M7: what the user changed in a generated occurrence merges with what another device made of it. */
    @Test
    fun aTouchedOccurrenceMergesByUnit() = databases.push {
        account.commit(live(occurrence, 0, *slot("2027-01-05"), "priority" to "high"), live(step, 0, "task_id" to occurrence.id))
        generate()
        planner.edit(occurrence, "title" to "Mine")
        push()
        assertEquals("Mine" to "high", planner.value(occurrence, "title") to planner.value(occurrence, "priority"))
        assertConverged()
        assertQuiet()
    }

    /** A default category that another device deleted is not the user's to lose. */
    @Test
    fun aDefaultCategoryDeletedElsewhereGoesSilently() = databases.push {
        val seed = category("home_tasks")
        account.commit(gone(seed, 0, replacedBy = WORK.id))
        planner.create(seed, "name" to "House", "name_key" to "house", "sort_key" to "b")
        // As binding stores a default category.
        device.database.exec("UPDATE sync_outbox SET origin = 'seed' WHERE entity_id = '${seed.id}'")
        push()
        assertNull(planner.row(seed))
        assertConverged()
        assertQuiet()
    }

    /** The create is noop, but the user removed the occurrence while it was on its way. */
    @Test
    fun aNoopCreateIsNotWrittenBackOverADelete() = databases.push {
        account.commit(live(occurrence, 0, *slot("2027-01-05")), live(step, 0, "task_id" to occurrence.id))
        generate()
        val batch = device.freeze()
        planner.write(intent = deleteGroup()) {
            delete(step)
            delete(occurrence)
        }
        apply(batch, answer(batch))
        assertNull(planner.row(occurrence))
        assertEquals("delete", planner.pending(occurrence).single().kind)
        pushAll()
        assertConverged()
        assertTrue(isDeletedOnServer(occurrence))
        assertQuiet()
    }

    @Test
    fun aRefusedCreateWithAWaitingDeleteLeavesNoEntry() = databases.push {
        val task = key(TASK, 101)
        planner.create(task, "title" to "Gym")
        val batch = device.freeze()
        planner.edit(task, "title" to "Run")
        planner.delete(task)
        server.force = { values("code" to "invalid") }
        apply(batch, answer(batch))
        server.force = { null }
        assertEquals(listOf("delete"), planner.pending(task).map { it.kind })
        pushAll()
        assertNull(planner.row(task))
        assertTrue(isDeletedOnServer(task), "a copy created elsewhere later meets the tombstone")
        assertQuiet()
    }

    /** M8. */
    @Test
    fun aTakenCategoryNameIsNumbered() = databases.push {
        account.commit(live(category("10000000-0000-4000-8000-000000000102"), 0, "name" to "Garden", "name_key" to "garden"))
        val mine = key(CATEGORY, 101)
        planner.create(mine, "name" to "Garden", "name_key" to "garden", "sort_key" to "b")
        push()
        val entry = entry()
        assertEquals(listOf(ConflictKind.NOTICE, "name_taken", json("Garden")), listOf(entry.kind, entry.code, entry.local))
        assertEquals(planner.value(mine, "name"), entry.server?.text)
        assertEquals("Garden (2)", entry.server?.text)
        assertConverged()
    }

    /** M14. */
    @Test
    fun anUntouchedOccurrenceAfterTheEndGoes() = databases.push {
        account.edit(SERIES, "until_date" to "2027-01-04")
        generate()
        push()
        assertConverged()
        assertNull(planner.row(occurrence))
        assertQuiet()
    }

    @Test
    fun aTouchedOccurrenceAfterTheEndWaitsForTheUser() = databases.push {
        account.edit(SERIES, "until_date" to "2027-01-04")
        generate()
        planner.edit(occurrence, "title" to "Mine")
        push()
        assertEquals(listOf(ConflictKind.ENDED, "series_ended", occurrence), entries().first().let { listOf(it.kind, it.code, it.key) })
        assertEquals(1, entries().size)
        assertEquals("Mine", planner.value(occurrence, "title"))
        assertTrue(planner.pending(occurrence).isNotEmpty(), "the create waits")
    }

    /** M25. */
    @Test
    fun anOccurrenceTheServerIsPastGoes() = databases.push {
        account.edit(SERIES, "generated_through" to "2027-01-10")
        generate()
        push()
        assertNull(planner.row(occurrence))
        assertNull(planner.row(step))
        assertConverged()
        assertQuiet()
    }

    @Test
    fun anOccurrenceTheServerIsPastButTheUserChangedSinceIsKept() = databases.push {
        account.edit(SERIES, "generated_through" to "2027-01-10")
        generate()
        val batch = device.freeze()
        planner.edit(occurrence, "title" to "Mine")
        apply(batch, answer(batch))
        assertEquals(ConflictKind.DELETED to "Mine", entry().let { it.kind to it.snapshot?.rows?.get(occurrence)?.text("title") })
        assertNull(planner.row(occurrence))
        assertConverged()
    }

    @Test
    fun anOccurrenceTheServerIsPastButTheUserDeletedSinceLeavesATombstone() = databases.push {
        account.edit(SERIES, "generated_through" to "2027-01-10")
        generate()
        val batch = device.freeze()
        planner.write(intent = deleteGroup()) {
            delete(step)
            delete(occurrence)
        }
        apply(batch, answer(batch))
        assertEquals(emptyList(), entries())
        pushAll()
        assertTrue(isDeletedOnServer(occurrence))
        assertConverged()
        assertQuiet()
    }

    /** M28: the server's row is another task. */
    @Test
    fun aTouchedOccurrenceWithATakenDateBecomesATaskOfItsOwn() = databases.push {
        val theirs = key(TASK, 80)
        account.commit(live(theirs, 0, *slot("2027-01-05")))
        generate()
        planner.edit(occurrence, "title" to "Mine")
        push()
        assertEquals(ConflictKind.COPY to occurrence, entry().let { it.kind to it.key })
        assertEquals(listOf("Mine", null, null), listOf("title", "series_id", "occurrence_date").map { planner.value(occurrence, it) })
        assertEquals(SERIES.id, planner.value(theirs, "series_id"))
        pushAll()
        assertConverged()
        assertEquals(JsonNull, onServer(occurrence, "series_id"))
        assertEquals(1, entries().size)
    }

    @Test
    fun anUntouchedOccurrenceWithATakenDateYields() = databases.push {
        account.commit(live(key(TASK, 80), 0, *slot("2027-01-05")))
        generate()
        push()
        pushAll()
        assertNull(planner.row(occurrence))
        assertConverged()
        assertQuiet()
    }

    /** Only the place in the series was refused. The rest of the change is still the user's, and is sent again. */
    @Test
    fun aTaskPutBackIntoATakenDateKeepsItsOtherChanges() = databases.push {
        val theirs = key(TASK, 80)
        account.commit(live(theirs, 0, "series_id" to SERIES.id, "occurrence_date" to "2027-01-05"))
        planner.edit(NOTES_TASK, "series_id" to SERIES.id, "occurrence_date" to "2027-01-05", "title" to "Mine")
        push()
        assertEquals(listOf("Mine", null, null), listOf("title", "series_id", "occurrence_date").map { planner.value(NOTES_TASK, it) })
        assertEquals(1, entries().size)
        pushAll()
        assertConverged()
        assertEquals(json("Mine"), onServer(NOTES_TASK, "title"))
    }

    // Values the server rewrites.

    /** M15. */
    @Test
    fun aDeletedCategoryIsReplaced() = databases.push {
        val garden = key(CATEGORY, 102)
        val home = key(CATEGORY, 103)
        account.commit(live(garden, 0, "name" to "Garden", "name_key" to "garden"), live(home, 0, "name" to "Home", "name_key" to "home"))
        pull()
        planner.edit(NOTES_TASK, "category_id" to garden.id)
        account.commit(gone(garden, 0, replacedBy = home.id))
        push()
        val entry = entry()
        assertEquals(listOf(ConflictKind.NOTICE, "category_replaced", json(garden.id), json(home.id)), listOf(entry.kind, entry.code, entry.local, entry.server))
        assertEquals(home.id, planner.value(NOTES_TASK, "category_id"))
        assertConverged()
    }

    /** M16. */
    @Test
    fun aDeletedGoalIsCleared() = databases.push {
        planner.edit(NOTES_TASK, "goal_id" to GOAL.id)
        account.commit(gone(GOAL, 0))
        push()
        assertEquals("goal_deleted" to JsonNull, entry().let { it.code to it.server })
        assertNull(planner.value(NOTES_TASK, "goal_id"))
        assertConverged()
    }

    /** M17. */
    @Test
    fun aTakenLinkStaysWithTheFirst() = databases.push {
        account.edit(BUY, "linked_task_id" to NOTES_TASK.id)
        planner.edit(BUY, "linked_task_id" to CHECKLIST_TASK.id)
        push()
        assertEquals(NOTES_TASK.id, planner.value(BUY, "linked_task_id"))
        assertEquals(1, entries().size)
        assertNotNull(planner.row(CHECKLIST_TASK), "nothing is deleted")
        assertConverged()
    }

    // Completion.

    private val morning = 1_799_056_800_000L
    private val evening = 1_799_082_000_000L
    private val theirMorning = "2027-01-04T10:00:00.000Z"

    /** M18: the first instant stays. */
    @Test
    fun completedOnBothSidesIsCompleted() = databases.push {
        account.edit(NOTES_TASK, "completed_at" to theirMorning)
        planner.edit(NOTES_TASK, "completed_at" to evening)
        push()
        assertEquals(morning.toString(), planner.value(NOTES_TASK, "completed_at"))
        assertConverged()
        assertQuiet()
    }

    @Test
    fun aReopenThatMeetsAnotherCompletionIsANotice() = databases.push {
        planner.edit(NOTES_TASK, "completed_at" to morning)
        pushAll()
        account.edit(NOTES_TASK, "completed_at" to null, "reopened_at" to theirMorning)
        account.edit(NOTES_TASK, "completed_at" to "2027-01-04T12:00:00.000Z", "reopened_at" to null)
        account.edit(NOTES_TASK, "completed_at" to null, "reopened_at" to theirMorning)
        planner.edit(NOTES_TASK, "completed_at" to evening)
        push()
        assertEquals(listOf(ConflictKind.NOTICE, COMPLETION_CHANGED, "completion"), entry().let { listOf(it.kind, it.code, it.unit) })
        assertNull(planner.value(NOTES_TASK, "completed_at"))
        assertConverged()
    }

    @Test
    fun aCompletionInFlightFollowedByADelete() = databases.push {
        planner.edit(NOTES_TASK, "completed_at" to morning)
        val batch = device.freeze()
        planner.delete(NOTES_TASK)
        apply(batch, answer(batch))
        assertNull(planner.row(NOTES_TASK))
        push()
        assertTrue(isDeletedOnServer(NOTES_TASK))
        assertConverged()
        assertQuiet()
    }

    @Test
    fun aRefusedCompletionOfARowDeletedSinceSaysNothing() = databases.push {
        account.edit(NOTES_TASK, "reopened_at" to theirMorning)
        planner.edit(NOTES_TASK, "completed_at" to evening)
        val batch = device.freeze()
        planner.delete(NOTES_TASK)
        apply(batch, answer(batch))
        assertNull(planner.row(NOTES_TASK))
        assertEquals(emptyList(), entries())
        push()
        assertEquals(CHANGED, entry().code, "the delete meets the reopened task")
        assertConverged()
    }

    /** M19. */
    @Test
    fun ticksOfOneSubtask() = databases.push {
        account.edit(SUBTASK, "checked_at" to theirMorning)
        planner.edit(SUBTASK, "checked_at" to evening)
        push()
        assertEquals(morning.toString(), planner.value(SUBTASK, "checked_at"))
        assertQuiet()
        assertConverged()
    }
}
