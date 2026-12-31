package app.dayflow.account.ui

import app.dayflow.account.AccountAlert
import app.dayflow.account.AccountFieldError
import app.dayflow.account.AccountForm
import app.dayflow.account.AccountInfo
import app.dayflow.account.AccountMessage
import app.dayflow.account.AccountNotice
import app.dayflow.account.AccountPage
import app.dayflow.account.AccountProgress
import app.dayflow.account.AccountStatus
import app.dayflow.account.DeletionWay
import app.dayflow.account.SignInMethod
import app.dayflow.account.WaitingChanges
import app.dayflow.backup.ExportFailure
import app.dayflow.backup.ui.BackupPhase
import app.dayflow.backup.ui.BackupText

/**
 * The words of the account card and pages, as approved in the prototype (V3-14, V3-16). None confirms that an email has an
 * account or that a message was sent. "Log out" is about this device; "sign out" is used only for other devices.
 */
internal object AccountText {
    const val ACCOUNT = "Dayflow account"
    const val MANAGE_ACCOUNT = "Manage account"

    const val NOT_SIGNED_IN = "Not signed in"
    const val PLAN_WITHOUT = "You can keep planning without an account."
    const val START = "Sign in or create an account"
    const val SIGNED_IN = "Signed in"
    const val EMAIL_UNKNOWN = "Your email will appear here once it has loaded."
    const val SIGNING_OUT = "Logging out…"
    const val SESSION_ENDED = "Your session has ended"
    const val SIGN_IN_AGAIN = "Sign in again"
    const val ACCOUNT_UNREADABLE = "You can keep planning. Dayflow can't read which account this device used. " +
        "If signing in again doesn't work, log out on Profile first, then sign in."
    const val NOTHING_REMOVED = "You can keep planning, and nothing on this device was removed."
    const val TASKS_STAY = "The tasks on this device stay as they are."
    const val DELETED_KEEPS_DATA =
        "Your tasks are still on this device. To remove them, log out below. Export a backup first if you want a copy."
    const val DELETION_SCHEDULED = "This account is scheduled for deletion"
    const val SIGN_IN_TO_CANCEL = "Sign in to cancel the deletion"

    const val WELCOME = "Welcome to Dayflow"
    const val WELCOME_BODY = "Sign in or create your account. The tasks on this device stay only here: nothing is uploaded."
    const val CONTINUE_WITH_GOOGLE = "Continue with Google"
    const val OR = "or"
    const val CREATE_WITH_EMAIL = "Create an account with email"
    const val SIGN_IN_WITH_EMAIL = "Sign in with email"
    const val SIGN_IN_WITH_PASSWORD = "Sign in with your password"

    const val EMAIL = "Email"
    const val PASSWORD = "Password"
    const val NEW_PASSWORD = "New password"
    const val CURRENT_PASSWORD = "Current password"
    const val CHANGE_PASSWORD_BODY = "Enter your current password, then choose a new one."
    const val CHANGE_PASSWORD_HELP = "Your other devices are signed out. This one stays signed in."
    const val PASSWORD_HELP = "Use 12 to 128 characters."
    const val SHOW_PASSWORD = "Show password"
    const val CODE = "6-digit code"
    const val EARLIER_CODE = "Earlier 6-digit code"

    const val REGISTER_BODY = "We'll check your email with a 6-digit code."
    const val HAVE_ACCOUNT = "Already have an account? Sign in"
    const val CODE_HELP = "No code? Check the address and your spam folder. If you already have an account, sign in instead."
    const val REQUEST_NEW_CODE = "Request a new code"
    const val CHANGE_EMAIL = "Change the email"
    const val SIGN_IN = "Sign in"
    const val GOOGLE_CODE_BODY = "One more step: confirm that your Google email is yours. If a code was due, it is on its way there. " +
        "The code works for 10 minutes."
    const val GOOGLE_CODE_HELP = "To request a new code, you choose your Google account again."
    const val USE_EARLIER_CODE = "Use the earlier code"
    const val USE_NEWEST_CODE = "Use the newest code"
    const val FORGOT = "Forgot your password?"
    const val CREATE_ACCOUNT = "Create an account"
    const val FORGOT_BODY = "Enter your email. If it has a Dayflow password, we'll send a 6-digit code to it."
    const val NEW_PASSWORD_HELP = "A new password signs out every device."

