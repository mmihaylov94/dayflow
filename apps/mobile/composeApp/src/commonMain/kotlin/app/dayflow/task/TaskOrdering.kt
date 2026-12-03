package app.dayflow.task

/**
 * Display order within a week: catalog category order, then incomplete before complete, then oldest
 * [Task.createdAt] first (completed tasks too, not by completion time), then [TaskId.value] as the stable tie-breaker.
 *
 * [Category.ordinal] is used only for this in-memory sort and is never persisted.
 */
val TaskDisplayOrder: Comparator<Task> = compareBy<Task>(
    { it.category.ordinal },
    { it.completedAt != null },
    { it.createdAt },
    { it.id.value },
)
