package app.dayflow.planner

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.dayflow.data.CategoryOperations
import app.dayflow.data.TaskSearchOperations
import app.dayflow.task.CompletionFilter
import app.dayflow.task.PlannedDayFilter
import app.dayflow.task.SchedulingFilter
import app.dayflow.task.TaskSearchQuery
import kotlinx.coroutines.flow.drop
import app.dayflow.task.CATEGORY_NAME_MAX_CODE_POINTS
import app.dayflow.task.Category
import app.dayflow.task.CategoryId
import app.dayflow.task.CategoryNameValidation
import app.dayflow.task.CategoryUsage
import app.dayflow.task.CategoryWriteResult
import app.dayflow.task.DeleteCategoryResult
import app.dayflow.task.countCodePoints
import app.dayflow.task.validateCategoryName
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** A name error in the create or rename dialog (AC-CS3, AC-CS4). */
sealed interface CategoryNameError {
    /** "Enter a name." (on Save). */
    data object Blank : CategoryNameError

    /** "Use 40 characters or fewer." (while typing and on Save). */
    data object TooLong : CategoryNameError

    /** "A category named “X” already exists." (on Save, from storage). */
    data class Duplicate(val existingName: String) : CategoryNameError

    /** "Couldn't save. Try again." */
    data object SaveFailed : CategoryNameError
}

/** The dialog open over Categories, if any. */
sealed interface CategoryDialog {
    /** Create ([id] null, "New category") or rename ("Rename category"). */
    data class Edit(val id: CategoryId?, val name: String, val error: CategoryNameError? = null, val isSaving: Boolean = false) :
        CategoryDialog

    /** "Keep at least one category." with OK (AC-CS7). */
    data object LastCategory : CategoryDialog

    /**
     * Delete [category]: unused ([usage] not used) asks "Delete “X”?"; used lists the impact and the other categories with
     * none preselected, and "Move and delete" waits for [replacement] (AC-CS6, AC-CS8). [failed] shows "Couldn't
     * delete. Try again.".
     */
    data class Delete(
        val category: Category,
        val usage: CategoryUsage,
        val replacement: CategoryId? = null,
        val isDeleting: Boolean = false,
        val failed: Boolean = false,
    ) : CategoryDialog
}

/** A snackbar message, shown once ([id] changes per message). */
data class CategoriesMessage(val id: Long, val text: String)

/** Everything Categories shows. [categories] is null while loading. [announcement] is a polite one-off (moves, adds). */
data class CategoriesUiState(
    val categories: List<Category>? = null,
    val loadFailed: Boolean = false,
    val dialog: CategoryDialog? = null,
    val message: CategoriesMessage? = null,
    val announcement: CategoriesMessage? = null,
    val isMoving: Boolean = false,
    /** Counts failed moves; the screen drops the order it showed for the drop when this changes (Minor 3). */
    val moveFailures: Int = 0,
)

/** The live counter and typing-time error of the name field: "n/40", or the too-long error while typing (decisions/003). */
fun CategoryDialog.Edit.liveError(): CategoryNameError? =
    error ?: if (countCodePoints(name.trim()) > CATEGORY_NAME_MAX_CODE_POINTS) CategoryNameError.TooLong else null

/**
 * The Categories screen's state holder (V2 section 3, AC-CS1 to AC-CS13): the ordered catalog from [categories], the
 * create and rename dialog (local validation, then the storage result, which also checks duplicates), one write per
 * reorder (drag drop, Move up or Move down, AC-CS5) with its polite announcement, and the delete flow (last category,
 * unused, used with a required replacement; one storage call, AC-CS6 to AC-CS10).
 */
