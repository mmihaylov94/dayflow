package app.dayflow.sync.push

import app.dayflow.data.GroupKind
import app.dayflow.data.TestDatabases
import app.dayflow.data.WriteIntent
import app.dayflow.data.WriteOrigin
import app.dayflow.sync.RowKey
import app.dayflow.sync.SyncEntity.CATEGORY
import app.dayflow.sync.SyncEntity.GOAL as GOAL_ENTITY
import app.dayflow.sync.SyncEntity.TASK
import app.dayflow.sync.SyncEntity.TASK_ITEM
import app.dayflow.sync.SyncEntity.TASK_SERIES
import app.dayflow.sync.conflict.ConflictKind
import app.dayflow.sync.conflict.IntendedChange
import app.dayflow.sync.rows.BUY
import app.dayflow.sync.rows.CHECKLIST_TASK
import app.dayflow.sync.rows.GOAL
import app.dayflow.sync.rows.NOTES_TASK
import app.dayflow.sync.rows.SERIES
import app.dayflow.sync.rows.SUBTASK
import app.dayflow.sync.rows.WORK
import app.dayflow.sync.rows.generatedKey
import app.dayflow.sync.rows.gone
import app.dayflow.sync.rows.json
import app.dayflow.sync.rows.key
import app.dayflow.sync.rows.live
import app.dayflow.sync.rows.values
import app.dayflow.sync.rules.number
import app.dayflow.sync.rules.text
import app.dayflow.sync.wire.ChangeResult
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What the answer to an all-or-nothing group does on the device. */
@RunWith(RobolectricTestRunner::class)
class GroupResultTest {
    private val databases = TestDatabases()
    private val task = key(TASK, 101)
    private val item = key(TASK_ITEM, 102)
    private val piece = key(TASK_SERIES, 105)
    private val garden = key(CATEGORY, 110)
    private val home = key(CATEGORY, 111)
    private val theirMorning = "2027-01-04T10:00:00.000Z"
    private val evening = 1_799_082_000_000L

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private suspend fun PushScene.assertQuiet() {
        assertEquals(emptyList(), entries())
        assertFalse(runtime.value.resync)
    }

    private suspend fun PushScene.deleteTask() = planner.write(intent = deleteGroup()) {
        delete(SUBTASK)
        delete(CHECKLIST_TASK)
    }

    @Test
    fun anAppliedGroupLeavesNothingToDo() = databases.push {
        deleteTask()
        push()
        assertEquals(emptyList(), device.pendingTransactions())
        assertNotNull(planner.tombstone(SUBTASK))
        assertConverged()
        assertQuiet()
    }

    /** M5: the other device's subtask is not deleted with the task. */
    @Test
    fun aDeleteThatMeetsAChangedChildBringsTheWholeTaskBack() = databases.push {
        val theirs = key(TASK_ITEM, 80)
        account.commit(live(theirs, 0, "title" to "Theirs", "task_id" to CHECKLIST_TASK.id, "sort_key" to "w"))
        deleteTask()
        push()
        assertEquals(listOf(ConflictKind.NOTICE, CHANGED, CHECKLIST_TASK), entry().let { listOf(it.kind, it.code, it.key) })
        assertEquals("Theirs", planner.value(theirs, "title"))
        assertNotNull(planner.row(SUBTASK))
        assertConverged()
        assertFalse(runtime.value.resync)
    }

    // Series.

    /** With the chain as the writer stores it when the group is declared. */
    private suspend fun PushScene.split() {
        val seen = values(SERIES.id to checkNotNull(planner.known(SERIES)))
        planner.write(intent = WriteIntent(GroupKind.SERIES, "split") { put(CHAIN, JsonObject(mapOf("id" to json(SERIES.id), "pieces" to seen))) }) {
            edit(SERIES, "until_date" to "2027-01-31")
            create(piece, "title" to "Mine", "chain_id" to SERIES.id, "anchor_date" to "2027-02-01", "start_date" to "2027-02-01", "generated_through" to "2027-02-01")
        }
    }

