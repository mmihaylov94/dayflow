package app.dayflow.data

import app.dayflow.lists.ItemAdded
import app.dayflow.lists.ItemDeleted
import app.dayflow.lists.ItemNotFound
import app.dayflow.lists.ItemUnchanged
import app.dayflow.lists.ItemUpdated
import app.dayflow.lists.ListCreated
import app.dayflow.lists.ListDeleted
import app.dayflow.lists.ListId
import app.dayflow.lists.ListItemId
import app.dayflow.lists.ListKind
import app.dayflow.lists.ListNotFound
import app.dayflow.lists.ListTextError
import app.dayflow.lists.ListTextRejected
import app.dayflow.lists.ListUnchanged
import app.dayflow.lists.ListUpdated
import app.dayflow.lists.TripPhase
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * [ListRepository] lists and items against a real Room file (AC-58, AC-59, AC-61, AC-60). Trips, linked tasks and
 * import have their own classes.
 */
@RunWith(RobolectricTestRunner::class)
class ListRepositoryTest {

    private val harness = ListHarness()
    private val clock = harness.clock
    private val lists get() = harness.lists

    @AfterTest
    fun tearDown() {
        harness.close()
    }

    // AC-58: creating, renaming and deleting lists

    @Test
    fun aListStoresItsTrimmedNameKindAndCreationTime() = runTest {
        val created = assertIs<ListCreated>(lists.createList("  Usual groceries \n", ListKind.SHOPPING)).list

        assertEquals("Usual groceries", created.name)
        assertEquals(ListKind.SHOPPING, created.kind)
        assertEquals(clock.now, created.createdAt)
        assertEquals(created.createdAt, created.updatedAt)
        assertEquals(
            listOf(listOf(created.id.value, "Usual groceries", "shopping", clock.now.toEpochMilliseconds().toString(), clock.now.toEpochMilliseconds().toString())),
            harness.database.rawRows("SELECT id, name, kind, created_at, updated_at FROM lists"),
            "the kind is stored as its stable id, never its name or ordinal",
        )
    }

    @Test
    fun everyKindIsStoredUnderItsStableId() = runTest {
        ListKind.entries.forEach {
            harness.createList("Kind ${it.ordinal}", it)
            clock.advanceBy(1.minutes)
        }

        assertEquals(
            listOf("Kind 0" to "list", "Kind 1" to "shopping", "Kind 2" to "checklist"),
            harness.database.rawRows("SELECT name, kind FROM lists ORDER BY created_at").map { it[0]!! to it[1]!! },
        )
        assertEquals(ListKind.entries, harness.summaries().map { it.list.kind })
    }

    @Test
    fun aBlankOrTooLongNameIsRejectedAndNothingIsWritten() = runTest {
        harness.assertNothingWritten("rejected names") {
            assertEquals(ListTextRejected(ListTextError.Blank), lists.createList("   ", ListKind.LIST))
            assertEquals(ListTextRejected(ListTextError.Blank), lists.createList("", ListKind.CHECKLIST))
            assertEquals(ListTextRejected(ListTextError.TooLong(201, 200)), lists.createList("x".repeat(201), ListKind.SHOPPING))
        }
        assertEquals(emptyList(), harness.summaries())
    }

    @Test
    fun aNameAtTheLimitIsAccepted() = runTest {
        val name = "😀".repeat(200)

        assertEquals(name, assertIs<ListCreated>(lists.createList(name, ListKind.LIST)).list.name)
    }

    @Test
    fun listsAreOrderedOldestFirstWithTheirItemCounts() = runTest {
        val first = harness.createList("First", ListKind.LIST)
        clock.advanceBy(1.minutes)
        val second = harness.createList("Second", ListKind.SHOPPING)
        clock.advanceBy(1.minutes)
        val third = harness.createList("Third", ListKind.CHECKLIST)
        harness.addItems(second.id, "a", "b")

        val summaries = harness.summaries()

        assertEquals(listOf(first.id, second.id, third.id), summaries.map { it.list.id })
        assertEquals(listOf(0, 2, 0), summaries.map { it.itemCount })
        assertEquals(listOf(null, null, null), summaries.map { it.tripPhase })
    }

    @Test
    fun listsCreatedInTheSameMillisecondKeepAStableOrder() = runTest {
        val created = (1..5).map { harness.createList("List $it", ListKind.LIST) }

        assertEquals(created.map { it.id }.sortedBy { it.value }, harness.summaries().map { it.list.id })
    }

