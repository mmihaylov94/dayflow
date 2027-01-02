package app.dayflow.account

import app.dayflow.sync.SyncOverview
import app.dayflow.sync.SyncStatus
import app.dayflow.sync.SyncTrigger
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Everything the account card and pages show. */
data class AccountUiState(
    val status: AccountStatus = AccountStatus.Loading,
    /** What went wrong with the last sign-in, kept until the next attempt. */
    val notice: AccountNotice? = null,
    /** The open account page, or null on Profile. */
    val form: AccountForm? = null,
    /** The session is being ended here, or the account's data removed. It cannot be stopped, and nothing else may start. */
    val isSigningOut: Boolean = false,
    val message: AccountMessage? = null,
    /** The open Log out question, or null. */
    val logout: LogoutState? = null,
    /** How this device signed in, or null when it does not know. The server does not say which ways an account has. */
    val signInMethod: SignInMethod? = null,
    /** The removal of another account's data from this device, or null. */
    val foreignRemoval: ForeignRemoval? = null,
)

/** [FAILED]: nothing was removed. */
enum class ForeignRemoval { RUNNING, FAILED }

/**
 * What only this device has. [conflicts] counts the entries that wait for a decision, not the notices. The counts and whether
 * there is a draft are what the user sees; the rest tells changes apart that only look the same: [newestChange], which grows
 * with every change on this device and is 0 when none waits, [conflictIds], and [draft], the time in milliseconds at which the
 * editor's draft was last written, null without one. [restoreId] is a restore while signed in that has not finished, null
 * without one: it goes with the data.
 */
data class WaitingChanges(
    val pending: Int = 0,
    val conflicts: Int = 0,
    val newestChange: Long = 0,
    val conflictIds: Set<String> = emptySet(),
    val draft: Long? = null,
    val restoreId: String? = null,
) {
    /** Nothing waits for the server. No sync keeps a [draft]. */
    val isSynced: Boolean get() = pending == 0 && conflicts == 0
    val isEmpty: Boolean get() = isSynced && draft == null && restoreId == null

    /** Whether someone who agreed to lose [agreed] loses nothing more and nothing else. */
    fun isWithin(agreed: WaitingChanges): Boolean =
        pending <= agreed.pending && conflicts <= agreed.conflicts && newestChange <= agreed.newestChange &&
            agreed.conflictIds.containsAll(conflictIds) && (draft == null || draft == agreed.draft) &&
            (restoreId == null || restoreId == agreed.restoreId)
}

/**
 * [SYNCING]: the last changes are sent first, for a short time. [ASKING]: nothing happens before the answer. [REMOVING]: it
 * can no longer be stopped. [FAILED]: the removal began and stopped, so finishing it is all that is left. [UNFINISHED]:
 * a restore has to end first, which the user is told before it happens. [RESOLVING]: it is being ended.
 */
enum class LogoutStep { SYNCING, ASKING, REMOVING, FAILED, UNFINISHED, RESOLVING }

/** What a logout ends first: the way of this device's data into the account, or a restore for the whole account. */
enum class UnfinishedWork { SETUP, RESTORE }

/**
 * Why the question is asked again. Nothing was removed in any of these cases. [MORE_WAITING]: something else would be lost
 * than was agreed to. [FAILED]: the removal could not begin. [UNFINISHED]: the app closed after the confirmation, and at its
 * next start something else would be lost, or it could not tell. [RESTORE_UNCLEAR]: a restore could neither be finished nor
 * cancelled, so it goes with the data.
 */
enum class LogoutProblem { MORE_WAITING, FAILED, UNFINISHED, RESTORE_UNCLEAR }

/** [removesData]: false on an installation whose tasks never joined the account; they stay. [waiting] would be lost. */
data class LogoutState(
    val step: LogoutStep,
    val removesData: Boolean = true,
    val waiting: WaitingChanges = WaitingChanges(),
    val problem: LogoutProblem? = null,
)

/** The account as this device knows it. Whether the planner waits for it is [AccountController.gate]. */
sealed interface AccountStatus {
    /** The stored session is still being read. */
    data object Loading : AccountStatus
    data object NotSignedIn : AccountStatus

    /** What is stored could not be read, and is read again until it can. Whether there is a session is not known. */
    data class Unreadable(val email: String?) : AccountStatus

    /**
     * A stored session. [email] is null until the server told it, and [name] as long as the account has none; [isOffline]: the
     * server could not be asked.
     */
    data class SignedIn(val email: String?, val isOffline: Boolean = false, val name: String? = null) : AccountStatus