    /** M13. */
    @Test
    fun aChangedChainTakesTheServersAndKeepsTheIntent() = databases.push {
        account.edit(SERIES, "title" to "Theirs")
        split()
        push()
        assertEquals("Theirs" to null, planner.value(SERIES, "title") to planner.value(SERIES, "until_date"))
        assertNull(planner.row(piece))
        val entry = entry()
        assertEquals(ConflictKind.SERIES to "chain_changed", entry.kind to entry.code)
        assertEquals("split", IntendedChange.from(entry.intent)?.declared?.text("type"))
        assertEquals("Mine", entry.snapshot?.rows?.get(piece)?.text("title"))
        assertConverged()
        assertFalse(runtime.value.resync)
    }

    /** Whatever the user did later with the series that is gone goes into the same entry, never back to the outbox. */
    @Test
    fun laterChangesOfARefusedSeriesGoIntoItsEntry() = databases.push {
        account.edit(SERIES, "title" to "Theirs")
        split()
        val batch = device.freeze()
        planner.edit(piece, "title" to "Later")
        planner.create(task, "title" to "Added", "series_id" to piece.id, "occurrence_date" to "2027-02-01", "due_date" to "2027-02-01")
        planner.edit(NOTES_TASK, "title" to "Other")
        apply(batch, answer(batch))
        val rows = assertNotNull(entry().snapshot).rows
        assertEquals("Later" to "Added", rows[piece]?.text("title") to rows[task]?.text("title"))
        assertNull(planner.row(task))
        assertEquals(1, device.pendingTransactions().size, "the change of another task still goes")
        push()
        assertConverged()
        assertEquals(1, entries().size)
    }

    private suspend fun PushScene.advance() = planner.write(WriteOrigin.GENERATED) { edit(SERIES, "generated_through" to "2027-01-05") }

    private suspend fun PushScene.chainPiece() = checkNotNull(readJson(checkNotNull(device.database.pushResultDao().findWaitingIntents().single().intent)))
        .getValue(CHAIN).jsonObject.getValue("pieces").jsonObject.number(SERIES.id)

    /** C2: a group that waits has seen the device's own changes, whenever they were answered. */
    @Test
    fun aWaitingSeriesGroupFollowsTheOwnRevision() = databases.push {
        advance()
        val batch = device.freeze()
        split()
        apply(batch, answer(batch))
        assertEquals(2, chainPiece())
        pushAll()
        assertConverged()
        assertQuiet()
        assertEquals(json("2027-01-31"), onServer(SERIES, "until_date"))
    }

    @Test
    fun aWaitingSeriesGroupDoesNotFollowPastAForeignChange() = databases.push {
        account.edit(SERIES, "title" to "Theirs")
        advance()
        val batch = device.freeze()
        split()
        apply(batch, answer(batch))
        assertEquals(1, chainPiece())
        pushAll()
        assertEquals("chain_changed", entry().code)
        assertConverged()
    }

    /** M25 for an occurrence that was too large for a step of its own. */
    @Test
    fun aGeneratedGroupTheServerIsPastGoesSilently() = databases.push {
        val occurrence = generatedKey(TASK, 1)
        account.edit(SERIES, "generated_through" to "2027-01-10")
        planner.write(WriteOrigin.GENERATED, intent(GroupKind.EDIT)) {
            create(occurrence, "series_id" to SERIES.id, "occurrence_date" to "2027-01-05", "due_date" to "2027-01-05")
            edit(SERIES, "generated_through" to "2027-01-05")
        }
        push()
        assertNull(planner.row(occurrence))
        assertConverged()
        assertQuiet()
    }

    // Completion (M18).

    private suspend fun PushScene.completeAll() = planner.write(intent = intent(GroupKind.COMPLETION)) {
        edit(CHECKLIST_TASK, "completed_at" to evening)
        edit(SUBTASK, "checked_at" to evening, "checked_by_completion" to 1)
    }

