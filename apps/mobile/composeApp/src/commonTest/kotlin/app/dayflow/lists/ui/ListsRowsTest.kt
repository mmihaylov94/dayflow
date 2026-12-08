package app.dayflow.lists.ui

import app.dayflow.lists.LinkedTask
import app.dayflow.lists.ListItem
import app.dayflow.lists.ListItemId
import app.dayflow.lists.ListKind
import app.dayflow.task.Task
import app.dayflow.task.TaskId
import app.dayflow.task.WeekStart
import app.dayflow.testing.EnglishWeekRangeFormat
import app.dayflow.testing.testTask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.datetime.LocalDate

/** The pure row builders and wording of Lists (AC-59, AC-61, AC-71, AC-75). */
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
    fun aChecklistShowsEveryItemInOrderWithNoDoneSection() {
        listOf(ListKind.CHECKLIST).forEach { kind ->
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

    // Wording (AC-75, AC-71)

    @Test
    fun aChecklistNeverSaysShoppingOrBought() {
        listOf(ListsText.kindHelp(ListKind.CHECKLIST), ListsText.kindName(ListKind.CHECKLIST)).forEach {
            assertFalse(it.contains("shopping", ignoreCase = true), it)
            assertFalse(it.contains("bought", ignoreCase = true), it)
        }
    }

    @Test
    fun spokenNamesMatchTheAcceptanceExamples() {
        assertEquals("Select “Bread”, completed", ListsText.importSelectLabel("Bread", isCompleted = true, isAlreadyOnList = false))
    }

    @Test
    fun theImportSnackbarReportsEveryCountOfTheSelection() {
        fun text(added: Int, already: Int, repeated: Int = 0, missing: Int = 0) =
            ListsText.messageText(ListsMessage.Imported(1, added, already, repeated, missing), EnglishWeekRangeFormat)

        assertEquals("Added 2 items. Skipped 1: 1 already on the list.", text(2, 1))
        assertEquals("Added 1 item.", text(1, 0))
        assertEquals("No items were added. Skipped 3: 3 already on the list.", text(0, 3))
        assertEquals("Added 2 items. Skipped 2: 1 already on the list, 1 repeated in your selection. 1 task no longer exists.", text(2, 1, 1, 1))
        assertEquals("Added 1 item. 2 tasks no longer exist.", text(1, 0, 0, 2))
        assertEquals("Add 3 to list", ListsText.addSelected(3))
    }

    @Test
    fun overviewRowsNameTheKindAndCount() {
        val list = app.dayflow.lists.ItemList(app.dayflow.lists.ListId("l"), "Groceries", ListKind.CHECKLIST, done, done)

        assertEquals("Checklist · 3 items", ListsText.summaryDetail(app.dayflow.lists.ListSummary(list, 3)))
        assertEquals("Checklist · 1 item", ListsText.summaryDetail(app.dayflow.lists.ListSummary(list, 1)))
    }

    @Test
    fun theDeleteQuestionPromisesScheduledTasksOnlyForPlainLists() {
        assertEquals(
            "Delete “Ideas”? Its items will be deleted. Scheduled tasks stay in your planner.",
            ListsText.deleteListMessage("Ideas", kind = ListKind.LIST),
        )
        listOf(ListKind.CHECKLIST).forEach { kind ->
            assertEquals(
                "Delete “Groceries”? Its items will be deleted.",
                ListsText.deleteListMessage("Groceries", kind = kind),
                kind.name,
            )
        }
    }
}
