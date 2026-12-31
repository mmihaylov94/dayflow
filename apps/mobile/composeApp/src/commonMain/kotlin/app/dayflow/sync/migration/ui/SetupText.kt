package app.dayflow.sync.migration.ui

import app.dayflow.backup.BackupCounts
import app.dayflow.backup.ui.BackupText
import app.dayflow.sync.migration.ChoiceReason
import app.dayflow.sync.migration.ConfirmOutcome
import app.dayflow.sync.migration.SyncNotice
import app.dayflow.sync.restore.DeviceSection
import app.dayflow.sync.ui.SyncText

/** The words of bringing this device's data into an account, as approved in the prototype (V3-17, "Set up sync"). */
internal object SetupText {
    const val TITLE = "Set up sync"
    const val NOT_SET_UP = "This device's data isn't synced yet."
    const val NOT_WITHOUT_CONFIRMATION = "Nothing is uploaded until you confirm it."
    const val SIGNED_OUT = "The tasks on this device stay only here: nothing is uploaded. " +
        "After you sign in, you choose whether to add them to your account."
    const val AFTER_SIGN_IN = "Setting up sync goes on after you sign in."
    const val UPLOADING = "Uploading"
    const val NOT_NOW = "Not now"
    const val CONTINUE = "Continue"
    const val CANCEL = "Cancel"
    const val SKIP = "Skip"
    const val TRY_AGAIN = "Try again"
    const val CHOOSE = "Choose"
    const val DISMISS = "Dismiss"
    const val EXPORT = BackupText.EXPORT_ACTION
    const val CANCELLED = "Setting up sync was cancelled"
    private const val SET_UP = "Sync is set up"

    const val CHECKING = "Checking your account…"
    const val LOOKING = "Looking for data in your account…"
    const val PREPARING = "Making a backup of this device's data…"
    const val OFFLINE = "You're not connected"
    const val OFFLINE_BODY = "Connect to the internet to set up sync."
    const val NOTHING_CHANGED = "Nothing on this device has changed."
    const val FAILED = "Couldn't check your account"
    const val FAILED_BODY = "Something went wrong. Try again."

    const val OWN_BODY = "Only continue if this data belongs in that account."
    const val KEEP_PLANNING = "You can keep planning while it uploads."

    const val HAS_DATA = "Your account already has data"
    const val WHAT_NOW = "What should happen now?"
    const val NOT_EMPTY_ANY_MORE = "Another device added data to your account in the meantime. Nothing was uploaded."
    const val EMPTY_NOW = "Your account is empty now, so there is nothing to use on this device."
    const val USE_ACCOUNT = "Use account data on this device"
    const val USE_ACCOUNT_BODY = "This device's data is replaced by your account's. Nothing is uploaded."
    const val ADD_DEVICE = "Add this device's data"
    const val ADD_DEVICE_BODY = "Both are combined. Where the same item differs, your account's version stays and you decide."

    const val EXPORT_TITLE = "Export a backup first"
    const val EXPORT_BODY = "Save a copy of this device's data somewhere safe before it changes."
    const val FRESH_EXPORT_BODY = "The copy Dayflow made on this device can't be read any more, so a new backup is needed before anything is replaced."
    const val NOT_ENCRYPTED = "Backups are not encrypted. Anyone who can open the file can read it."
    const val SKIP_TITLE = "Skip the backup?"
    const val SKIP_BODY = "You won't be able to roll back to the previous version."
    const val SKIP_REPLACES = "This device's data will be replaced by the account's."
    const val SKIP_KEEPS_COPY = "Dayflow still keeps its own copy on this device until you log out."

    private const val KEEP_GOING = "You can keep planning. Changes are synced afterwards."
    private const val STILL_HERE = "Your tasks are still on this device."

    fun uploadTo(email: String?): String = "Upload this device's data to ${email ?: "your account"}?"

    fun hasData(email: String?): String = "${email ?: "Your account"} has tasks, lists or goals of its own. Choose what this device shows from now on."

    fun isEmpty(email: String?): String = "${email ?: "Your account"} has no tasks, lists or goals."

    fun percent(percent: Int): String = "$percent %"

    fun counts(counts: BackupCounts): List<Pair<String, Int>> = listOf(
        BackupText.COUNT_TASKS to counts.tasks,
        BackupText.COUNT_LISTS to counts.lists,
        BackupText.COUNT_GOALS to counts.goals,
        BackupText.COUNT_CATEGORIES to counts.categories,
    )