    /** The answer to a group that changed nothing brings no row, so the server's times have to stay from the pull. */
    @Test
    fun aCompletionThatWaitsWhileTheOtherDevicesArrivesTakesItsTimes() = databases.push {
        completeAll()
        account.commit(
            live(CHECKLIST_TASK, 0, "completed_at" to theirMorning),
            live(SUBTASK, 0, "checked_at" to theirMorning, "checked_by_completion" to true),
        )
        pull()
        assertTrue(device.pendingTransactions().isNotEmpty(), "the completion still waits")
        push()
        assertConverged()
        assertQuiet()

        planner.write(intent = intent(GroupKind.COMPLETION)) {
            edit(CHECKLIST_TASK, "completed_at" to null, "reopened_at" to evening)
            edit(SUBTASK, "checked_at" to null, "checked_by_completion" to 0)
        }
        push()
        assertConverged()
        assertQuiet()
    }

    @Test
    fun aCompletionThatMeetsAReopenedTaskIsANotice() = databases.push {
        account.edit(CHECKLIST_TASK, "reopened_at" to theirMorning)
        completeAll()
        push()
        assertEquals(listOf(ConflictKind.NOTICE, COMPLETION_CHANGED, CHECKLIST_TASK), entry().let { listOf(it.kind, it.code, it.key) })
        assertEquals(null to null, planner.value(CHECKLIST_TASK, "completed_at") to planner.value(SUBTASK, "checked_at"))
        assertConverged()
    }

    @Test
    fun aCompletionThatMeetsARemovedSubtaskCanBeAppliedAgain() = databases.push {
        account.commit(gone(SUBTASK, 0))
        completeAll()
        push()
        assertEquals(ConflictKind.SERIES to CHECKLIST_TASK, entry().let { it.kind to it.key })
        assertNull(planner.value(CHECKLIST_TASK, "completed_at"))
        assertNull(planner.row(SUBTASK))
        assertConverged()
    }

    @Test
    fun aCompletionInFlightFollowedByADeleteOfTheTask() = databases.push {
        completeAll()
        val batch = device.freeze()
        deleteTask()
        apply(batch, answer(batch))
        assertNull(planner.row(CHECKLIST_TASK))
        push()
        assertTrue(isDeletedOnServer(CHECKLIST_TASK))
        assertConverged()
        assertQuiet()
    }

    @Test
    fun aRefusedCompletionFollowedByADeleteLeavesOnlyTheDeletesQuestion() = databases.push {
        account.edit(CHECKLIST_TASK, "reopened_at" to theirMorning)
        completeAll()
        val batch = device.freeze()
        deleteTask()
        apply(batch, answer(batch))
        assertEquals(emptyList(), entries())
        assertNull(planner.row(CHECKLIST_TASK))
        push()
        assertEquals(CHANGED, entry().code)
        assertConverged()
    }

    // Category deletes (M15, C10).

    private suspend fun PushScene.categories() {
        account.commit(live(garden, 0, "name" to "Garden", "name_key" to "garden", "sort_key" to "a"), live(home, 0, "name" to "Home", "name_key" to "home", "sort_key" to "b"))
        account.edit(NOTES_TASK, "category_id" to garden.id)
        pull()
    }

    private suspend fun PushScene.deleteGarden(detail: String) = planner.write(intent = intent(GroupKind.DELETE) { put(detail, json(home.id)) }) {
        edit(NOTES_TASK, "category_id" to home.id)
        delete(garden)
    }

    @Test
    fun theReplacementTheUserChoseIsNoNews() = databases.push {
        categories()
        // A task this device has not seen, which the server moves too.
        account.commit(live(task, 0, "category_id" to garden.id))
        deleteGarden("replacementId")
        push()
        assertEquals(emptyList(), entries())
        assertConverged()
        assertEquals(home.id, planner.value(task, "category_id"))
        assertQuiet()
    }

    @Test
    fun anotherReplacementIsNews() = databases.push {
        categories()
        account.commit(gone(home, 0, replacedBy = WORK.id))
        deleteGarden("replacementId")
        push()
        assertEquals(setOf("category_replaced" to json(WORK.id)), entries().map { it.code to it.server }.toSet())
        assertTrue(entries().all { it.kind == ConflictKind.NOTICE })
        assertEquals(WORK.id, planner.value(NOTES_TASK, "category_id"))
        val before = entries().size
        assertConverged()
        assertEquals(before, entries().size, "the pull of the own delete says nothing more")
    }

