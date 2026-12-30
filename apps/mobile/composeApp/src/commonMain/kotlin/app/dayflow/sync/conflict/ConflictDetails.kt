package app.dayflow.sync.conflict

import app.dayflow.task.ChangeScope
import app.dayflow.task.TaskDraft
import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime

/** What an entry is about. */
enum class ConflictItem { TASK, SUBTASK, SERIES, SERIES_SUBTASK, LIST, LIST_ITEM, GOAL, CATEGORY }

/** A row's value in a form a page can format. It holds no display text of its own. */
sealed interface ShownValue {
    data object None : ShownValue

    /** Has a value, but none a person can read, such as a place in an order. */
    data object Unreadable : ShownValue

    /** Text the user wrote, or for a column with fixed choices the choice's stored ID. */
    data class Text(val text: String) : ShownValue {
        override fun toString() = "Text"
    }

    data class Number(val value: Long) : ShownValue {
        override fun toString() = "Number"
    }

    data class Flag(val value: Boolean) : ShownValue
    data class Day(val date: LocalDate) : ShownValue
    data class Time(val time: LocalTime) : ShownValue
    data class DayTime(val at: LocalDateTime) : ShownValue
    data class Moment(val at: Instant) : ShownValue

    /** Another item. [name] is null when it does not exist here. */
    data class Reference(val item: ConflictItem, val id: String, val name: String?) : ShownValue {
        override fun toString() = "Reference(item=$item, id=$id)"
    }
}

/** [column] is the stored column's name, such as `due_date`. */
data class ConflictValue(val column: String, val value: ShownValue)

enum class RowChange { NONE, CREATED, UPDATED, DELETED }

/** One row of a version: all its [values], or for an update the changed ones. */
data class ConflictRow(val item: ConflictItem, val id: String, val name: String?, val change: RowChange, val values: List<ConflictValue>) {
    override fun toString() = "ConflictRow(item=$item, id=$id, change=$change, values=${values.size})"
}

/**
 * What the user had asked for: [type] is the change's stable ID, such as `series_split`; null for a change without one. [draft] is what
 * the editor held, without its subtasks, which are rows of [ConflictDetails.mine].
 */
data class ConflictChange(val type: String?, val scope: ChangeScope?, val occurrenceDate: LocalDate?, val draft: TaskDraft?) {
    override fun toString() = "ConflictChange(type=$type, scope=$scope)"
}

/**
 * One entry as its page shows it. [mine] is this device's version and [other] what the account has now. [unit] names the
 * one value a Field entry is about. [rule] is the rule that does not fit. [count] is the number of rows a notice sums up. With
 * [isRowMissing] the row is gone, so only Discard is left. [version] goes back with the choice. [isShortened]: a removed item was
 * too large to be kept whole, so Restore brings back only what [mine] shows, without some of its rows or notes.
 */
data class ConflictDetails(
    val id: String,
    val kind: ConflictKind,
    val code: String?,
    val createdAt: Instant,
    val item: ConflictItem,
    val itemId: String,
    val itemName: String?,
    val unit: String?,
    val mine: List<ConflictRow>,
    val other: List<ConflictRow>,
    val rule: String?,
    val change: ConflictChange?,
    val count: Int?,
    val isRowMissing: Boolean,
    val actions: List<ConflictAction>,
    val version: Int,
    val isShortened: Boolean = false,
) {
    /** Never the values. */
    override fun toString() = "ConflictDetails(id=$id, kind=$kind, code=$code, item=$item, itemId=$itemId, actions=$actions)"
}
