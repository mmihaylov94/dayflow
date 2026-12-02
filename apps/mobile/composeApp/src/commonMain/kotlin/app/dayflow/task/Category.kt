package app.dayflow.task

/**
 * The fixed v1 category catalog. Declaration order is the display and grouping order.
 *
 * Persist [id] only. Never persist or parse the enum name or ordinal: future category management
 * must be able to keep existing task associations.
 */
enum class Category(val id: String, val displayName: String) {
    WORK_TASKS("work_tasks", "Work Tasks"),
    PERSONAL_DEVELOPMENT("personal_development", "Personal Development"),
    EVENTS("events", "Events"),
    SHOPPING("shopping", "Shopping"),
    RANDOM("random", "Random"),
    FITNESS("fitness", "Fitness"),
    ;

    companion object {
        /** Exact, case-sensitive match on [id]; null when not in the catalog. */
        fun fromId(id: String): Category? = entries.firstOrNull { it.id == id }
    }
}
