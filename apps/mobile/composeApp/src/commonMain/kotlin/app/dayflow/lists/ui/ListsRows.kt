package app.dayflow.lists.ui

import app.dayflow.lists.ImportCandidateOrder
import app.dayflow.lists.ListItem
import app.dayflow.lists.ListKind
import app.dayflow.lists.Trip
import app.dayflow.lists.TripItem
import app.dayflow.lists.TripPhase
import app.dayflow.task.Task
import app.dayflow.task.TaskId
import app.dayflow.task.WeekStart

/** One row of a list's detail (no active trip). The screen renders [listDetailRows] in order. */
sealed interface ListItemRow {
    /** A stable list key, unique within one list's rows. */
    val key: String

    /** "No items yet." */
    data object Empty : ListItemRow {
        override val key: String get() = "items-empty"
    }

    /**
     * A reusable item. [canMoveUp] and [canMoveDown] say whether Move up/down is offered: there is a neighbour in the
     * same section. [moveUpIndex] and [moveDownIndex] are the target positions for
     * [app.dayflow.data.ListOperations.moveItem].
     */
    data class Item(val item: ListItem, val moveUpIndex: Int?, val moveDownIndex: Int?) : ListItemRow {
        override val key: String get() = "item-${item.id.value}"
        val canMoveUp: Boolean get() = moveUpIndex != null
        val canMoveDown: Boolean get() = moveDownIndex != null
    }

    /** A List's "Done (N)" toggle; the section starts collapsed. */
    data class DoneHeader(val count: Int, val isExpanded: Boolean) : ListItemRow {
        override val key: String get() = "items-done"
    }
}

/**
 * A list's rows from [items] (in position order). A [ListKind.LIST] shows its unchecked items, then "Done (N)" when any
 * are checked (a checked unlinked item or a linked item whose task is completed), with those items only while
 * [isDoneExpanded]. A Shopping list or Checklist has no check-off, so it shows every item in order. "No items yet."
 * replaces an empty list. Move up/down target the neighbouring item of the same section, so the move is always visible.
 */
fun listDetailRows(items: List<ListItem>, kind: ListKind, isDoneExpanded: Boolean): List<ListItemRow> = buildList {
    val ordered = items.sortedBy { it.position }
    if (ordered.isEmpty()) {
        add(ListItemRow.Empty)
        return@buildList
    }
    if (!kind.supportsCheckOff) {
        addSection(ordered)
        return@buildList
    }
    val (done, open) = ordered.partition { it.isChecked }
    addSection(open)
    if (done.isNotEmpty()) {
        add(ListItemRow.DoneHeader(done.size, isDoneExpanded))
        if (isDoneExpanded) addSection(done)
    }
}

private fun MutableList<ListItemRow>.addSection(section: List<ListItem>) {
    section.forEachIndexed { index, item ->
        add(
            ListItemRow.Item(
                item = item,
                moveUpIndex = section.getOrNull(index - 1)?.position,
                moveDownIndex = section.getOrNull(index + 1)?.position,
            ),
        )
    }
}

/** One row of an active trip. The screen renders [tripRows] in order. */
sealed interface TripRow {
    val key: String

    /** A trip item: a usual item's snapshot or a one-off extra. */
    data class Item(val item: TripItem) : TripRow {
        override val key: String get() = "trip-${item.id.value}"
    }

    /** "Bought (N)" (Checklist: "Done (N)") above the bought rows while shopping. */
    data class BoughtHeader(val count: Int) : TripRow {
        override val key: String get() = "trip-bought"
    }

    /** No items to show (an empty trip, or every item skipped while shopping). */
    data object Empty : TripRow {
        override val key: String get() = "trip-empty"
    }
}

/**
 * A trip's rows. While preparing: every row in order, skipped ones included (a tap skips or includes it). While in
 * progress: only rows that are not skipped; the ones not bought first, then "Bought (N)" and the bought ones, each in
 * trip order (AC-66, AC-67).
 */
fun tripRows(trip: Trip): List<TripRow> = buildList {
    when (trip.phase) {
        TripPhase.PREPARING -> trip.items.forEach { add(TripRow.Item(it)) }
        TripPhase.IN_PROGRESS -> {
            val (bought, open) = trip.items.filter { !it.skipped }.partition { it.isBought }
            open.forEach { add(TripRow.Item(it)) }
            if (bought.isNotEmpty()) {
                add(TripRow.BoughtHeader(bought.size))
                bought.forEach { add(TripRow.Item(it)) }
            }
        }
    }
    if (isEmpty()) add(TripRow.Empty)
}

/** The chosen trip items (not skipped) that are not bought yet; finishing asks first while there are any. */
fun Trip.unboughtCount(): Int = items.count { !it.skipped && !it.isBought }

/** The heading of an import group: the Inbox, or a week. */
sealed interface ImportGroup {
    data object Inbox : ImportGroup

    data class Week(val week: WeekStart) : ImportGroup
}

/** One row of "Add from tasks". The screen renders [importRows] in order. */
sealed interface ImportRow {
    val key: String

    /** "No tasks to add yet." */
    data object Empty : ImportRow {
        override val key: String get() = "import-empty"
    }

    /** A group heading with the number of tasks in it. */
    data class Header(val group: ImportGroup, val count: Int) : ImportRow {
        override val key: String
            get() = when (group) {
                ImportGroup.Inbox -> "import-inbox"
                is ImportGroup.Week -> "import-week-${group.week}"
            }
    }

    /**
     * A candidate task with its selection checkbox (never completion). [isAlreadyOnList] when its trimmed title
     * exactly matches an item on the list (case-sensitive); such a task can still be selected and is then skipped and
     * counted.
     */
    data class Item(val task: Task, val isSelected: Boolean, val isAlreadyOnList: Boolean) : ImportRow {
        override val key: String get() = "import-${task.id.value}"
    }
}

/**
 * The import's rows (AC-71): every candidate in [ImportCandidateOrder], grouped "Inbox" first, then weeks newest first,
 * each group headed with its count; inside a group unfinished tasks come first, then completed ones. [existingTitles]
 * are the list's item titles; [selection] the selected task ids.
 */
fun importRows(candidates: List<Task>, existingTitles: Collection<String>, selection: Set<TaskId>): List<ImportRow> =
    buildList {
        if (candidates.isEmpty()) {
            add(ImportRow.Empty)
            return@buildList
        }
        val existing = existingTitles.mapTo(HashSet()) { it.trim() }
        val groups = candidates.sortedWith(ImportCandidateOrder).groupBy { it.weekStart }
        groups.forEach { (week, tasks) ->
            add(ImportRow.Header(if (week == null) ImportGroup.Inbox else ImportGroup.Week(week), tasks.size))
            tasks.forEach { task ->
                add(ImportRow.Item(task, task.id in selection, task.title.trim() in existing))
            }
        }
    }