    @Test
    fun renamingPersistsAndStampsTheUpdateTime() = runTest {
        val list = harness.createList("Groceries", ListKind.SHOPPING)
        clock.advanceBy(5.minutes)

        val renamed = assertIs<ListUpdated>(lists.renameList(list.id, "  Weekly shop ")).list

        assertEquals("Weekly shop", renamed.name)
        assertEquals(ListKind.SHOPPING, renamed.kind, "the kind never changes")
        assertEquals(list.createdAt, renamed.createdAt)
        assertEquals(clock.now, renamed.updatedAt)
        harness.reopen()
        assertEquals(listOf("Weekly shop"), harness.summaries().map { it.list.name })
    }

    @Test
    fun renamingToTheSameNameIsUnchangedAndWritesNothing() = runTest {
        val list = harness.createList("Groceries")
        clock.advanceBy(5.minutes)

        harness.assertNothingWritten("same name") {
            assertEquals(ListUnchanged(list), lists.renameList(list.id, "  Groceries  "))
        }
    }

    @Test
    fun renamingToADifferentCaseIsAChange() = runTest {
        val list = harness.createList("Groceries")

        assertEquals("groceries", assertIs<ListUpdated>(lists.renameList(list.id, "groceries")).list.name)
    }

    @Test
    fun aRejectedRenameKeepsTheStoredName() = runTest {
        val list = harness.createList("Groceries")

        harness.assertNothingWritten("rejected rename") {
            assertEquals(ListTextRejected(ListTextError.Blank), lists.renameList(list.id, " "))
            assertEquals(ListTextRejected(ListTextError.TooLong(201, 200)), lists.renameList(list.id, "n".repeat(201)))
        }
    }

    @Test
    fun renamingAMissingListIsNotFound() = runTest {
        val missing = ListId("11111111-0000-4000-8000-0000000000ff")

        harness.assertNothingWritten("missing rename") {
            assertEquals(ListNotFound(missing), lists.renameList(missing, "Anything"))
            assertEquals(ListNotFound(missing), lists.deleteList(missing))
        }
    }

    @Test
    fun deletingAListRemovesItsItemsAndLeavesOtherListsAlone() = runTest {
        val (doomed, _) = harness.listWith(ListKind.LIST, "one", "two")
        val (kept, keptItems) = harness.listWith(ListKind.LIST, "three", name = "Kept")

        assertEquals(ListDeleted(doomed.id), lists.deleteList(doomed.id))

        assertNull(harness.detail(doomed.id))
        assertEquals(listOf(kept.id), harness.summaries().map { it.list.id })
        assertEquals(keptItems, harness.items(kept.id))
        assertEquals(1, harness.database.count("list_items"), "no orphan item rows")
    }

    @Test
    fun deletingAListAlsoRemovesItsTripAndTripItems() = runTest {
        val (list, _) = harness.listWith(ListKind.SHOPPING, "bread", "eggs")
        val trip = harness.startTrip(list.id)
        lists.addTripExtra(trip.id, "coffee")

        assertEquals(ListDeleted(list.id), lists.deleteList(list.id))

        harness.database.rawListTables().forEach { (table, rows) -> assertEquals(emptyList(), rows, "$table is empty") }
    }

    @Test
    fun aDeletedListStaysDeletedAfterARestart() = runTest {
        val list = harness.createList("Gone")
        harness.addItem(list.id, "x")
        lists.deleteList(list.id)

        harness.reopen()

        assertEquals(emptyList(), harness.summaries())
        assertNull(harness.detail(list.id))
    }

    @Test
    fun observingAMissingListEmitsNull() = runTest {
        assertNull(harness.detail(ListId("11111111-0000-4000-8000-0000000000fe")))
    }

    @Test
    fun theOverviewUpdatesWhenAListChanges() = runTest {
        val recorder = FlowRecorder(this, lists.observeLists())
        try {
            assertEquals(emptyList(), recorder.awaitMatching { true })
            val list = harness.createList("Groceries", ListKind.SHOPPING)
            assertEquals(listOf("Groceries" to 0), recorder.awaitMatching { it.isNotEmpty() }.map { it.list.name to it.itemCount })
            harness.addItem(list.id, "bread")
            assertEquals(listOf(1), recorder.awaitMatching { it.firstOrNull()?.itemCount == 1 }.map { it.itemCount })
            harness.startTrip(list.id)
            assertEquals(TripPhase.PREPARING, recorder.awaitMatching { it.firstOrNull()?.tripPhase != null }.single().tripPhase)
        } finally {
            recorder.cancel()
        }
    }

