package app.dayflow.lists.ui

import app.dayflow.lists.LinkedTask
import app.dayflow.lists.ListKind
import app.dayflow.lists.ListSummary
import app.dayflow.lists.ListTextError
import app.dayflow.planner.ConflictText
import app.dayflow.planner.PlannerText
import app.dayflow.planner.WeekRangeFormat

/** Every user-visible Lists string (English only). */
object ListsText {
    // Overview
    const val LISTS_TITLE = "Lists"
    const val NEW_LIST = "New list"
    const val LISTS_EMPTY = "No lists yet. Create one for ideas, groceries or packing."
    const val LISTS_LOAD_FAILED = "Couldn't load your lists."
    const val RENAME = "Rename"

    // Kinds
    const val KIND_LIST = "List"
    const val KIND_CHECKLIST = "Checklist"
    const val KIND_LIST_HELP = "Keep items across weeks. Check them off or schedule them as tasks."
    const val KIND_CHECKLIST_HELP = "The same items every time, such as packing."

    // Dialogs
    const val NAME = "Name"
    const val TITLE = "Title"
    const val CREATE = "Create"
    const val CREATING = "Creating…"
    const val RENAME_LIST = "Rename list"
    const val EDIT_ITEM = "Edit item"
    const val KIND = "Kind"
    const val SAVE_FAILED = "Couldn't save. Try again."
    const val DELETE_ITEM_LINKED_NOTE = "The scheduled task stays in your planner."

    // Detail
    const val ADD_FROM_TASKS = "Add from tasks"
    const val ADD_ITEM = "Add item"
    const val ITEMS_EMPTY = "No items yet."
    const val LIST_LOAD_FAILED = "Couldn't load this list."
    const val LIST_MISSING = "This list no longer exists."
    const val SCHEDULE_AS_TASK = "Schedule as task"
    const val OPEN_TASK = "Open task"
    const val EDIT = "Edit"
    const val MOVE_UP = "Move up"
    const val MOVE_DOWN = "Move down"
    const val SCHEDULED_INBOX = "Scheduled · Backlog"

    // Schedule as task
    const val SCHEDULE_IN_WEEK = "Schedule in week"
    const val SCHEDULING = "Scheduling…"

    // Import
    const val IMPORT_EMPTY = "No tasks to add yet."
    const val IMPORT_LOAD_FAILED = "Couldn't load your tasks."
    const val COMPLETED = "Completed"
    const val ALREADY_ON_LIST = "Already on the list"
    const val ADD_TO_LIST = "Add to list"
    const val ADDING = "Adding…"

    // Messages
    const val ITEM_MISSING = "This item no longer exists."
    const val CHANGE_FAILED = "Couldn't save the change."

    fun kindName(kind: ListKind): String = when (kind) {
        ListKind.LIST -> KIND_LIST
        ListKind.CHECKLIST -> KIND_CHECKLIST
    }

    fun kindHelp(kind: ListKind): String = when (kind) {
        ListKind.LIST -> KIND_LIST_HELP
        ListKind.CHECKLIST -> KIND_CHECKLIST_HELP
    }

    fun itemCount(count: Int): String = if (count == 1) "1 item" else "$count items"

    /** An overview row's detail line: "List · 5 items" or "Checklist · 3 items". */
    fun summaryDetail(summary: ListSummary): String = "${kindName(summary.list.kind)} · ${itemCount(summary.itemCount)}"

    /** An overview row's menu button name. */
    fun listActionsLabel(name: String): String = "More actions for “${PlannerText.shortTitle(name)}”"

    /** An item row's menu button name. */
    fun itemActionsLabel(title: String): String = "More actions for “${PlannerText.shortTitle(title)}”"

    /** A linked item's line: "Scheduled · 14–20 Dec 2026" or "Scheduled · Backlog"; the week is named with [ranges]. */
    fun scheduledLabel(link: LinkedTask, ranges: WeekRangeFormat): String =
        link.weekStart?.let { "Scheduled · ${ranges.format(it)}" } ?: SCHEDULED_INBOX

    /** A List item's checkbox name. */
    fun checkLabel(title: String, isChecked: Boolean): String =
        if (isChecked) "Uncheck “$title”" else "Check off “$title”"

    /** The "Done (N)" toggle of a List. */
    fun doneHeader(count: Int): String = "Done ($count)"

    fun doneHeaderLabel(count: Int): String = "Done, ${itemCount(count)}"

    /** The text error under a list name field. */
    fun nameError(error: ListTextError): String = when (error) {
        ListTextError.Blank -> "Enter a name."
        is ListTextError.TooLong -> "Name is too long: ${tooLong(error)}."
    }