    /**
     * The session is over; the device still belongs to its account until Log out. Without [isAccountReadable] nobody can
     * tell which one that is, so no account may sign in.
     */
    data class Ended(val email: String?, val isAccountReadable: Boolean = true) : AccountStatus

    /** The server said that the account is being deleted. Until then a sign-in can cancel it. */
    data class Deleted(val email: String?) : AccountStatus
}

/**
 * Where the first synchronization of a new installation is. The others than [WORKING]: it stopped, and why. [UPGRADE]: this
 * version is too old for the service; [NEWER]: it is ahead of it.
 */
enum class FirstSyncStep { WORKING, OFFLINE, FAILED, UPGRADE, NEWER }

/**
 * Whether the session's account may see this device's planner. [READY]: it is that account's, also while it is still on its
 * way there. [DOWNLOADING]: there is nothing to show before the account's data has arrived. [QUESTION]: nobody has said whose
 * the data is ([app.dayflow.sync.migration.MigrationActions.answer]). [FOREIGN]: it belongs to another account.
 *
 * Without a session, [READY] means that the device is bound or its data on the way into an account, [FOREIGN] that the data
 * waits for its owner, [QUESTION] that it has none, and [UNKNOWN] that there is no data.
 */
enum class PlannerAccess { UNKNOWN, READY, DOWNLOADING, QUESTION, FOREIGN }

/**
 * Why this device's data is not in its account yet. [STORAGE]: its files or its database failed again and again, and it still
 * tries. The others wait for an update of the app or [app.dayflow.sync.migration.MigrationActions.tryAgain]. [DAMAGED]: what was
 * prepared did not survive until it was sent. [REFUSED]: the server will never take it. [TOO_LARGE]: there is more than a
 * backup or an upload can hold. [UNRESTORABLE]: no backup of it would restore.
 */
@Serializable
enum class SetupFailure {
    @SerialName("storage") STORAGE,
    @SerialName("damaged") DAMAGED,
    @SerialName("refused") REFUSED,
    @SerialName("too_large") TOO_LARGE,
    @SerialName("unrestorable") UNRESTORABLE,
}

/**
 * What synchronization tells the account. All of it was computed for the session of [accountId], null without one.
 * [hasUnclaimedData]: this device has data, and no account is known to own it. [dataOwner] is the one that is, and [opensForOwner]
 * says that the planner would open for it. [items] counts what a first synchronization has downloaded. [isSessionRefused]: the server refused a session, for whatever reason, and nothing was tried since.
 */
data class AccountSyncState(
    val accountId: String?,
    val access: PlannerAccess,
    val isBound: Boolean,
    val hasUnclaimedData: Boolean = false,
    val dataOwner: String? = null,
    val opensForOwner: Boolean = false,
    val setupFailure: SetupFailure? = null,
    val firstSync: FirstSyncStep = FirstSyncStep.WORKING,
    val items: Int = 0,
    val isSessionRefused: Boolean = false,
    val overview: SyncOverview = SyncOverview(SyncStatus.NotSignedIn, null, 0, 0),
)

/** What the account needs of synchronization. */
interface AccountSync {
    val state: Flow<AccountSyncState>

    /**
     * Makes the binding fit what is stored, without a connection: called once at the start, before the account is read, and
     * after each stored sign-in. [agreedAccount] is the account that the user has just signed in to after reading that this
     * device's data joins it: data without an owner is that account's from now on. Returns whether a run has work to do before
     * this device and the account are one.
     */
    suspend fun settle(agreedAccount: String? = null): Boolean

    /**
     * Removes the data of another account than the session's with [clear], as [remove] does, and keeps the session. Returns
     * what [clear] does, and false without running it when the data is not another account's. A run then begins the first
     * download.
     */
    suspend fun removeForeignData(clear: suspend () -> Boolean): Boolean

    /**
     * One run of the engine, which looks at the stored session first. Returns false when it ended without a result and
     * [state] does not say why, so that waiting for one would never end.
     */
    suspend fun run(trigger: SyncTrigger): Boolean

    /**
     * Ends synchronization for a sign-out that keeps this device's data, then runs [forget], which ends the session and removes
     * the credentials. All of it is one step, in which no run can begin, and so is the look before it: unless [mayLeave] says
     * so, nothing changes. Throws when any of it failed.
     */
    suspend fun leave(mayLeave: suspend () -> Boolean, forget: suspend () -> Unit): LeaveOutcome

    /** What a logout has to end first, or null. */
    suspend fun unfinished(): UnfinishedWork? = null

    /**
     * Ends a restore in progress before a logout: cancels it, or finishes it where the account has the backup's data already.
     * It asks the server for a short time only. False when the restore is still there.
     */
    suspend fun endRestore(): Boolean = true