    // AC-59: items

    @Test
    fun addAppendsItemsAtTheEndWithContiguousPositions() = runTest {
        val list = harness.createList()

        val added = harness.addItems(list.id, "Bread", "Eggs", "Yogurt")

        assertEquals(listOf(0, 1, 2), added.map { it.position })
        assertEquals(listOf("Bread", "Eggs", "Yogurt"), harness.titles(list.id))
        assertTrue(added.all { it.checkedAt == null && it.link == null && !it.isChecked })
    }

    @Test
    fun anAddedTitleIsTrimmedAndKeepsInnerLineBreaks() = runTest {
        val list = harness.createList()

        val item = harness.addItem(list.id, "  Brown  bread\n(sliced) \n")

        assertEquals("Brown  bread\n(sliced)", item.title)
    }

    @Test
    fun anInvalidTitleIsRejectedAndNothingIsWritten() = runTest {
        val (list, _) = harness.listWith(ListKind.LIST, "Bread")

        harness.assertNothingWritten("rejected item") {
            assertEquals(ListTextRejected(ListTextError.Blank), lists.addItem(list.id, "  \n "))
            assertEquals(ListTextRejected(ListTextError.TooLong(201, 200)), lists.addItem(list.id, "t".repeat(201)))
        }
        assertEquals(listOf("Bread"), harness.titles(list.id))
    }

    @Test
    fun addingToAMissingListIsNotFound() = runTest {
        val missing = ListId("11111111-0000-4000-8000-0000000000fd")

        harness.assertNothingWritten("add to a missing list") {
            assertEquals(ListNotFound(missing), lists.addItem(missing, "Bread"))
        }
    }

    @Test
    fun concurrentAddsKeepEveryItemWithADistinctPosition() = runTest {
        val list = harness.createList()

        List(10) { index -> async(Dispatchers.Default) { lists.addItem(list.id, "Item $index") } }
            .awaitAll()
            .forEach { assertIs<ItemAdded>(it) }

        val items = harness.items(list.id)
        assertEquals((0 until 10).toList(), items.map { it.position }, "positions 0..9 with no gap or duplicate")
        assertEquals((0 until 10).map { "Item $it" }.toSet(), items.map { it.title }.toSet())
    }

    @Test
    fun editingChangesOnlyTheTitleAndKeepsPositionAndId() = runTest {
        val (list, items) = harness.listWith(ListKind.LIST, "Bread", "Eggs", "Yogurt")

        val edited = assertIs<ItemUpdated>(lists.editItem(items[1].id, "  Free-range eggs ")).item

        assertEquals("Free-range eggs", edited.title)
        assertEquals(items[1].id, edited.id)
        assertEquals(1, edited.position)
        assertEquals(listOf("Bread", "Free-range eggs", "Yogurt"), harness.titles(list.id))
    }

    @Test
    fun editingToTheSameTitleIsUnchangedAndWritesNothing() = runTest {
        val (_, items) = harness.listWith(ListKind.LIST, "Bread")
        clock.advanceBy(1.minutes)

        harness.assertNothingWritten("same title") {
            assertIs<ItemUnchanged>(lists.editItem(items.single().id, " Bread "))
        }
    }

    @Test
    fun editingToADifferentCaseIsAChange() = runTest {
        val (_, items) = harness.listWith(ListKind.LIST, "Bread")

        assertEquals("bread", assertIs<ItemUpdated>(lists.editItem(items.single().id, "bread")).item.title)
    }

    @Test
    fun anInvalidEditKeepsTheStoredTitle() = runTest {
        val (list, items) = harness.listWith(ListKind.LIST, "Bread")

        harness.assertNothingWritten("rejected edit") {
            assertEquals(ListTextRejected(ListTextError.Blank), lists.editItem(items.single().id, " "))
            assertEquals(ListTextRejected(ListTextError.TooLong(201, 200)), lists.editItem(items.single().id, "e".repeat(201)))
        }
        assertEquals(listOf("Bread"), harness.titles(list.id))
    }

    @Test
    fun itemOperationsOnAMissingItemAreNotFoundAndWriteNothing() = runTest {
        val missing = ListItemId("11111111-0000-4000-8000-0000000000fc")
        harness.listWith(ListKind.LIST, "Bread")

        harness.assertNothingWritten("missing item") {
            assertEquals(ItemNotFound(missing), lists.editItem(missing, "x"))
            assertEquals(ItemNotFound(missing), lists.deleteItem(missing))
            assertEquals(ItemNotFound(missing), lists.moveItem(missing, 0))
            assertEquals(ItemNotFound(missing), lists.setItemChecked(missing, true))
        }
    }

