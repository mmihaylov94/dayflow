package app.dayflow.sync.bootstrap

import app.dayflow.data.TestDatabases
import app.dayflow.data.assertCaptureConsistent
import app.dayflow.data.rawRows
import app.dayflow.sync.ServerRow
import app.dayflow.sync.SyncEntity.CATEGORY
import app.dayflow.sync.SyncEntity.TASK
import app.dayflow.sync.SyncEntity.TASK_ITEM
import app.dayflow.sync.pull.PlannerServer
import app.dayflow.sync.push.sent
import app.dayflow.sync.rows.NOTES_TASK
import app.dayflow.sync.rows.category
import app.dayflow.sync.rows.json
import app.dayflow.sync.rows.live
import app.dayflow.sync.rules.text
import app.dayflow.sync.wire.SyncReply
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A new installation takes over an account: an empty one gets the default categories, any other one replaces them. */
@RunWith(RobolectricTestRunner::class)
class FirstBootstrapTest {
    private val databases = TestDatabases()

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private fun empty(block: suspend BootstrapScene.() -> Unit) = runBlocking { BootstrapScene.fresh(databases, PlannerServer(emptyMap())).block() }

    private fun populated(block: suspend BootstrapScene.() -> Unit) = runBlocking { BootstrapScene.fresh(databases, PlannerServer()).block() }

    private suspend fun BootstrapScene.categories() = database.rawRows("SELECT id FROM categories ORDER BY sort_key").map { it.single() }

    // An account with data.

    @Test
    fun anAccountWithDataReplacesTheDefaults() = populated {
        assertEquals("migrating", bindingState())
        replay(BootstrapReason.FIRST)
        assertEquals("bound", bindingState())
        assertEquals(listOf<String?>("work_tasks"), categories(), "the ones deleted there do not return")
        assertEquals("Работа", planner.value(category("work_tasks"), "name"))
        assertEquals(1L to 1L, position())
        assertEquals(emptyList(), device.pendingTransactions())
        assertEquals(emptyList(), scene.entries())
        assertSettles()
    }

    @Test
    fun aTaskWrittenDuringTheDownloadIsKept() = populated {
        val task = newKey(TASK, 1)
        api.onSnapshot = { request ->
            if (request.after != null && planner.row(task) == null) planner.create(task, "category_id" to "fitness", "title" to "Mine")
            null
        }
        replay(BootstrapReason.FIRST)
        assertEquals("Mine" to "work_tasks", planner.value(task, "title") to planner.value(task, "category_id"))
        assertSettles()
        assertEquals(json("Mine"), scene.onServer(task, "title"))
    }

    // An empty account.

    @Test
    fun anEmptyAccountGetsTheDefaults() = empty {
        replay(BootstrapReason.FIRST)
        assertEquals("bound", bindingState())
        assertEquals(0L to 1L, position())
        assertEquals(DEFAULTS.map { it.id }, categories())
        val entries = DEFAULTS.map { planner.pending(it).single() }
        assertEquals(List(6) { "create" to "seed" }, entries.map { it.kind to it.origin })
        assertEquals("Fitness", baseOf(category("fitness"))?.text("name"))

        val batch = device.freeze()
        assertEquals(6, batch.sent.size)
        assertEquals(batch.sent.map { it["base"] }, batch.sent.map { it["values"] }, "nothing was changed")
        assertSettles()
        assertEquals(6, account.rows.size)
    }

    @Test
    fun changesToTheDefaultsAreFoldedIntoTheirCreates() = empty {
        planner.edit(category("fitness"), "name" to "Sport", "color" to "teal")
        planner.write {
            edit(category("random"), "sort_key" to "0V")
            edit(category("events"), "sort_key" to "0W")
        }
        replay(BootstrapReason.FIRST)
        assertEquals(6, device.database.rawRows("SELECT * FROM sync_outbox").size, "one create each and nothing else")
        assertEquals("Fitness", baseOf(category("fitness"))?.text("name"))
        assertSettles()
        assertEquals(json("Sport"), scene.onServer(category("fitness"), "name"))
        assertEquals(json("0V"), scene.onServer(category("random"), "sort_key"))
    }

