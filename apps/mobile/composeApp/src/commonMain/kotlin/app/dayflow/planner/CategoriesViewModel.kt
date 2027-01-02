package app.dayflow.planner

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.dayflow.backup.OpenForm
import app.dayflow.backup.RestoreCoordinator
import app.dayflow.data.CategoryOperations
import app.dayflow.data.refuse
import app.dayflow.task.CATEGORY_NAME_MAX_CODE_POINTS
import app.dayflow.task.Category
import app.dayflow.task.CategoryColor
import app.dayflow.task.CategoryIcon
import app.dayflow.task.CategoryId
import app.dayflow.task.CategoryNameValidation
import app.dayflow.task.CategoryPaint
import app.dayflow.task.CategoryUsage
import app.dayflow.task.CategoryWriteResult
import app.dayflow.task.DeleteCategoryResult
import app.dayflow.task.EditContext
import app.dayflow.task.EditorConflict
import app.dayflow.task.Hsv
import app.dayflow.task.Keep
import app.dayflow.task.UnitRef
import app.dayflow.task.countCodePoints
import app.dayflow.task.hsvToRgb
import app.dayflow.task.nextConflict
import app.dayflow.task.paint
import app.dayflow.task.rgbToHsv
import app.dayflow.task.validateCategoryName
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.StateFlow
import app.dayflow.data.keepsDataSince
import app.dayflow.data.launchWrite
import app.dayflow.data.repeatingOnReset

/** "#" and six hexadecimal digits. */
private const val COLOR_CODE_LENGTH = 7

/** A name error in the Create or Edit category editor (AC-CS3, AC-CS4). */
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

/**
 * The full-screen Create or Edit category editor (V2.1, D-187), held here so it survives rotation: Create ([id] null,
 * "Create category", Label and Plum) or Edit ("Edit category", the saved values preselected). [icon] and [color] are the
 * current choices; [color] is null while the stored key ([initialColorKey]) is neither a name nor a custom color and no color has
 * been picked, so the color row reads "Shown as Plum", the preview renders Plum and Save keeps the stored key (AC3.10). [icon]
 * follows the same rule for an unknown stored icon key ([initialIconKey]): null until an icon is picked, the preview
 * renders Label, and Save keeps the stored key (repair R1 M1). [initialName], [initialIconKey] and [initialColorKey] are
 * what the editor opened with. [confirmingDiscard] shows "Discard changes?" over the editor.
 */
data class CategoryEditorState(
    val id: CategoryId?,
    val name: String,
    val icon: CategoryIcon? = CategoryIcon.DEFAULT,
    val color: CategoryPaint? = CategoryPaint.DEFAULT,
    val initialName: String = name,
    val initialIconKey: String = icon?.key ?: CategoryIcon.DEFAULT.key,
    val initialColorKey: String = color?.key ?: CategoryPaint.DEFAULT.key,
    val error: CategoryNameError? = null,
    val isSaving: Boolean = false,
    val confirmingDiscard: Boolean = false,
    /** The category the editor opened with; null for Create. */
    val baseline: Category? = null,
    /** The question about units another device changed too; kept while closed, so its answers come back. */
    val conflict: CategoryConflict? = null,
    /** The icon or color dialog over the editor. What is picked in it reaches [icon] and [color] only with Apply. */
    val picker: CategoryPicker? = null,
) {
    /** The icon the preview renders: [icon], or Label while none is selected. */
    val shownIcon: CategoryIcon get() = icon ?: CategoryIcon.DEFAULT

    /** The color the preview and the icon choices render: [color], or Plum while none is selected. */
    val shownColor: CategoryPaint get() = color ?: CategoryPaint.DEFAULT

    /**
     * Whether Cancel or Back asks "Discard changes?": the name differs from [initialName], or an icon or color other than
     * the one the editor opened with is picked. A change put back counts as unchanged.
     */
    val isChanged: Boolean
        get() = name != initialName ||
            icon != CategoryIcon.knownOrNull(initialIconKey) ||
            color != CategoryPaint.knownOrNull(initialColorKey)
}

/** The dialog in which the category editor's icon or color is being picked (D-220), held here so it survives rotation. */
sealed interface CategoryPicker {
    /** "Choose an icon": [chosen] is null while the stored icon key is unknown and no icon is picked. */
    data class Icons(val chosen: CategoryIcon?, val query: String = "") : CategoryPicker

