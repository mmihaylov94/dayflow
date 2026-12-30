package app.dayflow.sync.conflict

import app.dayflow.data.GroupKind
import app.dayflow.data.TestDatabases
import app.dayflow.data.WriteScope
import app.dayflow.data.outbox
import app.dayflow.sync.SyncEntity.CATEGORY
import app.dayflow.sync.SyncEntity.GOAL
import app.dayflow.sync.SyncEntity.LIST
import app.dayflow.sync.SyncEntity.LIST_ITEM
import app.dayflow.sync.SyncEntity.TASK
import app.dayflow.sync.SyncEntity.TASK_ITEM
import app.dayflow.sync.push.FreezeMode
import app.dayflow.sync.push.UNSYNCABLE
import app.dayflow.sync.push.deleteGroup
import app.dayflow.sync.push.intent
import app.dayflow.sync.rows.BUY
import app.dayflow.sync.rows.CHECKLIST_TASK
import app.dayflow.sync.rows.NOTES_TASK
import app.dayflow.sync.rows.SERIES
import app.dayflow.sync.rows.json
import app.dayflow.sync.rows.key
import app.dayflow.sync.rows.values
import app.dayflow.task.ChangeScope
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.TaskId
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonArray
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Discard of changes that wait in the outbox: they go with everything built on them, and the account's state comes back. */
@RunWith(RobolectricTestRunner::class)
class DiscardWaitingTest {
    private val databases = TestDatabases()
    private val list = key(LIST, 101)
    private val item = key(LIST_ITEM, 102)

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    /** The server refuses everything as too large, so it waits as one entry per change. */
    private suspend fun ResolverScene.park() {
        scene.server.force = {
            values("code" to "invalid", "current" to JsonArray(emptyList()), "errors" to JsonArray(listOf(values("field" to "changes", "code" to "too_large"))))
        }
        scene.push()
        scene.server.force = { null }
        assertEquals(ConflictKind.INVALID, entry().kind)
        assertTrue(IntendedChange.txSeqsOf(entry().intent).isNotEmpty())
    }

    private suspend fun ResolverScene.afterwards() {
        assertTrue(scene.runtime.value.resync)
        scene.resynchronize()
        assertSettles()
    }

    @Test
    fun aRefusedCreateGoesWithWhatIsUnderIt() = databases.resolving {
        planner.create(list, "name" to "New")
        park()
        planner.create(item, "list_id" to list.id, "title" to "Under it")
        planner.edit(item, "title" to "Later")
        planner.edit(list, "name" to "Newer")
        planner.edit(BUY, "title" to "Other")
        val id = entry().id
        assertEquals(1, resolver.alsoDiscarded(id))
        assertEquals(listOf(ConflictAction.DISCARD), details().actions)

        done(ConflictAction.DISCARD)
        assertEquals(listOf(null, null), listOf(planner.row(list), planner.row(item)))
        assertEquals(listOf(BUY.id), database.outbox().map { it.id })
        assertEquals(ResolveOutcome.Gone, resolver.resolve(id, ConflictAction.DISCARD))
        assertEquals(0, resolver.alsoDiscarded(id))
        afterwards()
        assertEquals(json("Other"), scene.onServer(BUY, "title"))
    }

    /** The entry of another waiting change has nothing left to decide once that change is gone. */
    @Test
    fun theEntryOfADependentGoesToo() = databases.resolving {
        planner.create(list, "name" to "New")
        park()
        planner.create(item, "list_id" to list.id, "title" to "Under it")
        val parked = scene.entry()
        val change = IntendedChange(null, emptyList(), txSeqs = device.pendingTransactions().takeLast(1).toSet())
        put(ConflictKind.INVALID, UNSYNCABLE, item, intent = change.toJson(), id = "dependent")
        assertEquals(ResolveOutcome.Done, resolver.resolve(parked.id, ConflictAction.DISCARD))
        assertEquals(emptyList(), scene.entries())
        assertEquals(listOf(null, null), listOf(planner.row(list), planner.row(item)))
        afterwards()
    }

    /** A task is more than its goal and its category: it stays without them. */
    @Test
    fun whatOnlyRefersToTheRowIsKept() = databases.resolving {
        val goal = key(GOAL, 103)
        val task = key(TASK, 104)
        planner.create(goal, "name" to "Read")
        park()
        planner.create(task, "title" to "Kept", "goal_id" to goal.id)
        planner.edit(NOTES_TASK, "goal_id" to goal.id)
        assertEquals(0, resolver.alsoDiscarded(entry().id))
        done(ConflictAction.DISCARD)
        assertNull(planner.row(goal))
        assertEquals(null to null, planner.value(task, "goal_id") to planner.value(NOTES_TASK, "goal_id"))
        afterwards()
        assertEquals(NONE, scene.onServer(task, "goal_id"))
    }

