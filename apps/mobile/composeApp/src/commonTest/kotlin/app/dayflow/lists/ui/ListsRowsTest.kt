package app.dayflow.lists.ui

import app.dayflow.lists.LinkedTask
import app.dayflow.lists.ListItem
import app.dayflow.lists.ListItemId
import app.dayflow.lists.ListKind
import app.dayflow.lists.Trip
import app.dayflow.lists.TripId
import app.dayflow.lists.TripItem
import app.dayflow.lists.TripItemId
import app.dayflow.lists.TripPhase
import app.dayflow.task.Task
import app.dayflow.task.TaskId
import app.dayflow.task.WeekStart
import app.dayflow.testing.testTask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.datetime.LocalDate

/** The pure row builders and wording of Lists (AC-59, AC-61, AC-66, AC-67, AC-71, AC-72, AC-75). */
class ListsRowsTest {

    private val done = Instant.parse("2026-12-08T10:00:00Z")
    private val dec7 = WeekStart.containing(LocalDate.parse("2026-12-07"))
    private val dec14 = dec7.next()
    private val nov30 = dec7.previous()

    private fun item(n: Int, title: String = "Item $n", checked: Boolean = false, linkedDone: Boolean? = null) = ListItem(
        id = ListItemId("item-$n"),
        title = title,
        position = n,
        checkedAt = if (checked && linkedDone == null) done else null,
        link = linkedDone?.let { LinkedTask(TaskId("task-$n"), dec14, if (it) done else null) },
    )

    private fun tripItem(n: Int, title: String = "Row $n", skipped: Boolean = false, bought: Boolean = false, extra: Boolean = false) =
        TripItem(
            id = TripItemId("trip-item-$n"),
            sourceItemId = if (extra) null else ListItemId("item-$n"),
            title = title,
            skipped = skipped,
            boughtAt = if (bought) done else null,
        )

    private fun trip(phase: TripPhase, vararg items: TripItem) = Trip(TripId("trip"), phase, items.toList())

    private fun List<ListItemRow>.items() = filterIsInstance<ListItemRow.Item>().map { it.item.title }

    // listDetailRows

    @Test
    fun anEmptyListShowsOnlyTheEmptyRow() {
        ListKind.entries.forEach { assertEquals(listOf(ListItemRow.Empty), listDetailRows(emptyList(), it, isDoneExpanded = true)) }
    }

    @Test
    fun aListShowsUncheckedItemsInOrderAndACollapsedDoneSection() {
        val rows = listDetailRows(listOf(item(0), item(1, checked = true), item(2), item(3, checked = true)), ListKind.LIST, false)

        assertEquals(listOf("Item 0", "Item 2"), rows.items())
        assertEquals(ListItemRow.DoneHeader(2, isExpanded = false), rows.last())
        assertEquals(3, rows.size, "the checked items stay hidden while Done is collapsed")
    }

    @Test
    fun anExpandedDoneSectionListsTheCheckedItemsAfterItsHeader() {
        val rows = listDetailRows(listOf(item(0, checked = true), item(1), item(2, checked = true)), ListKind.LIST, true)

        assertEquals(listOf("Item 1", "Item 0", "Item 2"), rows.items())
        assertEquals(listOf(ListItemRow.Item::class, ListItemRow.DoneHeader::class, ListItemRow.Item::class, ListItemRow.Item::class), rows.map { it::class })
        assertEquals(ListItemRow.DoneHeader(2, true), rows[1])
    }

    @Test
    fun aLinkedItemIsDoneExactlyWhenItsTaskIsCompleted() {
        val rows = listDetailRows(listOf(item(0, linkedDone = false), item(1, linkedDone = true)), ListKind.LIST, true)

        assertEquals(listOf("Item 0", "Item 1"), rows.items())
        assertEquals(ListItemRow.DoneHeader(1, true), rows[1])
    }

    @Test
    fun noDoneHeaderAppearsWhenNothingIsChecked() {
        val rows = listDetailRows(listOf(item(0), item(1)), ListKind.LIST, false)

        assertTrue(rows.none { it is ListItemRow.DoneHeader })
    }

    @Test
    fun aShoppingListAndAChecklistShowEveryItemInOrderWithNoDoneSection() {
        listOf(ListKind.SHOPPING, ListKind.CHECKLIST).forEach { kind ->
            val rows = listDetailRows(listOf(item(2, "C"), item(0, "A"), item(1, "B", checked = true)), kind, false)

            assertEquals(listOf("A", "B", "C"), rows.items(), "$kind")
            assertTrue(rows.none { it is ListItemRow.DoneHeader })
        }
    }

