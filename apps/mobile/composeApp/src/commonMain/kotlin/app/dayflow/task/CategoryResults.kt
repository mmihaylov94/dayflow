package app.dayflow.task

/**
 * Outcome of creating, renaming or moving a category ([app.dayflow.data.CategoryOperations]). Storage failures are
 * thrown, never returned.
 */
sealed interface CategoryWriteResult {
    /** A real change was saved; [category] is as stored after it. */
    data class Saved(val category: Category) : CategoryWriteResult

    /** The request matched the stored category (a retried create, the same name, the same position); nothing written. */
    data class Unchanged(val category: Category) : CategoryWriteResult

    /** The trimmed name is empty; nothing written. */
    data object NameBlank : CategoryWriteResult

    /** The trimmed name has [codePoints] code points, more than [max]; nothing written. */
    data class NameTooLong(val codePoints: Int, val max: Int) : CategoryWriteResult

    /** Another category already has this name, compared case-insensitively ([categoryNameKey]); nothing written. */
    data class NameDuplicate(val existingName: String) : CategoryWriteResult

    /** No category has the id (rename, move); nothing written. */
    data object NotFound : CategoryWriteResult

    /** Another writer changed the same [units] as this edit; nothing written. [mine] and [stored] show both values. */
    data class Conflicts(val units: List<UnitConflict>, val mine: Category, val stored: Category) : CategoryWriteResult
}

/**
 * What refers to a category: [tasks] task rows (every week, the Backlog and history), [completedTasks] of them
 * completed, [series] repeating series rows and [drafts] stored editor drafts (0 or 1) whose current or initial category
 * it is.
 */
data class CategoryUsage(val tasks: Int, val completedTasks: Int, val series: Int, val drafts: Int) {
    /** Whether anything refers to the category, so a delete needs a replacement. */
    val isUsed: Boolean get() = tasks > 0 || series > 0 || drafts > 0

    companion object {
        val NONE: CategoryUsage = CategoryUsage(tasks = 0, completedTasks = 0, series = 0, drafts = 0)
    }
}

/** Outcome of deleting a category ([app.dayflow.data.CategoryOperations.deleteCategory]). */
sealed interface DeleteCategoryResult {
    /**
     * The category was deleted in one transaction; [usage] is what was moved to [replacement] (null when nothing
     * referred to it and no replacement was given).
     */
    data class CategoryDeleted(val usage: CategoryUsage, val replacement: CategoryId?) : DeleteCategoryResult

    /** It is the only category; nothing written (AC-CS7). */
    data object LastCategory : DeleteCategoryResult

    /**
     * What refers to it now differs, in any field, from the usage the caller confirmed; nothing written. [usage] is the
     * current usage, to show and confirm again (F001).
     */
    data class ImpactChanged(val usage: CategoryUsage) : DeleteCategoryResult

    /** Something refers to it and no replacement was given; nothing written (AC-CS8). */
    data class ReplacementRequired(val usage: CategoryUsage) : DeleteCategoryResult

    /** The replacement is the deleted category itself or is not in the catalog; nothing written. */
    data object ReplacementInvalid : DeleteCategoryResult

    /** No category has the id; nothing written. */
    data object NotFound : DeleteCategoryResult
}
