package app.dayflow.sync.ui

import app.dayflow.sync.conflict.ConflictAction
import app.dayflow.sync.conflict.ConflictDetails
import app.dayflow.sync.conflict.ConflictItem
import app.dayflow.sync.conflict.ConflictKind
import app.dayflow.sync.conflict.ConflictRow
import app.dayflow.sync.conflict.RowChange
import app.dayflow.sync.conflict.ShownValue
import app.dayflow.sync.conflict.UNREADABLE_ENTRY
import app.dayflow.sync.push.CHANGED
import app.dayflow.sync.push.COMPLETION_CHANGED
import app.dayflow.sync.push.UNSYNCABLE

/** Why a choice was not carried out, shown at the top of the entry's page. Nothing was changed. */
sealed interface ConflictsAlert {
    data object ChangedAgain : ConflictsAlert

    /** What would be discarded is being sent. */
    data object Busy : ConflictsAlert

    data object RowMissing : ConflictsAlert

    /** [rule] is the rule that is broken, if it has a name. */
    data class Refused(val rule: String?) : ConflictsAlert

    data object Failed : ConflictsAlert
}

/**
 * The words of the conflicting changes and their notices (V3-16, copied from the prototype). Codes, rules, units and change types are
 * only ever looked up here: one that this version does not know gets general words, never its own name.
 */
object ConflictsText {
    const val TITLE = "Conflicting changes"
    const val ENTRY_TITLE = "Conflicting change"

    /** The row on Profile that opens them. */
    const val REVIEW = "Review conflicting changes"
    const val INTRO = "These changes couldn't be combined. Nothing is lost until you choose."
    const val NONE = "Nothing to decide. When something changes on two devices at once and Dayflow can't combine it, it appears here."
    const val LOADING = "Loading…"
    const val LOAD_FAILED = "Couldn't load the changes."
    const val TRY_AGAIN = "Try again"
    const val NOTICES = "Notices"
    const val NOTICES_BODY = "Dayflow already took care of these."
    const val SHOW_FULL_TEXT = "Show full text"
    const val WHY_NOT = "Why it doesn't fit"
    const val SHORTENED = "Some of this was too large to keep. Restore brings back the rest."
    const val EXPORT_BACKUP = "Export backup"
    const val DISCARD_TITLE = "Discard your version?"
    const val CANCEL = "Cancel"
    const val DISCARD = "Discard"
    const val CANNOT_UNDO = "This can't be undone."
    const val WORKING = "Saving your choice…"

    internal const val MINE = "Mine"
    internal const val OTHER = "Other"
    internal const val NOW = "Now"
    internal const val WHOLE_CHANGE = "Your whole change"
    internal const val YOUR_CHANGE = "Your change"
    internal const val YOUR_VERSION = "Your version"
    internal const val YOUR_COPY = "Your copy"
    internal const val CHANGED_HERE = "Changed on this device"
    internal const val CHANGED_THERE = "Changed on another device · in use now"
    internal const val FROM_HERE = "From this device"
    internal const val IN_ACCOUNT = "In your account"

    /** The detail of the [REVIEW] row, for example "2 changes to decide · 1 notice"; null when there is nothing to show. */
    fun summary(counts: ConflictCounts): String? {
        if (counts.conflicts == 0 && counts.notices == 0) return null
        return listOfNotNull(
            "${count(counts.conflicts, "change")} to decide".takeIf { counts.conflicts > 0 },
            count(counts.notices, "notice").takeIf { counts.notices > 0 },
        ).joinToString(" · ")
    }

    internal fun count(n: Int, noun: String) = if (n == 1) "1 $noun" else "$n ${noun}s"

    internal fun type(item: ConflictItem): String = when (item) {
        ConflictItem.TASK -> "Task"
        ConflictItem.SUBTASK -> "Subtask"
        ConflictItem.SERIES -> "Repeating task"
        ConflictItem.SERIES_SUBTASK -> "Subtask of a repeating task"
        ConflictItem.LIST -> "List"
        ConflictItem.LIST_ITEM -> "List item"
        ConflictItem.GOAL -> "Goal"
        ConflictItem.CATEGORY -> "Category"
    }

    /** "task", for use inside a sentence. */
    internal fun noun(item: ConflictItem): String = type(item).lowercase()

    /** The entry's heading. A deleted or unreadable row may have no name left. */
    internal fun heading(details: ConflictDetails): String = when {
        details.code == UNREADABLE_ENTRY -> "A change that can't be shown"
        else -> details.itemName?.takeUnless { it.isBlank() } ?: "${type(details.item)} without a name"
    }