    @Test
    fun moveUpAndDownTargetTheNeighbourInTheSameSection() {
        val rows = listDetailRows(listOf(item(0), item(1, checked = true), item(2), item(3)), ListKind.LIST, true)
            .filterIsInstance<ListItemRow.Item>()

        val byTitle = rows.associateBy { it.item.title }
        assertEquals(null, byTitle.getValue("Item 0").moveUpIndex)
        assertEquals(2, byTitle.getValue("Item 0").moveDownIndex, "skips the checked item in the other section")
        assertEquals(0, byTitle.getValue("Item 2").moveUpIndex)
        assertEquals(3, byTitle.getValue("Item 2").moveDownIndex)
        assertEquals(null, byTitle.getValue("Item 3").moveDownIndex)
        assertFalse(byTitle.getValue("Item 1").canMoveUp || byTitle.getValue("Item 1").canMoveDown, "a lone item in its section")
    }

    @Test
    fun rowKeysAreUniqueInEveryState() {
        val items = listOf(item(0), item(1, checked = true), item(2))
        listOf(false, true).forEach { expanded ->
            val keys = listDetailRows(items, ListKind.LIST, expanded).map { it.key }
            assertEquals(keys.size, keys.toSet().size)
        }
    }

    // tripRows (AC-66, AC-67)

    @Test
    fun preparationShowsEveryRowIncludingSkippedOnes() {
        val rows = tripRows(trip(TripPhase.PREPARING, tripItem(0, "Bread"), tripItem(1, "Yogurt", skipped = true), tripItem(2, "Coffee", extra = true)))

        assertEquals(listOf("Bread", "Yogurt", "Coffee"), rows.filterIsInstance<TripRow.Item>().map { it.item.title })
        assertTrue(rows.none { it is TripRow.BoughtHeader })
    }

    @Test
    fun shoppingHidesSkippedRowsAndSinksBoughtOnesBelowTheirHeader() {
        val rows = tripRows(
            trip(
                TripPhase.IN_PROGRESS,
                tripItem(0, "Bread", bought = true),
                tripItem(1, "Yogurt", skipped = true),
                tripItem(2, "Eggs"),
                tripItem(3, "Coffee", extra = true, bought = true),
                tripItem(4, "Milk"),
            ),
        )

        assertEquals(
            listOf("Eggs", "Milk", "<bought 2>", "Bread", "Coffee"),
            rows.map { row ->
                when (row) {
                    is TripRow.Item -> row.item.title
                    is TripRow.BoughtHeader -> "<bought ${row.count}>"
                    TripRow.Empty -> "<empty>"
                }
            },
        )
    }

    @Test
    fun shoppingWithNothingBoughtHasNoBoughtHeader() {
        val rows = tripRows(trip(TripPhase.IN_PROGRESS, tripItem(0), tripItem(1)))

        assertTrue(rows.none { it is TripRow.BoughtHeader })
        assertEquals(2, rows.size)
    }

    @Test
    fun anEmptyTripAndAShoppingTripWithEverythingSkippedShowTheEmptyRow() {
        assertEquals(listOf(TripRow.Empty), tripRows(trip(TripPhase.PREPARING)))
        assertEquals(listOf(TripRow.Empty), tripRows(trip(TripPhase.IN_PROGRESS, tripItem(0, skipped = true), tripItem(1, skipped = true))))
    }

    @Test
    fun theUnboughtCountIgnoresSkippedAndBoughtRows() {
        val trip = trip(TripPhase.IN_PROGRESS, tripItem(0, bought = true), tripItem(1, skipped = true), tripItem(2), tripItem(3, extra = true))

        assertEquals(2, trip.unboughtCount())
        assertEquals(0, trip(TripPhase.PREPARING).unboughtCount())
    }

    @Test
    fun tripRowKeysAreUnique() {
        val trip = trip(TripPhase.IN_PROGRESS, tripItem(0, bought = true), tripItem(1), tripItem(2, skipped = true))
        val keys = tripRows(trip).map { it.key }
        assertEquals(keys.size, keys.toSet().size)
    }

    // importRows (AC-71)

    private fun task(id: String, title: String, week: WeekStart?, completed: Boolean = false, createdAt: String = "2026-12-01T08:00:00Z") =
        testTask(id, title = title, weekStart = week, completedAt = if (completed) done else null, createdAt = Instant.parse(createdAt))

    private fun List<ImportRow>.describe() = map { row ->
        when (row) {
            ImportRow.Empty -> "<empty>"
            is ImportRow.Header -> "[${if (row.group is ImportGroup.Week) (row.group as ImportGroup.Week).week.toString() else "Inbox"} ${row.count}]"
            is ImportRow.Item -> row.task.title
        }
    }

    private val candidates: List<Task> = listOf(
        task("a", "Nov 30 open", nov30),
        task("b", "Inbox done", null, completed = true),
        task("c", "Dec 7 done", dec7, completed = true),
        task("d", "Dec 14 open", dec14),
        task("e", "Inbox open", null),
        task("f", "Dec 7 open", dec7),
    )

