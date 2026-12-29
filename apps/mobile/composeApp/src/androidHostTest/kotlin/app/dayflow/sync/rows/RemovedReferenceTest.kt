package app.dayflow.sync.rows

import app.dayflow.data.CategorySeed
import app.dayflow.data.TestDatabases
import app.dayflow.data.rawRows
import app.dayflow.sync.SyncEntity.CATEGORY
import app.dayflow.sync.SyncEntity.TASK
import app.dayflow.sync.TombstoneReason
import app.dayflow.sync.conflict.ConflictKind
import app.dayflow.sync.rules.text
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Categories and goals that are removed while rows still name them (M15, M16). */
@RunWith(RobolectricTestRunner::class)
class RemovedReferenceTest {
    private val databases = TestDatabases()
    private val fitness = category("fitness")
    private val events = category("events")

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private fun device(block: suspend RowWriterHarness.() -> Unit) = runBlocking { RowWriterHarness.open(databases).block() }

    private suspend fun RowWriterHarness.categoriesInUse() =
        database.rawRows("SELECT category_id FROM tasks UNION SELECT category_id FROM task_series").map { it.single() }

    @Test
    fun rowsMoveToTheEndOfTheChainWithOneNotice() = device {
        val report = apply(gone(WORK, 5, replacedBy = fitness.id), gone(fitness, 6, replacedBy = events.id))

        assertEquals(1, report.newEntries)
        assertEquals(listOf<String?>(events.id), categoriesInUse())
        val notice = entries().single()
        assertEquals(ConflictKind.NOTICE to "category_replaced", notice.kind to notice.code)
        assertEquals(WORK, notice.key)
        assertEquals(json(events.id), notice.server)
        assertEquals(values("count" to 3), notice.intent, "two tasks and a series")
        assertEquals("Работа", notice.snapshot?.rows?.get(WORK)?.text("name"))
        assertEquals(emptyList(), pending(NOTES_TASK), "the server moved them as well")
        assertExports()
    }

    @Test
    fun aChainThatEndsAtNothingEndsAtTheFirstCategory() = device {
        apply(gone(WORK, 5, reason = TombstoneReason.REPLACED))
        val first = database.rawRows("SELECT id FROM categories ORDER BY sort_key, id LIMIT 1").single()
        assertEquals(listOf(first.single()), categoriesInUse())
        assertExports()
    }

    @Test
    fun aRowThatArrivesLaterMovesWithoutANotice() = device {
        apply(gone(WORK, 5, replacedBy = fitness.id))
        val before = entries()
        assertEquals(0, apply(live(key(TASK, 90), 6)).newEntries)
        assertEquals(fitness.id, value(key(TASK, 90), "category_id"))
        assertEquals(before, entries())
    }

    @Test
    fun aReplacementThatHasNotArrivedIsWaitedFor() = device {
        val row = gone(WORK, 5, replacedBy = key(CATEGORY, 91).id)
        assertEquals(setOf(WORK), apply(row, mayDefer = true).held)
        assertEquals(listOf<String?>(WORK.id), categoriesInUse())

        apply(row, live(key(CATEGORY, 91), 6, "name" to "Garden"))
        assertEquals(listOf<String?>(key(CATEGORY, 91).id), categoriesInUse())
        assertNull(row(WORK))
    }

    /** The server answers the user's own choice of a removed category, so nothing is announced here. */
    @Test
    fun aPendingChoiceOfARemovedCategoryShowsWhereItWillGo() = device {
        edit(NOTES_TASK, "category_id" to fitness.id)
        assertEquals(0, apply(gone(fitness, 5, replacedBy = events.id)).newEntries)
        assertEquals(events.id, value(NOTES_TASK, "category_id"))
        assertEquals(fitness.id, pending(NOTES_TASK).single().to)
    }

    @Test
    fun aRenameLosesToTheDeleteAndCanBeCreatedAgain() = device {
        edit(WORK, "name" to "Mine")
        apply(gone(WORK, 5, replacedBy = fitness.id))
        val notices = entries().associateBy { it.code }
        assertEquals(setOf<String?>("category_deleted", "category_replaced"), notices.keys)
        assertEquals("Mine", notices.getValue("category_deleted").snapshot?.rows?.get(WORK)?.text("name"))
        assertEquals(emptyList(), pending(WORK))
    }

    @Test
    fun theLastCategoryIsNeverRemoved() = device {
        val all = CategorySeed.defaults.map { (id) -> category(id) }
        val report = apply(all.map { gone(it, 5) })
        assertEquals(all.toSet(), report.held)
        assertEquals(all.toSet(), report.unresolved)
        all.forEach { assertNotNull(row(it)) }
    }

    @Test
    fun aRemovedGoalLeavesItsTasksUnlinked() = device {
        apply(live(NOTES_TASK, 5, "goal_id" to GOAL.id))
        edit(CHECKLIST_TASK, "goal_id" to GOAL.id)
        assertEquals(0, apply(gone(GOAL, 6)).newEntries)
        assertNull(value(NOTES_TASK, "goal_id"))
        assertNull(value(CHECKLIST_TASK, "goal_id"))
        assertExports()
    }
}