    const val DELETION_CANCEL_BODY = "Cancel the deletion to keep the account and its tasks. You then sign in again."
    const val NOT_NOW = "Not now"
    const val CANCEL_DELETION = "Cancel deletion"
    const val TRY_AGAIN = "Try again"
    const val CANCEL = "Cancel"
    const val CONTINUE = "Continue"
    const val DONE = "Done"

    const val GOOGLE = "Google"
    const val EMAIL_AND_PASSWORD = "Email and password"
    const val SIGNED_IN_WITH_GOOGLE = "You signed in with Google on this device."
    const val GOOGLE_IS_ADDED = "Added. You can sign in with Google or with your password."

    const val THIS_DEVICE = "This device"
    const val OTHER_DEVICES = "Other devices"
    const val SIGN_OUT_OTHERS_BODY = "They stop syncing until someone signs in there again. Tasks already on them stay there."

    /** The answer to that question. The one other place that says "sign out". */
    const val SIGN_OUT_THERE = "Sign out"

    val DELETION_STEPS = listOf(
        "All your devices are signed out right away.",
        "For 30 days you can still change your mind: sign in and cancel the deletion.",
        "After 30 days the account and its tasks are deleted for good.",
    )
    const val BEFORE_YOU_DELETE = "Before you delete"
    const val WOULD_BE_LOST = "These would be lost:"
    const val RESTORE_ENDS = "An unfinished restore ends as well. Your account may already have the backup's data."
    const val SETUP_ENDS = "Setting up sync is unfinished and ends as well."
    const val ALL_SYNCED = "Everything is synced. A backup is the only copy left after 30 days."
    const val NOT_SYNCED = "Changes not synced"
    const val NOT_DECIDED = "Conflicts not decided"
    const val NOT_SAVED = "Unsaved task draft"
    const val SYNC_NOW = "Sync now"
    const val EXPORT_BACKUP = "Export backup"
    const val CANCEL_EXPORT = "Cancel export"
    const val DELETE_WITH_GOOGLE_BODY = "Choose the Google account you use with Dayflow. " +
        "Your account is deleted as soon as Google confirms it."
    const val USE_PASSWORD = "Use your password"
    const val USE_CODE = "Use an emailed code"
    const val USE_GOOGLE = "Use Google"
    const val DELETED_TITLE = "Your account is scheduled for deletion"

    fun signedInAs(email: String): String = "Signed in as $email"

    /** [syncs]: the tasks on this device belong to the account. */
    fun signInAgainWith(email: String?, syncs: Boolean): String =
        "Sign in again with ${email ?: "the same account"}${if (syncs) " to sync" else ""}."

    /** Whether the device belongs to an account already, so only that one can sign in. */
    fun isKnown(status: AccountStatus): Boolean = status is AccountStatus.Ended || status is AccountStatus.Deleted

    /** What the first page says under its title. [isPlannerOpen]: there are tasks on this device to plan with. */
    fun welcomeBody(status: AccountStatus, isPlannerOpen: Boolean): String = when {
        !isKnown(status) -> if (isPlannerOpen) WELCOME_BODY else FirstSyncText.WELCOME_BODY
        status is AccountStatus.Ended && !status.isAccountReadable ->
            if (isPlannerOpen) ACCOUNT_UNREADABLE else FirstSyncText.ACCOUNT_UNREADABLE
        else -> {
            val email = (status as? AccountStatus.Ended)?.email ?: (status as? AccountStatus.Deleted)?.email
            "Use the same account as before${email?.let { ", $it" }.orEmpty()}." + if (isPlannerOpen) " Your tasks stay as they are." else ""
        }
    }

