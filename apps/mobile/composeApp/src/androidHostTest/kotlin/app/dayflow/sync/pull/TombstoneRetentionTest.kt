package app.dayflow.sync.pull

import app.dayflow.data.TestDatabases
import app.dayflow.data.exec
import app.dayflow.data.rawRows
import app.dayflow.sync.RowKey
import app.dayflow.sync.SyncEntity.CATEGORY
import app.dayflow.sync.SyncEntity.GOAL
import app.dayflow.sync.SyncEntity.TASK
import app.dayflow.sync.TombstoneReason
import app.dayflow.sync.conflict.ConflictKind
import app.dayflow.sync.rows.CHECKLIST_TASK
import app.dayflow.sync.rows.NOTES_TASK
import app.dayflow.sync.rows.category
import app.dayflow.sync.rows.gone
import app.dayflow.sync.rows.key
import app.dayflow.sync.rows.live
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** How long this device keeps the tombstones it pulled (docs/SYNC_PROTOCOL.md section 9). */
@RunWith(RobolectricTestRunner::class)
class TombstoneRetentionTest {
    private val databases = TestDatabases()

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private suspend fun PullScene.tombstones() = device.database.rawRows("SELECT id FROM sync_tombstones").map { it.single() }.toSet()

    /** A pull [keys] do not come with, after the last of them has reached its age. */
    private suspend fun PullScene.pullAfterTheirTime() {
        device.clock.advanceBy(TOMBSTONE_RETENTION + 1.milliseconds)
        server.commit()
        device.pull()
    }

    private fun ids(vararg keys: RowKey) = keys.map { it.id }.toSet()

    @Test
    fun aTombstoneGoesWithTheFirstPullAfterItsTime() = databases.scene {
        server.commit(gone(NOTES_TASK, 0))
        device.pull()
        device.clock.advanceBy(TOMBSTONE_RETENTION - 1.days)
        server.commit(gone(CHECKLIST_TASK, 0))
        device.pull()
        assertEquals(true, ids(NOTES_TASK, CHECKLIST_TASK).all { it in tombstones() })

        device.clock.advanceBy(1.days)
        device.pull()
        assertEquals(true, NOTES_TASK.id in tombstones(), "exactly at its time it is still there")
        device.clock.advanceBy(1.milliseconds)
        assertEquals(true, NOTES_TASK.id in tombstones(), "only a pull removes it")
        device.pull()
        assertEquals(false, NOTES_TASK.id in tombstones())
        assertEquals(true, CHECKLIST_TASK.id in tombstones())
    }

    @Test
    fun allStayWhileAChangeWaits() = databases.scene {
        val garden = key(CATEGORY, 50)
        server.commit(live(garden, 0, "name" to "Garden"))
        server.commit(gone(garden, 0, replacedBy = "work_tasks"))
        device.pull()
        planner.edit(NOTES_TASK, "title" to "Mine")
        pullAfterTheirTime()
        assertEquals(ids(garden), tombstones())

        planner.acknowledge(NOTES_TASK)
        device.pull()
        assertEquals(emptySet(), tombstones())
    }

    /** The task names a category that never comes; the goal's tombstone says how its other reference ends. */
    @Test
    fun allStayWhileARowIsHeld() = databases.scene {
        val goal = key(GOAL, 51)
        server.commit(gone(goal, 0))
        device.pull()
        val lost = key(CATEGORY, 52)
        server.edit(NOTES_TASK, "category_id" to lost.id, "goal_id" to goal.id)
        pullAfterTheirTime()
        assertEquals(setOf(NOTES_TASK), device.staged().keys)
        assertEquals(ids(goal), tombstones())

        server.commit(live(lost, 0, "name" to "Late"))
        device.pull()
        assertEquals(emptyMap(), device.staged())
        assertEquals(emptySet(), tombstones())
    }

    @Test
    fun oneThatAnOpenEntryNamesStaysUntilItIsClosed() = databases.scene {
        planner.edit(NOTES_TASK, "title" to "Mine")
        val other = key(TASK, 53)
        server.commit(gone(NOTES_TASK, 0), gone(other, 0))
        device.pull()
        assertEquals(listOf(ConflictKind.DELETED), planner.entries().map { it.kind })
        pullAfterTheirTime()
        assertEquals(ids(NOTES_TASK), tombstones())

        device.database.exec("DELETE FROM sync_conflicts")
        device.pull()
        assertEquals(emptySet(), tombstones())
    }

    /** Named inside an entry about another row: in its values, its rows or what the user had asked for. */
    @Test
    fun aMentionInAnyPartOfAnEntryCounts() = databases.scene {
        val named = key(TASK, 54)
        val other = key(TASK, 55)
        server.commit(gone(named, 0), gone(other, 0))
        device.pull()
        device.clock.advanceBy(TOMBSTONE_RETENTION + 1.milliseconds)
        for (column in listOf("local_value", "server_value", "snapshot", "intent")) {
            device.database.exec("DELETE FROM sync_conflicts")
            device.database.exec(
                "INSERT INTO sync_conflicts (id, kind, entity, entity_id, created_at, $column) " +
                    "VALUES ('entry', 'notice', 'task', '${NOTES_TASK.id}', 1, '{\"task_id\":\"${named.id}\"}')",
            )
            device.pull()
            assertEquals(ids(named), tombstones(), column)
        }
    }

    /** A replacement that is still named must be known to be gone, or a row moved to it would wait for it. */
    @Test
    fun aReplacementStaysAsLongAsWhatItReplaces() = databases.scene {
        val (first, second) = listOf(key(CATEGORY, 56), key(CATEGORY, 57))
        server.commit(live(first, 0, "name" to "First"), live(second, 0, "name" to "Second"))
        server.commit(gone(second, 0, replacedBy = "work_tasks"))
        device.pull()
        device.clock.advanceBy(1.days)
        server.commit(gone(first, 0, replacedBy = second.id))
        device.pull()

        device.clock.advanceBy(TOMBSTONE_RETENTION)
        device.pull()
        assertEquals(ids(first, second), tombstones(), "the first is not old enough, and it names the second")
        device.clock.advanceBy(1.milliseconds)
        device.pull()
        assertEquals(ids(second), tombstones())
        device.pull()
        assertEquals(emptySet(), tombstones())
    }

    /** An account replace leaves tombstones too, which are of the same age. */
    @Test
    fun aReplacedRowIsForgottenTheSameWay() = databases.scene {
        server.commit(gone(category("random"), 0, replacedBy = "work_tasks", reason = TombstoneReason.REPLACED))
        device.pull()
        assertEquals(setOf<String?>("random"), tombstones())
        pullAfterTheirTime()
        assertEquals(emptySet(), tombstones())
    }
}
