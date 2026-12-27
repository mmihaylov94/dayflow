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

/**
 * The words of the account card and pages, as approved in the prototype (V3-14). None confirms that an email has an
 * account or that a message was sent.
 */
internal object AccountText {
    const val ACCOUNT = "Dayflow account"
    const val NOTHING_SYNCHRONIZED = "Nothing is synchronized yet. Your tasks stay only on this device."
    const val NOT_SIGNED_IN = "Not signed in"
    const val PLAN_WITHOUT = "You can keep planning without an account."
    const val START = "Sign in or create an account"
    const val SIGNED_IN = "Signed in"
    const val EMAIL_UNKNOWN = "Your email will appear here once it has loaded."
    const val OFFLINE_SIGNED_IN = "You're offline. You stay signed in, and planning works as usual."
    const val SIGN_OUT = "Sign out"
    const val SIGNING_OUT = "Signing out…"
    const val SESSION_ENDED = "Your session has ended"
    const val SIGN_IN_AGAIN = "Sign in again"
    const val ACCOUNT_UNREADABLE = "You can keep planning. Dayflow can't read which account this device used. " +
        "If signing in again doesn't work, sign out first, then sign in."
    const val DELETION_SCHEDULED = "This account is scheduled for deletion"
    const val DELETED_BODY = "You're not signed in, but you can keep planning on this device. " +
        "Cancelling the deletion isn't available in this version of Dayflow."

    const val WELCOME = "Welcome to Dayflow"
    const val WELCOME_BODY = "Sign in or create your account. You can keep planning without one for now, and nothing is synchronized yet."
    const val CONTINUE_WITH_GOOGLE = "Continue with Google"
    const val OR = "or"
    const val CREATE_WITH_EMAIL = "Create an account with email"
    const val SIGN_IN_WITH_EMAIL = "Sign in with email"
    const val SIGN_IN_WITH_PASSWORD = "Sign in with your password"

    const val EMAIL = "Email"
    const val PASSWORD = "Password"
    const val NEW_PASSWORD = "New password"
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
    const val DELETION_NOT_SIGNED_IN = "You're not signed in. The tasks on this device haven't changed."
    const val DELETION_CANNOT_CANCEL = "Cancelling the deletion isn't available in this version of Dayflow."
    const val BACK_TO_PROFILE = "Back to Profile"

    fun signedInAs(email: String): String = "Signed in as $email"

    fun signInAgainWith(email: String?): String = "You can keep planning. Sign in again with ${email ?: "the same account"}."

    /** What the first page says under its title. */
    fun welcomeBody(status: AccountStatus): String = when {
        status !is AccountStatus.Ended -> WELCOME_BODY
        status.isAccountReadable -> "Use the same account as before${status.email?.let { ", $it" }.orEmpty()}. Your tasks stay as they are."
        else -> ACCOUNT_UNREADABLE
    }

    fun codeSent(email: String): String =
        "If $email can be registered, a 6-digit code is on its way to it. The code works for 10 minutes."

    fun resetCodeSent(email: String): String =
        "If $email has a Dayflow password, a 6-digit code is on its way to it. The code works for 10 minutes."

    fun deletedOn(date: String, time: String): String = "It will be permanently deleted on $date at $time."

    fun title(page: AccountPage): String = when (page) {
        AccountPage.WELCOME -> ACCOUNT
        AccountPage.REGISTER -> CREATE_ACCOUNT
        AccountPage.CODE -> "Enter the code"
        AccountPage.SIGN_IN -> SIGN_IN
        AccountPage.FORGOT -> "Forgot password"
        AccountPage.NEW_PASSWORD -> "Set a new password"
        AccountPage.DELETION -> "Account deletion"
    }

    /** The filled button at the bottom; the first page has none. */
    fun action(form: AccountForm): String? = when (form.page) {
        AccountPage.WELCOME -> null
        AccountPage.REGISTER -> "Create account"
        AccountPage.CODE -> if (form.isGoogleCode) "Finish signing in" else "Verify email"
        AccountPage.SIGN_IN -> SIGN_IN
        AccountPage.FORGOT -> "Send code"
        AccountPage.NEW_PASSWORD -> "Set new password"
        AccountPage.DELETION -> BACK_TO_PROFILE
    }

