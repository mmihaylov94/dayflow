package app.dayflow.sync.conflict

import app.dayflow.data.TestDatabases
import app.dayflow.sync.RowKey
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.SyncEntity.LIST
import app.dayflow.sync.SyncEntity.LIST_ITEM
import app.dayflow.sync.SyncEntity.TASK
import app.dayflow.sync.SyncEntity.TASK_ITEM
import app.dayflow.sync.TombstoneReason
import app.dayflow.sync.bootstrap.slot
import app.dayflow.sync.rows.BUY
import app.dayflow.sync.rows.CHECKLIST_TASK
import app.dayflow.sync.rows.ERRANDS
import app.dayflow.sync.rows.NOTES_TASK
import app.dayflow.sync.rows.SERIES
import app.dayflow.sync.rows.SEND
import app.dayflow.sync.rows.SUBTASK
import app.dayflow.sync.rows.category
import app.dayflow.sync.rows.gone
import app.dayflow.sync.rows.json
import app.dayflow.sync.rows.key
import app.dayflow.sync.rows.live
import app.dayflow.sync.rows.values
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The choices about whole rows: Restore, Keep as a one-off task, and what to do with a copy. */
@RunWith(RobolectricTestRunner::class)
class RowChoicesTest {
    private val databases = TestDatabases()

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private suspend fun ResolverScene.deletedElsewhere(reason: TombstoneReason = TombstoneReason.DELETED) {
        account.commit(gone(SUBTASK, 0, reason = reason), gone(CHECKLIST_TASK, 0, reason = reason))
        planner.edit(CHECKLIST_TASK, "title" to "Mine")
        scene.push()
        scene.pull()
        assertEquals(ConflictKind.DELETED to CHECKLIST_TASK, entry().let { it.kind to it.key })
        assertNull(planner.row(CHECKLIST_TASK))
    }

    /** D-206: the server never takes a deleted ID again. */
    @Test
    fun aDeletedTaskComesBackWithNewIds() = databases.resolving {
        deletedElsewhere()
        assertEquals(listOf(ConflictAction.RESTORE, ConflictAction.DISCARD), details().actions)
        assertEquals(listOf("Mine", "Step"), details().mine.map { it.name })
        done(ConflictAction.RESTORE)
        val kinds = waiting()
        assertEquals(2, kinds.count { it.startsWith("create") })
        assertSettles()
        val task = onServer(TASK, "Mine").single().key
        assertNotEquals(CHECKLIST_TASK, task)
        assertEquals(json(task.id), onServer(TASK_ITEM, "Step").single().values["task_id"])
    }

    /** An account replace removes rows without deleting them for good. */
    @Test
    fun aReplacedTaskComesBackWithItsIds() = databases.resolving {
        deletedElsewhere(TombstoneReason.REPLACED)
        done(ConflictAction.RESTORE)
        assertEquals(listOf("create 2", "create 6"), waiting())
        assertSettles()
    }

    @Test
    fun discardLeavesTheTaskDeleted() = databases.resolving {
        deletedElsewhere()
        done(ConflictAction.DISCARD)
        assertEquals(emptyList(), waiting())
        assertSettles()
    }

    @Test
    fun aDeletedOccurrenceComesBackWithoutItsRepeat() = databases.resolving {
        val occurrence = occurrence("2027-01-06")
        account.commit(gone(occurrence, 0), *planner.itemsOf(occurrence))
        planner.edit(occurrence, "title" to "Mine")
        scene.push()
        scene.pull()
        assertEquals(listOf(ConflictAction.RESTORE_ONE_OFF, ConflictAction.DISCARD), details().actions)
        done(ConflictAction.RESTORE_ONE_OFF)
        assertSettles()
        val restored = onServer(TASK, "Mine").single().values
        assertEquals(listOf(NONE, NONE, json("2027-01-06")), listOf(restored["series_id"], restored["occurrence_date"], restored["due_date"]))
    }

    private suspend fun app.dayflow.sync.rows.RowWriterHarness.itemsOf(task: RowKey) =
        database.serverRowDao().findItemsOfTask(task.id).map { gone(RowKey(TASK_ITEM, it.id), 0) }.toTypedArray()

    /** The series does not come back, only the tasks the user had changed, each batch small enough to send. */
    @Test
    fun aDeletedSeriesGivesItsTasksBack() = databases.resolving(limit = 3) {
        val series = key(SyncEntity.TASK_SERIES, 60)
        val rows = LinkedHashMap(mapOf(series to live(series, 0).values))
        repeat(3) { n ->
            val task = key(TASK, 61 + n)
            rows[task] = live(task, 0, *slot("2027-01-0${n + 5}"), "title" to "Day $n", "series_id" to series.id).values
            rows[key(TASK_ITEM, 70 + n)] = live(key(TASK_ITEM, 70 + n), 0, "task_id" to task.id).values
        }
        put(ConflictKind.DELETED, "deleted", series, snapshot = RowSnapshot(series, rows), intent = values("reason" to "deleted", "oneOff" to true))
        done(ConflictAction.RESTORE_ONE_OFF)
        assertEquals(2, device.pendingTransactions().size)
        assertNull(planner.row(series))
        assertSettles()
        repeat(3) { n -> assertEquals(NONE, scene.onServer(key(TASK, 61 + n), "series_id")) }
    }