    @Test
    fun importGroupsAreInboxFirstThenWeeksNewestFirstUnfinishedBeforeCompleted() {
        val rows = importRows(candidates, emptyList(), emptySet())

        assertEquals(
            listOf("[Inbox 2]", "Inbox open", "Inbox done", "[2026-12-14 1]", "Dec 14 open", "[2026-12-07 2]", "Dec 7 open", "Dec 7 done", "[2026-11-30 1]", "Nov 30 open"),
            rows.describe(),
        )
    }

    @Test
    fun theGroupingDoesNotDependOnTheInputOrder() {
        assertEquals(
            importRows(candidates, emptyList(), emptySet()).describe(),
            importRows(candidates.reversed(), emptyList(), emptySet()).describe(),
        )
    }

    @Test
    fun tiesInsideAGroupGoByCreationTimeThenId() {
        val rows = importRows(
            listOf(
                task("z", "Newer", dec7, createdAt = "2026-12-02T08:00:00Z"),
                task("y", "Older", dec7, createdAt = "2026-12-01T08:00:00Z"),
                task("b", "Same time B", dec7, createdAt = "2026-12-03T08:00:00Z"),
                task("a", "Same time A", dec7, createdAt = "2026-12-03T08:00:00Z"),
            ),
            emptyList(),
            emptySet(),
        )

        assertEquals(listOf("Older", "Newer", "Same time A", "Same time B"), rows.filterIsInstance<ImportRow.Item>().map { it.task.title })
    }

    @Test
    fun noCandidatesShowTheEmptyRow() {
        assertEquals(listOf(ImportRow.Empty), importRows(emptyList(), listOf("Bread"), emptySet()))
    }

    @Test
    fun nothingIsPreselectedAndTheSelectionIsMarked() {
        val none = importRows(candidates, emptyList(), emptySet()).filterIsInstance<ImportRow.Item>()
        assertTrue(none.none { it.isSelected })

        val picked = importRows(candidates, emptyList(), setOf(TaskId("c"), TaskId("e"))).filterIsInstance<ImportRow.Item>()
        assertEquals(setOf("Dec 7 done", "Inbox open"), picked.filter { it.isSelected }.map { it.task.title }.toSet())
    }

    @Test
    fun aTitleAlreadyOnTheListIsMarkedByExactTrimmedCaseSensitiveMatch() {
        val rows = importRows(
            listOf(task("a", "Bread", dec7), task("b", "bread", dec7), task("c", "Eggs", dec7, completed = true)),
            listOf("  Bread ", "Milk"),
            emptySet(),
        ).filterIsInstance<ImportRow.Item>().associate { it.task.title to it.isAlreadyOnList }

        assertEquals(mapOf("Bread" to true, "bread" to false, "Eggs" to false), rows)
    }

    @Test
    fun aRowAlreadyOnTheListCanStillBeSelected() {
        val row = importRows(listOf(task("a", "Bread", dec7)), listOf("Bread"), setOf(TaskId("a"))).filterIsInstance<ImportRow.Item>().single()

        assertTrue(row.isSelected && row.isAlreadyOnList)
    }

    @Test
    fun importRowKeysAreUnique() {
        val keys = importRows(candidates, emptyList(), emptySet()).map { it.key }
        assertEquals(keys.size, keys.toSet().size)
    }

    // Wording (AC-72, AC-75, AC-71)

    @Test
    fun aShoppingListUsesShoppingWording() {
        assertEquals("Start shopping trip", ListsText.startTrip(ListKind.SHOPPING))
        assertEquals("Start shopping", ListsText.startShopping(ListKind.SHOPPING))
        assertEquals("Finish trip", ListsText.finishTrip(ListKind.SHOPPING))
        assertEquals("Bought (2)", ListsText.boughtHeader(ListKind.SHOPPING, 2))
        assertEquals("Bought", ListsText.boughtMark(ListKind.SHOPPING))
        assertEquals("Mark “Bread” bought", ListsText.boughtAction(ListKind.SHOPPING, "Bread", bought = false))
        assertEquals("1 item not bought.", ListsText.unboughtMessage(ListKind.SHOPPING, 1))
    }