    internal fun quoted(details: ConflictDetails): String =
        details.itemName?.takeUnless { it.isBlank() }?.let { "“$it”" } ?: "This ${noun(details.item)}"

    /** The words for the merge unit a two-version entry is about. */
    internal fun unit(unit: String?, item: ConflictItem): String = when (unit) {
        "title" -> "Title"
        "name" -> "Name"
        "category_id" -> "Category"
        "priority" -> "Priority"
        "goal_id" -> "Goal"
        "schedule" -> "Planned day and time"
        "reminder_at", "reminder_template" -> "Reminder"
        "content", "series_content" -> "Notes or subtasks"
        "completion" -> "Completion"
        "checked" -> "Check mark"
        "recurrence", "series_link" -> "Repeat"
        "sort_key" -> "Order"
        "icon" -> "Icon"
        "color" -> "Color"
        "measure" -> "Type and target"
        "current_hundredths" -> "Current value"
        "status" -> "Status"
        "description" -> "Description"
        "dates" -> "Dates"
        "plan" -> "Plan"
        "link" -> if (item == ConflictItem.LIST_ITEM) "Check mark or planned task" else "Link"
        "task_id" -> "Task"
        "list_id" -> "List"
        else -> "Details"
    }

    /** The rule of a change that doesn't fit, by its contract ID. */
    internal fun rule(rule: String?): String = when (rule) {
        "T1" -> "A planned time needs a planned day."
        "T2" -> "The planned day has to be in the task's week."
        "T3" -> "A repeating task needs a week."
        "T4" -> "Each task of a repeat needs its own day."
        "T5" -> "A task has either notes or subtasks, not both."
        "T6" -> "A repeat can have only one task for each day."
        "T7" -> "The repeating task it belongs to was deleted."
        "S1" -> "The days of the repeat don't match its first day."
        "S2" -> "A reminder has to be within six days of the planned day."
        "S3" -> "The end of the repeat doesn't match its days."
        "S4" -> "A repeat that has an end can only end earlier."
        "S5" -> "Two versions of the repeat would cover the same days."
        "G1" -> "A target has to be above zero, and a whole number when the goal counts completed tasks."
        "G2" -> "The current value can't be below zero or that high."
        "G3" -> "The unit is too long or empty."
        "G4" -> "A goal can't change to or from Outcome, and only an outcome has a status, a description, a plan and dates."
        "G5" -> "The start date can't be after the target date."
        "C1" -> "Subtasks need a task that shows subtasks, not notes."
        "C2" -> "What it belongs to was deleted."
        "C3" -> "A list item can't be checked and planned as a task at once, and a task can belong to only one item."
        "C4" -> "Its category was deleted."
        "C5" -> "Its goal was deleted."
        "C6" -> "Every category needs its own name, and at least one category has to stay."
        else -> "The two changes can't both apply."
    }

    // The entry's one line in the list, and what happened

    private val ConflictDetails.isReplacedOccurrence: Boolean get() = item == ConflictItem.TASK && code == "replaced" && !isRestored

    /** The account lacks it because a backup was restored there. An occurrence can only lose its repeat, whatever took it. */
    private val ConflictDetails.isRestored: Boolean get() = code == "replaced" && item != ConflictItem.SERIES && ConflictAction.RESTORE in actions

    internal val ConflictDetails.isTooLarge: Boolean get() = kind == ConflictKind.INVALID && code == UNSYNCABLE

    /** The tasks a deleted repeat takes with it. */
    internal val ConflictDetails.taskCount: Int get() = mine.count { it.item == ConflictItem.TASK }

    internal fun line(details: ConflictDetails): String = when (details.kind) {
        ConflictKind.FIELD -> "${unit(details.unit, details.item)} changed on two devices"
        ConflictKind.INVARIANT -> "Your change doesn't fit any more"
        ConflictKind.DELETED -> when {
            details.item == ConflictItem.SERIES -> "The repeating task is no longer in your account"
            details.isRestored -> "Removed by a restore, changed here"
            details.isReplacedOccurrence -> "Its repeat was changed on another device"
            else -> "Deleted on another device, changed here"
        }
        ConflictKind.SERIES -> refusedChange(details.change?.type)
        ConflictKind.COPY -> "You have two copies of this task"
        ConflictKind.ENDED -> "It's after the end of its repeat"
        ConflictKind.INVALID -> when {
            details.code == UNREADABLE_ENTRY -> "Dayflow can't read this change"
            details.isTooLarge -> "This change is too large for your account"
            else -> "Your account didn't accept this change"
        }
        ConflictKind.NOTICE -> notice(details)
    }