    @Test
    fun deletingAnItemClosesTheGapAndKeepsTheOthersInOrder() = runTest {
        val (list, items) = harness.listWith(ListKind.LIST, "A", "B", "C", "D")

        assertEquals(ItemDeleted(items[1].id), lists.deleteItem(items[1].id))

        val rest = harness.items(list.id)
        assertEquals(listOf("A", "C", "D"), rest.map { it.title })
        assertEquals(listOf(0, 1, 2), rest.map { it.position })
        assertEquals(listOf(items[0].id, items[2].id, items[3].id), rest.map { it.id })
    }

    @Test
    fun deletingOnlyAffectsItsOwnList() = runTest {
        val (_, items) = harness.listWith(ListKind.LIST, "A", "B")
        val (other, otherItems) = harness.listWith(ListKind.LIST, "A", "B", name = "Other")

        lists.deleteItem(items[0].id)

        assertEquals(otherItems, harness.items(other.id), "positions of another list are not shifted")
    }

    @Test
    fun movingDownShiftsTheItemsInBetweenUp() = runTest {
        val (list, items) = harness.listWith(ListKind.LIST, "A", "B", "C", "D")

        val moved = assertIs<ItemUpdated>(lists.moveItem(items[0].id, 2)).item

        assertEquals(2, moved.position)
        assertEquals(listOf("B", "C", "A", "D"), harness.titles(list.id))
        assertEquals(listOf(0, 1, 2, 3), harness.items(list.id).map { it.position })
    }

    @Test
    fun movingUpShiftsTheItemsInBetweenDown() = runTest {
        val (list, items) = harness.listWith(ListKind.LIST, "A", "B", "C", "D")

        assertIs<ItemUpdated>(lists.moveItem(items[3].id, 1))

        assertEquals(listOf("A", "D", "B", "C"), harness.titles(list.id))
        assertEquals(listOf(0, 1, 2, 3), harness.items(list.id).map { it.position })
    }

    @Test
    fun movingToTheEndsWorks() = runTest {
        val (list, items) = harness.listWith(ListKind.LIST, "A", "B", "C")

        lists.moveItem(items[0].id, 2)
        assertEquals(listOf("B", "C", "A"), harness.titles(list.id))
        lists.moveItem(items[0].id, 0)
        assertEquals(listOf("A", "B", "C"), harness.titles(list.id))
        lists.moveItem(items[2].id, 0)
        assertEquals(listOf("C", "A", "B"), harness.titles(list.id))
    }

    @Test
    fun movingToTheCurrentPositionIsUnchangedAndWritesNothing() = runTest {
        val (_, items) = harness.listWith(ListKind.LIST, "A", "B", "C")
        clock.advanceBy(1.minutes)

        harness.assertNothingWritten("move in place") {
            assertIs<ItemUnchanged>(lists.moveItem(items[1].id, 1))
        }
    }

    @Test
    fun movingOutsideTheListFailsAPreconditionBeforeAnyWrite() = runTest {
        val (_, items) = harness.listWith(ListKind.LIST, "A", "B", "C")

        harness.assertNothingWritten("move out of range") {
            assertFailsWith<IllegalArgumentException> { lists.moveItem(items[0].id, -1) }
            assertFailsWith<IllegalArgumentException> { lists.moveItem(items[0].id, 3) }
            assertFailsWith<IllegalArgumentException> { lists.moveItem(items[0].id, Int.MAX_VALUE) }
        }
    }

    @Test
    fun orderAndTitlesSurviveARestart() = runTest {
        val (list, items) = harness.listWith(ListKind.LIST, "Alpha", "Bravo", "Charlie", "Delta")
        lists.moveItem(items[3].id, 0)
        lists.editItem(items[1].id, "Bravo 2")
        lists.deleteItem(items[2].id)
        val before = harness.items(list.id)

        harness.reopen()

        assertEquals(before, harness.items(list.id))
        assertEquals(listOf("Delta", "Alpha", "Bravo 2"), harness.titles(list.id))
    }

    @Test
    fun itemsStayOnTheListWhateverTheWeekOrDate() = runTest {
        val (list, _) = harness.listWith(ListKind.LIST, "Idea one", "Idea two")

        clock.advanceBy(120.days)
        harness.reopen()

        assertEquals(listOf("Idea one", "Idea two"), harness.titles(list.id))
    }

