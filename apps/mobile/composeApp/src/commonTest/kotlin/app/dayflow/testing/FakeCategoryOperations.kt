package app.dayflow.testing

import app.dayflow.data.CategoryOperations
import app.dayflow.task.Category
import app.dayflow.task.CategoryIcon
import app.dayflow.task.CategoryId
import app.dayflow.task.CategoryNameValidation
import app.dayflow.task.CategoryPaint
import app.dayflow.task.CategoryUsage
import app.dayflow.task.CategoryWriteResult
import app.dayflow.task.DeleteCategoryResult
import app.dayflow.task.EditContext
import app.dayflow.task.MergeOutcome
import app.dayflow.task.categoryFrom
import app.dayflow.task.categoryNameKey
import app.dayflow.task.mergeCategoryEdit
import app.dayflow.task.validateCategoryName
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.emitAll

/**
 * In-memory [CategoryOperations] that honours the interface contract and mirrors [app.dayflow.data.CategoryRepository]'s
 * outcomes, starting from [initial] ([TestCategories.all] by default).
 *
 * When given [tasks], that fake orders and checks categories against this catalog, [categoryUsage] counts its tasks
 * (and their synthetic series) and [deleteCategory] reassigns them; [drafts] likewise has its stored draft counted and
 * reassigned. Without them usage counts nothing. Tests can stall writes with a gate, make calls throw and inspect what
 * was called.
 */