    private fun refusedChange(type: String?): String = when (type) {
        "complete" -> "Completing it with its subtasks didn't apply"
        "reopen" -> "Reopening it didn't apply"
        "task_create", "series_create" -> "Adding this task didn't apply"
        "series_enable", "series_split", "series_stop", "series_delete_following" -> "Your change to the repeat didn't apply"
        "subtask_convert" -> "Turning the subtask into a task didn't apply"
        "item_schedule" -> "Planning this list item didn't apply"
        "items_import" -> "Adding tasks to this list didn't apply"
        "items_untick" -> "Clearing the check marks didn't apply"
        "reorder" -> "Your new order didn't apply"
        "occurrence_generate" -> "Adding the next task of this repeat didn't apply"
        else -> "Your change didn't apply"
    }

    /** [changed] is the number of details in the user's change. */
    internal fun why(details: ConflictDetails, changed: Int, repeatEnd: String? = null): String {
        val noun = noun(details.item)
        val gone = if (details.isRowMissing && details.kind != ConflictKind.INVALID) " It can't be brought back, so you can only discard your version." else ""
        return when (details.kind) {
            ConflictKind.FIELD ->
                if (details.isRowMissing) "You changed this here, but this $noun no longer exists. You can only discard your version."
                else "You changed this here, and it was changed on another device too. Choose which one to keep."
            ConflictKind.INVARIANT ->
                if (details.isRowMissing) "You changed this here, but what you changed no longer exists. You can only discard your version."
                else "You changed this here, and it was changed on another device too. Together they don't fit, so " +
                    (if (changed > 1) "none of your change was applied." else "your change wasn't applied.")
            ConflictKind.DELETED -> deleted(details, noun) + gone
            ConflictKind.SERIES -> {
                val isRepeat = details.change?.type.orEmpty().startsWith("series_") && details.change?.type != "series_create"
                (if (isRepeat) "The repeat was changed on another device first, so your change wasn't applied."
                else "Something was changed on another device first, so your change wasn't applied.") + when {
                    details.isRowMissing -> " What you changed no longer exists, so you can only discard your version."
                    isRepeat -> " Apply again makes your change again, or opens the editor with it filled in."
                    else -> " Apply again makes your change again."
                }
            }
            ConflictKind.COPY ->
                if (details.isRowMissing) "This task was created on two devices for the same day. Your copy no longer exists."
                else "This task was created on two devices for the same day. Yours is now a separate one-off task, and the other one keeps the repeat."
            ConflictKind.ENDED ->
                if (details.isRowMissing) "The repeat was ended on another device before this day. This task no longer exists."
                else "The repeat was ended on another device ${repeatEnd?.let { "on $it" } ?: "before this day"}. You changed this later one here."
            ConflictKind.INVALID -> when {
                details.code == UNREADABLE_ENTRY ->
                    "Dayflow can't show this change. A newer version of the app may be able to. If you don't need it, you can discard it."
                details.isTooLarge -> "This change is too large for your account, so it's only on this device. Everything else is fine. " +
                    "Dayflow tries again after an update."
                else -> "Your account didn't accept this change, and trying again won't help. Everything else is fine."
            }
            ConflictKind.NOTICE -> ""
        }
    }

    private fun deleted(details: ConflictDetails, noun: String): String {
        val tasks = details.taskCount
        return when {
            details.item == ConflictItem.SERIES && tasks > 0 ->
                "This repeating task is no longer in your account, but you added or changed ${if (tasks == 1) "one" else "$tasks"} of its tasks here." +
                    if (details.isRowMissing) "" else " You can bring ${if (tasks == 1) "it back as a one-off task" else "those back as one-off tasks"}. The repeat doesn't come back."
            details.item == ConflictItem.SERIES -> "This repeating task is no longer in your account, but you changed it here."
            details.isRestored -> "A backup was restored for your account, and it doesn't have this $noun. You changed the $noun here. This is your version."
            details.isReplacedOccurrence -> "You changed this task here, and its repeat was changed on another device, so this one was removed." + withoutRepeat(details)
            ConflictAction.RESTORE_ONE_OFF in details.actions -> "You changed this $noun here, and it was deleted on another device." + withoutRepeat(details)
            else -> "You changed this $noun here, and it was deleted on another device. This is your version."
        }
    }

    private fun withoutRepeat(details: ConflictDetails) =
        if (ConflictAction.RESTORE_ONE_OFF in details.actions) " You can bring it back without the repeat." else ""