    /** The app chose it, for a category that looked unused. */
    @Test
    fun anAutomaticReplacementIsNews() = databases.push {
        categories()
        account.commit(live(task, 0, "category_id" to garden.id))
        deleteGarden("fallbackId")
        push()
        assertEquals(listOf("category_replaced" to task), entries().map { it.code to it.key })
    }

    // Goal deletes (M16).

    private suspend fun PushScene.deleteGoal(vararg linked: RowKey) = planner.write(intent = intent(GroupKind.DELETE)) {
        linked.forEach { edit(it, "goal_id" to null) }
        delete(GOAL)
    }

    /** The server names the links as rewritten, but this device removed them itself. */
    @Test
    fun theLinksOfAGoalDeletedHereAreNoNews() = databases.push {
        account.edit(NOTES_TASK, "goal_id" to GOAL.id)
        pull()
        // The second link was not sent yet.
        planner.edit(CHECKLIST_TASK, "goal_id" to GOAL.id)
        deleteGoal(NOTES_TASK, CHECKLIST_TASK)
        val batch = device.freeze()
        val answer = answer(batch)
        assertEquals(setOf(NOTES_TASK, CHECKLIST_TASK), answer.results.filterIsInstance<ChangeResult.Group>().flatMap { it.adjustments }.map { it.key }.toSet())
        apply(batch, answer)
        assertEquals(emptyList(), entries())
        assertConverged()
        listOf(NOTES_TASK, CHECKLIST_TASK).forEach { assertNull(planner.value(it, "goal_id")) }
        assertQuiet()
    }

    @Test
    fun aTaskNotSeenHereKeepsTheNoticeOfADeletedGoal() = databases.push {
        account.edit(NOTES_TASK, "goal_id" to GOAL.id)
        pull()
        account.commit(live(task, 0, "goal_id" to GOAL.id))
        deleteGoal(NOTES_TASK)
        push()
        assertEquals(listOf(ConflictKind.NOTICE, "goal_deleted", task), entry().let { listOf(it.kind, it.code, it.key) })
        assertConverged()
        assertNull(planner.value(task, "goal_id"))
    }

    /** The goal of the link was deleted elsewhere. That this device deletes another goal in the same batch changes nothing. */
    @Test
    fun aGoalDeletedElsewhereIsNews() = databases.push {
        val other = key(GOAL_ENTITY, 112)
        account.commit(live(other, 0, "name" to "Other"))
        account.edit(NOTES_TASK, "goal_id" to GOAL.id)
        pull()
        account.commit(gone(other, 0))
        planner.edit(CHECKLIST_TASK, "goal_id" to other.id)
        deleteGoal(NOTES_TASK)
        pushAll()
        assertEquals(listOf(ConflictKind.NOTICE, "goal_deleted", CHECKLIST_TASK), entry().let { listOf(it.kind, it.code, it.key) })
        assertConverged()
        assertNull(planner.value(CHECKLIST_TASK, "goal_id"))
    }

    // Links (M17).

    @Test
    fun aScheduledItemThatIsTakenLeavesATaskWithoutLink() = databases.push {
        account.edit(BUY, "linked_task_id" to NOTES_TASK.id)
        planner.write(intent = intent(GroupKind.SCHEDULE)) {
            create(task, "title" to "Buy")
            edit(BUY, "linked_task_id" to task.id)
        }
        push()
        assertEquals(listOf(ConflictKind.NOTICE, "link_taken", json(task.id), json(NOTES_TASK.id)), entry().let { listOf(it.kind, it.code, it.local, it.server) })
        assertNotNull(planner.row(task))
        assertEquals(NOTES_TASK.id, planner.value(BUY, "linked_task_id"))
        assertConverged()
    }

    /** The answer does not say where the source is now. */
    @Test
    fun aConversionWhoseSourceMovedNeedsAResynchronization() = databases.push {
        account.commit(gone(SUBTASK, 0))
        planner.write(intent = WriteIntent(GroupKind.CONVERT, "subtask_convert", sourceTaskId = CHECKLIST_TASK.id)) {
            create(task, "title" to "Step")
            delete(SUBTASK)
        }
        assertTrue(push().resyncRequested)
        assertEquals(emptyList(), entries())
        assertNotNull(planner.row(task))
        resynchronize()
        assertConverged()
    }