    /** The server applies a batch in order, so what names a category comes after its create. */
    @Test
    fun theDefaultsGoBeforeTheTasksThatWait() = empty {
        val task = newKey(TASK, 1)
        val step = newKey(TASK_ITEM, 2)
        planner.write {
            create(task, "category_id" to "shopping", "content_mode" to "checklist")
            create(step, "task_id" to task.id, "title" to "Mine")
        }
        planner.edit(step, "title" to "Mine too")
        planner.create(newKey(CATEGORY, 3), "name" to "Own", "sort_key" to "zz")
        replay(BootstrapReason.FIRST)
        assertEquals(DEFAULTS.map { it.id }, device.freeze().sent.take(6).map { it.text("id") })
        assertSettles()
        assertEquals(json("Mine too"), scene.onServer(step, "title"))
        assertEquals(json("shopping"), scene.onServer(task, "category_id"))
        planner.edit(task, "title" to "Afterwards")
        assertSettles()
    }

    @Test
    fun aDefaultDeletedBeforehandIsNotCreated() = empty {
        planner.delete(category("random"))
        replay(BootstrapReason.FIRST)
        assertEquals(DEFAULTS.map { it.id } - "random", categories())
        scene.pushAll()
        assertNull(account.rows[category("random")] as? ServerRow.Live)
        assertEquals(5, categories().size)
    }

    @Test
    fun theDefaultsAreEnqueuedOnce() = empty {
        replay(BootstrapReason.FIRST)
        // The answer to the bootstrap's own commit was lost with the process; the binding says that it is done.
        assertFailsWith<IllegalStateException> { bootstrap(BootstrapReason.FIRST) }
        database.assertCaptureConsistent()
        assertEquals(6, creates())
        replay(BootstrapReason.RESET)
        assertEquals(6, creates())
        assertSettles()
    }

    private suspend fun BootstrapScene.creates() = database.rawRows("SELECT seq FROM sync_outbox WHERE kind = 'create'").size

    // Two new devices.

    @Test
    fun ofTwoNewDevicesTheOneThatChangedSomethingPrevails() = runBlocking {
        val account = PlannerServer(emptyMap())
        val first = BootstrapScene.fresh(databases, account)
        val second = BootstrapScene.fresh(databases, account)
        second.planner.edit(category("fitness"), "name" to "Sport")
        first.replay(BootstrapReason.FIRST)
        second.replay(BootstrapReason.FIRST)

        first.scene.pushAll()
        second.scene.pushAll()

        listOf(first, second).forEach { it.assertSettles() }
        assertEquals(listOf("Sport", "Sport"), listOf(first, second).map { it.planner.value(category("fitness"), "name") })
        assertEquals(emptyList(), first.scene.entries() + second.scene.entries())
        assertEquals(6, account.rows.size)
    }

    /** The account got its data between this device's bootstrap and its first push. */
    @Test
    fun aResetTakesBackUnsentDefaultsThatTheAccountDoesNotHave() = empty {
        planner.create(newKey(TASK, 1), "category_id" to "events")
        planner.edit(category("shopping"), "name" to "Groceries")
        replay(BootstrapReason.FIRST)
        commit(seeded("work_tasks", 0, "name" to "Work"), live(NOTES_TASK, 0))

        replay(BootstrapReason.RESET)

        assertEquals(setOf<String?>("work_tasks", "events", "shopping"), categories().toSet(), "the one a task needs and the changed one stay")
        assertEquals("Work", planner.value(category("work_tasks"), "name"))
        assertSettles()
        assertEquals(3, account.rows.keys.count { it.entity == CATEGORY })
    }

    @Test
    fun aFailedDownloadChangesNothing() = empty {
        api.onSnapshot = { SyncReply.NoAnswer }
        val before = planner.everything()
        assertIs<BootstrapOutcome.Failed>(bootstrap(BootstrapReason.FIRST))
        assertEquals(before, planner.everything())
        assertEquals("migrating", bindingState())
    }
}
