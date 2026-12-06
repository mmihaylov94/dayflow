package app.dayflow.data

import app.dayflow.lists.ItemAdded
import app.dayflow.lists.ItemScheduled
import app.dayflow.lists.ListCreated
import app.dayflow.lists.ListId
import app.dayflow.lists.ListKind
import app.dayflow.lists.Trip
import app.dayflow.lists.TripAlreadyActive
import app.dayflow.lists.TripPhase
import app.dayflow.lists.TripUpdated
import app.dayflow.task.Category
import app.dayflow.testing.TestClock
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Lists, items and trips across closing and reopening the database file (AC-68, AC-76, AC-61, AC-59, AC-74): a trip
 * in the middle of shopping resumes exactly, and finishing it restores the reusable list.
 */
@RunWith(RobolectricTestRunner::class)
class ListPersistenceTest {

    private val harness = ListHarness()
    private val clock = harness.clock
    private val lists get() = harness.lists

    @AfterTest
    fun tearDown() {
        harness.close()
    }

    private fun Trip.row(title: String) = items.single { it.title == title }

    /** The AC-76 groceries list, started, with yogurt skipped, coffee added, shopping started and bread bought. */
    private suspend fun midShoppingTrip(): Pair<ListId, Trip> {
        val (list, _) = harness.listWith(ListKind.SHOPPING, "Bread", "Eggs", "Yogurt", name = "Usual groceries")
        val prepared = harness.startTrip(list.id)
        lists.setTripItemSkipped(prepared.row("Yogurt").id, true)
        val withCoffee = assertIs<TripUpdated>(lists.addTripExtra(prepared.id, "Coffee")).trip
        lists.setTripPhase(prepared.id, TripPhase.IN_PROGRESS)
        clock.advanceBy(7.minutes)
        lists.setTripItemBought(withCoffee.row("Bread").id, true)
        return list.id to checkNotNull(harness.trip(list.id))
    }

    // AC-68, AC-76: the trip

    @Test
    fun aTripInTheMiddleOfShoppingSurvivesClosingAndReopeningTheDatabase() = runTest {
        val (listId, before) = midShoppingTrip()
        assertEquals(TripPhase.IN_PROGRESS, before.phase)

        harness.reopen()

        val after = assertNotNull(harness.trip(listId))
        assertEquals(before, after, "same trip id, phase, rows, skips, extras and bought marks")
        assertEquals(TripPhase.IN_PROGRESS, after.phase)
        assertTrue(after.row("Bread").isBought)
        assertEquals(clock.now, after.row("Bread").boughtAt)
        assertTrue(after.row("Yogurt").skipped)
        assertFalse(after.row("Eggs").skipped || after.row("Eggs").isBought)
        assertTrue(after.row("Coffee").isExtra)
        assertEquals(listOf("Bread", "Eggs", "Yogurt", "Coffee"), after.items.map { it.title }, "row order is kept")
        assertEquals(listOf(TripPhase.IN_PROGRESS), harness.summaries().map { it.tripPhase })
    }

    @Test
    fun theTripSurvivesSeveralRestartsAndKeepsAcceptingChanges() = runTest {
        val (listId, first) = midShoppingTrip()

        repeat(3) { harness.reopen() }
        val eggs = assertNotNull(harness.trip(listId)).row("Eggs")
        lists.setTripItemBought(eggs.id, true)
        harness.reopen()
        lists.setTripPhase(first.id, TripPhase.PREPARING)
        harness.reopen()

        val after = assertNotNull(harness.trip(listId))
        assertEquals(first.id, after.id)
        assertEquals(TripPhase.PREPARING, after.phase)
        assertEquals(listOf(true, true, false, false), after.items.map { it.isBought }, "bread and eggs bought; marks kept in preparation")
    }

    @Test
    fun reopeningTheListResumesTheSameTripInsteadOfStartingASecond() = runTest {
        val (listId, before) = midShoppingTrip()
        harness.reopen()

        val resumed = assertIs<TripAlreadyActive>(lists.startTrip(listId)).trip

        assertEquals(before, resumed)
        assertEquals(1, harness.database.count("checklist_trips"))
        assertEquals(4, harness.database.count("checklist_trip_items"))
    }

    @Test
    fun finishingAfterARestartRestoresTheListForTheNextTrip() = runTest {
        val (listId, before) = midShoppingTrip()
        harness.reopen()

        lists.finishTrip(before.id)
        harness.reopen()

        assertNull(harness.trip(listId))
        val second = harness.startTrip(listId)
        assertEquals(listOf("Bread", "Eggs", "Yogurt"), second.items.map { it.title }, "coffee is absent")
        assertTrue(second.items.none { it.skipped || it.isBought || it.isExtra }, "bread, eggs and yogurt are available and unchecked")
        assertNotEquals(before.id, second.id)
        assertEquals(0, harness.database.count("tasks"), "no grocery tasks appeared in the planner")
        assertEquals(listOf("Bread", "Eggs", "Yogurt"), harness.titles(listId))
    }

    @Test
    fun aCommittedTripIsDurableWithoutAnyCleanShutdown() = runTest {
        val (listId, before) = midShoppingTrip()

        // A second connection to the same file, with the first never closed: what a process kill leaves behind.
        val survivor = harness.openSecondRepository()

        val after = awaitMatching(survivor.observeList(listId)) { true }?.trip
        assertEquals(before, after)
    }

    // AC-59, AC-61, AC-65: the rest of the lists survive too

    @Test
    fun listsItemsOrderAndCheckStateSurviveARestartAndADateChange() = runTest {
        val (ideas, ideaItems) = harness.listWith(ListKind.LIST, "Idea one", "Idea two", "Idea three", name = "Dayflow features")
        val (shop, _) = harness.listWith(ListKind.SHOPPING, "Bread", name = "Shop")
        val (pack, _) = harness.listWith(ListKind.CHECKLIST, "Passport", name = "Packing")
        lists.moveItem(ideaItems[2].id, 0)
        lists.setItemChecked(ideaItems[0].id, true)
        val before = listOf(ideas, shop, pack).map { harness.detail(it.id) }

        clock.advanceBy(90.days)
        harness.reopen()

        assertEquals(before, listOf(ideas, shop, pack).map { harness.detail(it.id) })
        assertEquals(listOf("Idea three", "Idea one", "Idea two"), harness.titles(ideas.id))
        assertEquals(listOf(false, true, false), harness.items(ideas.id).map { it.isChecked })
        assertEquals(listOf(ListKind.LIST, ListKind.SHOPPING, ListKind.CHECKLIST), harness.summaries().map { it.list.kind })
    }

    @Test
    fun aScheduledItemAndItsTaskSurviveARestartTogether() = runTest {
        val (list, items) = harness.listWith(ListKind.LIST, "Write roadmap", "Other idea", name = "Dayflow features")
        val scheduled = assertIs<ItemScheduled>(lists.scheduleItem(items[0].id, Category.WORK_TASKS, weekOf("2026-12-14")))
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

                val scheduled = assertIs<ItemScheduled>(storage.lists.scheduleItem(item.id, Category.WORK_TASKS, week))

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