    /**
     * Before a sign-out ends the session: ends what an unfinished migration of this device's data has begun in the account. It
     * asks the server for a short time only, and only where the answer is open. [leave] then gives the migration up, whatever
     * the answer was: the data stays here and its owner's, whose next sign-in finds it in the account or brings it there.
     */
    suspend fun endSetup(): SetupExit = SetupExit.NONE

    /** Gives an unfinished migration up because its account is gone. This device's data stays, and nothing is asked. */
    suspend fun dropSetup() = Unit

    /** What would be lost with this device's data, read now, once the writes that are on their way have ended. */
    suspend fun waiting(): WaitingChanges

    /**
     * Stops the active run, cancels the scheduled work, then runs [block], during which nothing can start again, and returns
     * its result. When that is false nothing was removed, and the next run schedules the work again. Throws when any of it
     * failed.
     */
    suspend fun remove(block: suspend () -> Boolean): Boolean
}

/**
 * What a sign-out during the migration of this device's data leaves in the account. [NONE]: there is no migration. [CLEAR]:
 * nothing of this device is there. [UPLOADED]: the data is there. [UNCLEAR]: it may be there, and the server did not say.
 */
enum class SetupExit { NONE, CLEAR, UPLOADED, UNCLEAR }

/**
 * What became of [AccountSync.leave]. [BOUND]: this device's data belongs to the account by now, so leaving would remove it.
 * Only after [LEFT] is the account gone from this device.
 */
enum class LeaveOutcome { LEFT, BOUND }

enum class AccountNotice {
    /** Another account than the device's signed in; its session was given back. */
    REFUSED,

    /** The same, although the email is the same: it belongs to a new account now, which must not get this device's data. */
    REFUSED_NEW_ACCOUNT,

    /** The device's account cannot be read, so nobody could be let in; the session was given back. */
    ACCOUNT_UNREADABLE,

    /** The session could not be stored on this device; it was given back. */
    UNSAVED,
}

/** A one-time snackbar. */
data class AccountMessage(val id: Long, val kind: Kind) {
    enum class Kind { SIGN_OUT_FAILED }
}

/**
 * [DELETION] offers to cancel a deletion after a sign-in. [ACCOUNT] to [DELETE_PROOF] manage the signed-in account ([needsSession]):
 * [DELETE] says what a deletion does and what waits, [DELETE_PROOF] asks who it is. [DELETED] follows a requested deletion.
 */
enum class AccountPage {
    WELCOME, REGISTER, CODE, SIGN_IN, FORGOT, NEW_PASSWORD, DELETION,
    ACCOUNT, NAME, METHODS, ADD_GOOGLE, CHANGE_PASSWORD, DEVICES, DELETE, DELETE_PROOF, DELETED,
    ;

    val needsSession: Boolean get() = this in ACCOUNT..DELETE_PROOF
}

/** How the user proves on [AccountPage.DELETE_PROOF] that the account is theirs. */
enum class DeletionWay { PASSWORD, CODE, GOOGLE }

/** [PASSWORD] is the only one of its page, or the current one where a [NEW_PASSWORD] takes its place. */
enum class AccountField { NAME, EMAIL, PASSWORD, CODE, NEW_PASSWORD }

enum class AccountFieldError {
    NAME_MISSING, NAME_LONG, EMAIL_MISSING, EMAIL_INVALID, PASSWORD_MISSING, PASSWORD_SHORT, PASSWORD_LONG, CODE_INCOMPLETE, CODE_WRONG, CREDENTIALS_WRONG,

    /** On [AccountPage.ADD_GOOGLE]. The server may mean the Google account instead, and does not say. */
    LINK_PASSWORD_WRONG,

    /** On [AccountPage.DELETE_PROOF]. */
    PROOF_PASSWORD_WRONG,

    /** On [AccountPage.CHANGE_PASSWORD]. */
    CURRENT_PASSWORD_WRONG,
}

/** What went wrong, above the form. */
enum class AccountAlert {
    CLOSED, RATE_LIMITED, OFFLINE, UNEXPECTED, GOOGLE_UNAVAILABLE, GOOGLE_NOT_CONFIGURED, GOOGLE_UNCONFIRMED,

    /** Also offers to sign in with a password. */
    IDENTITY_CONFLICT,

    /** The server is still working on the account and changed nothing. */
    BUSY,

    /** The Google account has another email, or it or the Dayflow account is already linked. */
    GOOGLE_NOT_LINKABLE,

    /** Not the Google account of this Dayflow account. */
    GOOGLE_NOT_YOURS,

    /** More waits than was shown, so nothing was deleted. */
    MORE_WAITING,