class CategoriesViewModel(
    private val categories: CategoryOperations,
    coroutineScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    private val search: TaskSearchOperations? = null,
) : ViewModel(coroutineScope) {

    var uiState: CategoriesUiState by mutableStateOf(CategoriesUiState())
        private set

    private var nextMessageId = 1L
    private var observer: Job? = null

    /** Re-reads the open delete dialog's usage while it shows (plan section 6, repair round 1 Minor 5). */
    private var usageWatcher: Job? = null

    /** The latest usage re-read; a newer one cancels it, so an older count never overwrites a newer one (N3). */
    private var usageRefresh: Job? = null

    init {
        observe()
    }

    private fun observe() {
        observer?.cancel()
        observer = viewModelScope.launch {
            try {
                categories.observeCategories().collect { catalog ->
                    uiState = uiState.copy(categories = catalog, loadFailed = false)
                    // A category deleted elsewhere closes its rename or delete dialog.
                    val dialog = uiState.dialog
                    val gone = when (dialog) {
                        is CategoryDialog.Edit -> dialog.id != null && catalog.none { it.id == dialog.id }
                        is CategoryDialog.Delete -> !dialog.isDeleting && catalog.none { it.id == dialog.category.id }
                        else -> false
                    }
                    if (gone) {
                        uiState = uiState.copy(dialog = null)
                        stopUsageWatch()
                        post(PlannerText.CATEGORY_GONE_SHORT)
                    } else if (dialog is CategoryDialog.Delete) {
                        refreshUsage(dialog.category.id)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                uiState = uiState.copy(loadFailed = true)
            }
        }
    }

    /** Try again after a load failure. */
    fun retry() {
        uiState = uiState.copy(loadFailed = false, categories = null)
        observe()
    }

    fun startCreate() {
        stopUsageWatch()
        uiState = uiState.copy(dialog = CategoryDialog.Edit(id = null, name = ""))
    }

    fun startRename(id: CategoryId) {
        val category = uiState.categories?.firstOrNull { it.id == id } ?: return
        stopUsageWatch()
        uiState = uiState.copy(dialog = CategoryDialog.Edit(id = id, name = category.name))
    }

    /** Typing clears a Save-time error; the too-long error shows live ([liveError]). */
    fun updateName(name: String) {
        val dialog = uiState.dialog as? CategoryDialog.Edit ?: return
        if (dialog.isSaving) return
        uiState = uiState.copy(dialog = dialog.copy(name = name, error = null))
    }

    fun dismissDialog() {
        val dialog = uiState.dialog
        if ((dialog as? CategoryDialog.Edit)?.isSaving == true || (dialog as? CategoryDialog.Delete)?.isDeleting == true) return
        uiState = uiState.copy(dialog = null)
        stopUsageWatch()
    }

    /** Save (or IME Done): local validation first, then one write; storage checks duplicates (AC-CS3, AC-CS4). */
    fun save() {
        val dialog = uiState.dialog as? CategoryDialog.Edit ?: return
        if (dialog.isSaving) return
        when (validateCategoryName(dialog.name)) {
            CategoryNameValidation.Blank -> {
                uiState = uiState.copy(dialog = dialog.copy(error = CategoryNameError.Blank))
                return
            }
            is CategoryNameValidation.TooLong -> {
                uiState = uiState.copy(dialog = dialog.copy(error = CategoryNameError.TooLong))
                return
            }
            is CategoryNameValidation.Valid -> Unit
        }
        uiState = uiState.copy(dialog = dialog.copy(isSaving = true, error = null))
        viewModelScope.launch {
            val result = try {
                if (dialog.id == null) {
                    categories.createCategory(CategoryId.random(), dialog.name)
                } else {
                    categories.renameCategory(dialog.id, dialog.name)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            val current = uiState.dialog as? CategoryDialog.Edit
            fun fail(error: CategoryNameError) {
                uiState = uiState.copy(dialog = (current ?: dialog).copy(isSaving = false, error = error))
            }
            when (result) {
                null -> fail(CategoryNameError.SaveFailed)
                is CategoryWriteResult.Saved -> {
                    uiState = uiState.copy(dialog = null)
                    if (dialog.id == null) {
                        val count = (uiState.categories?.size ?: 0).coerceAtLeast(result.category.position + 1)
                        announce(PlannerText.categoryAdded(result.category.name, result.category.position + 1, count))
                    } else {
                        announce(PlannerText.categoryRenamed(result.category.name))
                    }
                }
                is CategoryWriteResult.Unchanged -> uiState = uiState.copy(dialog = null)
                CategoryWriteResult.NameBlank -> fail(CategoryNameError.Blank)
                is CategoryWriteResult.NameTooLong -> fail(CategoryNameError.TooLong)
                is CategoryWriteResult.NameDuplicate -> fail(CategoryNameError.Duplicate(result.existingName))
                CategoryWriteResult.NotFound -> {
                    uiState = uiState.copy(dialog = null)
                    post(PlannerText.CATEGORY_GONE_SHORT)
                }
            }
        }
    }

    /**
     * Moves [id] to [toIndex] (a drop, Move up or Move down): one write, then "{name} moved to position k of n" (AC-CS5). An out-of-range index or an unchanged place writes nothing.
     */
    fun move(id: CategoryId, toIndex: Int) {
        val list = uiState.categories ?: return
        val from = list.indexOfFirst { it.id == id }
        if (from < 0 || toIndex !in list.indices || toIndex == from || uiState.isMoving) return
        val name = list[from].name
        uiState = uiState.copy(isMoving = true)
        viewModelScope.launch {
            val result = try {
                categories.moveCategory(id, toIndex)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            uiState = uiState.copy(isMoving = false)
            when (result) {
                is CategoryWriteResult.Saved, is CategoryWriteResult.Unchanged ->
                    announce(PlannerText.categoryMoved(name, toIndex + 1, list.size))
                CategoryWriteResult.NotFound -> {
                    uiState = uiState.copy(moveFailures = uiState.moveFailures + 1)
                    post(PlannerText.CATEGORY_GONE_SHORT)
                }
                else -> {
                    uiState = uiState.copy(moveFailures = uiState.moveFailures + 1)
                    post(PlannerText.CATEGORY_MOVE_FAILED)
                }
            }
        }
    }

    /** Delete from the row menu: the last category is kept (AC-CS7); otherwise its usage decides the dialog. */
    fun requestDelete(id: CategoryId) {
        val list = uiState.categories ?: return
        val category = list.firstOrNull { it.id == id } ?: return
        if (list.size <= 1) {
            uiState = uiState.copy(dialog = CategoryDialog.LastCategory)
            return
        }
        viewModelScope.launch {
            val usage = try {
                categories.categoryUsage(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                post(PlannerText.CATEGORY_DELETE_FAILED)
                return@launch
            }
            if (usage == null) {
                post(PlannerText.CATEGORY_GONE_SHORT)
            } else {
                uiState = uiState.copy(dialog = CategoryDialog.Delete(category, usage))
                watchUsage(id)
            }
        }
    }

    /** Stops re-reading usage; called on every path that closes or replaces the Delete dialog (N3). */
    private fun stopUsageWatch() {
        usageWatcher?.cancel()
        usageWatcher = null
        usageRefresh?.cancel()
        usageRefresh = null
    }

    /**
     * While the delete dialog for [id] shows, every change to the tasks in that category (observed through [search],
     * which emits on task writes) re-reads its usage, so the impact counts stay current. Catalog emissions re-read it
     * too ([observe]). Series and draft changes alone are not observed, and the change signal is a search capped at
     * 300 rows, so a change beyond the first 300 tasks of the category does not refresh the shown counts either; the
     * repository recomputes the usage inside the delete transaction and answers a changed one with
     * [DeleteCategoryResult.ReplacementRequired].
     */
    private fun watchUsage(id: CategoryId) {
        usageWatcher?.cancel()
        val source = search ?: return
        usageWatcher = viewModelScope.launch {
            val query = TaskSearchQuery(
                text = "",
                categories = setOf(id),
                priorities = emptySet(),
                status = CompletionFilter.ALL,
                scheduling = SchedulingFilter.All,
                plannedDay = PlannedDayFilter.ANY,
            )
            try {
                source.observeSearch(query).drop(1).collect { refreshUsage(id) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Kept: the counts shown stay; the delete still recomputes them.
            }
        }
    }

    private fun refreshUsage(id: CategoryId) {
        usageRefresh?.cancel()
        usageRefresh = viewModelScope.launch {
            val usage = try {
                categories.categoryUsage(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return@launch
            } ?: return@launch
            val dialog = uiState.dialog as? CategoryDialog.Delete ?: return@launch
            if (dialog.category.id != id || dialog.isDeleting || dialog.usage == usage) return@launch
            // A replacement chosen for a used category stays chosen; one that is no longer needed is kept harmlessly.
            uiState = uiState.copy(dialog = dialog.copy(usage = usage))
        }
    }

    fun selectReplacement(id: CategoryId) {
        val dialog = uiState.dialog as? CategoryDialog.Delete ?: return
        if (dialog.isDeleting) return
        uiState = uiState.copy(dialog = dialog.copy(replacement = id, failed = false))
    }

    /** "Delete" or "Move and delete": one storage call that moves everything and deletes (AC-CS9). */
    fun confirmDelete() {
        val dialog = uiState.dialog as? CategoryDialog.Delete ?: return
        if (dialog.isDeleting || (dialog.usage.isUsed && dialog.replacement == null)) return
        uiState = uiState.copy(dialog = dialog.copy(isDeleting = true, failed = false))
        val replacementName = dialog.replacement?.let { r -> uiState.categories?.firstOrNull { it.id == r }?.name }
        viewModelScope.launch {
            val result = try {
                categories.deleteCategory(dialog.category.id, if (dialog.usage.isUsed) dialog.replacement else null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            when (result) {
                null -> uiState = uiState.copy(dialog = dialog.copy(isDeleting = false, failed = true))
                is DeleteCategoryResult.CategoryDeleted -> {
                    uiState = uiState.copy(dialog = null)
                    stopUsageWatch()
                    post(
                        PlannerText.categoryDeleted(
                            dialog.category.name,
                            result.usage.tasks,
                            if (result.replacement != null) replacementName else null,
                        ),
                    )
                }
                DeleteCategoryResult.LastCategory -> {
                    uiState = uiState.copy(dialog = CategoryDialog.LastCategory)
                    stopUsageWatch()
                }
                // Usage changed since the dialog opened: ask again with the new impact.
                is DeleteCategoryResult.ReplacementRequired ->
                    uiState = uiState.copy(dialog = dialog.copy(usage = result.usage, isDeleting = false, replacement = null))
                DeleteCategoryResult.ReplacementInvalid ->
                    uiState = uiState.copy(dialog = dialog.copy(isDeleting = false, replacement = null, failed = true))
                DeleteCategoryResult.NotFound -> {
                    uiState = uiState.copy(dialog = null)
                    stopUsageWatch()
                    post(PlannerText.CATEGORY_GONE_SHORT)
                }
            }
        }
    }

    fun messageShown(id: Long) {
        if (uiState.message?.id == id) uiState = uiState.copy(message = null)
    }

    fun announcementMade(id: Long) {
        if (uiState.announcement?.id == id) uiState = uiState.copy(announcement = null)
    }

    private fun post(text: String) {
        uiState = uiState.copy(message = CategoriesMessage(nextMessageId++, text))
    }

    private fun announce(text: String) {
        uiState = uiState.copy(announcement = CategoriesMessage(nextMessageId++, text))
    }
}
