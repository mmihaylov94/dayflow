package app.dayflow.sync.bootstrap

import app.dayflow.data.GroupKind
import app.dayflow.data.TestDatabases
import app.dayflow.data.WriteOrigin
import app.dayflow.data.exec
import app.dayflow.data.image
import app.dayflow.data.rawRows
import app.dayflow.data.untouched
import app.dayflow.sync.SyncEntity.CATEGORY
import app.dayflow.sync.SyncEntity.LIST
import app.dayflow.sync.SyncEntity.LIST_ITEM
import app.dayflow.sync.SyncEntity.SERIES_ITEM
import app.dayflow.sync.SyncEntity.TASK
import app.dayflow.sync.SyncEntity.TASK_ITEM
import app.dayflow.sync.SyncEntity.TASK_SERIES
import app.dayflow.sync.TombstoneReason
import app.dayflow.sync.conflict.ConflictKind
import app.dayflow.sync.push.BatchLimits
import app.dayflow.sync.push.FreezeOutcome
import app.dayflow.sync.push.intent
import app.dayflow.sync.push.operation
import app.dayflow.sync.push.value
import app.dayflow.sync.rows.BUY
import app.dayflow.sync.rows.CHECKLIST_TASK
import app.dayflow.sync.rows.ERRANDS
import app.dayflow.sync.rows.GOAL
import app.dayflow.sync.rows.NOTES_TASK
import app.dayflow.sync.rows.SEND
import app.dayflow.sync.rows.SERIES
import app.dayflow.sync.rows.SUBTASK
import app.dayflow.sync.rows.TEMPLATE_ITEM
import app.dayflow.sync.rows.WORK
import app.dayflow.sync.rows.generatedKey
import app.dayflow.sync.rows.json
import app.dayflow.sync.rows.live
import app.dayflow.sync.rules.text
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.jsonObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The clauses of "Outbox replay" in `docs/SYNC_PROTOCOL.md` section 12, one by one. `replay` also checks after each that
 * the outbox is whole and that the data exports.
 */
@RunWith(RobolectricTestRunner::class)
class OutboxReplayTest {
    private val databases = TestDatabases()
    private val task = newKey(TASK, 1)
    private val step = newKey(TASK_ITEM, 2)
    private val list = newKey(LIST, 3)
    private val item = newKey(LIST_ITEM, 4)
    private val occurrence = generatedKey(TASK, 5)
    private val occurrenceStep = generatedKey(TASK_ITEM, 6)

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private suspend fun BootstrapScene.generate(date: String = "2027-01-05") = planner.write(WriteOrigin.GENERATED) {
        create(occurrence, *slot(date))
        create(occurrenceStep, "task_id" to occurrence.id)
    }

    // Pending creates.

    @Test
    fun pendingCreatesAreRestoredWithTheirChildrenAsTheyAreNow() = databases.reset {
        planner.write {
            create(list, "name" to "Packing")
            create(item, "list_id" to list.id, "title" to "Map")
        }
        planner.create(step, "task_id" to CHECKLIST_TASK.id, "title" to "Extra")
        planner.edit(item, "title" to "Compass")
        commit(live(newKey(TASK, 9), 0, "title" to "Theirs"))

        assertEquals(0, replay().newEntries)

        assertEquals("Packing", planner.value(list, "name"))
        assertEquals(listOf("Compass", "Extra", "Theirs"), listOf(item, step, newKey(TASK, 9)).map { planner.value(it, "title") })
        assertEquals("Map", database.image(planner.pending(item).first().seq)["title"], "the outgoing create stays as captured")
        assertSettles()
        assertEquals(json("Compass"), scene.onServer(item, "title"))
    }

    @Test
    fun aCreateGetsItsImageAsItsBase() = databases.reset {
        planner.create(task, "title" to "Mine")
        planner.edit(task, "title" to "Mine too")
        replay()
        assertEquals("Mine", baseOf(task)?.text("title"))
        val create = device.freeze().operation(task)
        assertEquals("Mine" to json("Mine too"), create.getValue("base").jsonObject.text("title") to create.value("title"))
    }

    @Test
    fun aReleasedCreateKeepsWhatItWasLastFrozenWithAsItsBase() = databases.reset {
        planner.create(task, "title" to "Image")
        planner.edit(task, "title" to "Sent")
        device.freeze()
        planner.edit(task, "title" to "Later")

        replay()

        assertNull(device.builder.frozen())
        assertEquals("Sent", baseOf(task)?.text("title"))
        assertEquals("Later", planner.value(task, "title"))
        assertSettles()
    }