    fun fieldError(error: AccountFieldError): String = when (error) {
        AccountFieldError.EMAIL_MISSING -> "Enter your email."
        AccountFieldError.EMAIL_INVALID -> "Enter a valid email address."
        AccountFieldError.PASSWORD_MISSING -> "Enter a password."
        AccountFieldError.PASSWORD_SHORT -> "Use at least 12 characters."
        AccountFieldError.PASSWORD_LONG -> "Use 128 characters or fewer."
        AccountFieldError.CODE_INCOMPLETE -> "Enter all 6 digits of the code."
        AccountFieldError.CODE_WRONG -> "This code is wrong or has expired. Check it, or request a new one."
        AccountFieldError.CREDENTIALS_WRONG ->
            "The email or password is incorrect. If you never entered your sign-up code, create the account again."
    }

    fun alert(alert: AccountAlert, isTimed: Boolean): String = when (alert) {
        AccountAlert.CLOSED -> "Dayflow registration is invite-only for now."
        AccountAlert.RATE_LIMITED ->
            if (isTimed) "Too many attempts." else "Too many attempts. Wait a few minutes, then try again."
        AccountAlert.OFFLINE -> "Dayflow can't be reached. Check your connection, then try again."
        AccountAlert.UNEXPECTED -> "Something went wrong. Try again."
        AccountAlert.GOOGLE_UNAVAILABLE -> "Google sign-in isn't available right now. Try again later, or use your email."
        AccountAlert.GOOGLE_NOT_CONFIGURED -> "Google sign-in isn't set up in this version. Use your email instead."
        AccountAlert.GOOGLE_UNCONFIRMED -> "Google couldn't confirm this account. Try again, or use your email."
        AccountAlert.IDENTITY_CONFLICT -> "Google can't be used with this email yet. If you have a Dayflow password, " +
            "sign in with it first. If you started signing up with a code, finish that first."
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
    }

    fun progress(progress: AccountProgress): String = when (progress) {
        AccountProgress.WAITING_FOR_GOOGLE -> "Waiting for Google…"
        AccountProgress.SIGNING_IN -> "Signing in…"
        AccountProgress.REGISTERING -> "Creating your account…"
        AccountProgress.CHECKING_CODE -> "Checking the code…"
        AccountProgress.REQUESTING_CODE -> "Requesting a new code…"
        AccountProgress.SENDING -> "Sending…"
        AccountProgress.CHANGING_PASSWORD -> "Changing your password…"
    }

    fun noticeOnPage(notice: AccountNotice): String = when (notice) {
        AccountNotice.REFUSED -> "That's a different account from the one on this device, so you're not signed in. " +
            "Use the same account as before, or sign out on Profile first."
        AccountNotice.ACCOUNT_UNREADABLE -> "This device's account can't be read, so you're not signed in. " +
            "Sign out on Profile first, then sign in. You can keep planning, and your tasks stay as they are."
        AccountNotice.UNSAVED -> UNSAVED
    }

    fun noticeOnProfile(notice: AccountNotice): String = when (notice) {
        AccountNotice.REFUSED -> "You tried a different Dayflow account, so you weren't signed in. To use it, sign out here first."
        AccountNotice.ACCOUNT_UNREADABLE -> "This device's account can't be read, so you weren't signed in. " +
            "Sign out here first, then sign in. Your tasks stay as they are."
        AccountNotice.UNSAVED -> UNSAVED
    }

    private const val UNSAVED = "Your sign-in couldn't be saved on this device, so you're not signed in. Try again."

    fun message(message: AccountMessage): String = when (message.kind) {
        AccountMessage.Kind.SIGNED_IN -> SIGNED_IN
        AccountMessage.Kind.SIGNED_OUT -> "Signed out. Your tasks are still on this device."
        AccountMessage.Kind.SIGNED_OUT_OFFLINE -> "Signed out on this device. Dayflow couldn't be reached, so the server may keep " +
            "the old session until it expires."
        AccountMessage.Kind.SIGN_OUT_FAILED -> "Something went wrong. Try again."
    }

    /** The card's title for [status], and the lines under it before [NOTHING_SYNCHRONIZED]. */
    fun card(status: AccountStatus): Pair<String?, List<String>> = when (status) {
        AccountStatus.Loading -> null to emptyList()
        AccountStatus.NotSignedIn -> NOT_SIGNED_IN to listOf(PLAN_WITHOUT)
        is AccountStatus.SignedIn -> (status.email?.let(::signedInAs) ?: SIGNED_IN) to
            listOfNotNull(EMAIL_UNKNOWN.takeIf { status.email == null }, OFFLINE_SIGNED_IN.takeIf { status.isOffline })
        is AccountStatus.Ended -> SESSION_ENDED to
            listOf(if (status.isAccountReadable) signInAgainWith(status.email) else ACCOUNT_UNREADABLE)
        is AccountStatus.Deleted -> DELETION_SCHEDULED to listOf(DELETED_BODY)
    }
}
