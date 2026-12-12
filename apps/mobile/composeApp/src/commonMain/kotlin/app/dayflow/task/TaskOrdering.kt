package app.dayflow.task

import kotlinx.datetime.LocalDate

/**
 * Display order within a week (D4): catalog category order; then unfinished tasks with a due date, earliest first;
 * then unfinished tasks without one; then completed tasks, whatever their due date (C-5). Ties go by oldest
 * [Task.createdAt] (not completion time), then [TaskId.value] as the stable tie-breaker.
 *
 * [Category.ordinal] is used only for this in-memory sort and is never persisted.
 */
val TaskDisplayOrder: Comparator<Task> = compareBy<Task>(
    { it.category.ordinal },
    {
        when {
            it.isCompleted -> 2
            it.dueDate == null -> 1
            else -> 0
        }
    },
    { if (it.isCompleted) null else it.dueDate },
    { it.createdAt },
    { it.id.value },
)

/** Order of the due overview: earliest [Task.dueDate] first, then oldest [Task.createdAt], then [TaskId.value]. */
val TaskDueOrder: Comparator<Task> = compareBy<Task>({ it.dueDate }, { it.createdAt }, { it.id.value })

/**
 * The planned-day sort key of [TaskPlanOrder] (V2): the planned day ([Task.dueDate]) only. Undated rows, undated
 * Daily and Choose-days occurrences included, have none and sort last.
 */
val Task.planSortDay: LocalDate? get() = dueDate

/**
 * V2 order (V2 spec section 1), defined for the v2 comparators and not used yet: planned day ascending (none last), then
 * [Task.priority] High to Low, then [Task.plannedTime] ascending (none last), then the occurrence date ascending (none
 * last; only a tie-break, so an undated occurrence stays in the undated tail), then [TaskId.value].
 */
val TaskPlanOrder: Comparator<Task> =
    compareBy<Task, LocalDate?>(nullsLast(naturalOrder())) { it.planSortDay }
        .thenBy { it.priority.rank }
        .thenBy(nullsLast(naturalOrder())) { it.plannedTime }
        .thenBy(nullsLast(naturalOrder())) { it.occurrence?.occurrenceDate }
        .thenBy { it.id.value }