    @Test
    fun aCreateThatHasABaseKeepsIt() = databases.reset {
        planner.create(task, "title" to "Sent")
        device.freeze()
        replay()
        planner.edit(task, "title" to "Later")
        device.freeze()
        replay()
        assertEquals("Sent", baseOf(task)?.text("title"))
    }

    // Untouched generated creates (M25).

    @Test
    fun anUntouchedOccurrenceThatTheAccountGeneratedAlreadyIsDropped() = databases.reset {
        generate("2027-01-05")
        account.edit(SERIES, "generated_through" to "2027-01-05")
        assertEquals(0, replay().newEntries)
        assertEquals(listOf(null, null), listOf(planner.row(occurrence), planner.row(occurrenceStep)))
        assertEquals(emptyList(), planner.pending(occurrence) + planner.pending(occurrenceStep))
        assertSettles()
    }

    @Test
    fun anUntouchedOccurrenceAfterThatStaysUntouched() = databases.reset {
        generate("2027-01-06")
        account.edit(SERIES, "generated_through" to "2027-01-05")
        replay()
        assertEquals("create", planner.pending(occurrence).single().kind)
        assertEquals(true, database.untouched(occurrence.id))
        assertNotNull(planner.row(occurrenceStep))
        assertSettles()
    }

    @Test
    fun aTouchedOccurrenceStays() = databases.reset {
        generate("2027-01-05")
        planner.edit(occurrence, "priority" to "high")
        account.edit(SERIES, "generated_through" to "2027-01-05")
        replay()
        assertEquals("high", planner.value(occurrence, "priority"))
        assertEquals(false, database.untouched(occurrence.id))
        assertSettles()
        assertEquals(json("high"), scene.onServer(occurrence, "priority"))
    }

    // Pending updates.

    @Test
    fun pendingUpdatesApplyToTheStagedRow() = databases.reset {
        planner.edit(NOTES_TASK, "title" to "Mine")
        account.edit(NOTES_TASK, "priority" to "high")
        val before = planner.pending(NOTES_TASK)
        replay()
        assertEquals("Mine" to "high", planner.value(NOTES_TASK, "title") to planner.value(NOTES_TASK, "priority"))
        assertEquals(before, planner.pending(NOTES_TASK), "with their original values")
        assertSettles()
    }

    @Test
    fun aConflictingUpdateIsLeftToThePush() = databases.reset {
        planner.edit(NOTES_TASK, "title" to "Mine")
        account.edit(NOTES_TASK, "title" to "Theirs")
        assertEquals(0, replay().newEntries)
        assertEquals("Mine", planner.value(NOTES_TASK, "title"))
        scene.pushAll()
        val entry = scene.entry()
        assertEquals(Triple(ConflictKind.FIELD, json("Mine"), json("Theirs")), Triple(entry.kind, entry.local, entry.server))
    }

    @Test
    fun aPendingGeneratedThroughOnlyAdvances() = databases.reset {
        planner.write(WriteOrigin.GENERATED) { edit(SERIES, "generated_through" to "2027-01-10") }
        replay()
        assertEquals("2027-01-10", planner.value(SERIES, "generated_through"))
        account.edit(SERIES, "generated_through" to "2027-01-12")
        replay()
        assertEquals("2027-01-12", planner.value(SERIES, "generated_through"))
        assertSettles()
    }

    /** Else the days between would never be generated: the account does not have them. */
    @Test
    fun aGeneratedThroughThatTheAccountLostGoesBack() = databases.reset {
        planner.write(WriteOrigin.REMOTE) { edit(SERIES, "generated_through" to "2027-01-10") }
        replaceAccount()
        replay()
        assertEquals("2027-01-04", planner.value(SERIES, "generated_through"))
        assertSettles()
    }

    // Rows the account does not have any more.

    @Test
    fun aRowWithoutPendingEditsDisappearsSilently() = databases.reset {
        forget(NOTES_TASK, BUY)
        assertEquals(0, replay().newEntries)
        assertEquals(listOf(null, null, null), listOf(planner.row(NOTES_TASK), planner.row(BUY), planner.known(NOTES_TASK)))
        assertSettles()
    }

