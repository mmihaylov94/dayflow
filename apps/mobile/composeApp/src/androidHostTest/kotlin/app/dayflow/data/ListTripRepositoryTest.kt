package app.dayflow.data

import app.dayflow.lists.ItemAdded
import app.dayflow.lists.ItemDeleted
import app.dayflow.lists.ItemNotFound
import app.dayflow.lists.ItemUpdated
import app.dayflow.lists.ItemsImported
import app.dayflow.lists.ListId
import app.dayflow.lists.ListItemId
import app.dayflow.lists.ListKind
import app.dayflow.lists.ListNotFound
import app.dayflow.lists.ListTextError
import app.dayflow.lists.ListTextRejected
import app.dayflow.lists.ListUpdated
import app.dayflow.lists.Trip
import app.dayflow.lists.TripAlreadyActive
import app.dayflow.lists.TripFinished
import app.dayflow.lists.TripId
import app.dayflow.lists.TripItem
import app.dayflow.lists.TripItemId
import app.dayflow.lists.TripItemNotFound
import app.dayflow.lists.TripNotFound
import app.dayflow.lists.TripPhase
import app.dayflow.lists.TripStarted
import app.dayflow.lists.TripUnchanged
import app.dayflow.lists.TripUpdated
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Trips on Shopping lists and Checklists (AC-66 to AC-70, AC-72's data side): the preselected snapshot, skip, extras,
 * phases, bought marks, finishing, the trip lock and the rule that a row is never both skipped and bought.
 */
@RunWith(RobolectricTestRunner::class)
class ListTripRepositoryTest {

    private val harness = ListHarness()
    private val clock = harness.clock
    private val lists get() = harness.lists

    @AfterTest
    fun tearDown() {
        harness.close()
    }

    private fun Trip.titles() = items.map { it.title }

    private fun Trip.row(title: String): TripItem = items.single { it.title == title }

    private suspend fun groceries(kind: ListKind = ListKind.SHOPPING) = harness.listWith(kind, "Bread", "Eggs", "Yogurt")

    private suspend fun skip(trip: Trip, title: String, skipped: Boolean = true): Trip =
        assertIs<TripUpdated>(lists.setTripItemSkipped(trip.row(title).id, skipped)).trip

    private suspend fun buy(trip: Trip, title: String, bought: Boolean = true): Trip =
        assertIs<TripUpdated>(lists.setTripItemBought(trip.row(title).id, bought)).trip

    // AC-66: starting a trip

    @Test
    fun startingATripSnapshotsEveryItemInListOrderAllSelected() = runTest {
        val (list, items) = groceries()

        val started = assertIs<TripStarted>(lists.startTrip(list.id)).trip

        assertEquals(TripPhase.PREPARING, started.phase)
        assertEquals(listOf("Bread", "Eggs", "Yogurt"), started.titles())
        assertEquals(items.map { it.id }, started.items.map { it.sourceItemId })
        assertTrue(started.items.none { it.skipped || it.isBought || it.isExtra }, "every item starts selected")
        assertEquals(started, harness.trip(list.id))
    }

    @Test
    fun aChecklistRunsTripsToo() = runTest {
        val (list, _) = groceries(ListKind.CHECKLIST)

        assertEquals(listOf("Bread", "Eggs", "Yogurt"), harness.startTrip(list.id).titles())
    }

    @Test
    fun aPlainListHasNoTripAndNothingIsWritten() = runTest {
        val (list, _) = groceries(ListKind.LIST)

        harness.assertNothingWritten("trip on a List") {
            assertFailsWith<IllegalArgumentException> { lists.startTrip(list.id) }
        }
    }

    @Test
    fun startingATripOnAMissingListIsNotFound() = runTest {
        val missing = ListId("11111111-0000-4000-8000-0000000000fb")

        assertEquals(ListNotFound(missing), lists.startTrip(missing))
    }

    @Test
    fun startingWhileATripIsActiveResumesItAndNeverCreatesASecond() = runTest {
        val (list, _) = groceries()
        val first = harness.startTrip(list.id)
        val skipped = skip(first, "Yogurt")

        val again = assertIs<TripAlreadyActive>(lists.startTrip(list.id)).trip

        assertEquals(first.id, again.id)
        assertEquals(skipped, again, "the resumed trip keeps its state")
        assertEquals(1, harness.database.count("checklist_trips"))
        assertEquals(3, harness.database.count("checklist_trip_items"))
    }

    @Test
    fun twoListsRunTheirTripsIndependently() = runTest {
        val (shop, _) = groceries()
        val (pack, _) = harness.listWith(ListKind.CHECKLIST, "Passport", "Charger", name = "Packing")

        val shopTrip = harness.startTrip(shop.id)
        val packTrip = harness.startTrip(pack.id)
        skip(shopTrip, "Bread")

        assertNotNull(harness.trip(shop.id)).row("Bread").let { assertTrue(it.skipped) }
        assertFalse(assertNotNull(harness.trip(pack.id)).items.any { it.skipped })
        assertTrue(shopTrip.id != packTrip.id)
        assertEquals(listOf(TripPhase.PREPARING, TripPhase.PREPARING), harness.summaries().map { it.tripPhase })
    }

    // AC-66: skipping and extras

    @Test
    fun skippingMarksOnlyThatRowAndUnskippingRestoresIt() = runTest {
        val (list, _) = groceries()
        val trip = harness.startTrip(list.id)

        val skipped = skip(trip, "Yogurt")
        assertEquals(listOf(false, false, true), skipped.items.map { it.skipped })
        assertEquals(skipped, harness.trip(list.id))

        val restored = skip(skipped, "Yogurt", skipped = false)
        assertEquals(listOf(false, false, false), restored.items.map { it.skipped })
    }

    @Test
    fun skippingTheSameStateAgainIsUnchangedAndWritesNothing() = runTest {
        val (list, _) = groceries()
        val trip = harness.startTrip(list.id)
        harness.assertNothingWritten("unskip a selected row") {
            assertIs<TripUnchanged>(lists.setTripItemSkipped(trip.row("Bread").id, false))
        }
        val skipped = skip(trip, "Bread")

        harness.assertNothingWritten("skip a skipped row") {
            assertEquals(TripUnchanged(skipped), lists.setTripItemSkipped(trip.row("Bread").id, true))
        }
    }

    @Test
    fun anExtraIsAppendedAfterTheSnapshotAndMarkedAsOneOff() = runTest {
        val (list, _) = groceries()
        val trip = harness.startTrip(list.id)

        val withCoffee = assertIs<TripUpdated>(lists.addTripExtra(trip.id, "  Coffee ")).trip

        assertEquals(listOf("Bread", "Eggs", "Yogurt", "Coffee"), withCoffee.titles())
        val coffee = withCoffee.row("Coffee")
        assertTrue(coffee.isExtra)
        assertNull(coffee.sourceItemId)
        assertFalse(coffee.skipped)
        assertFalse(coffee.isBought)
        assertEquals(listOf("Bread", "Eggs", "Yogurt"), harness.titles(list.id), "the reusable list is untouched")
    }

    @Test
    fun anInvalidExtraIsRejectedAndNothingIsWritten() = runTest {
        val (list, _) = groceries()
        val trip = harness.startTrip(list.id)

        harness.assertNothingWritten("rejected extra") {
            assertEquals(ListTextRejected(ListTextError.Blank), lists.addTripExtra(trip.id, "  "))
            assertEquals(ListTextRejected(ListTextError.TooLong(201, 200)), lists.addTripExtra(trip.id, "c".repeat(201)))
        }
    }

    @Test
    fun anExtraForAMissingTripIsNotFound() = runTest {
        val missing = TripId("11111111-0000-4000-8000-0000000000fa")

        harness.assertNothingWritten("extra on a missing trip") {
            assertEquals(TripNotFound(missing), lists.addTripExtra(missing, "Coffee"))
        }
    }

    @Test
    fun anExtraCanBeRemovedAndTheRowsAfterItStayInOrder() = runTest {
        val (list, _) = groceries()
        val trip = harness.startTrip(list.id)
        lists.addTripExtra(trip.id, "Coffee")
        val twoExtras = assertIs<TripUpdated>(lists.addTripExtra(trip.id, "Tea")).trip

        val removed = assertIs<TripUpdated>(lists.removeTripExtra(twoExtras.row("Coffee").id)).trip

        assertEquals(listOf("Bread", "Eggs", "Yogurt", "Tea"), removed.titles())
        val afterwards = assertIs<TripUpdated>(lists.addTripExtra(trip.id, "Milk")).trip
        assertEquals(listOf("Bread", "Eggs", "Yogurt", "Tea", "Milk"), afterwards.titles())
        assertEquals(
            listOf(0, 1, 2, 3, 4),
            harness.database.rawRows("SELECT position FROM checklist_trip_items ORDER BY position").map { it.single()!!.toInt() },
            "positions stay contiguous",
        )
    }

    @Test
    fun aSnapshotRowCannotBeRemovedAndNothingIsWritten() = runTest {
        val (list, _) = groceries()
        val trip = harness.startTrip(list.id)

        harness.assertNothingWritten("remove a reusable row") {
            assertFailsWith<IllegalArgumentException> { lists.removeTripExtra(trip.row("Bread").id) }
        }
    }

    @Test
    fun removingAMissingTripRowIsNotFound() = runTest {
        val missing = TripItemId("11111111-0000-4000-8000-0000000000f9")

        assertEquals(TripItemNotFound(missing), lists.removeTripExtra(missing))
        assertEquals(TripItemNotFound(missing), lists.setTripItemSkipped(missing, true))
        assertEquals(TripItemNotFound(missing), lists.setTripItemBought(missing, true))
    }

    // AC-67: shopping

    @Test
    fun theTripMovesBetweenPreparationAndShoppingAndKeepsSkipsAndBoughtMarks() = runTest {
        val (list, _) = groceries()
        val trip = harness.startTrip(list.id)
        skip(trip, "Yogurt")
        val shopping = assertIs<TripUpdated>(lists.setTripPhase(trip.id, TripPhase.IN_PROGRESS)).trip
        assertEquals(TripPhase.IN_PROGRESS, shopping.phase)
        buy(shopping, "Bread")

        val changing = assertIs<TripUpdated>(lists.setTripPhase(trip.id, TripPhase.PREPARING)).trip

        assertEquals(TripPhase.PREPARING, changing.phase)
        assertTrue(changing.row("Bread").isBought, "Change items keeps the bought marks")
        assertTrue(changing.row("Yogurt").skipped)
        assertEquals(listOf(TripPhase.PREPARING), harness.summaries().map { it.tripPhase })
    }

    @Test
    fun settingTheSamePhaseIsUnchangedAndWritesNothing() = runTest {
        val (list, _) = groceries()
        val trip = harness.startTrip(list.id)

        harness.assertNothingWritten("same phase") {
            assertIs<TripUnchanged>(lists.setTripPhase(trip.id, TripPhase.PREPARING))
        }
    }

    @Test
    fun aPhaseForAMissingTripIsNotFound() = runTest {
        val missing = TripId("11111111-0000-4000-8000-0000000000f8")

        assertEquals(TripNotFound(missing), lists.setTripPhase(missing, TripPhase.IN_PROGRESS))
        assertEquals(TripNotFound(missing), lists.finishTrip(missing))
    }

    @Test
    fun buyingStampsTheTimeAndUnbuyingClearsIt() = runTest {
        val (list, _) = groceries()
        val trip = harness.startTrip(list.id)
        clock.advanceBy(3.minutes)

        val bought = buy(trip, "Bread")
        assertEquals(clock.now, bought.row("Bread").boughtAt)
        assertEquals(listOf(true, false, false), bought.items.map { it.isBought })

        val undone = buy(bought, "Bread", bought = false)
        assertNull(undone.row("Bread").boughtAt)
        assertEquals(undone, harness.trip(list.id))
    }

    @Test
    fun buyingTheSameStateAgainIsUnchangedAndWritesNothing() = runTest {
        val (list, _) = groceries()
        val trip = harness.startTrip(list.id)
        harness.assertNothingWritten("unbuy an unbought row") {
            assertIs<TripUnchanged>(lists.setTripItemBought(trip.row("Bread").id, false))
        }
        buy(trip, "Bread")
        clock.advanceBy(1.minutes)

        harness.assertNothingWritten("buy a bought row") {
            assertIs<TripUnchanged>(lists.setTripItemBought(trip.row("Bread").id, true))
        }
    }

    @Test
    fun anExtraCanBeBought() = runTest {
        val (list, _) = groceries()
        val trip = harness.startTrip(list.id)
        val withCoffee = assertIs<TripUpdated>(lists.addTripExtra(trip.id, "Coffee")).trip

        assertTrue(buy(withCoffee, "Coffee").row("Coffee").isBought)
    }

    @Test
    fun skippingABoughtRowClearsItsBoughtMark() = runTest {
        val (list, _) = groceries()
        val trip = harness.startTrip(list.id)
        buy(trip, "Bread")

        val skipped = skip(trip, "Bread")

        assertTrue(skipped.row("Bread").skipped)
        assertNull(skipped.row("Bread").boughtAt, "skip wins: the row is not also bought")
        assertEquals(
            listOf(listOf("1", null)),
            harness.database.rawRows("SELECT skipped, bought_at FROM checklist_trip_items WHERE title = 'Bread'"),
        )
    }

    @Test
    fun unskippingAFormerlyBoughtRowLeavesItUnbought() = runTest {
        val (list, _) = groceries()
        val trip = harness.startTrip(list.id)
        skip(buy(trip, "Bread"), "Bread")

        val unskipped = skip(trip, "Bread", skipped = false)

        assertFalse(unskipped.row("Bread").skipped)
        assertNull(unskipped.row("Bread").boughtAt)
    }

    @Test
    fun skippingABoughtExtraClearsItsBoughtMarkToo() = runTest {
        val (list, _) = groceries()
        val trip = harness.startTrip(list.id)
        val withCoffee = assertIs<TripUpdated>(lists.addTripExtra(trip.id, "Coffee")).trip
        buy(withCoffee, "Coffee")

        val skipped = skip(withCoffee, "Coffee")

        assertTrue(skipped.row("Coffee").skipped)
        assertNull(skipped.row("Coffee").boughtAt)
    }

    @Test
    fun buyingASkippedRowFailsAPreconditionAndWritesNothing() = runTest {
        val (list, _) = groceries()
        val trip = harness.startTrip(list.id)
        val skipped = skip(trip, "Yogurt")

        harness.assertNothingWritten("buy a skipped row") {
            assertFailsWith<IllegalArgumentException> { lists.setTripItemBought(skipped.row("Yogurt").id, true) }
        }
        assertEquals(skipped, harness.trip(list.id))
    }

    @Test
    fun buyingASkippedExtraAlsoFailsThePrecondition() = runTest {
        val (list, _) = groceries()
        val trip = harness.startTrip(list.id)
        val withCoffee = assertIs<TripUpdated>(lists.addTripExtra(trip.id, "Coffee")).trip
        val skipped = skip(withCoffee, "Coffee")

        harness.assertNothingWritten("buy a skipped extra") {
            assertFailsWith<IllegalArgumentException> { lists.setTripItemBought(skipped.row("Coffee").id, true) }
        }
    }

    @Test
    fun noRowIsEverBothSkippedAndBoughtWhateverTheOrderOfOperations() = runTest {
        val (list, _) = groceries()
        val trip = harness.startTrip(list.id)
        val withExtra = assertIs<TripUpdated>(lists.addTripExtra(trip.id, "Coffee")).trip
        val titles = withExtra.titles()
        listOf("buy", "skip", "unskip", "buy", "skip", "buy-skipped", "unskip", "buy", "unbuy", "skip").forEach { step ->
            titles.forEach { title ->
                val current = assertNotNull(harness.trip(list.id)).row(title)
                when (step) {
                    "buy" -> if (!current.skipped) lists.setTripItemBought(current.id, true)
                    "unbuy" -> lists.setTripItemBought(current.id, false)
                    "skip" -> lists.setTripItemSkipped(current.id, true)
                    "unskip" -> lists.setTripItemSkipped(current.id, false)
                    "buy-skipped" -> if (current.skipped) assertFailsWith<IllegalArgumentException> { lists.setTripItemBought(current.id, true) }
                }
                assertEquals(
                    "0",
                    harness.database.rawRows("SELECT COUNT(*) FROM checklist_trip_items WHERE skipped = 1 AND bought_at IS NOT NULL").single().single(),
                    "after $step on $title",
                )
            }
        }
    }

    // AC-69: finishing

    @Test
    fun finishingDeletesTheTripAndLeavesTheReusableItemsExactlyAsTheyWere() = runTest {
        val (list, items) = groceries()
        val itemRowsBefore = harness.database.rawRows("SELECT * FROM list_items ORDER BY id")
        val trip = harness.startTrip(list.id)
        skip(trip, "Yogurt")
        val withCoffee = assertIs<TripUpdated>(lists.addTripExtra(trip.id, "Coffee")).trip
        lists.setTripPhase(trip.id, TripPhase.IN_PROGRESS)
        buy(withCoffee, "Bread")
        buy(withCoffee, "Coffee")

        assertEquals(TripFinished(trip.id), lists.finishTrip(trip.id))

        assertNull(harness.trip(list.id))
        assertEquals(items, harness.items(list.id), "same ids, titles, order and count, no marks")
        assertEquals(itemRowsBefore, harness.database.rawRows("SELECT * FROM list_items ORDER BY id"), "not a column of an item row changed")
        assertEquals(0, harness.database.count("checklist_trips"))
        assertEquals(0, harness.database.count("checklist_trip_items"))
        assertEquals(listOf(null), harness.summaries().map { it.tripPhase })
    }

    @Test
    fun theNextTripPreselectsEveryItemAgainAndHasNoExtras() = runTest {
        val (list, items) = groceries()
        val first = harness.startTrip(list.id)
        skip(first, "Yogurt")
        val withCoffee = assertIs<TripUpdated>(lists.addTripExtra(first.id, "Coffee")).trip
        buy(withCoffee, "Bread")
        lists.finishTrip(first.id)

        val second = harness.startTrip(list.id)

        assertEquals(listOf("Bread", "Eggs", "Yogurt"), second.titles())
        assertTrue(second.items.none { it.skipped || it.isBought || it.isExtra })
        assertEquals(items.map { it.id }, second.items.map { it.sourceItemId })
        assertTrue(second.id != first.id, "a new trip, not the old one")
        assertEquals(TripPhase.PREPARING, second.phase)
    }

    @Test
    fun finishingATripCreatesNoTask() = runTest {
        val (list, _) = groceries()
        val trip = harness.startTrip(list.id)
        buy(trip, "Bread")
        lists.finishTrip(trip.id)

        assertEquals(0, harness.database.count("tasks"), "no grocery tasks appeared in the planner")
    }

    // AC-70: the trip lock

    @Test
    fun whileATripIsActiveEveryReusableItemChangeIsRejectedBeforeAnyWrite() = runTest {
        val (list, items) = groceries()
        val trip = harness.startTrip(list.id)
        buy(trip, "Bread")
        val task = harness.task("Imported source")

        harness.assertNothingWritten("locked list") {
            assertFailsWith<IllegalArgumentException> { lists.addItem(list.id, "Milk") }
            assertFailsWith<IllegalArgumentException> { lists.editItem(items[0].id, "Rye") }
            assertFailsWith<IllegalArgumentException> { lists.deleteItem(items[0].id) }
            assertFailsWith<IllegalArgumentException> { lists.moveItem(items[0].id, 1) }
            assertFailsWith<IllegalArgumentException> { lists.addFromTasks(list.id, setOf(task.id)) }
        }
        assertEquals(listOf("Bread", "Eggs", "Yogurt"), harness.titles(list.id))
    }

    @Test
    fun theTripLockIsAPreconditionSoItWinsOverTextRejectionAndNotFound() = runTest {
        val (list, items) = groceries()
        harness.startTrip(list.id)

        harness.assertNothingWritten("locked list with invalid text") {
            assertFailsWith<IllegalArgumentException> { lists.addItem(list.id, "   ") }
            assertFailsWith<IllegalArgumentException> { lists.editItem(items[0].id, "") }
            assertFailsWith<IllegalArgumentException> { lists.moveItem(items[0].id, 99) }
        }
    }

    @Test
    fun theLockIsPerListAndEndsWhenTheTripFinishes() = runTest {
        val (locked, items) = groceries()
        val (free, _) = harness.listWith(ListKind.SHOPPING, "Soap", name = "Other shop")
        val trip = harness.startTrip(locked.id)

        assertEquals("Detergent", assertIs<ItemUpdated>(lists.editItem(harness.items(free.id).single().id, "Detergent")).item.title)
        lists.finishTrip(trip.id)
        assertIs<ItemAdded>(lists.addItem(locked.id, "Milk"))
        assertIs<ItemUpdated>(lists.editItem(items[0].id, "Rye bread"))
        assertIs<ItemUpdated>(lists.moveItem(items[0].id, 2))
        assertIs<ItemDeleted>(lists.deleteItem(items[1].id))
        assertEquals(listOf("Yogurt", "Rye bread", "Milk"), harness.titles(locked.id))
    }

    @Test
    fun theLockAlsoHoldsAfterARestart() = runTest {
        val (list, _) = groceries(ListKind.CHECKLIST)
        harness.startTrip(list.id)

        harness.reopen()

        assertFailsWith<IllegalArgumentException> { lists.addItem(list.id, "Milk") }
        assertEquals(listOf("Bread", "Eggs", "Yogurt"), harness.titles(list.id))
    }

    @Test
    fun aMissingItemOnALockedListStillReportsNotFound() = runTest {
        val (list, _) = groceries()
        harness.startTrip(list.id)
        val missing = ListItemId("11111111-0000-4000-8000-0000000000f7")

        assertEquals(ItemNotFound(missing), lists.editItem(missing, "x"))
    }

    @Test
    fun renamingStaysAllowedDuringATrip() = runTest {
        val (list, _) = groceries()
        harness.startTrip(list.id)

        assertEquals("Weekly shop", assertIs<ListUpdated>(lists.renameList(list.id, "Weekly shop")).list.name)
        assertNotNull(harness.trip(list.id))
    }

    @Test
    fun deletingAListDuringATripDiscardsTheTrip() = runTest {
        val (list, _) = groceries()
        val trip = harness.startTrip(list.id)
        lists.addTripExtra(trip.id, "Coffee")

        lists.deleteList(list.id)

        assertEquals(TripNotFound(trip.id), lists.setTripPhase(trip.id, TripPhase.IN_PROGRESS))
        assertEquals(0, harness.database.count("checklist_trips"))
    }

    @Test
    fun tripOperationsNeverTouchTheReusableItemRows() = runTest {
        val (list, _) = groceries()
        clock.advanceBy(1.minutes)
        val itemRowsBefore = harness.database.rawRows("SELECT * FROM list_items ORDER BY id")
        val trip = harness.startTrip(list.id)
        clock.advanceBy(1.minutes)

        skip(trip, "Bread")
        val withTea = assertIs<TripUpdated>(lists.addTripExtra(trip.id, "Tea")).trip
        lists.setTripPhase(trip.id, TripPhase.IN_PROGRESS)
        buy(withTea, "Eggs")
        lists.removeTripExtra(withTea.row("Tea").id)
        lists.setTripPhase(trip.id, TripPhase.PREPARING)

        assertEquals(itemRowsBefore, harness.database.rawRows("SELECT * FROM list_items ORDER BY id"))
    }

    @Test
    fun importingIntoAListWithoutATripStillWorksOnAShoppingList() = runTest {
        val (list, _) = groceries()
        val task = harness.task("Olives")

        val result = assertIs<ItemsImported>(lists.addFromTasks(list.id, setOf(task.id)))

        assertEquals(listOf("Olives"), result.added.map { it.title })
    }
}