    fun codeSent(email: String): String =
        "If $email can be registered, a 6-digit code is on its way to it. The code works for 10 minutes."

    fun resetCodeSent(email: String): String =
        "If $email has a Dayflow password, a 6-digit code is on its way to it. The code works for 10 minutes."

    fun deletedOn(date: String, time: String): String = "It will be permanently deleted on $date at $time."

    /** After a request the server names no date, so this one is only near. */
    fun deletedAround(date: String): String = "It will be permanently deleted in about 30 days, around $date. To keep it, sign in before " +
        "then and cancel the deletion. You'll see the exact date after you sign in."

    fun deletedHere(removedData: Boolean): String = "All your devices were signed out. " +
        if (removedData) "The account's tasks were removed from this device. Files you exported are kept."
        else "The tasks on this device stay."

    fun named(email: String?): String = email ?: "your account"

    fun googleCanBeAdded(email: String?): String =
        "Add Google to sign in with it too. Use the Google account that has the same email${email?.let { ", $it" }.orEmpty()}."

    fun passwordMethod(method: SignInMethod?): String = when (method) {
        SignInMethod.PASSWORD -> "You signed in with your email and password on this device."
        SignInMethod.GOOGLE -> "If your account has no password, you can't add one in this version of Dayflow. Keep signing in with Google."
        null -> "You need your password to add Google. If your account has no password, you already sign in with Google."
    }

    fun addGoogleBody(email: String?): String =
        "Enter your Dayflow password, then choose the Google account that has the same email${email?.let { ", $it" }.orEmpty()}."

    fun thisDevice(email: String?): String = "Signed in${email?.let { " as $it" }.orEmpty()}."

    fun otherDevices(count: Int): String = when (count) {
        0 -> "No other device is signed in."
        1 -> "1 other device is signed in to your account. Dayflow knows only how many, not which ones."
        else -> "$count other devices are signed in to your account. Dayflow knows only how many, not which ones."
    }

    fun signOutOthers(count: Int): String = if (count == 1) "Sign out the other device" else "Sign out other devices"

    fun signOutOthersTitle(count: Int): String = if (count == 1) "Sign out the other device?" else "Sign out $count other devices?"

    fun deletes(email: String?): String = "This deletes ${named(email)} and everything in it."

    /** The last point of [DELETION_STEPS]. */
    fun localTasks(removesData: Boolean): String =
        if (removesData) "The tasks on this device are removed now. Files you exported are kept."
        else "The tasks on this device stay, because they aren't part of the account."

    /** The lines of what would be lost. */
    fun counts(waiting: WaitingChanges): List<Pair<String, Int>> = listOfNotNull(
        NOT_SYNCED to waiting.pending,
        NOT_DECIDED to waiting.conflicts,
        waiting.draft?.let { NOT_SAVED to 1 },
    )

    /** How the last export went; null when there is nothing to say. */
    fun export(phase: BackupPhase): String? = when (phase) {
        BackupPhase.Exporting -> BackupText.EXPORTING
        is BackupPhase.ExportSaved -> "${BackupText.EXPORT_SAVED}. ${BackupText.exportCounts(phase.counts)}"
        BackupPhase.ExportFailed(ExportFailure.Cancelled) -> "Export cancelled. ${BackupText.MAY_BE_INCOMPLETE}"
        is BackupPhase.ExportFailed -> "${BackupText.EXPORT_FAILED_TITLE}. ${BackupText.exportFailedBody(phase.reason)}"
        else -> null
    }

    fun proveDeletion(email: String?): String = "To delete ${named(email)}, confirm that the account is yours."

    fun deletionCode(email: String?): String = "Dayflow emails a 6-digit code to ${email ?: "your email"}."