    @Test
    fun aRowWithPendingEditsBecomesOneDeletedEntry() = databases.reset {
        planner.edit(CHECKLIST_TASK, "title" to "Mine")
        planner.edit(SUBTASK, "title" to "My step")
        forget(CHECKLIST_TASK, SUBTASK)

        assertEquals(1, replay().newEntries)

        val entry = scene.entry()
        assertEquals(Triple(ConflictKind.DELETED, "deleted", CHECKLIST_TASK), Triple(entry.kind, entry.code, entry.key))
        assertEquals("Mine" to "My step", entry.snapshot?.rows?.get(CHECKLIST_TASK)?.text("title") to entry.snapshot?.rows?.get(SUBTASK)?.text("title"))
        assertEquals(emptyList(), device.pendingTransactions(), "the push has nothing left to be refused")
        assertSettles()
        assertEquals(1, scene.entries().size)
    }

    @Test
    fun aRowThatAnAccountReplaceRemovedIsNamedSo() = databases.reset {
        planner.edit(NOTES_TASK, "title" to "Mine")
        planner.edit(BUY, "title" to "Mine")
        replaceAccount(NOTES_TASK)
        commit(gone(BUY, TombstoneReason.REPLACED))
        replay()
        assertEquals(setOf(NOTES_TASK to "replaced", BUY to "replaced"), scene.entries().map { it.key to it.code }.toSet())
    }

    @Test
    fun childrenCreatedUnderAMissingParentJoinItsEntry() = databases.reset {
        planner.create(step, "task_id" to CHECKLIST_TASK.id, "title" to "One")
        planner.create(item, "list_id" to ERRANDS.id, "title" to "Two")
        planner.create(newKey(SERIES_ITEM, 7), "series_id" to SERIES.id, "title" to "Three")
        forget(CHECKLIST_TASK, SUBTASK, ERRANDS, BUY, SEND, SERIES, TEMPLATE_ITEM)

        assertEquals(3, replay().newEntries)

        val entries = scene.entries().associateBy { it.key }
        assertEquals(setOf(CHECKLIST_TASK, ERRANDS, SERIES), entries.keys)
        assertEquals("One", entries.getValue(CHECKLIST_TASK).snapshot?.rows?.get(step)?.text("title"))
        assertEquals("Two", entries.getValue(ERRANDS).snapshot?.rows?.get(item)?.text("title"))
        assertEquals("Three", entries.getValue(SERIES).snapshot?.rows?.get(newKey(SERIES_ITEM, 7))?.text("title"))
        assertEquals(emptyList(), device.pendingTransactions())
        assertSettles()
    }

    @Test
    fun occurrencesOfAMissingSeriesJoinItsEntryAsSingleTasks() = databases.reset {
        val edited = generatedKey(TASK, 7)
        generate("2027-01-05")
        planner.write(WriteOrigin.GENERATED) { create(edited, *slot("2027-01-06")) }
        planner.edit(edited, "title" to "Mine")
        forget(SERIES, TEMPLATE_ITEM)

        assertEquals(1, replay().newEntries)

        val entry = scene.entry()
        assertEquals(SERIES to json(true), entry.key to entry.intent?.get("oneOff"))
        assertEquals("Mine", entry.snapshot?.rows?.get(edited)?.text("title"))
        assertFalse(occurrence in entry.snapshot?.rows.orEmpty(), "nobody touched that one")
        assertEquals(listOf(null, null), listOf(planner.row(occurrence), planner.row(edited)))
        assertEquals(emptyList(), device.pendingTransactions())
        assertSettles()
    }

    /** The parent is pending itself, so nothing is orphaned. */
    @Test
    fun aNewSeriesKeepsItsNewOccurrences() = databases.reset {
        val series = newKey(TASK_SERIES, 8)
        planner.create(series, "chain_id" to series.id, "content_mode" to "notes")
        planner.create(task, *slot("2027-01-04"), "series_id" to series.id)
        assertEquals(0, replay().newEntries)
        assertEquals(series.id, planner.value(task, "series_id"))
        assertSettles()
    }

    // Pending deletes.

    @Test
    fun aPendingDeleteKeepsItsBase() = databases.reset {
        planner.delete(NOTES_TASK)
        account.edit(NOTES_TASK, "title" to "Theirs")
        val before = planner.pending(NOTES_TASK).single()
        assertEquals("1", before.base)

        replay()

        assertEquals(before, planner.pending(NOTES_TASK).single())
        assertNull(planner.row(NOTES_TASK))
        scene.pushAll()
        assertEquals("Theirs", planner.value(NOTES_TASK, "title"), "the server saw that the delete was older (M5)")
    }