    @Test
    fun aTaskOfADiscardedCategoryMovesToTheFirst() = databases.resolving {
        val category = key(CATEGORY, 105)
        val task = key(TASK, 104)
        planner.create(category, "name" to "Garden", "sort_key" to "b")
        park()
        planner.create(task, "title" to "Kept", "category_id" to category.id)
        done(ConflictAction.DISCARD)
        assertEquals("work_tasks", planner.value(task, "category_id"))
        afterwards()
        assertEquals(json("work_tasks"), scene.onServer(task, "category_id"))
    }

    /** The later value stays the user's, and is now based on what the server has. */
    @Test
    fun aLaterChangeOfTheSameValueIsBasedOnTheServers() = databases.resolving {
        planner.write(intent = intent(GroupKind.EDIT)) {
            edit(CHECKLIST_TASK, "title" to "Refused")
            create(key(TASK_ITEM, 106), "task_id" to CHECKLIST_TASK.id, "title" to "Refused too", "sort_key" to "w")
        }
        park()
        assertEquals(UNSYNCABLE, entry().code)
        planner.edit(CHECKLIST_TASK, "title" to "Later")
        assertEquals(0, resolver.alsoDiscarded(entry().id))
        done(ConflictAction.DISCARD)
        assertEquals(listOf("update 2 title @1"), waiting())
        assertEquals(json("Confirm") to json("Later"), change(CHECKLIST_TASK, "title"))
        scene.server.force = { null }
        scene.pushAll()
        afterwards()
    }

    /** Until the account's state is back, the tasks of the discarded series read as one-off tasks. */
    @Test
    fun aDiscardedRepeatLeavesReadableTasks() = databases.resolving {
        val occurrence = occurrence("2027-01-06")
        scene.pull()
        tasks.editTask(TaskId(occurrence.id), draft(task(occurrence)).copy(title = "Mine", repeat = RepeatSchedule(RepeatRule.WEEKLY)), ChangeScope.THIS_AND_FOLLOWING, TODAY)
        park()
        done(ConflictAction.DISCARD)
        assertNull(assertNotNull(tasks.getTask(TaskId(occurrence.id))).occurrence)
        assertEquals(emptyList(), device.pendingTransactions())
        afterwards()
        assertEquals(SERIES.id, planner.value(occurrence, "series_id"))
        assertEquals("Repeat", planner.value(occurrence, "title"))
    }

    @Test
    fun aDiscardedDeleteBringsTheRowBack() = databases.resolving {
        planner.write(intent = deleteGroup()) { delete(NOTES_TASK) }
        park()
        done(ConflictAction.DISCARD)
        assertEquals(emptyList(), device.pendingTransactions())
        afterwards()
        assertEquals("Prepare", planner.value(NOTES_TASK, "title"))
    }

    /** The server may take what is on its way, so it cannot be taken back now. */
    @Test
    fun aChangeThatIsBeingSentIsNotDiscarded() = databases.resolving {
        planner.create(list, "name" to "New")
        park()
        val batch = device.freeze(mode = FreezeMode.RETRY_PARKED)
        val before = planner.everything()
        assertEquals(ResolveOutcome.Busy, choose(ConflictAction.DISCARD))
        assertEquals(before, planner.everything())
        scene.apply(batch, scene.answer(batch))
        assertEquals(emptyList(), scene.entries())
        assertSettles()
    }

    /** A change that was refused for good and is not waiting: only its entry is left. */
    @Test
    fun aRefusedChangeIsDropped() = databases.resolving {
        put(ConflictKind.INVALID, "invalid", NOTES_TASK, intent = IntendedChange(null, emptyList()).toJson())
        done(ConflictAction.DISCARD)
        assertEquals(emptyList(), waiting())
        assertSettles()
    }

    /** A failure in the middle leaves the entry and everything else. */
    @Test
    fun aFailureKeepsTheEntry() = databases.resolving {
        planner.create(list, "name" to "New")
        park()
        val before = planner.everything()
        val failing = object : ConflictStore by device.conflicts {
            override suspend fun close(scope: WriteScope, id: String) = error("The close fails")
        }
        val resolver = RoomConflictResolver(
            database, scene.epoch, PlannerRepositories(tasks, lists, categories, goals), planner.clock, { TODAY }, failing, scene.runtime,
        )
        assertFailsWith<IllegalStateException> { resolver.resolve(entry().id, ConflictAction.DISCARD) }
        assertEquals(before, planner.everything())
    }
}
