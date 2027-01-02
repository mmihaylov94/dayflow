package app.dayflow.sync.ui

import app.dayflow.account.SetupFailure
import app.dayflow.sync.migration.SyncNotice
import app.dayflow.sync.restore.DeviceSection

/** Why the tasks of this device are not in the account yet, on the one card that says so (AS9). */
internal object FailureText {
    const val TITLE = "Your tasks aren't in your account yet"
    const val TRY_AGAIN = "Try again"

    fun reason(failure: SetupFailure): String = when (failure) {
        SetupFailure.STORAGE -> "Something went wrong on this device. Try again. If it keeps happening, free up some space."
        SetupFailure.DAMAGED -> "The copy Dayflow made of them was damaged."
        SetupFailure.REFUSED -> "Your account didn't accept them."
        SetupFailure.TOO_LARGE -> "They're too large to add."
        SetupFailure.UNRESTORABLE -> "Dayflow couldn't make a backup of them that can be restored, so it didn't add them."
    }
}

/** The results that stay until they are dismissed. */
internal object NoticeText {
    const val DISMISS = "Dismiss"

    /** What a notice says: its title and its text. */
    fun notice(notice: SyncNotice): Pair<String, String> = when (notice.kind) {
        SyncNotice.Kind.TOO_LATE -> "It was too late to cancel" to "Your tasks had already been added to your account."
        SyncNotice.Kind.ANSWER_LOST -> "Some items kept your account's version" to
            "Dayflow can't tell any more which ones. Your own versions are in the copy of your tasks from before you signed in. You can export it below."
        // Also when nobody cancelled it: the account can have dropped it.
        SyncNotice.Kind.RESTORE_CANCELLED -> "The restore was stopped" to "Your account's data was not changed."
        SyncNotice.Kind.RESTORE_TOO_LATE -> "It was too late to cancel the restore" to "Your account already had the backup's data."
        SyncNotice.Kind.RESTORE_REFUSED -> "Your account didn't accept the backup" to "Your data was not changed."
        SyncNotice.Kind.RESTORE_DAMAGED -> "The restore couldn't be finished" to
            "The restore could not be finished because its saved copy was damaged. Your data was not changed. Choose the backup again."
        SyncNotice.Kind.RESTORE_KEPT -> "Some of this device was kept" to kept(notice.count)
        SyncNotice.Kind.RESTORE_PARTIAL -> "Part of the backup is missing here" to
            "The saved copy was damaged, so the backup's task draft, collapsed categories and Show completed weren't restored. " +
            "Your tasks, lists and goals are complete."
        SyncNotice.Kind.CHANGE_NOT_SAVED -> "One change wasn't saved" to "You made it while the data on this device was being replaced. Make it again."
    }

    /** [parts] are the bits of [DeviceSection]; all of them when it names none. */
    private fun kept(parts: Int): String {
        val sections = DeviceSection.entries.filter { it.flag and parts != 0 }.ifEmpty { DeviceSection.entries }
        val names = sections.map {
            when (it) {
                DeviceSection.DRAFT -> "newer task draft"
                DeviceSection.COLLAPSED -> "collapsed categories"
                DeviceSection.PREFERENCES -> "Show completed"
            }
        }
        val isOne = sections.size == 1 && sections.single() != DeviceSection.COLLAPSED
        val list = if (names.size == 1) names.single() else names.dropLast(1).joinToString(", ") + " and " + names.last()
        return "Your $list " + (if (isOne) "stays as it was, because you changed it" else "stay as they were, because you changed them") + " after confirming the restore."
    }
}
