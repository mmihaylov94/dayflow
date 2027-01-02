package app.dayflow.planner

import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import app.dayflow.task.ChecklistItemId
import kotlinx.datetime.LocalDate

/** Test tags of the planner's gesture surfaces and the controls the shortcuts add (AC-TF45 to AC-TF61). */
object PlannerTestTags {
    /** Profile's header with the account, which opens Profile settings. */
    const val PROFILE_HEADER = "profileHeader"

    /** The Weekly date header (range button and chevrons included), a week swipe surface. */
    const val WEEK_HEADER = "weekHeader"

    /** The Weekly panel under the header (lists, empty, loading and failure bodies), a week swipe surface. */
    const val PLANNER_PANEL = "plannerPanel"

    /** The week picker's month area (selected week, month arrows, headings and grid), a month swipe surface. */
    const val PICKER_MONTH_AREA = "pickerMonthArea"

    /** The compact week chooser's week row, a week swipe surface. */
    const val CHOOSER_WEEK_AREA = "chooserWeekArea"

    /** The date calendar's month area, a month swipe surface. */
    const val DATE_CALENDAR = "dateCalendar"

    /** The polite announcement node of the editor and the details page (removed, restored, ticked). */
    const val ANNOUNCEMENT = "politeAnnouncement"

    /** The editor's "Subtask removed" bar. */
    const val SUBTASK_UNDO = "subtaskUndo"

    /** The editor's "After" number of occurrences (V2 repeat end). */
    const val REPEAT_END_COUNT = "repeatEndCount"

    /** The details page's priority line (F001 F3): one merged node, spoken as its text. */
    const val DETAIL_PRIORITY = "detailPriority"

    /** The task long-press menu (V2 section 2, AC-TA1). */
    const val TASK_MENU = "taskMenu"

    /** The details-page subtask long-press menu (AC-TA14). */
    const val SUBTASK_MENU = "subtaskMenu"

    /** The details page's "Subtask deleted" bar with Undo (AC-TA16). */
    const val SUBTASK_DELETED_UNDO = "subtaskDeletedUndo"

    /** The editor's subtask drop slot shown while a subtask is dragged (V2.1, D-192). */
    const val SUBTASK_DROP_SLOT = "subtaskDropSlot"

    /** The "Complete open subtasks too?" dialog (AC-TA37). */
    const val OPEN_SUBTASKS_DIALOG = "openSubtasksDialog"

    /** The overview's "Planned today" header toggle (AC-TA54). */
    const val DUE_TODAY_HEADER = "dueTodayHeader"

    /** The Weekly and Backlog headers' Search button (AC-CS18). */
    const val SEARCH_BUTTON = "searchButton"

    /** The shared Show completed toggle (AC-CS35). */
    const val SHOW_COMPLETED_TOGGLE = "showCompletedToggle"

    /** Search's text field. */
    const val SEARCH_FIELD = "searchField"

    /** Search's clear (×) button. */
    const val SEARCH_CLEAR = "searchClear"

    /** Search's Filters button. */
    const val SEARCH_FILTERS = "searchFilters"

    /** Search's filter sheet. */
    const val SEARCH_FILTER_SHEET = "searchFilterSheet"

    /** Search's results list. */
    const val SEARCH_RESULTS = "searchResults"

    /** The Categories screen's list. */
    const val CATEGORY_LIST = "categoryList"

    /** A Categories row's reorder handle. */
    fun categoryHandle(id: app.dayflow.task.CategoryId) = "categoryHandle:${id.value}"

    /** A Categories row. */
    fun categoryRow(id: app.dayflow.task.CategoryId) = "categoryRow:${id.value}"

    /**
     * A Categories row's icon, tinted in the category's color; it carries [CategoryIconKey] and [CategoryColorKey]
     * (post-v2 smoke fixes AC3.4).
     */
    fun categoryRowIcon(id: app.dayflow.task.CategoryId) = "categoryRowIcon:${id.value}"

    /**
     * The landing slot a dragged category will drop into (post-v2 smoke fixes AC4.1): the dashed slot with the
     * insertion line along its top edge, shown only while a category is dragged, at the dragged row's preview position.
     */
    const val CATEGORY_DROP_SLOT = "categoryDropSlot"

    /** The Delete dialog's "The items using this category changed" notice (F001). */
    const val CATEGORY_IMPACT_CHANGED = "categoryImpactChanged"

    /** The full-screen Create category / Edit category editor (V2.1, D-187). */
    const val CATEGORY_EDITOR = "categoryEditor"

    /** The category editor's live preview; it carries [CategoryIconKey] and [CategoryColorKey] of what it shows. */
    const val CATEGORY_EDITOR_PREVIEW = "categoryEditorPreview"

