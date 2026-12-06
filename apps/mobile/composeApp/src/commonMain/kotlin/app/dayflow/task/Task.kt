package app.dayflow.task

import kotlin.jvm.JvmInline
import kotlin.time.Instant
import kotlin.uuid.Uuid
import kotlinx.datetime.LocalDate

/** Stable task identifier: a canonical lowercase UUID string, generated once and never changed. */
@JvmInline
value class TaskId(val value: String) {
    override fun toString(): String = value

    companion object {
        fun random(): TaskId = TaskId(Uuid.random().toString())
    }
}

/** Stable recurring-series identifier: a canonical lowercase UUID string, generated once and never changed. */
@JvmInline
value class SeriesId(val value: String) {
    override fun toString(): String = value

    companion object {
        fun random(): SeriesId = SeriesId(Uuid.random().toString())
    }
}

/**
 * How a series repeats. Occurrences are computed on local dates from the series anchor, so the weekly rule keeps the
 * anchor's weekday.
 *
 * Persist [id] only. Never persist or parse the enum name or ordinal.
 */
enum class RepeatRule(val id: String) {
    DAILY("daily"),
    WEEKLY("weekly"),
    ;

    companion object {
        /** Exact, case-sensitive match on [id]; null when unknown. */
        fun fromId(id: String): RepeatRule? = entries.firstOrNull { it.id == id }
    }
}

/**
 * A task's place in a recurring series. [occurrenceDate] is the row's key within the series; it changes only when the
 * row moves to a new series. [seriesUntil] is the series' last date, inclusive, or null while it repeats indefinitely.
 * [chainContinues] is whether a later piece of the same recurring task (a series split off after this occurrence) is
 * still active (C-13). [chainActiveAfter] is whether another active piece of the chain covers this occurrence's chain
 * position: it starts on or before it and has no end or ends on or after it. That happens to a row left outside its
 * own series' range, such as completed history past a split; adding a repeat there replaces that piece from this
 * position on, so the editor asks first.
 */
data class Occurrence(
    val seriesId: SeriesId,
    val occurrenceDate: LocalDate,
    val rule: RepeatRule,
    val seriesUntil: LocalDate?,
    val chainContinues: Boolean = false,
    val chainActiveAfter: Boolean = false,
) {
    /**
     * True while the series has a grid date after this occurrence on or before [seriesUntil] (C-7), or a later piece
     * of its chain is active (C-13). False once the recurring task was stopped at this occurrence, or split or deleted
     * from a later one with nothing active after it (F-5).
     */
    val repeatsAfter: Boolean
        get() = seriesUntil == null || nextOccurrenceDate(rule, occurrenceDate) <= seriesUntil || chainContinues
}

/**
 * A stored task. [completedAt] is the only completion state: null means incomplete.
 * Instants are UTC with millisecond precision; [weekStart] is the assigned calendar week and [dueDate] the optional
 * local-date deadline, independent of the week. [occurrence] is set when the task belongs to a recurring series.
 */
data class Task(
    val id: TaskId,
    val title: String,
    val category: Category,
    val notes: String?,
    val weekStart: WeekStart,
    val createdAt: Instant,
    val updatedAt: Instant,
    val completedAt: Instant?,
    val dueDate: LocalDate? = null,
    val occurrence: Occurrence? = null,
) {
    /** The persisted catalog key of [category]. */
    val categoryId: String get() = category.id

    val isCompleted: Boolean get() = completedAt != null

    /** Whether the task's series repeats after it; edits and deletes then offer a scope. */
    val isRecurring: Boolean get() = occurrence?.repeatsAfter == true
}

/**
 * Raw task-editor input for create and edit. [title], [categoryId] and [notes] are validated by
 * [validateTaskInput] before anything is stored.
 *
 * Precondition, checked by every [app.dayflow.data.TaskOperations] implementation before any write: a non-null
 * [repeat] requires a non-null [dueDate], which becomes the series anchor.
 */
data class TaskDraft(
    val title: String,
    val categoryId: String?,
    val notes: String?,
    val weekStart: WeekStart,
    val dueDate: LocalDate? = null,
    val repeat: RepeatRule? = null,
)

/** Which occurrences of a recurring task an edit or delete affects. Ignored for tasks that do not repeat. */
enum class ChangeScope { THIS_OCCURRENCE, THIS_AND_FOLLOWING }