    // AC-61: direct check-off

    @Test
    fun checkingAnUnlinkedItemPersistsAcrossARestartAndADateChange() = runTest {
        val (list, items) = harness.listWith(ListKind.LIST, "Idea one", "Idea two")

        val checked = assertIs<ItemUpdated>(lists.setItemChecked(items[0].id, true)).item
        assertTrue(checked.isChecked)
        assertEquals(clock.now, checked.checkedAt)
        assertNull(checked.link)
        clock.advanceBy(40.days)
        harness.reopen()

        val reread = harness.items(list.id)
        assertEquals(listOf(true, false), reread.map { it.isChecked })
        assertEquals(checked.checkedAt, reread[0].checkedAt, "the check time is kept, not re-stamped")
    }

    @Test
    fun uncheckingClearsTheCheck() = runTest {
        val (list, items) = harness.listWith(ListKind.LIST, "Idea")
        lists.setItemChecked(items.single().id, true)

        val unchecked = assertIs<ItemUpdated>(lists.setItemChecked(items.single().id, false)).item

        assertEquals(false, unchecked.isChecked)
        assertNull(unchecked.checkedAt)
        harness.reopen()
        assertEquals(listOf(false), harness.items(list.id).map { it.isChecked })
    }

    @Test
    fun repeatingTheSameCheckStateIsUnchangedAndWritesNothing() = runTest {
        val (_, items) = harness.listWith(ListKind.LIST, "Idea")
        harness.assertNothingWritten("uncheck an unchecked item") {
            assertIs<ItemUnchanged>(lists.setItemChecked(items.single().id, false))
        }
        lists.setItemChecked(items.single().id, true)
        clock.advanceBy(1.minutes)

        harness.assertNothingWritten("check a checked item") {
            assertIs<ItemUnchanged>(lists.setItemChecked(items.single().id, true))
        }
    }

    @Test
    fun checkingDoesNotMoveOrReorderItems() = runTest {
        val (list, items) = harness.listWith(ListKind.LIST, "A", "B", "C")

        lists.setItemChecked(items[0].id, true)

        assertEquals(listOf("A", "B", "C"), harness.titles(list.id))
        assertEquals(listOf(0, 1, 2), harness.items(list.id).map { it.position })
    }

    @Test
    fun shoppingListsAndChecklistsHaveNoCheckOffOutsideATrip() = runTest {
        listOf(ListKind.SHOPPING, ListKind.CHECKLIST).forEach { kind ->
            val (_, items) = harness.listWith(kind, "Bread", name = kind.id)
            harness.assertNothingWritten("check off in a ${kind.id}") {
                assertFailsWith<IllegalArgumentException> { lists.setItemChecked(items.single().id, true) }
                assertFailsWith<IllegalArgumentException> { lists.setItemChecked(items.single().id, false) }
            }
        }
    }

    // AC-60: no task change

    @Test
    fun listItemAndTripActionsLeaveEveryTaskUntouched() = runTest {
        harness.task("Inbox thing", week = null, due = "2026-12-20")
        harness.task("Planner thing")
        val done = harness.task("Done thing")
        harness.tasks.completeTask(done.id)
        clock.advanceBy(10.minutes)
        val tasksBefore = harness.database.rawTaskTables()

        val (plain, plainItems) = harness.listWith(ListKind.LIST, "Idea one", "Idea two", name = "Ideas")
        lists.setItemChecked(plainItems[0].id, true)
        lists.setItemChecked(plainItems[0].id, false)
        lists.editItem(plainItems[1].id, "Idea 2")
        lists.moveItem(plainItems[1].id, 0)
        lists.deleteItem(plainItems[0].id)
        lists.renameList(plain.id, "Renamed ideas")
        val (shop, shopItems) = harness.listWith(ListKind.SHOPPING, "Bread", "Eggs", name = "Shop")
        val trip = harness.startTrip(shop.id)
        lists.setTripItemSkipped(trip.items[0].id, true)
        lists.addTripExtra(trip.id, "Coffee")
        lists.setTripPhase(trip.id, TripPhase.IN_PROGRESS)
        lists.setTripItemBought(trip.items[1].id, true)
        lists.finishTrip(trip.id)
        lists.editItem(shopItems[0].id, "Rye bread")
        lists.deleteList(shop.id)
        lists.deleteList(plain.id)

        assertEquals(tasksBefore, harness.database.rawTaskTables(), "no task row or series row changed")
    }
}
