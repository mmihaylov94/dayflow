package app.dayflow.sync.restore.ui

import app.dayflow.account.UnfinishedWork
import app.dayflow.sync.restore.ConfirmRestoreOutcome

/** The words of a restore into the account, designed first in the prototype. */
internal object RestoreText {
    const val SECTION = "Replace everything in your account, on every device, with a backup file."

    const val PREPARING = "Making a private copy…"
    const val PREPARING_BODY = "Dayflow checks the file and keeps a copy, so the restore can finish even if the file is moved."

    const val NOT_NOW = "Can't restore now"
    const val COPY_FAILED = "Dayflow couldn't make a private copy of the file. Check that it is still available, then choose it again."
    const val RESTORE_UNFINISHED = "Another restore isn't finished yet. Wait for it, or cancel it."
    const val SETUP_UNFINISHED = "Your tasks are still being added to your account. Try again when that is done."

    /** The data belongs to an account, and without its session the account cannot get the backup. */
    const val SIGN_IN = "This device's data belongs to your account. Sign in again, then restore the backup. You can still export a backup."
    const val CHANGED = "Something changed in the meantime. Choose the backup again."

    const val REPLACES_TITLE = "Replaces everything in your account"
    const val REPLACES_HERE = "Your unsaved task draft and display settings are replaced on this device only."
    const val RESTORE_ACTION = "Restore…"

    const val CONFIRM_TITLE = "Restore for your whole account?"
    /** The later change of a value that the backup replaces with another one becomes a question (M35). */
    const val LATER_CHANGES = "Changes you make from now on are kept and applied afterwards. " +
        "If you change something that is different in the backup, Dayflow asks you to decide."
    const val RESTORE = "Restore"
    const val STARTING = "Starting the restore…"

    const val CANCEL = "Cancel restore"
    const val CANCELLED = "The restore was cancelled"
    const val TRY_AGAIN = "Try again"
    const val PROGRESS = "Restoring your backup"

    const val BANNER = "Restoring a backup. Changes you make now are kept."

    /** What the user can do about a replacement that waits: text may be open that has no other place yet. */
    private const val SAVE_OPEN = "If a task, goal, list or category is still open, save it or discard it, then try again."

    private const val KEPT = "Your changes are kept."

    fun replaces(email: String?): String =
        "Restoring replaces all tasks, lists, categories and goals of ${email ?: "your account"}, on every device. It doesn't merge."

    fun confirmBody(email: String?): String = "This replaces all Dayflow data in ${email ?: "your account"}, on every device. It doesn't merge."

    /** What waits for the server is given up with the rest; null when nothing does. */
    fun pending(count: Int): String? = when (count) {
        0 -> null
        1 -> "1 change on this device isn't in your account yet and will be replaced too."
        else -> "$count changes on this device aren't in your account yet and will be replaced too."
    }

    fun percent(percent: Int): String = "$percent %"

    /** Rounded up, so that freeing this much is enough. */
    fun noSpace(missingBytes: Long): String {
        val megabyte = 1024L * 1024
        return "Not enough free storage to restore safely; free ${(missingBytes + megabyte - 1) / megabyte} MB."
    }

    fun unfinished(work: UnfinishedWork): String = when (work) {
        UnfinishedWork.RESTORE -> RESTORE_UNFINISHED
        UnfinishedWork.SETUP -> SETUP_UNFINISHED
    }

    /** Why the confirmed restore did not start; null when it did. */
    fun problem(outcome: ConfirmRestoreOutcome): String? = when (outcome) {
        ConfirmRestoreOutcome.STARTED -> null
        ConfirmRestoreOutcome.OFFLINE -> "Connect to the internet to restore. The backup replaces your account's data, so Dayflow has to reach it."
        ConfirmRestoreOutcome.CHANGED -> CHANGED
        ConfirmRestoreOutcome.UNSAVED -> "Your last change on this device isn't saved yet, so nothing was restored. " +
            SAVE_OPEN
        ConfirmRestoreOutcome.FAILED -> "Something went wrong, and nothing was restored. Try again."
    }

    /** The title and the text of a restore under way. */
    fun line(line: RestoreLine): Pair<String, String> = when (line) {
        RestoreLine.UPLOAD -> "Restoring your backup…" to "Changes you make now are applied afterwards."
        RestoreLine.WAIT -> "The restore waits for a connection" to "It goes on by itself. Changes you make now are applied afterwards."
        RestoreLine.CANCELLING -> "The restore is cancelled when you're online again" to "Dayflow has to ask your account whether it already happened."
        RestoreLine.DEVICE -> "Replacing the data on this device…" to "Your account already has the backup's data."
        RestoreLine.WAIT_DEVICE -> "The restore waits for a connection" to
            "Your account already has the backup's data. This device gets it when you're online again. $KEPT"
        RestoreLine.SPACE -> "Not enough free storage" to "Your account already has the backup's data. Free some storage, and this device gets it too."
        RestoreLine.UNSAVED -> "The restore waits for your last change" to "Your account already has the backup's data. " +
            "This device gets it once your last change here is saved. $SAVE_OPEN"
        RestoreLine.UPGRADE -> "Update Dayflow to finish the restore" to KEPT
        RestoreLine.NEWER -> "The restore waits" to
            "This version of Dayflow is newer than your account can be used with yet. The restore goes on by itself later. $KEPT"
        RestoreLine.ERROR -> "Couldn't finish the restore" to "Something went wrong. Dayflow will try again by itself. $KEPT"
    }
}