    /**
     * "Choose a color": [chosen] is null while the stored color key is unknown and no color is picked. [mixed] is the place on
     * the color area and the hue bar; null puts it where the chosen color is in the current theme. [code] is the text in the
     * color code field and [isCodeInvalid] says it was unfinished at Apply.
     */
    data class Colors(
        val chosen: CategoryPaint?,
        val mixed: Hsv? = null,
        val code: String = "",
        val isCodeInvalid: Boolean = false,
    ) : CategoryPicker
}

/** What the category editor's icon and color rows and their dialogs do. */
interface CategoryPickerActions {
    fun openIconPicker()
    fun openColorPicker()
    fun searchIcons(query: String)
    fun chooseIcon(icon: CategoryIcon)

    /** One of the offered colors; it is stored by its name. */
    fun chooseColor(color: CategoryColor)
    fun mixColor(color: Hsv)

    /** Types in the color code field. A gray code takes [hue], the one the hue bar shows. */
    fun typeColorCode(text: String, hue: Double)

    /** Takes the picked icon or color over into the editor, which still has to be saved. */
    fun applyPicker()

    /** Cancel, Back or a tap outside: the editor keeps the icon and color it had. */
    fun dismissPicker()
}

/** The category editor's conflict question with both sides, for showing their values. */
data class CategoryConflict(val question: EditorConflict, val mine: Category, val stored: Category)

/** The dialog open over Categories or over the category editor, if any. */
sealed interface CategoryDialog {
    /** "Keep at least one category." with OK (AC-CS7). */
    data object LastCategory : CategoryDialog

    /**
     * Delete [category]: unused ([usage] not used) asks "Delete “X”?"; used lists the impact and the other categories with
     * none preselected, and "Move and delete" waits for [replacement] (AC-CS6, AC-CS8). [failed] shows "Couldn't
     * delete. Try again.". [usage] is the latest observed usage and is what a confirm sends as confirmed;
     * [impactChanged] shows "The items using this category changed. Check and confirm again." after it changed while
     * the dialog was open or the delete answered [DeleteCategoryResult.ImpactChanged] (F001).
     */
    data class Delete(
        val category: Category,
        val usage: CategoryUsage,
        val replacement: CategoryId? = null,
        val isDeleting: Boolean = false,
        val failed: Boolean = false,
        val impactChanged: Boolean = false,
    ) : CategoryDialog
}

/** A snackbar message, shown once ([id] changes per message). */
data class CategoriesMessage(val id: Long, val text: String)

/** Everything Categories shows. [categories] is null while loading. [announcement] is a polite one-off (moves, adds). */
data class CategoriesUiState(
    val categories: List<Category>? = null,
    val loadFailed: Boolean = false,
    val dialog: CategoryDialog? = null,
    /** The full-screen Create or Edit category editor, shown instead of the list while not null (V2.1, D-187). */
    val editor: CategoryEditorState? = null,
    val message: CategoriesMessage? = null,
    val announcement: CategoriesMessage? = null,
    val isMoving: Boolean = false,
    /** Counts failed moves; the screen drops the order it showed for the drop when this changes (Minor 3). */
    val moveFailures: Int = 0,
) {
    /** The category in the editor is being deleted, and what was changed in it was given up with that. */
    val isDeletingEdited: Boolean
        get() = (dialog as? CategoryDialog.Delete)?.let { it.isDeleting && it.category.id == editor?.id } == true
}

/** The live counter and typing-time error of the name field: "n/40", or the too-long error while typing (decisions/003). */
fun CategoryEditorState.liveError(): CategoryNameError? =
    error ?: if (countCodePoints(name.trim()) > CATEGORY_NAME_MAX_CODE_POINTS) CategoryNameError.TooLong else null

/**
 * The Categories screen's state holder (V2 section 3, AC-CS1 to AC-CS13): the ordered catalog from [categories], the
 * full-screen Create and Edit category editor (name, icon and color; local validation, then one storage write that also
 * checks duplicates, AC3.1 to AC3.3; "Discard changes?" for a changed editor; delete from its top bar, V2.1 D-187), one
 * write per
 * reorder (drag drop, Move up or Move down, AC-CS5) with its polite announcement, and the delete flow (last category,
 * unused, used with a required replacement; one storage call, AC-CS6 to AC-CS10).
 */
