package app.dayflow.backup.ui

import app.dayflow.backup.BackupCounts
import app.dayflow.backup.BackupProblem
import app.dayflow.backup.DiscardedFile
import app.dayflow.backup.ExportFailure
import app.dayflow.backup.RestoreIntoAccount
import app.dayflow.planner.PlannerText

/**
 * The Backup and restore screen's English copy (v2 section 5), designed first in the prototype (`backupPage()`,
 * `backupProblems`). Agent defaults pending owner review (P-50, and P-53 for the integration's additions), except
 * [REMINDERS_PENDING] and the planner's "Backup restored", which are owner-approved (integration task, owner answer
 * Q3). The notification lines reuse the editor's wording. Apostrophes are straight, like the rest of the app's strings.
 */
object BackupText {
    const val TITLE = "Backup and restore"

    const val PRIVACY_TITLE = "Keep backups private"
    const val PRIVACY_BODY = "Backups are not encrypted. Anyone who can open the file can read your tasks, notes, " +
        "lists, goals and reminders. Save it somewhere private."
    const val PERMISSIONS_NOT_INCLUDED = "Notification and alarm permissions aren't included."

    const val EXPORT_HEADING = "Export"
    const val EXPORT_BODY = "Save all your tasks, repeats, subtasks, reminders, lists, categories, goals, display " +
        "settings and any unsaved task draft to one file."
    const val EXPORT_ACTION = "Export backup"
    const val EXPORTING = "Saving backup…"
    const val EXPORT_SAVED = "Backup saved"
    const val EXPORT_FAILED_TITLE = "Couldn't save the backup"
    const val EXPORT_FAILED_BODY = "Check that the location is still available and has space, then try again."
    const val MAY_BE_INCOMPLETE = "The file you chose may be incomplete."
    const val EXPORT_TOO_LARGE_BODY = "This backup is too large to restore later, so it wasn't saved."
    const val TRY_AGAIN = "Try again"

    /** A file was chosen for an export that was over by then. */
    fun discarded(file: DiscardedFile): String = when (file) {
        DiscardedFile.DELETED -> "No backup was saved. Export it again."
        DiscardedFile.EMPTY -> "No backup was saved. If the file you chose is empty, you can delete it."
        DiscardedFile.KEPT -> "No backup was saved. The file you chose wasn't changed."
    }

    /** The copy that Dayflow made by itself before the device joined an account (V3-17). */
    const val SAVED_COPY_HEADING = "Tasks from before you signed in"
    const val SAVED_COPY_BODY = "Dayflow kept a copy of what was on this device. It stays here until you log out."
    const val SAVED_COPY_ACTION = "Export it"

    const val RESTORE_HEADING = "Restore"
    const val RESTORE_BODY = "Replace everything in Dayflow on this device with a backup file."
    const val RESTORE_ACTION = "Restore from backup"

    const val VALIDATING = "Checking backup…"
    const val INVALID_TITLE = "Can't restore this file"
    const val NOTHING_CHANGED = "Nothing on this device has changed."
    const val CHOOSE_ANOTHER_FILE = "Choose another file"
    const val CANCEL = PlannerText.CANCEL

    /** Where nothing restores into an account. Where something does, `RestoreText.SIGN_IN` is said instead. */
    const val RESTORE_INTO_ACCOUNT = "This device's data belongs to your account, so a backup can't replace it here. " +
        "You can still export a backup."

    const val PREVIEW_TITLE = "Restore this backup?"
    const val CONTENTS_HEADING = "In this backup"
    const val COUNT_TASKS = "Tasks"
    const val COUNT_SERIES = "Repeating tasks"
    const val COUNT_SUBTASKS = "Subtasks"
    const val COUNT_LISTS = "Lists"
    const val COUNT_LIST_ITEMS = "List items"
    const val COUNT_CATEGORIES = "Categories"
    const val COUNT_GOALS = "Goals"
    const val COUNT_REMINDERS = "Tasks with reminders"
    const val COUNT_DRAFT = "Unsaved task draft"
    const val YES = "Yes"
    const val NO = "No"
    const val COUNT_DISPLAY_SETTINGS = "Display settings"
    const val INCLUDED = "Included"

    /** A format 1 file had no display settings; its upgrade uses the defaults. */
    const val DEFAULTS = "Defaults"
    const val DEVICE_HEADING = "On this device now"
    const val REPLACES_TITLE = "Replaces everything"
    const val REPLACES_BODY = "Restoring replaces all tasks, lists, categories, goals, reminders, display settings and " +
        "any unsaved task draft on this device. It doesn't merge."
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