    // Groups refused for what they are.

    private suspend fun PushScene.addSubtask() = planner.write(intent = intent(GroupKind.CONTENT)) {
        edit(CHECKLIST_TASK, "title" to "Mine")
        create(item, "title" to "Added", "task_id" to CHECKLIST_TASK.id, "sort_key" to "w")
    }

    /** M4: one entry has the task as the user made it, with the subtask only this device had. */
    @Test
    fun aGroupOfADeletedTaskBecomesOneDeletedEntry() = databases.push {
        account.commit(gone(SUBTASK, 0), gone(CHECKLIST_TASK, 0))
        addSubtask()
        push()
        val entry = entry()
        assertEquals(ConflictKind.DELETED to CHECKLIST_TASK, entry.kind to entry.key)
        assertEquals("Mine" to "Added", entry.snapshot?.rows.let { it?.get(CHECKLIST_TASK)?.text("title") to it?.get(item)?.text("title") })
        assertNull(planner.row(item))
        assertConverged()
        assertEquals(1, entries().size)
    }

    /** M34. */
    @Test
    fun aGroupThatBreaksARuleKeepsTheWholeIntent() = databases.push {
        account.commit(gone(SUBTASK, 0), live(CHECKLIST_TASK, 0, "content_mode" to "notes"))
        addSubtask()
        push()
        val entry = entry()
        assertEquals(ConflictKind.INVARIANT, entry.kind)
        assertEquals(listOf(CHECKLIST_TASK, item), IntendedChange.from(entry.intent)?.ops?.map { it.key })
        assertEquals("Added", entry.snapshot?.rows?.get(item)?.text("title"))
        assertNull(planner.row(item))
        assertEquals("notes" to "Confirm", planner.value(CHECKLIST_TASK, "content_mode") to planner.value(CHECKLIST_TASK, "title"))
        assertConverged()
    }

    @Test
    fun anInvalidGroupIsKeptAsAnEntry() = databases.push {
        addSubtask()
        server.force = { values("code" to "invalid", "current" to JsonArray(emptyList())) }
        assertTrue(push().resyncRequested)
        assertRefusedWhole("invalid")
    }

    @Test
    fun aGroupWithAnUnknownCodeIsKeptAsAnEntry() = databases.push {
        addSubtask()
        server.force = { values("code" to "from_the_future", "current" to JsonArray(emptyList())) }
        assertTrue(push().resyncRequested)
        assertRefusedWhole("from_the_future")
    }

    private suspend fun PushScene.assertRefusedWhole(code: String) {
        val entry = entry()
        assertEquals(ConflictKind.INVALID to code, entry.kind to entry.code)
        assertEquals("Added", entry.snapshot?.rows?.get(item)?.text("title"))
        assertEquals(setOf(CHECKLIST_TASK, item), IntendedChange.from(entry.intent)?.ops?.map { it.key }?.toSet())
        assertEquals(emptyList(), device.pendingTransactions())
        assertTrue(runtime.value.resync)
        resynchronize()
        assertConverged()
        assertEquals("Confirm", planner.value(CHECKLIST_TASK, "title"))
    }

    /** C12: nothing about it is wrong but its size, so it stays and waits. */
    @Test
    fun aGroupThatIsTooLargeIsParked() = databases.push {
        addSubtask()
        server.force = { values("code" to "invalid", "current" to JsonArray(emptyList()), "errors" to JsonArray(listOf(values("field" to "changes", "code" to "too_large")))) }
        push()
        server.force = { null }
        assertEquals(ConflictKind.INVALID to UNSYNCABLE, entry().let { it.kind to it.code })
        assertEquals("Mine", planner.value(CHECKLIST_TASK, "title"))
        assertEquals(device.pendingTransactions().toSet(), IntendedChange.txSeqsOf(entry().intent))
        assertEquals(FreezeOutcome.Nothing, device.builder.freezeNext(BatchLimits()))
        push(FreezeMode.RETRY_PARKED)
        assertEquals(emptyList(), entries())
        assertConverged()
    }
}
