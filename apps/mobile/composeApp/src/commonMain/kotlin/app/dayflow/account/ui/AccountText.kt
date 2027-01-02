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
import app.dayflow.planner.PlannerText

/**
 * The words of the account pages, as approved in the prototype (V3-14, V3-16, D-226). None confirms that an email has an
 * account or that a message was sent. "Log out" is about this device; "sign out" is used only for other devices.
 */
internal object AccountText {
    const val EMAIL_UNKNOWN = "Your email will appear here once it has loaded."
    const val SIGN_IN_AGAIN = "Sign in again"
    const val DELETION_SCHEDULED = "This account is scheduled for deletion"

    const val WELCOME = "Welcome to Dayflow"
    const val CONTINUE_WITH_GOOGLE = "Continue with Google"
    const val SIGN_IN_WITH_EMAIL = "Sign in with email"
    const val SIGN_IN_WITH_PASSWORD = "Sign in with your password"

    const val NAME = "Your name"
    const val NAME_ROW = "Name"
    const val ADD_NAME = "Add your name"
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

    const val REGISTER_BODY = "We'll send a 6-digit code to your email."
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
    const val SIGNING_OUT = "Logging out…"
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
    const val SIGN_OUT_OTHERS_BODY = "Dayflow stays closed there until someone signs in again. Tasks already on them stay there."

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
    const val SETUP_ENDS = "Adding this device's tasks to your account isn't finished and ends as well."
    const val ONLY_COPY = "A backup is the only copy left after 30 days."
    const val NOT_SAVED_CHANGES = "Changes only on this device"
    const val NOT_DECIDED = "Changes to decide"
    const val NOT_SAVED = "Unsaved task draft"
    const val EXPORT_BACKUP = "Export a backup"
    const val CANCEL_EXPORT = "Cancel export"
    const val DELETE_WITH_GOOGLE_BODY = "Choose the Google account you use with Dayflow. " +
        "Your account is deleted as soon as Google confirms it."
    const val USE_PASSWORD = "Use your password"
    const val USE_CODE = "Use an emailed code"
    const val USE_GOOGLE = "Use Google"
    const val DELETED_TITLE = "Your account is scheduled for deletion"

    /** Whether the device belongs to an account already, so only that one can sign in. */
    fun isKnown(status: AccountStatus): Boolean = status is AccountStatus.Ended || status is AccountStatus.Deleted

    fun codeSent(email: String): String =
        "If $email can be registered, a 6-digit code is on its way to it. The code works for 10 minutes."

    fun resetCodeSent(email: String): String =
        "If $email has a Dayflow password, a 6-digit code is on its way to it. The code works for 10 minutes."

    fun deletedOn(date: String, time: String): String = "It will be permanently deleted on $date at $time."

    /** After a request the server names no date, so this one is only near. */
    fun deletedAround(date: String): String = "It will be permanently deleted around $date. Until then, sign in to cancel the deletion."

    fun deletedHere(removedData: Boolean): String =
        if (removedData) "Your tasks were removed from this device. Files you exported are kept."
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

    /** The sign-in methods that this device knows of. The server does not say which ones an account has. */
    fun methods(method: SignInMethod?): String? = when (method) {
        SignInMethod.PASSWORD -> EMAIL_AND_PASSWORD
        SignInMethod.GOOGLE -> GOOGLE
        null -> null
    }

    /** The lines of what would be lost. */
    fun counts(waiting: WaitingChanges): List<Pair<String, Int>> = listOfNotNull(
        (NOT_SAVED_CHANGES to waiting.pending).takeIf { waiting.pending > 0 },
        (NOT_DECIDED to waiting.conflicts).takeIf { waiting.conflicts > 0 },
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
        AccountPage.WELCOME -> WELCOME
        AccountPage.REGISTER -> CREATE_ACCOUNT
        AccountPage.CODE -> "Enter the code"
        AccountPage.SIGN_IN -> SIGN_IN
        AccountPage.FORGOT -> "Forgot password"
        AccountPage.NEW_PASSWORD -> "Set a new password"
        AccountPage.DELETION -> "Account deletion"
        AccountPage.DELETED -> DELETED_TITLE
        AccountPage.ACCOUNT -> PlannerText.MENU_PROFILE_SETTINGS
        AccountPage.NAME -> NAME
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
        AccountPage.NAME -> "Save"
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
        AccountFieldError.NAME_MISSING -> "Enter your name."
        AccountFieldError.NAME_LONG -> "Use 100 characters or fewer."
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
            page == AccountPage.DELETE_PROOF -> "Google sign-in isn't available in this version. Confirm another way."
            page.needsSession -> "Google sign-in isn't available in this version, so Google can't be added."
            else -> "Google sign-in isn't available in this version. Use your email instead."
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
        AccountInfo.NAME_SAVED -> "Your name was saved."
        AccountInfo.GOOGLE_ADDED -> "Google was added."
        AccountInfo.OWN_PASSWORD_CHANGED -> "Your password was changed and your other devices were signed out."
        AccountInfo.OTHERS_SIGNED_OUT -> "Other devices were signed out."
        AccountInfo.DELETION_CANCELLED -> "The deletion was cancelled. Sign in again to continue."
        AccountInfo.LOGGED_OUT -> "You're logged out."
    }

    fun progress(progress: AccountProgress): String = when (progress) {
        AccountProgress.WAITING_FOR_GOOGLE -> "Waiting for Google…"
        AccountProgress.SAVING_NAME -> "Saving…"
        AccountProgress.SIGNING_IN -> "Signing in…"
        AccountProgress.REGISTERING -> "Creating your account…"
        AccountProgress.CHECKING_CODE -> "Checking the code…"
        AccountProgress.REQUESTING_CODE -> "Requesting a new code…"
        AccountProgress.SENDING -> "Sending…"
        AccountProgress.CHANGING_PASSWORD -> "Changing your password…"
        AccountProgress.CHECKING_DEVICES -> "Checking your devices…"
        AccountProgress.SIGNING_OUT_OTHERS -> "Signing out other devices…"
        AccountProgress.ADDING_GOOGLE -> "Adding Google…"
        AccountProgress.SAVING_CHANGES -> "Saving your latest changes…"
        AccountProgress.CANCELLING_DELETION -> "Cancelling the deletion…"
        AccountProgress.DELETING -> "Deleting your account…"
        AccountProgress.REMOVING_DATA -> "Removing your data from this device…"
    }

    /** Why a sign-in was refused. */
    fun notice(notice: AccountNotice): String = when (notice) {
        AccountNotice.REFUSED -> "That's a different account, so you're not signed in. Use the same account as before, or log out first."
        AccountNotice.REFUSED_NEW_ACCOUNT -> "This email now belongs to a new Dayflow account, so you're not signed in. " +
            "To use the new account, log out first. You can export a backup before that."
        AccountNotice.ACCOUNT_UNREADABLE -> "Dayflow can't tell which account this device used, so you're not signed in. " +
            "Log out first, then sign in."
        AccountNotice.UNSAVED -> "Your sign-in couldn't be saved on this device, so you're not signed in. Try again."
    }

    fun message(message: AccountMessage): String = when (message.kind) {
        AccountMessage.Kind.SIGN_OUT_FAILED -> "Something went wrong. Try again."
    }
}