    /** The category editor's Name field. */
    const val CATEGORY_NAME_FIELD = "categoryNameField"

    /** The category editor's rows that open the icon and the color dialog. */
    const val CATEGORY_ICON_ROW = "categoryIconRow"
    const val CATEGORY_COLOR_ROW = "categoryColorRow"

    /** The category editor's color dialog and its parts; the preview carries [CategoryColorKey] of the selected color. */
    const val CATEGORY_COLOR_DIALOG = "categoryColorDialog"
    const val CATEGORY_COLOR_SCROLL = "categoryColorScroll"
    const val CATEGORY_COLOR_PREVIEW = "categoryColorPreview"
    const val CATEGORY_COLOR_AREA = "categoryColorArea"
    const val CATEGORY_COLOR_CODE = "categoryColorCode"

    /** The category editor's icon dialog and its parts; the preview carries [CategoryIconKey] of the selected icon. */
    const val CATEGORY_ICON_DIALOG = "categoryIconDialog"
    const val CATEGORY_ICON_PREVIEW = "categoryIconPreview"
    const val CATEGORY_ICON_SEARCH = "categoryIconSearch"
    const val CATEGORY_ICON_GRID = "categoryIconGrid"

    /** The color dialog's swatch for the color with [key] ([app.dayflow.task.CategoryColor.key]). */
    fun categoryColorSwatch(key: String) = "categoryColorSwatch:$key"

    /** The icon dialog's choice for the icon with [key] ([app.dayflow.task.CategoryIcon.key]). */
    fun categoryIconOption(key: String) = "categoryIconOption:$key"

    /** A task row's category line (icon and name), shown on the Backlog, the overview and search results (F001 F2). */
    fun taskRowCategory(id: app.dayflow.task.TaskId) = "taskRowCategory:${id.value}"

    /** The icon in a task row's category line; it carries [CategoryIconKey] (F001 repair 1, Minor 3). */
    fun taskRowCategoryIcon(id: app.dayflow.task.TaskId) = "taskRowCategoryIcon:${id.value}"

    /** A task row's body (tap opens details, long-press opens the task menu). */
    fun taskRowBody(id: app.dayflow.task.TaskId) = "taskRowBody:${id.value}"

    /** A details-page subtask row's toggle (tap or long-press). */
    fun subtaskToggle(id: ChecklistItemId) = "subtaskToggle:${id.value}"

    /** An editor subtask row's reorder handle (AC-TA30). */
    fun subtaskHandle(id: ChecklistItemId) = "subtaskHandle:${id.value}"

    /** A details-page subtask row, a subtask swipe surface. */
    fun subtaskSwipe(id: ChecklistItemId) = "subtaskSwipe:${id.value}"

    /** An editor subtask row's trash button. */
    fun subtaskRemove(id: ChecklistItemId) = "subtaskRemove:${id.value}"

    /** A date calendar day button. */
    fun dateDay(date: LocalDate) = "dateDay:$date"

    /**
     * A row's priority glyph (post-v2 smoke fixes): the amber triangle (High) or the blue double chevron (Low), spoken
     * "High priority" or "Low priority"; Medium has no node. It carries [PriorityGlyphKey].
     */
    const val PRIORITY_MARKER = "priorityMarker"

    /** An editor's top-bar trash ([TopBarDeleteAction]): "Delete task" in the task editor (post-v2 smoke fixes). */
    const val EDITOR_DELETE = "editorDelete"
}

/**
 * The priority glyph a node draws ("high" or "low", [app.dayflow.task.TaskPriority.id]), for tests only, like
 * [CategoryIconKey].
 */
val PriorityGlyphKey = SemanticsPropertyKey<String>("PriorityGlyphKey")

/** Sets [PriorityGlyphKey]. */
var SemanticsPropertyReceiver.priorityGlyphKey by PriorityGlyphKey

/**
 * The category color a category icon is tinted with ([app.dayflow.task.CategoryColor.key], Plum for an unknown key),
 * for tests only (post-v2 smoke fixes, AC3.4).
 */
val CategoryColorKey = SemanticsPropertyKey<String>("CategoryColorKey")

/** Sets [CategoryColorKey]. */
var SemanticsPropertyReceiver.categoryColorKey by CategoryColorKey

/**
 * The key of the category icon a node draws ([app.dayflow.task.CategoryIcon.key]), for tests only: accessibility
 * services do not read custom semantics properties, and the category name next to the icon is already spoken.
 */
val CategoryIconKey = SemanticsPropertyKey<String>("CategoryIconKey")

/** Sets [CategoryIconKey]. */
var SemanticsPropertyReceiver.categoryIconKey by CategoryIconKey