    /** As the pull handles them: the category's replacement, no goal, and no link to a missing task. */
    @Test
    fun linksToWhatIsGoneAreMended() = databases.resolving {
        account.commit(live(category("events"), 0, "name" to "Events", "sort_key" to "a"))
        account.commit(gone(category("fitness"), 0, replacedBy = "events"))
        scene.pull()
        val task = key(TASK, 61)
        val values = live(task, 0, "category_id" to "fitness", "goal_id" to key(SyncEntity.GOAL, 99).id, "title" to "Back").values
        put(ConflictKind.DELETED, "not_found", task, snapshot = RowSnapshot(task, mapOf(task to values)))
        done(ConflictAction.RESTORE)
        assertEquals("events" to null, planner.value(task, "category_id") to planner.value(task, "goal_id"))
        assertSettles()

        val list = key(LIST, 62)
        val item = key(LIST_ITEM, 63)
        val rows = mapOf(list to live(list, 0, "name" to "Trip").values, item to live(item, 0, "list_id" to list.id, "linked_task_id" to key(TASK, 98).id).values)
        put(ConflictKind.DELETED, "not_found", list, snapshot = RowSnapshot(list, rows))
        done(ConflictAction.RESTORE)
        assertEquals(list.id to null, planner.value(item, "list_id") to planner.value(item, "linked_task_id"))
        assertSettles()
    }

    @Test
    fun anItemOfAMissingListCannotComeBack() = databases.resolving {
        val item = key(LIST_ITEM, 63)
        put(ConflictKind.DELETED, "deleted", item, snapshot = RowSnapshot(item, mapOf(item to live(item, 0, "list_id" to key(LIST, 97).id).values)))
        assertEquals(listOf(ConflictAction.DISCARD), details().actions)
        assertEquals(ResolveOutcome.RowMissing, choose(ConflictAction.RESTORE))
        done(ConflictAction.DISCARD)
        assertEquals(emptyList(), waiting())
    }

    @Test
    fun anItemComesBackToItsList() = databases.resolving {
        account.commit(gone(BUY, 0))
        planner.edit(BUY, "title" to "Mine")
        scene.push()
        scene.pull()
        done(ConflictAction.RESTORE)
        assertSettles()
        assertEquals(json(ERRANDS.id), onServer(LIST_ITEM, "Mine").single().values["list_id"])
        assertEquals("Send", planner.value(SEND, "title"))
    }

    // A task after the end of its repeat

    private suspend fun ResolverScene.ended(): RowKey {
        account.edit(SERIES, "until_date" to "2027-01-04")
        tasks.prepareOccurrences(TODAY, LocalDate(2027, 1, 5))
        val occurrence = occurrenceOn("2027-01-05")
        planner.edit(occurrence, "title" to "Mine")
        scene.push()
        scene.pull()
        assertEquals(ConflictKind.ENDED to occurrence, entry().let { it.kind to it.key })
        return occurrence
    }

    @Test
    fun aTaskAfterTheEndIsKeptAsAOneOff() = databases.resolving {
        val task = ended()
        val repeat = details().other.single()
        assertEquals(ConflictItem.SERIES to ShownValue.Day(TODAY), repeat.item to repeat.values.single { it.column == "until_date" }.value)
        done(ConflictAction.KEEP_ONE_OFF)
        assertNull(planner.value(task, "series_id"))
        assertSettles()
        assertEquals(json("Mine") to NONE, scene.onServer(task, "title") to scene.onServer(task, "series_id"))
    }

    @Test
    fun aDiscardedTaskAfterTheEndGoesWithWhatWaited() = databases.resolving {
        val task = ended()
        planner.edit(BUY, "title" to "Other")
        done(ConflictAction.DISCARD)
        assertNull(planner.row(task))
        assertEquals(emptyList(), planner.pending(task))
        assertEquals(1, planner.pending(BUY).size)
        assertSettles()
    }

    @Test
    fun aMissingTaskAfterTheEndIsOnlyDiscarded() = databases.resolving {
        put(ConflictKind.ENDED, "series_ended", key(TASK, 77))
        assertEquals(listOf(ConflictAction.DISCARD), details().actions)
        assertEquals(ResolveOutcome.RowMissing, choose(ConflictAction.KEEP_ONE_OFF))
        done(ConflictAction.DISCARD)
    }

    // A copy

    private suspend fun ResolverScene.copy(): RowKey {
        account.commit(live(key(TASK, 90), 0, *slot("2027-01-05"), "title" to "Theirs"))
        tasks.prepareOccurrences(TODAY, LocalDate(2027, 1, 5))
        val own = occurrenceOn("2027-01-05")
        planner.edit(own, "title" to "Mine")
        scene.push()
        assertEquals(ConflictKind.COPY to own, entry().let { it.kind to it.key })
        return own
    }

    @Test
    fun aCopyIsKept() = databases.resolving {
        val own = copy()
        done(ConflictAction.KEEP_COPY)
        assertSettles()
        assertEquals(json("Mine"), scene.onServer(own, "title"))
    }

    @Test
    fun aCopyIsDeleted() = databases.resolving {
        val own = copy()
        done(ConflictAction.DELETE_COPY)
        assertNull(planner.row(own))
        assertSettles()
        assertTrue(onServer(TASK, "Mine").isEmpty())
        assertEquals(1, onServer(TASK, "Theirs").size)
    }

    @Test
    fun aMissingCopyIsDone() = databases.resolving {
        put(ConflictKind.COPY, "natural_key_conflict", key(TASK, 77))
        assertEquals(listOf(ConflictAction.DISCARD), details().actions)
        done(ConflictAction.DELETE_COPY)
        assertEquals(emptyList(), waiting())
        assertEquals("Prepare", planner.value(NOTES_TASK, "title"))
    }
}