    fun deletionCodeSent(email: String?): String =
        "If a new code was due, it is on its way to ${email ?: "your email"}. The code works for 10 minutes."

    fun title(page: AccountPage): String = when (page) {
        AccountPage.WELCOME -> ACCOUNT
        AccountPage.REGISTER -> CREATE_ACCOUNT
        AccountPage.CODE -> "Enter the code"
        AccountPage.SIGN_IN -> SIGN_IN
        AccountPage.FORGOT -> "Forgot password"
        AccountPage.NEW_PASSWORD -> "Set a new password"
        AccountPage.DELETION, AccountPage.DELETED -> "Account deletion"
        AccountPage.ACCOUNT -> "Account"
        AccountPage.METHODS -> "Sign-in methods"
        AccountPage.ADD_GOOGLE -> "Add Google"
        AccountPage.CHANGE_PASSWORD -> "Change password"
        AccountPage.DEVICES -> "Signed-in devices"
        AccountPage.DELETE -> "Delete account"
        AccountPage.DELETE_PROOF -> "Confirm it's you"
    }

    /** The filled button that sends the open form. */
    fun submit(form: AccountForm): String = when (form.page) {
        AccountPage.REGISTER -> "Create account"
        AccountPage.CODE -> if (form.isGoogleCode) "Finish signing in" else "Verify email"
        AccountPage.SIGN_IN -> SIGN_IN
        AccountPage.FORGOT -> "Send code"
        AccountPage.NEW_PASSWORD -> "Set new password"
        AccountPage.ADD_GOOGLE -> CONTINUE_WITH_GOOGLE
        AccountPage.CHANGE_PASSWORD -> "Change password"
        AccountPage.DELETE_PROOF -> when {
            form.way == DeletionWay.GOOGLE -> "Continue with Google and delete"
            form.way == DeletionWay.CODE && !form.isCodeSent -> "Send code"
            else -> "Delete account"
        }
        AccountPage.WELCOME, AccountPage.DELETION, AccountPage.ACCOUNT, AccountPage.METHODS, AccountPage.DEVICES,
        AccountPage.DELETE, AccountPage.DELETED,
        -> CONTINUE
    }

    fun fieldError(error: AccountFieldError, page: AccountPage): String = when (error) {
        AccountFieldError.EMAIL_MISSING -> "Enter your email."
        AccountFieldError.EMAIL_INVALID -> "Enter a valid email address."
        // The page to change it has two of them.
        AccountFieldError.PASSWORD_MISSING ->
            if (page.needsSession && page != AccountPage.CHANGE_PASSWORD) "Enter your password." else "Enter a password."
        AccountFieldError.PASSWORD_SHORT -> "Use at least 12 characters."
        AccountFieldError.PASSWORD_LONG -> "Use 128 characters or fewer."
        AccountFieldError.CODE_INCOMPLETE -> "Enter all 6 digits of the code."
        AccountFieldError.CODE_WRONG -> "This code is wrong or has expired. Check it, or request a new one."
        AccountFieldError.CREDENTIALS_WRONG ->
            "The email or password is incorrect. If you never entered your sign-up code, create the account again."
        AccountFieldError.LINK_PASSWORD_WRONG -> "The password is incorrect. If your account has no password, you already sign in with Google."
        AccountFieldError.CURRENT_PASSWORD_WRONG -> "The current password is incorrect."
        AccountFieldError.PROOF_PASSWORD_WRONG ->
            "The password is incorrect. If you sign in with Google, confirm with Google or an emailed code."
    }

