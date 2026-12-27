package app.dayflow.task

import app.dayflow.goals.GoalId
import kotlin.jvm.JvmInline
import kotlin.time.Instant
import kotlin.uuid.Uuid
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime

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
 * How a series repeats. Occurrences are computed on local dates from the series anchor, so the weekly rule ("Once per
 * week") keeps the anchor's weekday. [WEEKDAYS] ("Choose days") repeats on a set of weekdays every week; its days are
 * carried by [RepeatSchedule.weekdays].
 *
 * Persist [id] only. Never persist or parse the enum name or ordinal.
 */
enum class RepeatRule(val id: String) {
    DAILY("daily"),
    WEEKLY("weekly"),
    WEEKDAYS("weekdays"),
    ;

    companion object {
        /** Exact, case-sensitive match on [id]; null when unknown. */
        fun fromId(id: String): RepeatRule? = entries.firstOrNull { it.id == id }
    }
}

/**
 * A repeat as the editor and storage see it: the [rule] and, for [RepeatRule.WEEKDAYS] only, the selected [weekdays].
 *
 * Invariant: [weekdays] is non-empty if and only if [rule] is [RepeatRule.WEEKDAYS]. An editor state with "Choose days"
 * and no day selected is not a schedule; the editor reports it as [TaskInputError.NoWeekdays] before building a draft.
 */
data class RepeatSchedule(val rule: RepeatRule, val weekdays: Set<DayOfWeek> = emptySet()) {
    init {
        require((rule == RepeatRule.WEEKDAYS) == weekdays.isNotEmpty()) {
            "Weekdays must be set for, and only for, the weekdays rule (rule ${rule.id}, ${weekdays.size} days)"
        }
    }
}

/**
 * A task's priority (V2). Persist [id] only; [rank] is the in-memory sort key (High first). Never persist the name or
 * ordinal.
 */
enum class TaskPriority(val id: String, val rank: Int) {
    HIGH("high", 0),
    MEDIUM("medium", 1),
    LOW("low", 2),
    ;

    companion object {
        /** Exact, case-sensitive match on [id]; null when unknown. */
        fun fromId(id: String): TaskPriority? = entries.firstOrNull { it.id == id }
    }
}

/**
 * How a repeat ends (V2). Validated by the write boundary, not here: [AfterCount] may hold an out-of-range count and
 * [OnDate] a date before the first slot.
 */
sealed interface RepeatEnd {
    /** The repeat has no end. */
    data object Never : RepeatEnd

    /** The repeat ends on [date], an inclusive local day. */
    data class OnDate(val date: LocalDate) : RepeatEnd

    /** The repeat ends after [count] slots, the first one included. */
    data class AfterCount(val count: Int) : RepeatEnd
}

/** The stored kind of a repeat end in an editor draft. Persist [id] only, never the enum name or ordinal. */
enum class RepeatEndKind(val id: String) {
    NEVER("never"),
    UNTIL("until"),
    COUNT("count"),
    ;

    companion object {
        /** Exact, case-sensitive match on [id]; null when unknown. */
        fun fromId(id: String): RepeatEndKind? = entries.firstOrNull { it.id == id }
    }
}

/** The smallest "After N" count a repeat end accepts. */
const val MIN_REPEAT_COUNT: Int = 1

/** The largest "After N" count a repeat end accepts. */
const val MAX_REPEAT_COUNT: Int = 999

/**
 * A task's place in a recurring series. [occurrenceDate] is the row's key within the series; it changes only when the
 * row moves to a new series. [seriesUntil] is the series' last date, inclusive, or null while it repeats indefinitely.
 * [chainContinues] is whether a later piece of the same recurring task (a series split off after this occurrence) is
 * still active (C-13). [chainActiveAfter] is whether another active piece of the chain covers this occurrence's chain
 * position: it starts on or before it and has no end or ends on or after it. That happens to a row left outside its
 * own series' range, such as completed history past a split; adding a repeat there replaces that piece from this
 * position on, so the editor asks first. [weekdays] are the series' selected days, set for, and only for,
 * [RepeatRule.WEEKDAYS] (the [RepeatSchedule] invariant).
 *
 * [end] is how the chain ends as the editor shows it (V2), and [endDate] the chain's effective inclusive last occurrence
 * date for display ("· ends {date}"): null exactly when [end] is [RepeatEnd.Never], and equal to [RepeatEnd.OnDate.date]
 * for a date end.
 */
data class Occurrence(
    val seriesId: SeriesId,
    val occurrenceDate: LocalDate,
    val rule: RepeatRule,
    val seriesUntil: LocalDate?,
    val chainContinues: Boolean = false,
    val chainActiveAfter: Boolean = false,
    val weekdays: Set<DayOfWeek> = emptySet(),
    val end: RepeatEnd = RepeatEnd.Never,
    val endDate: LocalDate? = null,
) {
    /** The series' repeat as a draft carries it; construction enforces the [RepeatSchedule] invariant. */
    val schedule: RepeatSchedule get() = RepeatSchedule(rule, weekdays)

    init {
        require((rule == RepeatRule.WEEKDAYS) == weekdays.isNotEmpty()) {
            "Weekdays must be set for, and only for, the weekdays rule (rule ${rule.id}, ${weekdays.size} days)"
        }
        require((end == RepeatEnd.Never) == (endDate == null)) {
            "An end date is set for, and only for, a repeat that ends (end $end, end date $endDate)"
        }
        require(end !is RepeatEnd.OnDate || end.date == endDate) {
            "A date end's end date is its date (end $end, end date $endDate)"
        }
    }

    /**
     * True while the series has a grid date after this occurrence on or before [seriesUntil] (C-7), or a later piece
     * of its chain is active (C-13). False once the recurring task was stopped at this occurrence, or split or deleted
     * from a later one with nothing active after it (F-5).
     */
    val repeatsAfter: Boolean
        get() = seriesUntil == null || nextOccurrenceDate(schedule, occurrenceDate) <= seriesUntil || chainContinues
}

/**
 * A stored task. [completedAt] is the only completion state: null means incomplete.
 * Instants are UTC with millisecond precision; [weekStart] is the assigned calendar week, or null while the task is in
 * the Inbox (never for a task linked to a series), and [dueDate] the planned day (V2; the v1.1 deadline), an optional
 * local date independent of the week. [occurrence] is set when the task belongs to a recurring series. [reminderAt] is
 * the optional reminder, a local wall-clock date and time at minute precision, independent of the week and the
 * deadline. [categoryId] is the task's category by stable id (V2 section 3); it may name a category no longer in the
 * catalog, which then renders as "Unknown category" (AC-CS14). [reopenedAt] is when the task was last reopened (its completion cleared), or null if it never was; only a
 * reopen sets it (F1-1). [contentMode] is what the Notes slot stores (U-2); [checklistProgress] is set for a checklist
 * task and null for a notes task. [priority] is the task's priority (V2, Medium by default). [plannedTime] is the
 * wall-clock time on the planned day [dueDate], at minute precision; null without a day. [goalId] is the one goal the
 * task is linked to (V2 section 4), or null; only this task carries it, never its series or other occurrences.
 */
data class Task(
    val id: TaskId,
    val title: String,
    val categoryId: CategoryId,
    val notes: String?,
    val weekStart: WeekStart?,
    val createdAt: Instant,
    val updatedAt: Instant,
    val completedAt: Instant?,
    val dueDate: LocalDate? = null,
    val occurrence: Occurrence? = null,
    val reminderAt: LocalDateTime? = null,
    val reopenedAt: Instant? = null,
    val contentMode: TaskContentMode = TaskContentMode.NOTES,
    val checklistProgress: ChecklistProgress? = null,
    val priority: TaskPriority = TaskPriority.MEDIUM,
    val plannedTime: LocalTime? = null,
    val goalId: GoalId? = null,
) {
    val isCompleted: Boolean get() = completedAt != null

    /** Whether the task has no week: it is in the Inbox. */
    val isInInbox: Boolean get() = weekStart == null

    /** Whether the task's series repeats after it; edits and deletes then offer a scope. */
    val isRecurring: Boolean get() = occurrence?.repeatsAfter == true
}

/**
 * Raw task-editor input for create and edit. [title], [categoryId] and [notes] are validated by
 * [validateTaskInput] before anything is stored. A null [weekStart] puts the task in the Inbox. [reminderAt] is stored
 * at minute precision ([reminderMinute]). [contentMode] selects what is stored in the Notes slot (U-2): [notes] or the
 * [checklist] items in draft order, which [validateTaskDraft] checks together with the week-bounded deadline.
 *
 * A repeat's deadline is optional (schema v7): an undated repeat generates undated occurrences ([seriesStart]).
 *
 * V2: [dueDate] is the planned day. [priority] is the task's priority; [plannedTime] the wall-clock time on the planned
 * day; [repeatEnd] how the [repeat] ends.
 *
 * V2 section 4: [goalId] is the goal the saved task links to, or null. A save writes it to the edited or created row
 * only: the series template holds no goal, so generation and split pieces never copy it from this row (P-43); the one
 * exception is the same-date carry-over of a deleted occurrence's own link (D-114). A goal that no longer exists is
 * stored as no goal.
 *
 * [movedItems] are the [checklist] rows the user moved in the editor, latest last ([movesBehind]). Only the choice of the
 * sort keys a save writes depends on them; the order itself is always the one of [checklist].
 *
 * Preconditions, checked by every [app.dayflow.data.TaskOperations] implementation before any write:
 * - a non-null [repeat] requires a non-null [weekStart];
 * - when the save takes the series reminder template from the draft ([takesReminderTemplateFromDraft]), [reminderAt]
 *   is within the template window of its base ([reminderTemplateFor]). For a create, an added repeat or a restart the
 *   base is the deadline ([draftReminderFitsTemplate]) or, for an undated repeat, the edited row's occurrence date. For
 *   a "This and following" split ([splitsRecurringSeries]) only the placed reminder ([splitReminder]) is measured, from
 *   [SplitPlacement.reminderBase]: the deadline moved k weeks or, undated, the row's new occurrence date, never the
 *   draft's unmoved deadline (F002 G1).
 */
data class TaskDraft(
    val title: String,
    val categoryId: CategoryId?,
    val notes: String?,
    val weekStart: WeekStart?,
    val dueDate: LocalDate? = null,
    val repeat: RepeatSchedule? = null,
    val reminderAt: LocalDateTime? = null,
    val contentMode: TaskContentMode = TaskContentMode.NOTES,
    val checklist: List<ChecklistDraftItem> = emptyList(),
    val priority: TaskPriority = TaskPriority.MEDIUM,
    val plannedTime: LocalTime? = null,
    val repeatEnd: RepeatEnd = RepeatEnd.Never,
    val goalId: GoalId? = null,
    val movedItems: List<ChecklistItemId> = emptyList(),
)

/**
 * The order of [app.dayflow.data.TaskOperations.observeInbox] (the Backlog, V2): unfinished before completed (owner
 * decision U1), then [TaskPlanOrder] within each.
 */
val TaskInboxOrder: Comparator<Task> = compareBy<Task> { it.isCompleted }.then(TaskPlanOrder)

/** The order of [app.dayflow.data.TaskOperations.observeCompleted]: latest [Task.completedAt] first, then [TaskId.value]. */
val TaskCompletedOrder: Comparator<Task> =
    compareByDescending<Task> { it.completedAt }.thenBy { it.id.value }

/**
 * The order of [app.dayflow.data.TaskOperations.observeUnfinishedBefore]: oldest [Task.weekStart] first, then
 * [taskDisplayOrder] with the catalog [position]s within a week (unknown categories last).
 */
fun taskReviewOrder(position: (CategoryId) -> Int): Comparator<Task> =
    compareBy<Task> { it.weekStart }.then(taskDisplayOrder(position))

/** Which occurrences of a recurring task an edit or delete affects. Ignored for tasks that do not repeat. */
enum class ChangeScope { THIS_OCCURRENCE, THIS_AND_FOLLOWING }