    /** Under the rule: what Keep mine does. Only a task has an editor to open. */
    internal fun keepMineHelp(details: ConflictDetails): String = "Keep mine tries your whole change again." +
        if (details.item == ConflictItem.TASK || details.item == ConflictItem.SUBTASK) " If it still doesn't fit, the editor opens with your change filled in." else ""

    // Actions

    internal fun action(action: ConflictAction, details: ConflictDetails): String = when (action) {
        ConflictAction.KEEP_MINE -> "Keep mine"
        ConflictAction.KEEP_OTHER -> "Keep other"
        ConflictAction.RESTORE -> "Restore"
        ConflictAction.RESTORE_ONE_OFF ->
            if (details.item == ConflictItem.SERIES && details.taskCount != 1) "Restore as one-off tasks" else "Restore as a one-off task"
        ConflictAction.DISCARD -> DISCARD
        ConflictAction.APPLY_AGAIN -> "Apply again"
        ConflictAction.DELETE_COPY -> "Delete this copy"
        ConflictAction.KEEP_COPY -> "Keep"
        ConflictAction.KEEP_ONE_OFF -> "Keep as a one-off task"
        ConflictAction.DISMISS -> "Dismiss"
        ConflictAction.DELETE_AGAIN -> "Delete again"
        ConflictAction.RECREATE -> "Recreate"
        ConflictAction.DELETE_DUPLICATE -> "Delete duplicate"
        ConflictAction.COMPLETE_AGAIN -> "Complete again"
        ConflictAction.REOPEN -> "Reopen"
    }

    /** The short message after a choice was carried out; null for Dismiss, which says enough by itself. */
    internal fun done(action: ConflictAction, details: ConflictDetails): String? = when (action) {
        ConflictAction.KEEP_MINE -> "Kept your version"
        ConflictAction.KEEP_OTHER -> "Kept the other version"
        ConflictAction.RESTORE -> "${type(details.item)} restored"
        ConflictAction.RESTORE_ONE_OFF ->
            if (details.item == ConflictItem.SERIES && details.taskCount != 1) "Restored ${details.taskCount} one-off tasks" else "Restored as a one-off task"
        ConflictAction.DISCARD -> when {
            details.kind == ConflictKind.DELETED && details.item == ConflictItem.SERIES && details.taskCount > 1 -> "Tasks discarded"
            details.item == ConflictItem.TASK && (details.kind == ConflictKind.DELETED || details.kind == ConflictKind.ENDED) -> "Task discarded"
            else -> "Change discarded"
        }
        ConflictAction.APPLY_AGAIN -> when (details.change?.type) {
            "complete" -> "Task completed"
            "reopen" -> "Task reopened"
            else -> "Change applied"
        }
        ConflictAction.DELETE_COPY -> "Copy deleted"
        ConflictAction.KEEP_COPY -> "Kept both tasks"
        ConflictAction.KEEP_ONE_OFF -> "Kept as a one-off task"
        ConflictAction.DISMISS -> null
        ConflictAction.DELETE_AGAIN -> "${type(details.item)} deleted"
        ConflictAction.RECREATE -> "Category created again"
        ConflictAction.DELETE_DUPLICATE -> "Duplicate deleted"
        ConflictAction.COMPLETE_AGAIN -> "Task completed"
        ConflictAction.REOPEN -> "Task reopened"
    }

    /** What Discard does to the item, before [CANNOT_UNDO]. [also] is the number of other items whose later changes go too. */
    internal fun discard(details: ConflictDetails, also: Int): String {
        val name = quoted(details)
        val hasSubtasks = details.mine.any { it.item == ConflictItem.SUBTASK }
        val own = when (details.kind) {
            ConflictKind.DELETED -> when {
                details.item == ConflictItem.SERIES && details.taskCount > 1 -> "The ${details.taskCount} tasks stay removed."
                details.item == ConflictItem.SERIES || ConflictAction.RESTORE_ONE_OFF in details.actions -> "Your version of $name stays removed."
                details.item == ConflictItem.TASK && hasSubtasks -> "$name and its subtasks stay deleted."
                else -> "$name stays deleted."
            }
            ConflictKind.SERIES -> when (details.change?.type) {
                "series_enable", "series_split", "series_stop", "series_delete_following" -> "$name keeps the repeat it has now."
                "task_create", "series_create", "subtask_convert" -> "$name isn't added."
                else -> "$name stays as it is now."
            }
            ConflictKind.ENDED -> if (details.isRowMissing) "Your version of $name is removed." else "$name is deleted."
            ConflictKind.INVALID -> when {
                details.code == UNREADABLE_ENTRY -> "The change that can't be shown is removed."
                details.main?.change == RowChange.CREATED -> "$name is deleted from this device."
                details.isTooLarge -> "$name goes back to how it is in your account."
                else -> "Your change to $name is removed."
            }
            else -> "Your version of $name is removed."
        }
        return own + if (also > 0) " Later changes to ${count(also, "other item")} are discarded too." else ""
    }