    @Test
    fun aDeleteOfARowThatTheAccountLacksIsDropped() = databases.reset {
        planner.edit(NOTES_TASK, "title" to "Mine")
        planner.delete(NOTES_TASK)
        forget(NOTES_TASK)
        assertEquals(0, replay().newEntries)
        assertEquals(emptyList(), device.pendingTransactions())
        assertSettles()
    }

    /** A title refused before that delete is a question for as long as the row can come back. */
    @Test
    fun aRefusedChangeOfSuchARowIsNoQuestionAnyMore() = databases.reset {
        account.edit(NOTES_TASK, "title" to "Theirs")
        planner.edit(NOTES_TASK, "title" to "Mine")
        val batch = device.freeze()
        planner.delete(NOTES_TASK)
        scene.apply(batch, scene.answer(batch))
        assertEquals(ConflictKind.FIELD to NOTES_TASK, scene.entry().let { it.kind to it.key })
        forget(NOTES_TASK)
        replay()
        assertEquals(emptyList(), scene.entries())
        assertSettles()
    }

    /** The first push of the create may have been applied, so the delete must follow it. */
    @Test
    fun aDeleteOfARowWhoseCreateWasSentStaysWithIt() = databases.reset {
        planner.create(task, "title" to "Sent")
        val batch = device.freeze()
        planner.delete(task)
        scene.answer(batch)
        replay()
        assertNull(planner.row(task))
        assertSettles()
        assertTrue(scene.isDeletedOnServer(task))
    }

    @Test
    fun aDeleteOfAGeneratedIdIsStillSent() = databases.reset {
        commit(live(occurrence, 0, *slot("2027-01-04"), "content_mode" to "notes"))
        scene.pull()
        planner.edit(occurrence, "title" to "Mine")
        planner.delete(occurrence)
        forget(occurrence)

        assertEquals(0, replay().newEntries)

        assertEquals("delete", planner.pending(occurrence).single().kind)
        device.freeze()
        replay()
        assertEquals("delete", planner.pending(occurrence).single().kind)
        assertSettles()
        assertNull(planner.row(occurrence))
        assertEquals(emptyList(), scene.entries())
    }

    @Test
    fun aDeleteOfAGeneratedIdThatWasReplacedBecomesADelete() = databases.reset {
        commit(live(occurrence, 0, *slot("2027-01-04"), "content_mode" to "notes"))
        scene.pull()
        planner.delete(occurrence)
        commit(gone(occurrence, TombstoneReason.REPLACED))
        assertEquals(0, replay().newEntries)
        assertEquals(TombstoneReason.REPLACED, planner.tombstone(occurrence)?.reason)
        assertSettles()
        assertTrue(scene.isDeletedOnServer(occurrence))
    }

    // References that would dangle.

    @Test
    fun aPendingChoiceOfAMissingCategoryFollowsItsReplacements() = databases.reset {
        val old = category(1, "Old")
        val next = category(2, "Next")
        planner.create(task, "category_id" to old.id)
        planner.edit(NOTES_TASK, "category_id" to old.id)
        commit(gone(old, replacedBy = next.id))
        val before = planner.pending(NOTES_TASK)

        replay()

        assertEquals(listOf(next.id, next.id), listOf(task, NOTES_TASK).map { planner.value(it, "category_id") })
        assertEquals(before, planner.pending(NOTES_TASK), "the entry keeps the user's choice")
        assertSettles()
    }

    @Test
    fun withoutAReplacementTheFirstCategoryTakesTheTasks() = databases.reset {
        val old = category(1, "Old")
        planner.create(task, "category_id" to old.id)
        forget(old)
        val report = replay()
        assertEquals(WORK.id, planner.value(task, "category_id"))
        assertEquals(0, report.newEntries, "the pending choice gets its notice from the push")
        assertSettles()
    }

    @Test
    fun aCollapsedCategoryThatIsMissingIsForgotten() = databases.reset {
        val old = category(1, "Old")
        database.exec("INSERT INTO collapsed_categories (category_id) VALUES ('${old.id}'), ('${WORK.id}')")
        forget(old)
        replay()
        assertEquals(listOf(listOf<String?>(WORK.id)), database.rawRows("SELECT category_id FROM collapsed_categories"))
    }

