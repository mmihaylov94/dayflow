package app.dayflow.backup.ui

import app.dayflow.backup.BackupCounts
import app.dayflow.backup.BackupProblem
import app.dayflow.backup.ExportFailure
import app.dayflow.planner.PlannerText

/**
 * The Backup and restore screen's English copy (v2 section 5), designed first in the prototype (`backupPage()`,
 * `backupProblems`). All of it is an agent default pending owner review (P-50). The notification lines reuse the
 * editor's wording. Apostrophes are straight, like the rest of the app's strings.
 */
object BackupText {
    const val TITLE = "Backup and restore"

    const val PRIVACY_TITLE = "Keep backups private"
    const val PRIVACY_BODY = "Backups are not encrypted. Anyone who can open the file can read your tasks, notes, " +
        "lists and reminders. Save it somewhere private."
    const val PERMISSIONS_NOT_INCLUDED = "Notification and alarm permissions aren't included."

    const val EXPORT_HEADING = "Export"
    const val EXPORT_BODY = "Save all your tasks, repeats, subtasks, reminders, lists and any unsaved task draft to one file."
    const val EXPORT_ACTION = "Export backup"
    const val EXPORTING = "Saving backup…"
    const val EXPORT_SAVED = "Backup saved"
    const val EXPORT_FAILED_TITLE = "Couldn't save the backup"
    const val EXPORT_FAILED_BODY = "Check that the location is still available and has space, then try again."
    const val EXPORT_TOO_LARGE_BODY = "This backup is too large to restore later, so it wasn't saved."
    const val TRY_AGAIN = "Try again"

    const val RESTORE_HEADING = "Restore"
    const val RESTORE_BODY = "Replace everything in Dayflow on this device with a backup file."
    const val RESTORE_ACTION = "Restore from backup"

    const val VALIDATING = "Checking backup…"
    const val INVALID_TITLE = "Can't restore this file"
    const val NOTHING_CHANGED = "Nothing on this device has changed."
    const val CHOOSE_ANOTHER_FILE = "Choose another file"
    const val CANCEL = PlannerText.CANCEL

    const val PREVIEW_TITLE = "Restore this backup?"
    const val CONTENTS_HEADING = "In this backup"
    const val COUNT_TASKS = "Tasks"
    const val COUNT_SERIES = "Repeating tasks"
    const val COUNT_SUBTASKS = "Subtasks"
    const val COUNT_LISTS = "Lists"
    const val COUNT_LIST_ITEMS = "List items"
    const val COUNT_REMINDERS = "Tasks with reminders"
    const val COUNT_DRAFT = "Unsaved task draft"
    const val YES = "Yes"
    const val NO = "No"
    const val REPLACES_TITLE = "Replaces everything"
    const val REPLACES_BODY = "Restoring replaces all tasks, lists, subtasks, reminders and any unsaved task draft on " +
        "this device. It doesn't merge."
    const val REPLACE_ACTION = "Replace data…"

    const val CONFIRM_TITLE = "Replace all Dayflow data?"
    const val CONFIRM_ACTION = "Replace data"

    const val RESTORING = "Restoring backup…"
    const val RESTORING_BODY = "Keep Dayflow open. Your current data stays as it is until the restore finishes."

    const val RESTORED_TITLE = "Data restored"
    const val DRAFT_REOPENS = "The backup's unsaved task draft opens when you tap Done."
    const val NOTIFICATIONS_OFF = PlannerText.NOTIFICATIONS_OFF
    const val OPEN_SETTINGS = "Open settings"
    const val NOTIFICATIONS_NOT_ASKED = "Allow notifications so the restored reminders can appear."
    const val ALLOW_NOTIFICATIONS = "Allow notifications"
    const val REMINDERS_MAY_BE_LATE = PlannerText.REMINDERS_MAY_BE_LATE
    const val ALLOW_EXACT_TIMING = PlannerText.ALLOW_EXACT_TIMING
    const val DONE = "Done"

    const val RESTORE_FAILED_TITLE = "Couldn't restore the backup"
    const val RESTORE_FAILED_BODY = "Your data hasn't changed."

    /** "1 task", "3 tasks". */
    fun count(n: Int, one: String, other: String = one + "s"): String = "$n ${if (n == 1) one else other}"

    /** The export result's counts: "7 tasks · 1 repeating task · 3 subtasks · 3 lists · 10 list items" (zeros left out). */
    fun exportCounts(c: BackupCounts): String = listOfNotNull(
        count(c.tasks, "task"),
        c.repeatingSeries.takeIf { it > 0 }?.let { count(it, "repeating task") },
        c.subtasks.takeIf { it > 0 }?.let { count(it, "subtask") },
        count(c.lists, "list"),
        c.listItems.takeIf { it > 0 }?.let { count(it, "list item") },
    ).joinToString(" · ")

    /** The preview's Tasks value: "9" or "9 · 1 completed". */
    fun taskCount(c: BackupCounts): String =
        if (c.completedTasks > 0) "${c.tasks} · ${c.completedTasks} completed" else c.tasks.toString()

    /** [date] and [time] are already in the device's locale format. */
    fun backupFrom(date: String, time: String): String = "Backup from $date at $time"

    fun madeWith(versionName: String): String = "Made with Dayflow $versionName"

    fun deviceTasks(currentTasks: Int): String = "This device has ${count(currentTasks, "task")} now."

    fun confirmBody(currentTasks: Int, date: String): String =
        "Everything on this device (${count(currentTasks, "task")}) will be replaced by the backup from $date. " +
            "This can't be undone."

    fun restoredBody(date: String): String = "Dayflow now has the tasks, lists and reminders from the backup of $date."

    /** The export-failed body: too large has its own (no Try again), every other reason the location advice. */
    fun exportFailedBody(reason: ExportFailure): String =
        if (reason == ExportFailure.TooLarge) EXPORT_TOO_LARGE_BODY else EXPORT_FAILED_BODY

    /** The message for each [BackupProblem] (prototype `backupProblems`); Corrupt and IntegrityMismatch share one. */
    fun problem(problem: BackupProblem): String = when (problem) {
        BackupProblem.ReadFailed -> "Couldn't read the file."
        BackupProblem.TooLarge -> "This file is too large to be a Dayflow backup."
        BackupProblem.NotABackup -> "This file isn't a Dayflow backup."
        BackupProblem.Truncated -> "The file is incomplete. It may not have finished copying."
        BackupProblem.Corrupt, BackupProblem.IntegrityMismatch -> "The file is damaged and can't be restored."
        is BackupProblem.UnsupportedVersion ->
            if (problem.newer) {
                "Made by a newer version of Dayflow. Update the app to restore it."
            } else {
                "This backup's format is no longer supported."
            }
        is BackupProblem.InvalidContent -> "The backup contains data Dayflow can't use."
        is BackupProblem.DanglingReference ->
            "The backup is inconsistent: some items refer to data that isn't in the file."
    }

    /** The small detail line under some problems, or null. */
    fun problemDetail(problem: BackupProblem): String? = when (problem) {
        is BackupProblem.InvalidContent -> "Details: ${problem.section}: ${problem.detail}"
        is BackupProblem.DanglingReference ->
            "Details: ${problem.section} ${problem.rowId} refers to ${problem.target}, which isn't in the file"
        else -> null
    }
}
