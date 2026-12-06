package app.dayflow.lists.ui

import app.dayflow.lists.LinkedTask
import app.dayflow.lists.ListKind
import app.dayflow.lists.ListSummary
import app.dayflow.lists.ListTextError
import app.dayflow.planner.PlannerText
import app.dayflow.planner.formatWeekRange

/**
 * Every user-visible Lists string (English only). A Shopping list uses shopping wording; a Checklist uses neutral
 * wording, with no "shopping" or "bought" anywhere (AC-72).
 */
object ListsText {
    // Overview
    const val LISTS_TITLE = "Lists"
    const val NEW_LIST = "New list"
    const val LISTS_EMPTY = "No lists yet. Create one for ideas, groceries or packing."
    const val LISTS_LOAD_FAILED = "Couldn't load your lists."
    const val RENAME = "Rename"
    const val TRIP_IN_PROGRESS = "Trip in progress"

    // Kinds
    const val KIND_LIST = "List"
    const val KIND_SHOPPING = "Shopping list"
    const val KIND_CHECKLIST = "Checklist"
    const val KIND_LIST_HELP = "Keep items across weeks. Check them off or schedule them as tasks."
    const val KIND_SHOPPING_HELP = "Your usual items, reused for every shopping trip."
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
    const val DELETE_LIST_TRIP_NOTE = "The trip in progress will be discarded."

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
    const val SCHEDULED_INBOX = "Scheduled · Inbox"

    // Schedule as task
    const val SCHEDULE_IN_WEEK = "Schedule in week"
    const val SCHEDULING = "Scheduling…"

