package app.dayflow.task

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