    @Test
    fun aChecklistNeverSaysShoppingOrBought() {
        val texts = buildList {
            add(ListsText.startTrip(ListKind.CHECKLIST))
            add(ListsText.startShopping(ListKind.CHECKLIST))
            add(ListsText.finishTrip(ListKind.CHECKLIST))
            add(ListsText.boughtHeader(ListKind.CHECKLIST, 3))
            add(ListsText.boughtHeaderLabel(ListKind.CHECKLIST, 3))
            add(ListsText.boughtMark(ListKind.CHECKLIST))
            add(ListsText.boughtAction(ListKind.CHECKLIST, "Passport", bought = false))
            add(ListsText.boughtAction(ListKind.CHECKLIST, "Passport", bought = true))
            add(ListsText.unboughtMessage(ListKind.CHECKLIST, 1))
            add(ListsText.kindHelp(ListKind.CHECKLIST))
            add(ListsText.kindName(ListKind.CHECKLIST))
        }

        texts.forEach {
            assertFalse(it.contains("shopping", ignoreCase = true), it)
            assertFalse(it.contains("bought", ignoreCase = true), it)
        }
        assertEquals("Start checklist", ListsText.startTrip(ListKind.CHECKLIST))
        assertEquals("Finish", ListsText.finishTrip(ListKind.CHECKLIST))
        assertEquals("Done (3)", ListsText.boughtHeader(ListKind.CHECKLIST, 3))
    }

    @Test
    fun spokenNamesMatchTheAcceptanceExamples() {
        assertEquals(
            "Bread, selected for this trip",
            ListsText.preparingRowLabel("Bread", skipped = false, isExtra = false, isBought = false, kind = ListKind.SHOPPING),
        )
        assertEquals("Skip “Yogurt” for this trip", ListsText.skipAction("Yogurt", skipped = false))
        assertEquals("Select “Bread”, completed", ListsText.importSelectLabel("Bread", isCompleted = true, isAlreadyOnList = false))
    }

    @Test
    fun theImportSnackbarCountsAddedAndSkippedItems() {
        fun text(added: Int, skipped: Int) = ListsText.messageText(ListsMessage.Imported(1, added, skipped))

        assertEquals("Added 2 items, 1 already on the list", text(2, 1))
        assertEquals("Added 1 item", text(1, 0))
        assertEquals("Added 0 items, 3 already on the list", text(0, 3))
        assertEquals("Add 3 to list", ListsText.addSelected(3))
    }

    @Test
    fun overviewRowsNameTheKindCountAndATripInProgress() {
        val list = app.dayflow.lists.ItemList(app.dayflow.lists.ListId("l"), "Groceries", ListKind.SHOPPING, done, done)

        assertEquals("Shopping list · 3 items", ListsText.summaryDetail(app.dayflow.lists.ListSummary(list, 3, null)))
        assertEquals("Shopping list · 1 item · Trip in progress", ListsText.summaryDetail(app.dayflow.lists.ListSummary(list, 1, TripPhase.PREPARING)))
        assertTrue(ListsText.deleteListMessage("Groceries", hasTrip = true, kind = ListKind.SHOPPING).contains("The trip in progress will be discarded."))
        assertFalse(ListsText.deleteListMessage("Groceries", hasTrip = false, kind = ListKind.SHOPPING).contains("discarded"))
    }

    @Test
    fun aBoughtPreparingRowSpeaksItsMarkInTheKindsWording() {
        fun label(title: String, kind: ListKind, skipped: Boolean = false, isExtra: Boolean = false, isBought: Boolean = true) =
            ListsText.preparingRowLabel(title, skipped, isExtra, isBought, kind)

        assertEquals("bread, selected for this trip, bought", label("bread", ListKind.SHOPPING))
        assertEquals("bread, selected for this trip, done", label("bread", ListKind.CHECKLIST))
        assertEquals("coffee, selected for this trip, just this trip, done", label("coffee", ListKind.CHECKLIST, isExtra = true))
        assertEquals("coffee, selected for this trip, just this trip, bought", label("coffee", ListKind.SHOPPING, isExtra = true))
        assertEquals("bread, selected for this trip", label("bread", ListKind.SHOPPING, isBought = false))
    }

    @Test
    fun aSkippedPreparingRowNeverSpeaksTheBoughtMark() {
        ListKind.entries.forEach { kind ->
            val spoken = ListsText.preparingRowLabel("bread", skipped = true, isExtra = false, isBought = true, kind = kind)

            assertEquals("bread, skipped for this trip", spoken, kind.name)
        }
    }

    @Test
    fun theDeleteQuestionPromisesScheduledTasksOnlyForPlainLists() {
        assertEquals(
            "Delete “Ideas”? Its items will be deleted. Scheduled tasks stay in your planner.",
            ListsText.deleteListMessage("Ideas", hasTrip = false, kind = ListKind.LIST),
        )
        listOf(ListKind.SHOPPING, ListKind.CHECKLIST).forEach { kind ->
            assertEquals(
                "Delete “Groceries”? Its items will be deleted.",
                ListsText.deleteListMessage("Groceries", hasTrip = false, kind = kind),
                kind.name,
            )
            assertEquals(
                "Delete “Groceries”? Its items will be deleted. The trip in progress will be discarded.",
                ListsText.deleteListMessage("Groceries", hasTrip = true, kind = kind),
                kind.name,
            )
        }
    }
}