    // What stopped a choice

    internal fun alert(alert: ConflictsAlert, details: ConflictDetails): String = when (alert) {
        ConflictsAlert.ChangedAgain ->
            if (details.kind == ConflictKind.NOTICE) "This changed again on another device. Check it and choose again."
            else "This changed again on another device. Check both versions and choose again."
        ConflictsAlert.Busy ->
            "Dayflow is saving this change to your account right now, so it can't be discarded yet. Try again in a moment. If you're offline, connect first."
        ConflictsAlert.RowMissing -> "Something this needs no longer exists, so nothing was changed. ${wayOut(details)}"
        is ConflictsAlert.Refused ->
            "This doesn't fit what you have now, so nothing was changed. " + (alert.rule?.let { "${rule(it)} " } ?: "") +
                "You can make the change yourself. ${wayOut(details)}"
        ConflictsAlert.Failed -> "Couldn't save your choice. Nothing was changed. Try again."
    }

    /** The choice that always closes the entry. */
    private fun wayOut(details: ConflictDetails): String = when {
        ConflictAction.DISCARD in details.actions -> "To close this, choose Discard."
        ConflictAction.KEEP_OTHER in details.actions -> "To close this, choose Keep other."
        ConflictAction.KEEP_COPY in details.actions -> "To close this, choose Keep."
        else -> "To close this, choose Dismiss."
    }

    // Notices

    internal fun notice(details: ConflictDetails): String {
        val name = quoted(details)
        val replacement = details.other.reference("category_id")?.name?.let { "“$it”" } ?: "another category"
        return when (details.code) {
            CHANGED -> "$name was changed on another device, so it wasn't deleted."
            COMPLETION_CHANGED ->
                if (details.mine.valueOf("completed_at").let { it != null && it != ShownValue.None }) "$name was reopened on another device, so it isn't completed."
                else "$name was completed on another device, so it's still completed."
            "category_replaced" ->
                if (details.item != ConflictItem.CATEGORY) "$name moved to $replacement, because its category was deleted on another device."
                else "${details.count?.let { count(it, "task") } ?: "Its tasks"} moved to $replacement, because the category $name was deleted on another device."
            "category_deleted" -> "You changed the category $name, but it was deleted on another device."
            "goal_deleted" -> "$name is no longer linked to a goal, because the goal was deleted on another device."
            "link_taken" ->
                if (details.mine.reference("linked_task_id")?.name != null) "$name was planned on two devices, so there are two tasks."
                else "$name was planned on two devices. The list shows the task from the other device."
            "name_taken" -> {
                val wanted = (details.mine.valueOf("name") as? ShownValue.Text)?.text
                val given = (details.other.valueOf("name") as? ShownValue.Text)?.text
                if (wanted == null || given == null) "Another category already has the name of $name."
                else "Another category is already called “$wanted”, so yours is now “$given”."
            }
            else -> "$name was adjusted to fit a change on another device."
        }
    }

    internal fun spokenNoticeAction(label: String, notice: String) = "$label: $notice"

    // The editor's hint

    /** What to do in the editor that opened with the change filled in. [time] is the change's planned time, already formatted. */
    internal fun editorHint(rule: String?, time: String?): String = when (rule) {
        "T1" -> if (time != null) "Choose a planned day, then set the time to $time." else "Choose a planned day, or remove the time."
        "T2" -> "Choose a planned day in the task's week."
        "T3" -> "Choose a week for this repeating task."
        "S2" -> "Choose a reminder within six days of the planned day."
        else -> "Check your change, then save."
    }
}

/** The row the entry is about, in the user's version. */
internal val ConflictDetails.main: ConflictRow? get() = mine.firstOrNull { it.id == itemId && it.item == item }

internal fun List<ConflictRow>.valueOf(column: String): ShownValue? =
    firstNotNullOfOrNull { row -> row.values.firstOrNull { it.column == column }?.value }

private fun List<ConflictRow>.reference(column: String): ShownValue.Reference? = valueOf(column) as? ShownValue.Reference