    /** The text error under an item or extra title field. */
    fun titleError(error: ListTextError): String = when (error) {
        ListTextError.Blank -> "Enter a title."
        is ListTextError.TooLong -> "Title is too long: ${tooLong(error)}."
    }

    private fun tooLong(error: ListTextError.TooLong): String =
        PlannerText.groupThousands(error.codePoints) + " of " + PlannerText.groupThousands(error.maxCodePoints) +
            " characters"

    /** The list delete question (U-4). */
    fun deleteListMessage(name: String, kind: ListKind): String = buildString {
        append("Delete “${PlannerText.shortTitle(name)}”? Its items will be deleted.")
        if (kind == ListKind.LIST) append(" Scheduled tasks stay in your planner.")
    }

    // Import

    /** The import's pinned button: "Add 3 to list", or "Add to list" while nothing is selected. */
    fun addSelected(count: Int): String = if (count == 0) ADD_TO_LIST else "Add $count to list"

    /** An import row's spoken name, for example "Select “Bread”, completed" (AC-75). */
    fun importSelectLabel(title: String, isCompleted: Boolean, isAlreadyOnList: Boolean): String = buildString {
        append(PlannerText.selectLabel(title))
        if (isCompleted) append(", completed")
        if (isAlreadyOnList) append(", already on the list")
    }

    /** An import group heading's spoken text, for example "7 to 13 December 2026, 2 tasks". */
    fun importGroupLabel(spokenGroup: String, count: Int): String =
        if (count == 1) "$spokenGroup, 1 task" else "$spokenGroup, $count tasks"

    // Messages

    /** [message]'s snackbar text; weeks are named with [ranges]. */
    fun messageText(message: ListsMessage, ranges: WeekRangeFormat): String = when (message) {
        is ListsMessage.WriteFailed -> writeFailedText(message.write)
        is ListsMessage.Scheduled -> "Scheduled in ${ranges.format(message.week)}"
        is ListsMessage.Imported -> importedText(message)
        is ListsMessage.ItemMissing -> ITEM_MISSING
        is ListsMessage.EditedGone -> ConflictText.goneWhileEditing(message.kind)
        is ListsMessage.ListMissing -> LIST_MISSING
    }

    fun messageAction(message: ListsMessage): String? = when (message) {
        is ListsMessage.WriteFailed -> PlannerText.RETRY
        is ListsMessage.Scheduled -> PlannerText.SHOW
        is ListsMessage.Imported, is ListsMessage.ItemMissing, is ListsMessage.ListMissing, is ListsMessage.EditedGone -> null
    }

    /**
     * The import's report (plan 003 section 10), for example "Added 2 items. Skipped 2: 1 already on the list, 1 repeated
     * in your selection. 1 task no longer exists." Zero counts are left out; with nothing added it starts "No items were
     * added.".
     */
    private fun importedText(message: ListsMessage.Imported): String = buildList {
        add(
            when (message.added) {
                0 -> "No items were added."
                1 -> "Added 1 item."
                else -> "Added ${message.added} items."
            },
        )
        val skipped = message.alreadyOnList + message.repeatedInSelection
        if (skipped > 0) {
            val reasons = listOfNotNull(
                message.alreadyOnList.takeIf { it > 0 }?.let { "$it already on the list" },
                message.repeatedInSelection.takeIf { it > 0 }?.let { "$it repeated in your selection" },
            )
            add("Skipped $skipped: ${reasons.joinToString(", ")}.")
        }
        when (message.missing) {
            0 -> Unit
            1 -> add("1 task no longer exists.")
            else -> add("${message.missing} tasks no longer exist.")
        }
    }.joinToString(" ")

    private fun writeFailedText(write: ListWrite): String = when (write) {
        is ListWrite.AddItem -> "Couldn't add “${PlannerText.shortTitle(write.title)}”."
        is ListWrite.SetChecked -> updateFailed(write.title)
        is ListWrite.MoveItem -> "Couldn't move “${PlannerText.shortTitle(write.title)}”."
        is ListWrite.DeleteItem -> deleteFailed(write.title)
        is ListWrite.DeleteList -> deleteFailed(write.name)
        is ListWrite.Schedule -> "Couldn't schedule “${PlannerText.shortTitle(write.title)}”."
        is ListWrite.Import -> "Couldn't add the tasks."
    }

    private fun updateFailed(title: String) = "Couldn't update “${PlannerText.shortTitle(title)}”."

    private fun deleteFailed(title: String) = "Couldn't delete “${PlannerText.shortTitle(title)}”."
}
