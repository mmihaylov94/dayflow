package app.dayflow.data

import app.dayflow.testing.TestCategories
import app.dayflow.lists.ItemAdded
import app.dayflow.lists.ItemScheduled
import app.dayflow.lists.ListCreated
import app.dayflow.lists.ListKind
import app.dayflow.task.Category
import app.dayflow.testing.TestClock
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Lists and items across closing and reopening the database file (AC-61, AC-59, AC-74). */
@RunWith(RobolectricTestRunner::class)
class ListPersistenceTest {

    private val harness = ListHarness()
    private val clock = harness.clock
    private val lists get() = harness.lists

    @AfterTest
    fun tearDown() {
        harness.close()
    }

    // AC-59, AC-61, AC-65: the rest of the lists survive too

    @Test
    fun listsItemsOrderAndCheckStateSurviveARestartAndADateChange() = runTest {
        val (ideas, ideaItems) = harness.listWith(ListKind.LIST, "Idea one", "Idea two", "Idea three", name = "Dayflow features")
        val (shop, _) = harness.listWith(ListKind.CHECKLIST, "Bread", name = "Shop")
        val (pack, _) = harness.listWith(ListKind.CHECKLIST, "Passport", name = "Packing")
        lists.moveItem(ideaItems[2].id, 0)
        lists.setItemChecked(ideaItems[0].id, true)
        val before = listOf(ideas, shop, pack).map { harness.detail(it.id) }

        clock.advanceBy(90.days)
        harness.reopen()

        assertEquals(before, listOf(ideas, shop, pack).map { harness.detail(it.id) })
        assertEquals(listOf("Idea three", "Idea one", "Idea two"), harness.titles(ideas.id))
        assertEquals(listOf(false, true, false), harness.items(ideas.id).map { it.isChecked })
        assertEquals(listOf(ListKind.LIST, ListKind.CHECKLIST, ListKind.CHECKLIST), harness.summaries().map { it.list.kind })
    }

    @Test
    fun aScheduledItemAndItsTaskSurviveARestartTogether() = runTest {
        val (list, items) = harness.listWith(ListKind.LIST, "Write roadmap", "Other idea", name = "Dayflow features")
        val scheduled = assertIs<ItemScheduled>(lists.scheduleItem(items[0].id, TestCategories.WORK_TASKS.id, weekOf("2026-12-14")))
        harness.tasks.completeTask(scheduled.task.id)
        val before = harness.items(list.id)

        harness.reopen()

        assertEquals(before, harness.items(list.id))
        assertTrue(harness.items(list.id)[0].isChecked)
        assertEquals(1, harness.database.count("tasks"))
        assertEquals(scheduled.task.title, harness.tasks.getTask(scheduled.task.id)?.title)
    }

    @Test
    fun storedListsDoNotDependOnTheDefaultTimeZone() = runTest {
        val originalDefault = java.util.TimeZone.getDefault()
        try {
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Pacific/Kiritimati"))
            val (list, items) = harness.listWith(ListKind.LIST, "Idea", name = "Ideas")
            lists.setItemChecked(items.single().id, true)
            val before = harness.detail(list.id)
            harness.reopen()

            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Pacific/Pago_Pago"))

            assertEquals(before, harness.detail(list.id))
        } finally {
            java.util.TimeZone.setDefault(originalDefault)
        }
    }

    // AC-74: local storage in the app-private database file shared with the tasks

    @Test
    fun theAppStorageSharesOneAppPrivateDatabaseBetweenTasksAndLists() = runTest {
        val context = harness.databases.context
        harness.databases.track(DAYFLOW_DATABASE_NAME)
        val appClock = TestClock(Instant.parse("2026-12-07T09:00:00Z"))
        val storage = createDayflowStorage(context, appClock)
        val week = weekOf("2026-12-14")
        // Both subscriptions are live before any write: a second database instance would never invalidate them.
        val weekRecorder = FlowRecorder(this, storage.tasks.observeWeek(week))
        try {
            val created = assertIs<ListCreated>(storage.lists.createList("Dayflow features", ListKind.LIST)).list
            val item = assertIs<ItemAdded>(storage.lists.addItem(created.id, "Write roadmap")).item
            val listRecorder = FlowRecorder(this, storage.lists.observeList(created.id))
            try {
                assertEquals(false, listRecorder.awaitMatching { true }?.items?.single()?.isChecked, "the live list starts unchecked")

                val scheduled = assertIs<ItemScheduled>(storage.lists.scheduleItem(item.id, TestCategories.WORK_TASKS.id, week))

                val liveWeek = weekRecorder.awaitMatching { tasks -> tasks.any { it.id == scheduled.task.id } }
                assertEquals(listOf(scheduled.task), liveWeek, "the task repository's live week shows what the list repository wrote")
                assertEquals(scheduled.task, storage.tasks.getTask(scheduled.task.id))

                storage.tasks.completeTask(scheduled.task.id)

                val liveList = listRecorder.awaitMatching { it?.items?.firstOrNull()?.isChecked == true }
                assertTrue(liveList?.items?.single()?.isChecked == true, "the list repository's live list shows what the task repository wrote")
            } finally {
                listRecorder.cancel()
            }
            val file = context.getDatabasePath(DAYFLOW_DATABASE_NAME)
            assertTrue(file.exists(), "expected the database at $file")
            assertTrue(file.canonicalFile.toPath().startsWith(context.dataDir.canonicalFile.toPath()), "$file is app-private")
        } finally {
            weekRecorder.cancel()
            storage.tasks.close()
        }
    }
}