    /** Owner-approved (integration task, owner answer Q3): the reminder update after the commit has not finished. */
    const val REMINDERS_PENDING = "Data restored. Reminders will update the next time Dayflow opens."

    const val RESTORE_FAILED_TITLE = "Couldn't restore the backup"
    const val RESTORE_FAILED_BODY = "Your data hasn't changed."

    /** "1 task", "3 tasks". */
    fun count(n: Int, one: String, other: String = one + "s"): String = "$n ${if (n == 1) one else other}"

    /**
     * The export result's counts: "7 tasks · 1 repeating task · 3 subtasks · 3 lists · 10 list items · 7 categories ·
     * 2 goals". The category count always shows; other zeros, except tasks and lists, are left out.
     */
    fun exportCounts(c: BackupCounts): String = listOfNotNull(
        count(c.tasks, "task"),
        c.repeatingSeries.takeIf { it > 0 }?.let { count(it, "repeating task") },
        c.subtasks.takeIf { it > 0 }?.let { count(it, "subtask") },
        count(c.lists, "list"),
        c.listItems.takeIf { it > 0 }?.let { count(it, "list item") },
        count(c.categories, "category", "categories"),
        c.goals.takeIf { it > 0 }?.let { count(it, "goal") },
    ).joinToString(" · ")

    /** The Tasks row: "8 open · 1 completed", "8 open", "1 completed" or "0". */
    fun taskCount(c: BackupCounts): String {
        if (c.tasks == 0) return "0"
        return listOfNotNull(
            c.openTasks.takeIf { it > 0 }?.let { "$it open" },
            c.completedTasks.takeIf { it > 0 }?.let { "$it completed" },
        ).joinToString(" · ")
    }

    /** The Display settings row: "Defaults" for a format 1 file (it had none), otherwise "Included". */
    fun displaySettings(formatVersion: Int): String = if (formatVersion == 1) DEFAULTS else INCLUDED

    /** [date] and [time] are already in the device's locale format. */
    fun backupFrom(date: String, time: String): String = "Backup from $date at $time"

    fun madeWith(versionName: String): String = "Made with Dayflow $versionName"

    /** "All Dayflow data on this device (12 tasks, 3 lists, 7 categories and 2 goals) will be replaced by the backup from …" */
    fun confirmBody(device: BackupCounts, date: String): String =
        "All Dayflow data on this device (${count(device.tasks, "task")}, ${count(device.lists, "list")}, " +
            "${count(device.categories, "category", "categories")} and ${count(device.goals, "goal")}) will be " +
            "replaced by the backup from $date. This can't be undone."

    fun restoredBody(date: String): String =
        "Dayflow now has the tasks, lists, categories, goals and reminders from the backup of $date."

    /**
     * The export-failed body: Too large and Unrestorable have their own (no Try again), the read and write failures the
     * location advice. Unrestorable names the validator's detail when the problem has one.
     */
    fun exportFailedBody(reason: ExportFailure): String = when (reason) {
        ExportFailure.TooLarge -> EXPORT_TOO_LARGE_BODY
        is ExportFailure.Unrestorable -> detailText(reason.problem)
            ?.let { "Dayflow found data it can't back up safely (Details: $it). Nothing was saved." }
            ?: "Dayflow found data it can't back up safely. Nothing was saved."
        ExportFailure.ReadFailed, ExportFailure.WriteFailed -> EXPORT_FAILED_BODY
        ExportFailure.TimedOut -> "It took too long. $MAY_BE_INCOMPLETE Choose another place and try again."
        ExportFailure.Cancelled -> MAY_BE_INCOMPLETE
    }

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
        RestoreIntoAccount -> RESTORE_INTO_ACCOUNT
    }

    /** The small detail line under some problems ("Details: …"), or null. */
    fun problemDetail(problem: BackupProblem): String? = detailText(problem)?.let { "Details: $it" }

    /** The validator's detail for invalid content and a missing reference, without the "Details: " prefix. */
    fun detailText(problem: BackupProblem): String? = when (problem) {
        is BackupProblem.InvalidContent -> "${problem.section}: ${problem.detail}"
        is BackupProblem.DanglingReference ->
            "${problem.section} ${problem.rowId} refers to ${problem.target}, which isn't in the file"
        else -> null
    }
}
