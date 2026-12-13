package app.dayflow.planner

import app.dayflow.task.Category
import app.dayflow.task.categoryName
import kotlinx.datetime.LocalDate

/** One row of the completion history. The screen renders [historyRows] in order. */
sealed interface HistoryRow {
    /** A stable list key, unique within the history's rows. */
    val key: String

    /** The heading of the tasks completed on local [date]: "Today", "Yesterday" or "Fri 4 Dec 2026". */
    data class DateHeader(val date: LocalDate) : HistoryRow {
        override val key: String get() = "history-date-$date"
    }

    /** A completed task. Tapping opens its editor; there is no completion control (C-12). */
    data class Item(val entry: HistoryEntry) : HistoryRow {
        override val key: String get() = "history-${entry.task.id.value}"
    }
}

/**
 * The history's rows: [entries] (newest first) grouped by their local completion date, each group led by its heading,
 * keeping the given order (AC-43).
 */
fun historyRows(entries: List<HistoryEntry>): List<HistoryRow> = buildList {
    var date: LocalDate? = null
    entries.forEach { entry ->
        val day = entry.completedAt.date
        if (day != date) {
            add(HistoryRow.DateHeader(day))
            date = day
        }
        add(HistoryRow.Item(entry))
    }
}

/**
 * A history row's detail line: the category's current name in [categories] ("Unknown category" when it is not there)
 * and the local completion time, for example "Work Tasks · 14:32".
 */
fun HistoryEntry.detailText(categories: List<Category>): String =
    PlannerText.historyDetail(categories.categoryName(task.categoryId), formatClockTime(completedAt.time))

/**
 * A history row's due label, the date in [dates]: the plain label (never "Past planned day", C-4) for an occurrence of a
 * repeating task with a due date, otherwise null.
 */
fun HistoryEntry.dueLabel(today: LocalDate, dates: TaskDateFormat): String? {
    val due = task.dueDate ?: return null
    if (task.occurrence == null) return null
    return formatDueLabel(due, today, completed = true, dates)
}
