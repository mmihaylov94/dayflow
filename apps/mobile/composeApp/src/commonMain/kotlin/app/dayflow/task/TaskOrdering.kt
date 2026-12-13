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
 * Planned today and Past planned day overview groups and, after their own keys, [taskDisplayOrder] and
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
 * Display order within a week (D4, V2): catalog category order by [position] (the category's [Category.position];
 * [Int.MAX_VALUE] for an id not in the catalog, [categoryPositions]), then unfinished before completed (owner decision
 * U1), then [TaskPlanOrder] within each. The position is read with the tasks, never persisted on them.
 */
fun taskDisplayOrder(position: (CategoryId) -> Int): Comparator<Task> =
    compareBy<Task>({ position(it.categoryId) }, { it.isCompleted }).then(TaskPlanOrder)

/** The due overview's order (Planned today, Past planned day): replaced by [TaskPlanOrder], which it now equals. */
val TaskDueOrder: Comparator<Task> get() = TaskPlanOrder
