package app.dayflow.data

import app.dayflow.task.Category
import app.dayflow.task.CategoryColor
import app.dayflow.task.CategoryIcon
import app.dayflow.task.CategoryId
import app.dayflow.task.CategoryUsage
import app.dayflow.task.CategoryWriteResult
import app.dayflow.task.DeleteCategoryResult
import app.dayflow.task.EditContext
import kotlinx.coroutines.flow.Flow

/**
 * The single authoritative category catalog (V2 section 3). [CategoryRepository] is the production implementation.
 *
 * Every implementation, test fakes included, honours this contract:
 * - [observeCategories] emits the catalog in position order on collection and after every committed change to it, and
 *   delivers storage errors through the Flow. Every consumer (planner, Lists, Categories, search) collects it for its
 *   lifetime, so a change shows everywhere without a restart.
 * - Names are validated by `validateCategoryName` (trimmed, non-blank, at most 40 code points) and must be unique
 *   case-insensitively (`categoryNameKey`); a refused name writes nothing.
 * - A request that matches the stored state writes nothing and returns [CategoryWriteResult.Unchanged].
 * - Storage failures are thrown, never returned as an outcome.
 * - [CategoryRepository] checks the data epoch first inside every write transaction (D-147, AC3.8): a write launched
 *   under a superseded `DataEpoch` throws `DataSupersededException` and writes nothing.
 * - Preconditions throw [IllegalArgumentException] before any write: [moveCategory] with `toIndex` outside
 *   `0 until count`.
 */
interface CategoryOperations {
    /** The catalog in position order. */
    fun observeCategories(): Flow<List<Category>>

    /** The category with [id], or null; one read (the reminder text uses it). */
    suspend fun getCategory(id: CategoryId): Category?

    /**
     * Appends a category named [name] (trimmed) with [icon] and [color] (Label and Plum by default). [id] is generated
     * once by the caller (`CategoryId.random()`), so a retried create whose first attempt landed returns
     * [CategoryWriteResult.Unchanged].
     */
    suspend fun createCategory(
        id: CategoryId,
        name: String,
        icon: CategoryIcon = CategoryIcon.DEFAULT,
        color: CategoryColor = CategoryColor.DEFAULT,
    ): CategoryWriteResult

    /**
     * Sets [id]'s name (trimmed), [icon] and [color] atomically, in one write transaction (AC3.2). A null [color] keeps
     * the stored color key as is, an unknown one included (AC3.10); a null [icon] likewise keeps the stored icon key
     * (repair R1 M1). Changing only the case of its own name is allowed;
     * a request equal to the stored name, icon and color returns [CategoryWriteResult.Unchanged] and writes nothing. The
     * id, position, task associations and collapse state stay.
     *
     * With [edit], the category the editor opened with, only what the user changed is saved
     * ([app.dayflow.task.mergeCategoryEdit]); a unit changed on both sides returns [CategoryWriteResult.Conflicts].
     */
    suspend fun updateCategory(
        id: CategoryId,
        name: String,
        icon: CategoryIcon?,
        color: CategoryColor?,
        edit: EditContext<Category>? = null,
    ): CategoryWriteResult

    /**
     * Renames [id] to [name] (trimmed), keeping its stored icon and color. Changing only the case of its own name is
     * allowed; the identical name returns [CategoryWriteResult.Unchanged]. The id, position, task associations and
     * collapse state stay. The default goes through [updateCategory]; [CategoryRepository] overrides it with a
     * name-only write, so an unknown stored icon key is not normalized either.
     */
    suspend fun renameCategory(id: CategoryId, name: String): CategoryWriteResult =
        getCategory(id)?.let { updateCategory(id, name, null, null) } ?: CategoryWriteResult.NotFound

    /** Moves [id] to [toIndex] in the catalog order, shifting the categories in between; one write. */
    suspend fun moveCategory(id: CategoryId, toIndex: Int): CategoryWriteResult

    /** What refers to [id] now (tasks, completed tasks, series, drafts), or null when no category has [id]. */
    suspend fun categoryUsage(id: CategoryId): CategoryUsage?

    /**
     * [categoryUsage] of [id] as a Flow: emits on collection and after every committed change to anything it counts
     * (tasks, series, the stored draft) or to the catalog, without a row cap; null once no category has [id]. Distinct
     * until changed. The Delete dialog collects it while it is open (F001).
     */
    fun observeCategoryUsage(id: CategoryId): Flow<CategoryUsage?>

    /**
     * Deletes [id] in one write transaction (AC-CS9), checking in this order and writing nothing when refused: no
     * category has [id] ([DeleteCategoryResult.NotFound]); it is the last category ([DeleteCategoryResult.LastCategory]);
     * the usage recomputed in the transaction differs in any field from [confirmed], the usage the user confirmed
     * ([DeleteCategoryResult.ImpactChanged] with the current usage); something refers to it and [replacement] is null
     * ([DeleteCategoryResult.ReplacementRequired]); [replacement] is [id] or unknown
     * ([DeleteCategoryResult.ReplacementInvalid]). Otherwise every task, series and stored draft reference (current and
     * initial category) moves to [replacement], its collapse row is removed, the category is deleted and the later
     * ones move up; a failure rolls everything back.
     */
    suspend fun deleteCategory(id: CategoryId, confirmed: CategoryUsage, replacement: CategoryId?): DeleteCategoryResult
}