    /** No answer, and the server cannot say either whether the account is being deleted. */
    DELETION_UNCLEAR,

    /** No answer to a new password, which may be in use all the same. */
    PASSWORD_UNCLEAR,

    /** The offer to cancel a deletion has expired. Another sign-in makes a new one. */
    CANCELLATION_EXPIRED,
}

/** A neutral note above the form. */
enum class AccountInfo {
    CODE_REQUESTED, GOOGLE_CODE_REQUESTED, GOOGLE_CANCELLED, GOOGLE_CANCELLED_KEEPS_CODE, PASSWORD_CHANGED,
    GOOGLE_ADDED, NAME_SAVED, OWN_PASSWORD_CHANGED, OTHERS_SIGNED_OUT, DELETION_CANCELLED, LOGGED_OUT,
}

/** The request that is running. */
enum class AccountProgress {
    WAITING_FOR_GOOGLE, SAVING_NAME, SIGNING_IN, REGISTERING, CHECKING_CODE, REQUESTING_CODE, SENDING, CHANGING_PASSWORD,
    CHECKING_DEVICES, SIGNING_OUT_OTHERS, ADDING_GOOGLE, SAVING_CHANGES, CANCELLING_DELETION, DELETING, REMOVING_DATA,
    ;

    /** Its result decides what happens to this device, so leaving the page does not stop it. */
    val isBinding: Boolean get() = this == DELETING || this == REMOVING_DATA
}

/** The longest name of an account, in code points. */
internal const val NAME_MAX_LENGTH = 100

/** [text] as the server stores a name: single spaces in place of every run of white space, and none at the ends. Control characters go. */
internal fun cleanName(text: String): String =
    text.map { if (it.isWhitespace() || it.isISOControl()) ' ' else it }.joinToString("").split(' ').filter { it.isNotEmpty() }.joinToString(" ")

/** How long a mailbox code works, and with it the challenge it belongs to. */
internal val CODE_LIFETIME = 10.minutes

/** How long a requested deletion can be cancelled (P-72). The server does not name the date when it takes the request. */
internal val DELETION_GRACE = 30.days

/**
 * One unanswered request for a mailbox code. [installationId] is the installation it was made with, which the server
 * checks. Not a data class: [token] is private and lives in memory only.
 */
class GoogleChallenge(val token: String, val installationId: String, val receivedAt: Instant)

/**
 * The open account page. It lives in memory only: the password, the code and the challenges are never saved and go when
 * the pages are left, and so does the right to cancel a deletion. [toString] shows none of them.
 */
data class AccountForm(
    val page: AccountPage,
    val email: String = "",
    val name: String = "",
    val password: String = "",
    val newPassword: String = "",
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
    /** When the account is deleted for good: the server's word on [AccountPage.DELETION], an estimate on [AccountPage.DELETED]. */
    val purgeAt: Instant? = null,
    /** On [AccountPage.DELETION]: the right to cancel. Null: there is none, and the user has to sign in again for one. */
    val cancellation: DeletionCancellation? = null,
    /** On [AccountPage.DELETION]: how the user signed in, and so how they do it again. */
    val signedInWith: SignInMethod? = null,
    /** On [AccountPage.DEVICES]: how many other devices are signed in; null while that is not known. */
    val otherDevices: Int? = null,
    /** From [AccountPage.DELETE] on: what a deletion would lose here; null while it is being counted. */
    val waiting: WaitingChanges? = null,
    /** From [AccountPage.DELETE] on: whether this device's tasks go too. They stay where they never joined the account. */
    val removesData: Boolean = false,
    /** What a deletion ends as well. */
    val unfinished: UnfinishedWork? = null,
    val way: DeletionWay = DeletionWay.CODE,
    /** On [AccountPage.DELETE_PROOF]: a code was asked for, so there is one to enter. */
    val isCodeSent: Boolean = false,
    /** The field that should take focus once. */
    val focus: AccountField? = null,
    /** The field the user is in. A screen that is made again gives it focus again, before any message shown earlier. */
    val focused: AccountField? = null,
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
    AccountPage.ACCOUNT, AccountPage.NAME, AccountPage.METHODS, AccountPage.DEVICES -> SavedAccountForm(page, email = "")
    AccountPage.ADD_GOOGLE, AccountPage.CHANGE_PASSWORD -> SavedAccountForm(AccountPage.METHODS, email = "")
    // What waits has to be counted and shown again.
    AccountPage.DELETE, AccountPage.DELETE_PROOF -> SavedAccountForm(AccountPage.DELETE, email = "")
    AccountPage.DELETION, AccountPage.DELETED -> null
}