    /** [isTimed]: [retryIn] follows. A signed-in account has other ways on than a sign-in, so [page] decides which are named. */
    fun alert(alert: AccountAlert, isTimed: Boolean, page: AccountPage): String = when (alert) {
        AccountAlert.CLOSED -> "Dayflow registration is invite-only for now."
        AccountAlert.RATE_LIMITED ->
            if (isTimed) "Too many attempts." else "Too many attempts. Wait a few minutes, then try again."
        AccountAlert.OFFLINE -> "Dayflow can't be reached. Check your connection, then try again."
        AccountAlert.UNEXPECTED -> "Something went wrong. Try again."
        AccountAlert.GOOGLE_UNAVAILABLE ->
            if (page.needsSession) "Google isn't available right now. Try again later."
            else "Google sign-in isn't available right now. Try again later, or use your email."
        AccountAlert.GOOGLE_NOT_CONFIGURED -> when {
            page == AccountPage.DELETE_PROOF -> "Google sign-in isn't set up in this version. Confirm another way."
            page.needsSession -> "Google sign-in isn't set up in this version, so Google can't be added."
            else -> "Google sign-in isn't set up in this version. Use your email instead."
        }
        AccountAlert.GOOGLE_UNCONFIRMED -> when {
            page == AccountPage.DELETE_PROOF -> "Google couldn't confirm this account. Try again, or confirm another way."
            page.needsSession -> "Google couldn't confirm this account. Try again."
            else -> "Google couldn't confirm this account. Try again, or use your email."
        }
        AccountAlert.IDENTITY_CONFLICT -> "Google can't be used with this email yet. If you have a Dayflow password, " +
            "sign in with it first. If you started signing up with a code, finish that first."
        AccountAlert.BUSY -> "Dayflow is still working on your account." + if (isTimed) "" else " Wait a moment, then try again."
        AccountAlert.GOOGLE_NOT_LINKABLE -> "This Google account can't be added. It must have the same email as your Dayflow account " +
            "and not belong to another one."
        AccountAlert.GOOGLE_NOT_YOURS -> "This Google account isn't the one you use with Dayflow. Choose another, or confirm another way."
        AccountAlert.MORE_WAITING -> "Something changed on this device in the meantime, so nothing was deleted. " +
            "Check again what would be lost, then continue."
        AccountAlert.DELETION_UNCLEAR -> "Dayflow can't be reached, so it isn't clear whether your account is being deleted. " +
            "Nothing was removed from this device. Check your connection, then try again."
        AccountAlert.PASSWORD_UNCLEAR -> "Dayflow didn't answer, so it isn't clear whether your password was changed. Try again. " +
            "If your current password is refused then, the new one is already in use."
        AccountAlert.CANCELLATION_EXPIRED -> "This took too long. Sign in again to cancel the deletion."
    }

    fun retryIn(seconds: Long): String {
        val (n, unit) = if (seconds < 60) seconds to "second" else (seconds + 59) / 60 to "minute"
        return "You can try again in $n $unit${if (n == 1L) "" else "s"}."
    }

    fun info(info: AccountInfo): String = when (info) {
        AccountInfo.CODE_REQUESTED -> "If a new code was due, it is on its way. Use the newest code you have."
        AccountInfo.GOOGLE_CODE_REQUESTED -> "If a new code was due, it is on its way. If none arrives, use the earlier code."
        AccountInfo.GOOGLE_CANCELLED -> "Google sign-in was cancelled. Nothing has changed."
        AccountInfo.GOOGLE_CANCELLED_KEEPS_CODE -> "Google sign-in was cancelled. You can still use the code you have."
        AccountInfo.PASSWORD_CHANGED -> "Your password was changed and every device was signed out. Sign in with the new password."
        AccountInfo.GOOGLE_ADDED -> "Google was added."
        AccountInfo.OWN_PASSWORD_CHANGED -> "Your password was changed and your other devices were signed out."
        AccountInfo.OTHERS_SIGNED_OUT -> "Other devices were signed out."
        AccountInfo.DELETION_CANCELLED -> "The deletion was cancelled. Sign in again to continue."
        AccountInfo.LOGGED_OUT -> "You're logged out. The account's tasks were removed from this device."
    }