class CategoriesViewModel(
    private val categories: CategoryOperations,
    coroutineScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    private val dataEpoch: StateFlow<Long>? = null,
    private val restore: RestoreCoordinator? = null,
) : ViewModel(coroutineScope), CategoryPickerActions {

    var uiState: CategoriesUiState by mutableStateOf(CategoriesUiState())
        private set

    private var nextMessageId = 1L
    private var observer: Job? = null

    /** An editor was opened in this process, so what the saved state still holds of one is out of date ([restoreEditor]). */
    private var hasOpenedEditor = false

    /** Collects the open delete dialog's usage while it shows ([CategoryOperations.observeCategoryUsage], F001). */
    private var usageWatcher: Job? = null

    /**
     * The latest usage [usageWatcher] emitted, recorded even while a delete is in flight (when it is not applied), so the
     * dialog can catch up after the answer (F001 repair 1, Minor 1). Null when nothing was observed or the watch stopped.
     */
    private var latestUsage: CategoryUsage? = null

    /** Counts [latestUsage] updates, so a delete answer can tell whether one arrived while it was in flight. */
    private var usageEmissions = 0L

    /** Something the user typed or chose in the editor is not saved, and no replacement may take it ([OpenForm]). */
    internal val hasChangedForm: Boolean get() = openForm.hasUnstoredText

    private val openForm = OpenForm(
        isChanged = { uiState.editor?.isChanged == true && !uiState.isDeletingEdited },
        isSaving = { uiState.editor?.isSaving == true },
    )

    override fun onCleared() {
        restore?.removeEditor(openForm)
    }

    /** The data epoch this state belongs to (v2 section 5, D-147); write launches are tagged with it ([launchWrite]). */
    private var viewEpoch: Long = dataEpoch?.value ?: 0L

    /**
     * A leaf write tagged with [viewEpoch]: once a restore committed, a write started before it writes nothing. After a reset or
     * repair of the same account, [repeatingOnReset] around each storage call repeats it.
     */
    private fun launchWrite(block: suspend CoroutineScope.() -> Unit): Job =
        viewModelScope.launchWrite(dataEpoch, viewEpoch, block)

    /** A restore committed, or other data came in another way: the editor, the dialogs (with a delete impact confirmed against the old data) and messages are reset (they pointed at the old data), then the new epoch is adopted. */
    private fun observeDataEpoch() {
        val epochs = dataEpoch ?: return
        viewModelScope.launch {
            epochs.collect {
                if (it > viewEpoch) {
                    // The same account's data came again: what is open and typed here stays, and the observations refresh it.
                    if (!epochs.keepsDataSince(viewEpoch)) {
                        if (openForm.isLostOnReset) epochs.refuse(viewEpoch)
                        resetForReplacedData()
                    }
                    viewEpoch = it
                }
            }
        }
    }

    private fun resetForReplacedData() {
        stopUsageWatch()
        latestUsage = null
        uiState = uiState.copy(dialog = null, editor = null, message = null, announcement = null)
    }

    init {
        restore?.addEditor(openForm)
        observeDataEpoch()
        observe()
    }

    private fun observe() {
        observer?.cancel()
        observer = viewModelScope.launch {
            try {
                categories.observeCategories().collect { catalog ->
                    uiState = uiState.copy(categories = catalog, loadFailed = false)
                    // A category deleted elsewhere closes its editor or delete dialog. The editor's own delete, while it
                    // runs, is left to its answer, which closes the editor and reports it.
                    val dialog = uiState.dialog
                    val deleting = (dialog as? CategoryDialog.Delete)?.takeIf { it.isDeleting }?.category?.id
                    val dialogGone = dialog is CategoryDialog.Delete && !dialog.isDeleting &&
                        catalog.none { it.id == dialog.category.id }
                    val editorId = uiState.editor?.id
                    val editorGone = editorId != null && editorId != deleting && catalog.none { it.id == editorId }
                    if (dialogGone || editorGone) {
                        val goneEditor = uiState.editor?.takeIf { editorGone }
                        uiState = uiState.copy(
                            dialog = if (dialogGone || (editorGone && dialog !is CategoryDialog.Delete)) null else dialog,
                            editor = if (editorGone) null else uiState.editor,
                        )
                        if (dialogGone) stopUsageWatch()
                        post(goneText(goneEditor))
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                uiState = uiState.copy(loadFailed = true)
            }
        }
    }

    /** The message when the category of [editor], or of a dialog, is gone: only an editor with changes loses any. */
    private fun goneText(editor: CategoryEditorState?): String =
        if (editor?.isChanged == true) ConflictText.goneWhileEditing(EditorKind.CATEGORY) else PlannerText.CATEGORY_GONE_SHORT

    /** Try again after a load failure. */
    fun retry() {
        uiState = uiState.copy(loadFailed = false, categories = null)
        observe()
    }

    /** "Add category": the Create category editor with an empty name, Label and Plum (AC3.1). */
    fun startCreate() {
        stopUsageWatch()
        hasOpenedEditor = true
        uiState = uiState.copy(
            dialog = null,
            editor = CategoryEditorState(id = null, name = "", icon = CategoryIcon.DEFAULT, color = CategoryPaint.DEFAULT),
        )
    }

    /**
     * The Edit category editor for [id] (the menu item "Edit"; the name is kept for its callers): the saved name, icon
     * and color preselected. A stored color key that is neither a name nor a custom color selects nothing (AC3.10), and an unknown
     * stored icon key selects no icon (repair R1 M1).
     */
    fun startRename(id: CategoryId) {
        val category = uiState.categories?.firstOrNull { it.id == id } ?: return
        stopUsageWatch()
        hasOpenedEditor = true
        uiState = uiState.copy(
            dialog = null,
            editor = CategoryEditorState(
                id = id,
                name = category.name,
                icon = category.knownIcon,
                color = CategoryPaint.knownOrNull(category.colorKey),
                initialIconKey = category.iconKey,
                initialColorKey = category.colorKey,
                baseline = category,
            ),
        )
    }

    /** The open editor as text that survives process death, or null without one ([storeCategoryEditor]). */
    fun savedEditor(): String? = uiState.editor?.let(::storeCategoryEditor)

    /**
     * After process death: opens the editor [saved] describes, with its open icon or color dialog. Returns false, and changes
     * nothing, when this process has had an editor of its own, the text is unreadable or the category is gone.
     */
    fun restoreEditor(saved: String): Boolean {
        if (hasOpenedEditor) return false
        val editor = readCategoryEditor(saved) ?: return false
        hasOpenedEditor = true
        val catalog = uiState.categories
        if (editor.id != null && catalog != null && catalog.none { it.id == editor.id }) {
            post(goneText(editor))
            return false
        }
        uiState = uiState.copy(editor = editor)
        return true
    }

    /** The open editor, when it takes input: not saving, no discard question and no dialog over it. */
    private fun editableEditor(): CategoryEditorState? = uiState.editor?.takeIf {
        !it.isSaving && !it.confirmingDiscard && it.conflict?.question?.isOpen != true && it.picker == null && uiState.dialog == null
    }

    /** Typing clears a Save-time error; the too-long error shows live ([liveError]). */
    fun updateName(name: String) {
        val editor = editableEditor() ?: return
        uiState = uiState.copy(editor = editor.copy(name = name, error = null))
    }

    override fun openIconPicker() {
        val editor = editableEditor() ?: return
        uiState = uiState.copy(editor = editor.copy(picker = CategoryPicker.Icons(editor.icon)))
    }

    /** A custom color shows its code, so it can be read and changed. */
    override fun openColorPicker() {
        val editor = editableEditor() ?: return
        val code = (editor.color as? CategoryPaint.Custom)?.key.orEmpty()
        uiState = uiState.copy(editor = editor.copy(picker = CategoryPicker.Colors(editor.color, code = code)))
    }

    private inline fun <reified P : CategoryPicker> updatePicker(change: (P) -> CategoryPicker) {
        val editor = uiState.editor ?: return
        val picker = editor.picker as? P ?: return
        uiState = uiState.copy(editor = editor.copy(picker = change(picker)))
    }

    override fun searchIcons(query: String) = updatePicker<CategoryPicker.Icons> { it.copy(query = query) }

    override fun chooseIcon(icon: CategoryIcon) = updatePicker<CategoryPicker.Icons> { it.copy(chosen = icon) }

    override fun chooseColor(color: CategoryColor) = updatePicker<CategoryPicker.Colors> { CategoryPicker.Colors(color.paint) }

    override fun mixColor(color: Hsv) = updatePicker<CategoryPicker.Colors> {
        val paint = CategoryPaint.Custom(hsvToRgb(color))
        CategoryPicker.Colors(paint, mixed = color, code = paint.key)
    }

    /** An unfinished code leaves the color as it was; Apply asks for the rest. */
    override fun typeColorCode(text: String, hue: Double) = updatePicker<CategoryPicker.Colors> { picker ->
        val code = text.trim().uppercase().take(COLOR_CODE_LENGTH)
        val typed = CategoryPaint.fromTypedCode(code)
        if (typed == null || typed == picker.chosen) {
            picker.copy(code = code, isCodeInvalid = false)
        } else {
            CategoryPicker.Colors(typed, mixed = rgbToHsv(typed.rgb, hue), code = code)
        }
    }

    /** Anything else than a complete code in the code field keeps the dialog open. */
    override fun applyPicker() {
        val editor = uiState.editor ?: return
        val applied = when (val picker = editor.picker ?: return) {
            is CategoryPicker.Icons -> editor.copy(icon = picker.chosen)
            is CategoryPicker.Colors -> {
                if (picker.code.isNotEmpty() && CategoryPaint.fromTypedCode(picker.code) == null) {
                    return updatePicker<CategoryPicker.Colors> { it.copy(isCodeInvalid = true) }
                }
                editor.copy(color = picker.chosen)
            }
        }
        uiState = uiState.copy(editor = applied.copy(picker = null))
    }

    override fun dismissPicker() {
        val editor = uiState.editor ?: return
        uiState = uiState.copy(editor = editor.copy(picker = null))
    }

    /** Closes the dialog over the list or the editor (Cancel, OK, Back or a tap outside); never while a delete runs. */
    fun dismissDialog() {
        val dialog = uiState.dialog ?: return
        if ((dialog as? CategoryDialog.Delete)?.isDeleting == true) return
        uiState = uiState.copy(dialog = null)
        stopUsageWatch()
    }

    /**
     * Cancel or the top bar's Back on the editor: an unchanged editor (including one changed and then put back) closes
     * at once; a changed one asks "Discard changes?" instead. Nothing happens while it saves, while the question shows
     * or while a dialog is over it.
     */
    fun requestCloseEditor() {
        val editor = editableEditor() ?: return
        uiState = if (editor.isChanged) {
            uiState.copy(editor = editor.copy(confirmingDiscard = true))
        } else {
            uiState.copy(editor = null)
        }
    }

    /** "Keep editing" (or Back or a tap outside the question): the editor again with every value kept. */
    fun keepEditing() {
        val editor = uiState.editor ?: return
        if (editor.confirmingDiscard) uiState = uiState.copy(editor = editor.copy(confirmingDiscard = false))
    }

    /** "Discard": closes the editor and saves nothing. */
    fun confirmDiscard() {
        val editor = uiState.editor ?: return
        if (editor.confirmingDiscard && !editor.isSaving) uiState = uiState.copy(editor = null)
    }

    /**
     * System Back inside Categories, in order: the dialog (the delete or last-category dialog; nothing while a delete
     * runs), the icon or color dialog, then "Discard changes?" (as Keep editing), then the editor ([requestCloseEditor]). Returns false when none
     * was open, so the caller leaves Categories.
     */
    fun back(): Boolean {
        val editor = uiState.editor
        when {
            uiState.dialog != null -> dismissDialog()
            editor?.picker != null -> dismissPicker()
            editor?.confirmingDiscard == true -> keepEditing()
            editor?.conflict?.question?.isOpen == true -> dismissConflict()
            editor != null -> requestCloseEditor()
            else -> return false
        }
        return true
    }

    /** The Edit category editor's top-bar delete: the usual delete flow for the edited category ([requestDelete]). */
    fun requestDeleteEdited() {
        val editor = editableEditor() ?: return
        requestDelete(editor.id ?: return)
    }

    /**
     * Save: local validation first, then one write of the name, icon and color together; storage checks duplicates
     * (AC-CS3, AC-CS4, AC3.2). An edit with no color picked passes no color, so the stored key stays (AC3.10); likewise
     * an edit with no icon picked passes no icon (repair R1 M1). A failure keeps every input in the editor (AC3.3).
     */
    fun save() = save(confirmed = false)

    /** An answer in the conflict question; nothing is written yet. */
    fun answerConflict(ref: UnitRef, keep: Keep) = updateQuestion { it.answer(ref, keep) }

    /** "Keep editing", Back or a tap outside the question: the editor again, nothing written. */
    fun dismissConflict() = updateQuestion { it.copy(isOpen = false) }

    /** The question's Save, once every unit is answered. */
    fun saveWithAnswers() {
        val question = uiState.editor?.conflict?.question ?: return
        if (question.isOpen && question.isComplete) save(confirmed = true)
    }

    private inline fun updateQuestion(change: (EditorConflict) -> EditorConflict) {
        val editor = uiState.editor ?: return
        val conflict = editor.conflict ?: return
        if (!editor.isSaving) uiState = uiState.copy(editor = editor.copy(conflict = conflict.copy(question = change(conflict.question))))
    }

    private fun save(confirmed: Boolean) {
        updateQuestion { it.copy(isConfirmed = confirmed, isOpen = false) }
        val editor = editableEditor() ?: return
        when (validateCategoryName(editor.name)) {
            CategoryNameValidation.Blank -> {
                uiState = uiState.copy(editor = editor.copy(error = CategoryNameError.Blank))
                return
            }
            is CategoryNameValidation.TooLong -> {
                uiState = uiState.copy(editor = editor.copy(error = CategoryNameError.TooLong))
                return
            }
            is CategoryNameValidation.Valid -> Unit
        }
        uiState = uiState.copy(editor = editor.copy(isSaving = true, error = null))
        launchWrite {
            val result = try {
                dataEpoch.repeatingOnReset {
                    if (editor.id == null) {
                        categories.createCategory(CategoryId.random(), editor.name, editor.shownIcon, editor.shownColor)
                    } else {
                        categories.updateCategory(
                            editor.id,
                            editor.name,
                            editor.icon,
                            editor.color,
                            editor.baseline?.let { EditContext(it, editor.conflict?.question?.resolutions.orEmpty()) },
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            val current = uiState.editor
            fun fail(error: CategoryNameError) {
                uiState = uiState.copy(editor = (current ?: editor).copy(isSaving = false, error = error))
            }
            when (result) {
                null -> fail(CategoryNameError.SaveFailed)
                is CategoryWriteResult.Saved -> {
                    uiState = uiState.copy(editor = null)
                    if (editor.id == null) {
                        val count = (uiState.categories?.size ?: 0).coerceAtLeast(result.category.position + 1)
                        announce(PlannerText.categoryAdded(result.category.name, result.category.position + 1, count))
                    } else {
                        announce(CategoryText.categorySaved(result.category.name))
                    }
                }
                is CategoryWriteResult.Unchanged -> uiState = uiState.copy(editor = null)
                CategoryWriteResult.NameBlank -> fail(CategoryNameError.Blank)
                is CategoryWriteResult.NameTooLong -> fail(CategoryNameError.TooLong)
                is CategoryWriteResult.NameDuplicate -> fail(CategoryNameError.Duplicate(result.existingName))
                CategoryWriteResult.NotFound -> {
                    uiState = uiState.copy(editor = null)
                    post(goneText(editor))
                }
                is CategoryWriteResult.Conflicts -> uiState = uiState.copy(
                    editor = editor.copy(
                        isSaving = false,
                        conflict = CategoryConflict(nextConflict(editor.conflict?.question, result.units), result.mine, result.stored),
                    ),
                )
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
        launchWrite {
            val result = try {
                dataEpoch.repeatingOnReset { categories.moveCategory(id, toIndex) }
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

    /**
     * Delete from the row menu or the Edit category editor ([requestDeleteEdited]): the last category is kept (AC-CS7);
     * otherwise its usage decides the dialog, which shows over the list or the editor.
     */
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

    /** Stops observing usage; called on every path that closes or replaces the Delete dialog (N3, F001). */
    private fun stopUsageWatch() {
        usageWatcher?.cancel()
        usageWatcher = null
        latestUsage = null
    }

    /**
     * While the delete dialog for [id] shows, collects its usage from the repository, which emits after every committed
     * change to tasks, series, the stored draft or the catalog, with no row cap (F001). A changed usage replaces the
     * shown one and shows the impact notice. Every emission is recorded in [latestUsage]; while a delete is in flight
     * it is not applied, and the delete's answer applies it ([settleAfterDelete]). Null (the category is gone) is handled
     * by the catalog observer, which closes the dialog.
     */
    private fun watchUsage(id: CategoryId) {
        usageWatcher?.cancel()
        latestUsage = null
        usageWatcher = viewModelScope.launch {
            try {
                categories.observeCategoryUsage(id).collect { usage ->
                    if (usage == null) return@collect
                    latestUsage = usage
                    usageEmissions++
                    val dialog = uiState.dialog as? CategoryDialog.Delete ?: return@collect
                    if (dialog.category.id != id || dialog.isDeleting || dialog.usage == usage) return@collect
                    uiState = uiState.copy(dialog = dialog.withChangedUsage(usage))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Kept: the counts shown stay; the delete still compares them with the stored usage.
            }
        }
    }

    /**
     * The dialog showing [usage] with the impact notice (F001). A used category keeps a replacement that is still in the
     * catalog; an unused one needs none, so the choice is dropped and a later use asks for it again.
     */
    private fun CategoryDialog.Delete.withChangedUsage(usage: CategoryUsage): CategoryDialog.Delete {
        val stillValid = replacement?.takeIf { r -> r != category.id && uiState.categories?.any { it.id == r } == true }
        return copy(
            usage = usage,
            replacement = if (usage.isUsed) stillValid else null,
            isDeleting = false,
            failed = false,
            impactChanged = true,
        )
    }

    /**
     * [dialog], restored after a delete answer that leaves it open, caught up with the latest observed usage when that
     * differs from the usage it shows (F001 repair 1, Minor 1). [failed] keeps "Couldn't delete. Try again." showing.
     */
    private fun settleAfterDelete(dialog: CategoryDialog.Delete, failed: Boolean): CategoryDialog.Delete {
        val latest = latestUsage
        val settled = if (latest != null && latest != dialog.usage) dialog.withChangedUsage(latest) else dialog
        return settled.copy(isDeleting = false, failed = failed)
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
        uiState = uiState.copy(dialog = dialog.copy(isDeleting = true, failed = false, impactChanged = false))
        val replacementName = dialog.replacement?.let { r -> uiState.categories?.firstOrNull { it.id == r }?.name }
        val emissionsAtConfirm = usageEmissions
        launchWrite {
            val result = try {
                // The usage shown is the usage confirmed; the repository refuses the delete if it changed (F001).
                dataEpoch.repeatingOnReset {
                    categories.deleteCategory(
                        dialog.category.id,
                        confirmed = dialog.usage,
                        replacement = if (dialog.usage.isUsed) dialog.replacement else null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            when (result) {
                null -> uiState = uiState.copy(dialog = settleAfterDelete(dialog, failed = true))
                is DeleteCategoryResult.CategoryDeleted -> {
                    // Deleting the edited category closes its editor (D-187).
                    uiState = uiState.copy(dialog = null, editor = uiState.editor?.takeIf { it.id != dialog.category.id })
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
                // What uses the category changed since it was shown: nothing was written; show it and ask again. An
                // emission that arrived while the delete was in flight is at least as new as the answer's recount for
                // the dialog's purpose: any later commit emits again, so preferring it never leaves the dialog stale.
                is DeleteCategoryResult.ImpactChanged -> {
                    val newer = latestUsage?.takeIf { usageEmissions != emissionsAtConfirm && it != dialog.usage }
                        ?: result.usage
                    uiState = uiState.copy(dialog = dialog.withChangedUsage(newer))
                }
                // Defensive (Nit 4): confirm requires a replacement for a used category and the impact check runs
                // first, so the ViewModel cannot reach this; kept so every answer is handled.
                is DeleteCategoryResult.ReplacementRequired ->
                    uiState = uiState.copy(
                        dialog = settleAfterDelete(dialog.copy(usage = result.usage, replacement = null), failed = false),
                    )
                DeleteCategoryResult.ReplacementInvalid ->
                    uiState = uiState.copy(dialog = settleAfterDelete(dialog.copy(replacement = null), failed = true))
                DeleteCategoryResult.NotFound -> {
                    uiState = uiState.copy(dialog = null, editor = uiState.editor?.takeIf { it.id != dialog.category.id })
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