    @Test
    fun aPendingLinkToAMissingGoalIsCleared() = databases.reset {
        planner.edit(NOTES_TASK, "goal_id" to GOAL.id)
        planner.create(task, "goal_id" to GOAL.id)
        forget(GOAL)
        replay()
        assertEquals(listOf(null, null), listOf(NOTES_TASK, task).map { planner.value(it, "goal_id") })
        assertEquals(GOAL.id, planner.pending(NOTES_TASK).single().to)
    }

    private suspend fun BootstrapScene.category(number: Int, name: String) = newKey(CATEGORY, 10 + number).also {
        commit(live(it, 0, "name" to name, "sort_key" to "a$number"))
        scene.pull()
    }

    // Everything else that waits.

    @Test
    fun everythingElseWaitsUnchangedAndInOrder() = databases.reset {
        planner.write(intent = intent(GroupKind.SCHEDULE)) {
            edit(NOTES_TASK, "week_start" to "2027-01-11", "due_date" to "2027-01-11")
            edit(CHECKLIST_TASK, "week_start" to "2027-01-11", "due_date" to "2027-01-11")
        }
        planner.edit(BUY, "title" to "Milk")
        planner.delete(SEND)
        suspend fun waiting() = listOf("sync_outbox ORDER BY seq", "sync_row_images ORDER BY seq, column_name").map { database.rawRows("SELECT * FROM $it") }
        val before = waiting()
        replay()
        assertEquals(before, waiting())
        assertSettles()
    }

    @Test
    fun aParkedChangeStaysParked() = databases.reset {
        planner.edit(NOTES_TASK, "title" to "Refused")
        device.freeze(BatchLimits(maxChanges = 1))
        val id = device.builder.parkFrozen("too_large")
        planner.edit(NOTES_TASK, "priority" to "high")

        replay()

        assertNotNull(device.conflicts.find(id))
        assertEquals("Refused", planner.value(NOTES_TASK, "title"))
        assertEquals(2, device.pendingTransactions().size)
        assertEquals(FreezeOutcome.Nothing, device.builder.freezeNext(BatchLimits()))
    }

    @Test
    fun aParkedChangeOfAMissingRowBecomesItsDeletedEntry() = databases.reset {
        planner.edit(NOTES_TASK, "title" to "Refused")
        device.freeze(BatchLimits(maxChanges = 1))
        device.builder.parkFrozen("too_large")
        forget(NOTES_TASK)
        replay()
        assertEquals(ConflictKind.DELETED to NOTES_TASK, scene.entry().let { it.kind to it.key })
    }

    @Test
    fun aParkedDeleteOfAMissingRowIsClosed() = databases.reset {
        planner.delete(NOTES_TASK)
        device.freeze(BatchLimits(maxChanges = 1))
        device.builder.parkFrozen("too_large")
        forget(NOTES_TASK)
        replay()
        assertEquals(emptyList(), scene.entries())
        assertEquals(emptyList(), device.pendingTransactions())
    }

    // What the user sees around the rows.

    @Test
    fun anOpenQuestionShowsTheNewestValueOfTheAccount() = databases.reset {
        planner.edit(NOTES_TASK, "title" to "Mine")
        account.edit(NOTES_TASK, "title" to "Theirs")
        scene.push()
        assertEquals(json("Theirs"), scene.entry().server)
        account.edit(NOTES_TASK, "title" to "Newest")
        replay()
        assertEquals(json("Mine") to json("Newest"), scene.entry().let { it.local to it.server })
    }

    @Test
    fun remindersAreReportedOnlyWhenTheyChanged() = databases.reset {
        assertFalse(replay().remindersChanged)
        account.edit(NOTES_TASK, "reminder_at" to "2027-01-04T09:30")
        assertTrue(replay().remindersChanged)
        assertFalse(replay().remindersChanged)
        forget(NOTES_TASK)
        assertTrue(replay().remindersChanged)
    }

    @Test
    fun tablesOfThisDeviceStay() = databases.reset {
        database.exec("INSERT INTO app_preferences (`key`, value) VALUES ('show_completed', 'false')")
        database.exec("INSERT INTO checklist_trips (id, list_id, phase, started_at, updated_at) VALUES ('trip', '${ERRANDS.id}', 'packing', 1, 1)")
        replaceAccount(NOTES_TASK)
        replay()
        assertEquals(listOf(listOf<String?>("false")), database.rawRows("SELECT value FROM app_preferences WHERE `key` = 'show_completed'"))
        assertEquals(1, database.rawRows("SELECT * FROM checklist_trips").size)
    }
}