    // Trip
    const val JUST_THIS_TRIP = "Just this trip"
    const val ADD_EXTRA = "Add extra"
    const val CHANGE_ITEMS = "Change items"
    const val PREPARING_HINT = "Tap an item to skip it this time."
    const val TRIP_EMPTY = "Nothing to show. Use Change items to choose items."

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
        ListKind.SHOPPING -> KIND_SHOPPING
        ListKind.CHECKLIST -> KIND_CHECKLIST
    }

    fun kindHelp(kind: ListKind): String = when (kind) {
        ListKind.LIST -> KIND_LIST_HELP
        ListKind.SHOPPING -> KIND_SHOPPING_HELP
        ListKind.CHECKLIST -> KIND_CHECKLIST_HELP
    }

    fun itemCount(count: Int): String = if (count == 1) "1 item" else "$count items"

    /** An overview row's detail line: "List · 5 items" or "Shopping list · 3 items · Trip in progress". */
    fun summaryDetail(summary: ListSummary): String = buildString {
        append(kindName(summary.list.kind))
        append(" · ")
        append(itemCount(summary.itemCount))
        if (summary.tripPhase != null) append(" · ").append(TRIP_IN_PROGRESS)
    }

    /** An overview row's menu button name. */
    fun listActionsLabel(name: String): String = "More actions for “${PlannerText.shortTitle(name)}”"

    /** An item row's menu button name. */
    fun itemActionsLabel(title: String): String = "More actions for “${PlannerText.shortTitle(title)}”"

    /** A linked item's line: "Scheduled · 14 – 20 Dec 2026" or "Scheduled · Inbox". */
    fun scheduledLabel(link: LinkedTask): String =
        link.weekStart?.let { "Scheduled · ${formatWeekRange(it)}" } ?: SCHEDULED_INBOX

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
    fun deleteListMessage(name: String, hasTrip: Boolean, kind: ListKind): String = buildString {
        append("Delete “${PlannerText.shortTitle(name)}”? Its items will be deleted.")
        if (kind == ListKind.LIST) append(" Scheduled tasks stay in your planner.")
        if (hasTrip) append(' ').append(DELETE_LIST_TRIP_NOTE)
    }

    // Kind-specific trip wording (AC-72)

    /** The pinned button of a Shopping list or Checklist without a trip. */
    fun startTrip(kind: ListKind): String = if (kind == ListKind.SHOPPING) "Start shopping trip" else "Start checklist"

    /** The preparation's pinned button. */
    fun startShopping(kind: ListKind): String = if (kind == ListKind.SHOPPING) "Start shopping" else "Start"

    /** The pinned finish button while in progress. */
    fun finishTrip(kind: ListKind): String = if (kind == ListKind.SHOPPING) "Finish trip" else "Finish"

    /** The heading above bought rows while in progress. */
    fun boughtHeader(kind: ListKind, count: Int): String =
        if (kind == ListKind.SHOPPING) "Bought ($count)" else "Done ($count)"

    fun boughtHeaderLabel(kind: ListKind, count: Int): String =
        if (kind == ListKind.SHOPPING) "Bought, ${itemCount(count)}" else "Done, ${itemCount(count)}"

    /** A bought row's secondary line while preparing. */
    fun boughtMark(kind: ListKind): String = if (kind == ListKind.SHOPPING) "Bought" else "Done"

    /** The finish question's text, for example "1 item not bought." */
    fun unboughtMessage(kind: ListKind, count: Int): String =
        if (kind == ListKind.SHOPPING) "${itemCount(count)} not bought." else "${itemCount(count)} not done."

    /**
     * A preparing row's spoken name, for example "Bread, selected for this trip" (AC-75), ending in ", bought"
     * (Checklist: ", done") for a chosen row bought before "Change items".
     */
    fun preparingRowLabel(
        title: String,
        skipped: Boolean,
        isExtra: Boolean,
        isBought: Boolean,
        kind: ListKind,
    ): String = buildString {
        append(title)
        append(if (skipped) ", skipped for this trip" else ", selected for this trip")
        if (isExtra) append(", just this trip")
        if (isBought && !skipped) append(if (kind == ListKind.SHOPPING) ", bought" else ", done")
    }

    /** A preparing row's tap action, for example "Skip “Yogurt” for this trip" (AC-75). */
    fun skipAction(title: String, skipped: Boolean): String =
        if (skipped) "Include “$title” in this trip" else "Skip “$title” for this trip"

    /** An in-progress row's tap action, for example "Mark “Bread” bought" (AC-75). */
    fun boughtAction(kind: ListKind, title: String, bought: Boolean): String = when {
        kind == ListKind.SHOPPING && !bought -> "Mark “$title” bought"
        kind == ListKind.SHOPPING -> "Mark “$title” not bought"
        !bought -> "Mark “$title” done"
        else -> "Mark “$title” not done"
    }

    /** An extra's remove button name. */
    fun removeExtraLabel(title: String): String = "Remove “${PlannerText.shortTitle(title)}”"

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

    fun messageText(message: ListsMessage): String = when (message) {
        is ListsMessage.WriteFailed -> writeFailedText(message.write)
        is ListsMessage.Scheduled -> "Scheduled in ${formatWeekRange(message.week)}"
        is ListsMessage.Imported -> buildString {
            append(if (message.added == 1) "Added 1 item" else "Added ${message.added} items")
            if (message.skippedDuplicates > 0) append(", ${message.skippedDuplicates} already on the list")
        }
        is ListsMessage.ItemMissing -> ITEM_MISSING
        is ListsMessage.ListMissing -> LIST_MISSING
    }

    fun messageAction(message: ListsMessage): String? = when (message) {
        is ListsMessage.WriteFailed -> PlannerText.RETRY
        is ListsMessage.Scheduled -> PlannerText.SHOW
        is ListsMessage.Imported, is ListsMessage.ItemMissing, is ListsMessage.ListMissing -> null
    }

    private fun writeFailedText(write: ListWrite): String = when (write) {
        is ListWrite.AddItem -> "Couldn't add “${PlannerText.shortTitle(write.title)}”."
        is ListWrite.AddExtra -> "Couldn't add “${PlannerText.shortTitle(write.title)}”."
        is ListWrite.SetChecked -> updateFailed(write.title)
        is ListWrite.MoveItem -> "Couldn't move “${PlannerText.shortTitle(write.title)}”."
        is ListWrite.DeleteItem -> deleteFailed(write.title)
        is ListWrite.DeleteList -> deleteFailed(write.name)
        is ListWrite.RemoveExtra -> "Couldn't remove “${PlannerText.shortTitle(write.title)}”."
        is ListWrite.Schedule -> "Couldn't schedule “${PlannerText.shortTitle(write.title)}”."
        is ListWrite.Import -> "Couldn't add the tasks."
        is ListWrite.SetSkipped -> updateFailed(write.title)
        is ListWrite.SetBought -> updateFailed(write.title)
        is ListWrite.StartTrip, is ListWrite.SetPhase, is ListWrite.FinishTrip -> CHANGE_FAILED
    }

    private fun updateFailed(title: String) = "Couldn't update “${PlannerText.shortTitle(title)}”."

    private fun deleteFailed(title: String) = "Couldn't delete “${PlannerText.shortTitle(title)}”."
}