    fun progress(progress: AccountProgress): String = when (progress) {
        AccountProgress.WAITING_FOR_GOOGLE -> "Waiting for Google…"
        AccountProgress.SIGNING_IN -> "Signing in…"
        AccountProgress.REGISTERING -> "Creating your account…"
        AccountProgress.CHECKING_CODE -> "Checking the code…"
        AccountProgress.REQUESTING_CODE -> "Requesting a new code…"
        AccountProgress.SENDING -> "Sending…"
        AccountProgress.CHANGING_PASSWORD -> "Changing your password…"
        AccountProgress.CHECKING_DEVICES -> "Checking your devices…"
        AccountProgress.SIGNING_OUT_OTHERS -> "Signing out other devices…"
        AccountProgress.ADDING_GOOGLE -> "Adding Google…"
        AccountProgress.SYNCING -> "Syncing…"
        AccountProgress.CANCELLING_DELETION -> "Cancelling the deletion…"
        AccountProgress.DELETING -> "Deleting your account…"
        AccountProgress.REMOVING_DATA -> "Removing your data from this device…"
    }

    /** Why a sign-in was refused, on the page that asked for it. Without an open planner there is no Profile to go to. */
    fun noticeOnPage(notice: AccountNotice, isPlannerOpen: Boolean): String = when (notice) {
        AccountNotice.REFUSED -> "That's a different account from the one on this device, so you're not signed in. " +
            "Use the same account as before, or log out ${if (isPlannerOpen) "on Profile first" else "first"}."
        AccountNotice.REFUSED_NEW_ACCOUNT -> "This email now belongs to a new Dayflow account, not the one on this device, so you're not " +
            "signed in. " +
            if (isPlannerOpen) "Export a backup on Profile if you want to keep your tasks, then log out there." else "To use it, log out first."
        AccountNotice.ACCOUNT_UNREADABLE -> "This device's account can't be read, so you're not signed in. " +
            if (isPlannerOpen) "Log out on Profile first, then sign in. You can keep planning, and your tasks stay as they are."
            else "Log out first, then sign in."
        AccountNotice.UNSAVED -> UNSAVED
    }

    /** The same above a Log out button: on Profile, or without an open planner on the page in its place. */
    fun noticeOnProfile(notice: AccountNotice, isPlannerOpen: Boolean = true): String = when (notice) {
        AccountNotice.REFUSED -> "You tried a different Dayflow account, so you weren't signed in. To use it, log out below first."
        AccountNotice.REFUSED_NEW_ACCOUNT -> "This email now belongs to a new Dayflow account, not the one on this device, so you weren't " +
            "signed in. " +
            if (isPlannerOpen) "Export a backup if you want to keep your tasks, then log out below." else "To use it, log out below first."
        AccountNotice.ACCOUNT_UNREADABLE -> "This device's account can't be read, so you weren't signed in. " +
            "Log out below first, then sign in." + if (isPlannerOpen) " Your tasks stay as they are." else ""
        AccountNotice.UNSAVED -> UNSAVED
    }

    private const val UNSAVED = "Your sign-in couldn't be saved on this device, so you're not signed in. Try again."

    fun message(message: AccountMessage): String = when (message.kind) {
        AccountMessage.Kind.SIGNED_IN -> SIGNED_IN
        AccountMessage.Kind.SIGNED_OUT -> "Logged out. Your tasks are still on this device."
        AccountMessage.Kind.SIGNED_OUT_OFFLINE -> "Logged out on this device. Dayflow couldn't be reached, so your account may count " +
            "this device as signed in for a while."
        AccountMessage.Kind.SIGN_OUT_FAILED -> "Something went wrong. Try again."
    }

    fun deletedBody(email: String?): String = "The account${email?.let { " $it" }.orEmpty()} was deleted, so nothing syncs. " +
        "To keep it, sign in within 30 days of the deletion and cancel it."
}
