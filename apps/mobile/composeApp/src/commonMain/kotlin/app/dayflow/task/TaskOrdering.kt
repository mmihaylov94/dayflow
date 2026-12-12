package app.dayflow.task

import kotlinx.datetime.LocalDate

/**
 * The planned-day sort key of [TaskPlanOrder] (V2): the planned day ([Task.dueDate]) only. Undated rows, undated
 * Daily and Choose-days occurrences included, have none and sort last.
 */
val Task.planSortDay: LocalDate? get() = dueDate

/**
 * The V2 plan order (V2 spec section 1): planned day ascending (none last), then [Task.priority] High to Low, then
 * [Task.plannedTime] ascending (none last), then the occurrence date ascending (none last; only a tie-break, so an
 * undated occurrence stays in the undated tail), then [TaskId.value]. Creation time plays no part. It orders the
 * Planned today and Past planned day overview groups and, after their own keys, [TaskDisplayOrder] and
 * [TaskInboxOrder].
 *
 * Declared before the comparators built on it, so it is initialised first.
 */
val TaskPlanOrder: Comparator<Task> =
    compareBy<Task, LocalDate?>(nullsLast(naturalOrder())) { it.planSortDay }
        .thenBy { it.priority.rank }
        .thenBy(nullsLast(naturalOrder())) { it.plannedTime }
        .thenBy(nullsLast(naturalOrder())) { it.occurrence?.occurrenceDate }
        .thenBy { it.id.value }

/**
 * Display order within a week (D4, V2): catalog category order; then unfinished before completed (owner decision U1);
 * then [TaskPlanOrder] within each.
 *
 * [Category.ordinal] is used only for this in-memory sort and is never persisted.
 */
val TaskDisplayOrder: Comparator<Task> =
    compareBy<Task>({ it.category.ordinal }, { it.isCompleted }).then(TaskPlanOrder)

/** The due overview's order (Planned today, Past planned day): replaced by [TaskPlanOrder], which it now equals. */
val TaskDueOrder: Comparator<Task> get() = TaskPlanOrder
