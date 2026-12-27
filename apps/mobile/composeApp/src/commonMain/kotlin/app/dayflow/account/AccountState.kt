package app.dayflow.account

import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** Everything the account card and pages show. */
data class AccountUiState(
    val status: AccountStatus = AccountStatus.Loading,
    /** What went wrong with the last sign-in, kept until the next attempt. */
    val notice: AccountNotice? = null,
    /** The open account page, or null on Profile. */
    val form: AccountForm? = null,
    val isSigningOut: Boolean = false,
    val message: AccountMessage? = null,
)

/** The account as this device knows it. The planner never waits for it. */
sealed interface AccountStatus {
    /** The stored session is still being read. */
    data object Loading : AccountStatus
    data object NotSignedIn : AccountStatus

    /** A stored session. [email] is null until the server told it; [isOffline]: the server could not be asked. */
    data class SignedIn(val email: String?, val isOffline: Boolean = false) : AccountStatus

    /**
     * The session is over; the device still belongs to its account until Sign out. Without [isAccountReadable] nobody can
     * tell which one that is, so no account may sign in.
     */
    data class Ended(val email: String?, val isAccountReadable: Boolean = true) : AccountStatus

    /** The server said that the account is being deleted. */
    data class Deleted(val email: String?) : AccountStatus
}

enum class AccountNotice {
    /** Another account than the device's signed in; its session was given back. */
    REFUSED,

    /** The device's account cannot be read, so nobody could be let in; the session was given back. */
    ACCOUNT_UNREADABLE,

    /** The session could not be stored on this device; it was given back. */
    UNSAVED,
}

/** A one-time snackbar. */
data class AccountMessage(val id: Long, val kind: Kind) {
    enum class Kind { SIGNED_IN, SIGNED_OUT, SIGNED_OUT_OFFLINE, SIGN_OUT_FAILED }
}

enum class AccountPage { WELCOME, REGISTER, CODE, SIGN_IN, FORGOT, NEW_PASSWORD, DELETION }

enum class AccountField { EMAIL, PASSWORD, CODE }

enum class AccountFieldError { EMAIL_MISSING, EMAIL_INVALID, PASSWORD_MISSING, PASSWORD_SHORT, PASSWORD_LONG, CODE_INCOMPLETE, CODE_WRONG, CREDENTIALS_WRONG }

/** What went wrong, above the form. */
enum class AccountAlert {
    CLOSED, RATE_LIMITED, OFFLINE, UNEXPECTED, GOOGLE_UNAVAILABLE, GOOGLE_NOT_CONFIGURED, GOOGLE_UNCONFIRMED,

    /** Also offers to sign in with a password. */
    IDENTITY_CONFLICT,
}

/** A neutral note above the form. */
enum class AccountInfo { CODE_REQUESTED, GOOGLE_CODE_REQUESTED, GOOGLE_CANCELLED, GOOGLE_CANCELLED_KEEPS_CODE, PASSWORD_CHANGED }

/** The request that is running. */
enum class AccountProgress { WAITING_FOR_GOOGLE, SIGNING_IN, REGISTERING, CHECKING_CODE, REQUESTING_CODE, SENDING, CHANGING_PASSWORD }

/** How long a mailbox code works, and with it the challenge it belongs to. */
internal val CODE_LIFETIME = 10.minutes

/**
 * One unanswered request for a mailbox code. [installationId] is the installation it was made with, which the server
 * checks. Not a data class: [token] is private and lives in memory only.
 */
class GoogleChallenge(val token: String, val installationId: String, val receivedAt: Instant)

/**
 * The open account page. It lives in memory only: the password, the code and the challenges are never saved and go when
 * the pages are left. [toString] shows none of them.
 */
data class AccountForm(
    val page: AccountPage,
    val email: String = "",
    val password: String = "",
    val code: String = "",
    val errors: Map<AccountField, AccountFieldError> = emptyMap(),
    val alert: AccountAlert? = null,
    val info: AccountInfo? = null,
    val progress: AccountProgress? = null,
    /** Seconds until the server accepts another try, when it said so; 0 otherwise. */
    val waitSeconds: Long = 0,
    /** On [AccountPage.CODE]: the code belongs to a Google sign-in, not to an email registration. */
    val isGoogleCode: Boolean = false,
    /** The mailbox challenges still usable, newest first. */
    val challenges: List<GoogleChallenge> = emptyList(),
    /** The challenge the entered code is for. */
    val challengeIndex: Int = 0,
    val purgeAt: Instant? = null,
    /** The field that should take focus once. */
    val focus: AccountField? = null,
) {
    /** One request at a time, and none before the server's wait is over. */
    val canSend: Boolean get() = progress == null && waitSeconds == 0L
    val hasEarlierCode: Boolean get() = challengeIndex < challenges.lastIndex
    val usesEarlierCode: Boolean get() = challengeIndex > 0

    override fun toString(): String = "AccountForm(page=$page, progress=$progress, alert=$alert, info=$info, errors=$errors)"
}

/** What survives process death: which form was open and its email, never a password, a code or a challenge. */
data class SavedAccountForm(val page: AccountPage, val email: String)

/** The form a page returns to after process death; null where nothing is worth restoring. */
internal fun AccountForm.saved(): SavedAccountForm? = when (page) {
    AccountPage.WELCOME -> SavedAccountForm(AccountPage.WELCOME, email)
    AccountPage.REGISTER, AccountPage.SIGN_IN, AccountPage.FORGOT -> SavedAccountForm(page, email)
    AccountPage.CODE -> SavedAccountForm(if (isGoogleCode) AccountPage.WELCOME else AccountPage.REGISTER, email)
    AccountPage.NEW_PASSWORD -> SavedAccountForm(AccountPage.FORGOT, email)
    AccountPage.DELETION -> null
}