class FakeCategoryOperations(
    initial: List<Category> = TestCategories.all,
    private val tasks: FakeTaskOperations? = null,
    private val drafts: FakeEditorDraftStore? = null,
) : CategoryOperations {
    private val store = MutableStateFlow(renumbered(initial))

    init {
        tasks?.categories = { store.value }
    }

    /** The catalog in position order. */
    val categories: List<Category> get() = store.value

    /** Every create, update, rename, move and delete request, as a short description, in call order. */
    val writes = mutableListOf<String>()

    /** When set, every write waits for it before reading the catalog. */
    var writeGate: CompletableDeferred<Unit>? = null

    /** Thrown, one per call, by a write after its gate; nothing is written. */
    val writeFailures = ArrayDeque<Throwable>()

    /** Thrown by collections of [observeCategories] before their first emission, while set. */
    var failObserve: Throwable? = null

    /** Replaces the catalog (renumbered in the given order) and emits it. */
    fun setCategories(value: List<Category>) {
        store.value = renumbered(value)
    }

    override fun observeCategories(): Flow<List<Category>> = flow {
        failObserve?.let { throw it }
        emitAll(store)
    }

    override suspend fun getCategory(id: CategoryId): Category? = store.value.firstOrNull { it.id == id }

    override suspend fun createCategory(
        id: CategoryId,
        name: String,
        icon: CategoryIcon,
        color: CategoryPaint,
    ): CategoryWriteResult {
        writes += "create $id $name"
        beforeWrite()
        store.value.firstOrNull { it.id == id }?.let { return CategoryWriteResult.Unchanged(it) }
        val valid = when (val result = validateCategoryName(name)) {
            is CategoryNameValidation.Valid -> result
            CategoryNameValidation.Blank -> return CategoryWriteResult.NameBlank
            is CategoryNameValidation.TooLong ->
                return CategoryWriteResult.NameTooLong(result.codePoints, result.maxCodePoints)
        }
        store.value.firstOrNull { categoryNameKey(it.name) == valid.key }
            ?.let { return CategoryWriteResult.NameDuplicate(it.name) }
        val created = Category(id, valid.name, icon, store.value.size, color.key)
        store.value = store.value + created
        return CategoryWriteResult.Saved(created)
    }

    /** As the repository: one atomic write of name, icon and color; a null [icon] or [color] keeps the stored key. */
    override suspend fun updateCategory(
        id: CategoryId,
        name: String,
        icon: CategoryIcon?,
        color: CategoryPaint?,
        edit: EditContext<Category>?,
    ): CategoryWriteResult {
        writes += "update $id $name ${icon?.key ?: "-"} ${color?.key ?: "-"}"
        beforeWrite()
        val current = store.value.firstOrNull { it.id == id } ?: return CategoryWriteResult.NotFound
        val valid = when (val result = validateCategoryName(name)) {
            is CategoryNameValidation.Valid -> result
            CategoryNameValidation.Blank -> return CategoryWriteResult.NameBlank
            is CategoryNameValidation.TooLong ->
                return CategoryWriteResult.NameTooLong(result.codePoints, result.maxCodePoints)
        }
        val updated = if (edit == null) {
            categoryFrom(current, valid.name, icon, color)
        } else {
            val mine = categoryFrom(edit.baseline, valid.name, icon, color)
            when (val merge = mergeCategoryEdit(edit, mine, current)) {
                is MergeOutcome.Merged -> merge.value
                is MergeOutcome.Conflicts -> return CategoryWriteResult.Conflicts(merge.units, mine, current)
            }
        }
        store.value.firstOrNull { it.id != id && categoryNameKey(it.name) == categoryNameKey(updated.name) }
            ?.let { return CategoryWriteResult.NameDuplicate(it.name) }
        if (updated == current) return CategoryWriteResult.Unchanged(current)
        store.value = store.value.map { if (it.id == id) updated else it }
        return CategoryWriteResult.Saved(updated)
    }

    override suspend fun renameCategory(id: CategoryId, name: String): CategoryWriteResult {
        writes += "rename $id $name"
        beforeWrite()
        val current = store.value.firstOrNull { it.id == id } ?: return CategoryWriteResult.NotFound
        val valid = when (val result = validateCategoryName(name)) {
            is CategoryNameValidation.Valid -> result
            CategoryNameValidation.Blank -> return CategoryWriteResult.NameBlank
            is CategoryNameValidation.TooLong ->
                return CategoryWriteResult.NameTooLong(result.codePoints, result.maxCodePoints)
        }
        store.value.firstOrNull { it.id != id && categoryNameKey(it.name) == valid.key }
            ?.let { return CategoryWriteResult.NameDuplicate(it.name) }
        if (current.name == valid.name) return CategoryWriteResult.Unchanged(current)
        val renamed = current.copy(name = valid.name)
        store.value = store.value.map { if (it.id == id) renamed else it }
        return CategoryWriteResult.Saved(renamed)
    }

    override suspend fun moveCategory(id: CategoryId, toIndex: Int): CategoryWriteResult {
        writes += "move $id $toIndex"
        require(toIndex in store.value.indices) { "Index $toIndex is outside the catalog" }
        beforeWrite()
        val current = store.value.firstOrNull { it.id == id } ?: return CategoryWriteResult.NotFound
        if (current.position == toIndex) return CategoryWriteResult.Unchanged(current)
        val reordered = store.value.toMutableList().apply {
            remove(current)
            add(toIndex, current)
        }
        store.value = renumbered(reordered)
        return CategoryWriteResult.Saved(store.value.first { it.id == id })
    }

    override suspend fun categoryUsage(id: CategoryId): CategoryUsage? =
        if (store.value.none { it.id == id }) null else usageOf(id)

    /**
     * [categoryUsage] as a flow: re-counted after every change to the catalog, [tasks]' published tasks or [drafts]'
     * stored draft; null once [id] leaves the catalog; distinct until changed. Counts what [categoryUsage] counts.
     */
    override fun observeCategoryUsage(id: CategoryId): Flow<CategoryUsage?> {
        val taskChanges: Flow<Any?> = tasks?.observeAllWithSubtaskTitles() ?: flowOf(Unit)
        val draftChanges: Flow<Any?> = drafts?.storedFlow ?: flowOf(null)
        return combine(store, taskChanges, draftChanges) { catalog, _, _ ->
            if (catalog.none { it.id == id }) null else usageOf(id)
        }.distinctUntilChanged()
    }

    /** The usage passed as `confirmed` to [deleteCategory], in call order. */
    val confirmedUsages = mutableListOf<CategoryUsage>()

    override suspend fun deleteCategory(
        id: CategoryId,
        confirmed: CategoryUsage,
        replacement: CategoryId?,
    ): DeleteCategoryResult {
        writes += "delete $id ${replacement ?: "-"}"
        confirmedUsages += confirmed
        beforeWrite()
        if (store.value.none { it.id == id }) return DeleteCategoryResult.NotFound
        if (store.value.size == 1) return DeleteCategoryResult.LastCategory
        val usage = usageOf(id)
        // As the repository (F001): a usage other than the confirmed one writes nothing and is returned to confirm.
        if (usage != confirmed) return DeleteCategoryResult.ImpactChanged(usage)
        if (replacement == null) {
            if (usage.isUsed) return DeleteCategoryResult.ReplacementRequired(usage)
        } else if (replacement == id || store.value.none { it.id == replacement }) {
            return DeleteCategoryResult.ReplacementInvalid
        }
        if (replacement != null) {
            tasks?.reassignCategory(id, replacement)
            drafts?.reassignCategory(id, replacement)
        }
        store.value = renumbered(store.value.filterNot { it.id == id })
        return DeleteCategoryResult.CategoryDeleted(usage, replacement)
    }

    private suspend fun beforeWrite() {
        writeGate?.await()
        writeFailures.removeFirstOrNull()?.let { throw it }
    }

    private fun usageOf(id: CategoryId): CategoryUsage {
        val inCategory = tasks?.tasks.orEmpty().filter { it.categoryId == id }
        val draft = drafts?.stored
        return CategoryUsage(
            tasks = inCategory.size,
            completedTasks = inCategory.count { it.isCompleted },
            series = inCategory.mapNotNull { it.occurrence?.seriesId }.toSet().size,
            drafts = if (draft != null && (draft.category == id || draft.initialCategory == id)) 1 else 0,
        )
    }

    private fun renumbered(list: List<Category>): List<Category> =
        list.mapIndexed { index, category -> if (category.position == index) category else category.copy(position = index) }
}

/**
 * Deletes [id] confirming the usage it has now (one [CategoryOperations.categoryUsage] read, [CategoryUsage.NONE] when
 * it is gone), as a user confirming the dialog that shows the current impact. For tests whose subject is the delete's
 * outcome rather than a stale confirmation (F001).
 */
suspend fun CategoryOperations.deleteCategoryAsShown(id: CategoryId, replacement: CategoryId?): DeleteCategoryResult =
    deleteCategory(id, categoryUsage(id) ?: CategoryUsage.NONE, replacement)