    /** The status on the account card: its title and what is under it. */
    fun line(line: SetupLine): Pair<String, String> = when (line) {
        SetupLine.UPLOAD -> "Uploading this device's data…" to KEEP_GOING
        SetupLine.WAIT -> "Waiting for a connection" to "The upload goes on by itself. $KEEP_GOING"
        SetupLine.WAIT_DOWNLOAD -> "Waiting for a connection" to "Setting up sync goes on by itself. $KEEP_GOING"
        SetupLine.UNSAVED -> "Setting up sync waits for your last change" to
            "This device gets your account's data once your last change here is saved. If a task is open, save it or discard it."
        SetupLine.FINISH -> "Finishing…" to KEEP_GOING
        SetupLine.DOWNLOAD -> "Getting your account's data…" to KEEP_GOING
        SetupLine.CANCELLING -> "Cancels when you're online again" to "Dayflow has to ask your account whether the upload already arrived."
        SetupLine.EXPORT -> "Setting up sync isn't finished" to "Export a backup first, or skip it. Nothing is uploaded yet."
        SetupLine.CHOICE -> "Setting up sync needs your choice" to "Your account has data of its own now. Nothing was uploaded."
        SetupLine.CHOICE_EMPTY -> "Setting up sync needs your choice" to "Your account is empty now. $NOTHING_CHANGED"
        SetupLine.FRESH_EXPORT -> "Setting up sync needs a new backup" to
            "The copy Dayflow made can't be read any more. Export a backup to go on. Nothing on this device was changed."
        SetupLine.UPGRADE -> SyncText.UPGRADE to "This version can't sync any more. You can keep planning. $STILL_HERE"
        SetupLine.NEWER -> SyncText.NEWER to
            "It's newer than the Dayflow service. Setting up sync goes on by itself once the service is updated. You can keep planning."
        SetupLine.ERROR -> "Couldn't set up sync" to "Something went wrong. Dayflow will try again by itself. $STILL_HERE"
    }

    /** Why nothing was prepared; null when it was. */
    fun problem(outcome: ConfirmOutcome): String? = when (outcome) {
        ConfirmOutcome.Started -> null
        ConfirmOutcome.Changed -> "Something changed in the meantime. Check your account again."
        ConfirmOutcome.TooLarge -> "This device has more data than Dayflow can upload. $NOTHING_CHANGED"
        is ConfirmOutcome.Unrestorable -> "Dayflow couldn't make a backup of this device's data, so nothing was uploaded. $NOTHING_CHANGED"
        ConfirmOutcome.Failed -> "Couldn't make a backup of this device's data. Free some storage, then try again. $NOTHING_CHANGED"
    }

    fun info(reason: ChoiceReason?): String? = when (reason) {
        ChoiceReason.ACCOUNT_NOT_EMPTY -> NOT_EMPTY_ANY_MORE
        ChoiceReason.ACCOUNT_EMPTY -> EMPTY_NOW
        null -> null
    }

    /** What a notice says: its title and its text. */
    fun notice(notice: SyncNotice): Pair<String, String> = when (notice.kind) {
        // It stays until it is dismissed, also while later changes wait. So it says what was done, not how things are.
        SyncNotice.Kind.DONE -> SET_UP to when {
            notice.open == 1 -> "1 difference needs your decision. Open Sync conflicts below."
            notice.open > 1 -> "${notice.open} differences need your decision. Open Sync conflicts below."
            notice.count > 0 -> "No differences are left to decide."
            else -> "What was on this device is in your account now."
        }
        SyncNotice.Kind.ACCOUNT_DATA -> "This device now has your account's data" to "What was here before is in the backup."
        SyncNotice.Kind.CANCELLED -> CANCELLED to "Nothing was uploaded, and your tasks are still on this device."
        // The two that came too late to cancel appear while this device may still be downloading.
        SyncNotice.Kind.TOO_LATE -> "It was too late to cancel" to "Your data had already arrived in your account."
        SyncNotice.Kind.REFUSED -> "Your data couldn't be uploaded" to
            "Your account didn't accept it, and trying again won't help until Dayflow is updated. Your tasks are still on this device."
        SyncNotice.Kind.DAMAGED -> "Setting up sync was stopped" to
            "The copy of your data was damaged before it was sent. Nothing was uploaded. Set up sync again."
        SyncNotice.Kind.ANSWER_LOST -> SET_UP to
            "Your account can't say any more which items differed, so its version was kept. Your own versions are in the backup made before sync."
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
