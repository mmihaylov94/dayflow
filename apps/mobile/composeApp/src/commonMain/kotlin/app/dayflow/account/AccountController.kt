package app.dayflow.account

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.dayflow.sync.SyncOverview
import app.dayflow.sync.SyncStatus
import app.dayflow.sync.SyncTrigger
import app.dayflow.sync.bootstrap.PlannerGate
import app.dayflow.task.countCodePoints
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val CODE_LENGTH = 6
private const val EMAIL_MAX_LENGTH = 254
private val PASSWORD_CODE_POINTS = 12..128
private val EMAIL_SHAPE = Regex("[^\\s@]+@[^\\s@]+\\.[^\\s@]+")

/** The waits between two questions about a session that synchronization found refused, while nobody answers. */
private val FIRST_CHECK_WAIT = 30.seconds
private val LONGEST_CHECK_WAIT = 1.hours

/** The waits between two tries to read what is stored (AC12). */
private val FIRST_READ_WAIT = 5.seconds
private val LONGEST_READ_WAIT = 5.minutes

/** How long the neutral page stays before it says that the account could not be read. */
private val READING_LIMIT = 10.seconds

/** How long a caller without a screen waits for the server's word about the session. */
private val CONFIRM_LIMIT = 15.seconds

/**
 * The account of this installation and the open account page (V3-14). One per process, so a rotation keeps the
 * page; [scope] must be confined to the main thread, and every method is called there.
 *
 * - Only a verified session (HTTP 200) signs in, and only after it is stored.
 * - While a session is stored, nobody else can sign in; what can be done is on the account's own pages ([openAccount]),
 *   [logOut] and [signOut].
 * - A device whose session ended still belongs to its account: another account ID is refused until Log out, and every
 *   account is while nothing tells which one the device's own is.
 * - A session that cannot be read now is read again until it can. Meanwhile it has not ended.
 * - One request at a time. Leaving a page cancels its request, and a late answer changes nothing.
 * - The planner is open only to the account that its data belongs to or is on its way into ([gate]). Without [sync] it is
 *   always open.
 * - [sync] runs after every change of the stored session, and a session it finds refused is checked here until the server
 *   has said what became of it, so both ways end in the same state.
 * - An ended session, a deleted account and a refused one remove nothing. Only [confirmLogout], [removeForeignData] and a
 *   deletion requested here do, through [wipe]. Without [wipe] nothing here removes any data, and logging out only ends the
 *   session.
 *
 * [onSession] hears of a session that was stored here (true) or has ended or left (false), once that is stored.
 */
class AccountController(
    private val api: AuthApi,
    private val store: CredentialStore,
    private val bindings: AccountBindingStore,
    private val google: GoogleIdentityProvider,
    private val scope: CoroutineScope,
    private val clock: Clock = Clock.System,
    private val sync: AccountSync? = null,
    private val wipe: AccountWipe? = null,
    private val signInMethods: SignInMethodStore? = null,
    private val onSession: (isSignedIn: Boolean) -> Unit = {},
) {
    private val removal = AccountRemoval(api, bindings, sync, wipe, scope)

    var uiState by mutableStateOf(AccountUiState())
        private set

    /** What [sync] last said; null until it did. */
    private var syncState by mutableStateOf<AccountSyncState?>(null)

    /** The runs asked for here that have not ended. */
    private var runs by mutableIntStateOf(0)

    /** The last run asked for here ended without a result, and nothing says why ([AccountSync.run]). */
    private var hasStalled by mutableStateOf(false)

    private var session by mutableStateOf<StoredSession?>(null)

    /** The account this device belongs to while no session is known, if it is known; see [isOwnerUnreadable]. */
    private var owner: String? = null

    /** The account that a stored sign-in names which cannot be read now. */
    private var unreadAccount: String? = null

    /** Reads what is stored again until that works. */
    private var reading: Job? = null

    /** The account could not be read for [READING_LIMIT]; it is still tried again. */
    var hasReadingFailed by mutableStateOf(false)
        private set

    /** The open page's request. */
    private var request: Job? = null
    private var waiting: Job? = null

    /** The page was left while its request could not be stopped, so it closes when that ends. */
    private var isLeft by mutableStateOf(false)

    /** How a request ended whose page was left, without anything typed there: shown when Profile opens again. */
    private var missed: AccountForm? = null
    private var refreshing: Job? = null

    /** Finds out about a session that [sync] found refused; ends only with an answer. */
    private var checking: Job? = null

    /** The token that the server took although [sync] still calls it refused: tried again once, not for ever. */
    private var confirmedToken: String? = null

    /** The sync before a Log out question. */
    private var leaving: Job? = null
    private var lastSync: Job? = null
    private var isSyncSkipped = false

    /**
     * What the app shows whatever else is known: until it is clear that no removal is left over from an earlier process, and
     * from the beginning of a removal to its end. Null otherwise.
     */
    private var heldGate by mutableStateOf(if (wipe != null) PlannerGate.LOADING else null)

    /** Lets a removal that stopped go on. */
    private var retryRemoval: CompletableDeferred<Unit>? = null

    /** A deletion that was asked for with [token] at [at] and never answered. */
    private class UnclearDeletion(val token: String, val at: Instant)

    private var unclearDeletion: UnclearDeletion? = null

    /** A verified session is being stored; that step always finishes. */
    private var isCommitting = false
    private var lastMessageId = 0L

    private val loading: Job = scope.launch { load() }

    init {
        if (sync != null) scope.launch { sync.state.collect(::onSyncState) }
    }

    /**
     * What the app shows in place of the planner. It follows from what is stored, never from a connection. What [sync] said
     * counts for a session only when it was computed for that one's account.
     */
    val gate: PlannerGate
        get() {
            // The page that asked for the removal is not in front of the planner any more, and what is typed now would go too.
            heldGate?.let { return if (isLeft) PlannerGate.LOADING else it }
            if (sync == null) return PlannerGate.OPEN
            val known = syncState ?: return PlannerGate.LOADING
            return when (uiState.status) {
                AccountStatus.Loading -> PlannerGate.LOADING
                // The device is bound, or its data is the account's that the sign-in names: a failed read closes nothing (AC12).
                is AccountStatus.Unreadable -> {
                    if (known.access == PlannerAccess.READY || known.isOpenFor(unreadAccount)) PlannerGate.OPEN else PlannerGate.LOADING
                }
                is AccountStatus.SignedIn -> when {
                    known.accountId == session?.accountId -> when (known.access) {
                        PlannerAccess.READY -> PlannerGate.OPEN
                        PlannerAccess.DOWNLOADING -> PlannerGate.PREPARING
                        PlannerAccess.QUESTION -> PlannerGate.QUESTION
                        PlannerAccess.FOREIGN -> PlannerGate.FOREIGN
                        PlannerAccess.UNKNOWN -> PlannerGate.LOADING
                    }
                    // The sign-in could be read again, and its own state is still on the way: its owner's planner stays open.
                    known.accountId == null && known.isOpenFor(session?.accountId) -> PlannerGate.OPEN
                    // There was no data to ask about, so the account's comes next. This page has a way on if that does not begin.
                    known.accountId == null && known.access == PlannerAccess.UNKNOWN -> PlannerGate.PREPARING
                    else -> PlannerGate.LOADING
                }
                AccountStatus.NotSignedIn, is AccountStatus.Ended, is AccountStatus.Deleted -> PlannerGate.SIGN_IN
            }
        }

    /** Of what was computed without a session: the data is [account]'s, whose planner it opens. */
    private fun AccountSyncState.isOpenFor(account: String?): Boolean =
        account != null && dataOwner == account && (access == PlannerAccess.READY || opensForOwner)

    /** The account whose planner this device has or gets, as far as it is known. */
    val accountId: String? get() = session?.accountId ?: owner

    /**
     * Whose planner is open, for what is saved of it. Unlike [accountId] it is also known while the stored sign-in cannot be read.
     * Null where the planner belongs to no account.
     */
    val plannerAccount: String? get() = if (sync == null) null else session?.accountId ?: syncState?.dataOwner

    /** Whoever signs in now gets the tasks on this device, which belong to nobody yet. The first page says so. */
    val joinsDeviceData: Boolean get() = uiState.status == AccountStatus.NotSignedIn && syncState?.hasUnclaimedData == true

    /** While a run asked for here goes on, the failure of the one before it is history. A page without a run offers a way on. */
    val firstSync: FirstSyncStep
        get() {
            if (runs > 0) return FirstSyncStep.WORKING
            val step = syncState?.firstSync ?: FirstSyncStep.WORKING
            if (step != FirstSyncStep.WORKING || !hasStalled) return step
            val status = overview?.status
            val isRunning = status == SyncStatus.Syncing || status is SyncStatus.ResetRequired && status.isRunning
            return if (isRunning) step else FirstSyncStep.FAILED
        }

    /** What the first synchronization has downloaded so far. */
    val firstSyncItems: Int get() = syncState?.items ?: 0

    /** Why this device's data is not in its account yet; null while nothing stands in the way. */
    val setupFailure: SetupFailure? get() = syncState?.setupFailure.takeIf { gate == PlannerGate.OPEN }

    /** There is a planner on this device that is not known to be another account's than [accountId]'s. */
    val holdsData: Boolean
        get() = !isForeign && syncState?.access.let { it != null && it != PlannerAccess.UNKNOWN && it != PlannerAccess.DOWNLOADING }

    /** What is on this device belongs to another account than the one that is, or was, signed in (AC13). */
    private val isForeign: Boolean get() = syncState?.dataOwner.let { it != null && accountId != null && it != accountId }

    /** This device's data belongs to an account. */
    val isBound: Boolean get() = syncState?.isBound ?: false

    /** What the user is told about synchronization; null until it is known, and always without synchronization. */
    val overview: SyncOverview? get() = syncState?.overview

    /** The device belongs to an account that nothing names any more. */
    private val isOwnerUnreadable: Boolean get() = (uiState.status as? AccountStatus.Ended)?.isAccountReadable == false

    private suspend fun load() {
        val left = removal.leftOver()
        val isRemoved = left != null && finishRemoval(left)
        val mustAsk = left != null && !isRemoved
        // Until the question is there, the planner must not look as if nothing had happened.
        if (!mustAsk) heldGate = null
        // First, because a database restored from another installation still names that one's account. When it fails, the run
        // tries it again and shows that it failed.
        val isWaiting = sync != null && attempt { sync.settle() } != false
        val credential = storedCredential()
        val binding = attempt { bindings.read() }
        val status = if (credential is StoredCredential.Active) {
            session = credential.session
            signedIn(credential.session)
        } else {
            findOwner(credential, binding)
        }
        val method = if (status == AccountStatus.NotSignedIn) null else signInMethods?.let { attempt { it.load() } }
        uiState = uiState.copy(status = status, signInMethod = method)
        if (status is AccountStatus.Unreadable) readAgain(FIRST_READ_WAIT)
        if (isRemoved && status == AccountStatus.NotSignedIn) show(AccountForm(AccountPage.WELCOME, info = AccountInfo.LOGGED_OUT))
        if (mustAsk) {
            askAgain(LogoutProblem.UNFINISHED)
            heldGate = null
        }
        // The app's own run at the start saw no session while the mark was there.
        if ((isWaiting || mustAsk) && status !is AccountStatus.Unreadable) synchronize(SyncTrigger.START)
    }

    /** Reads what is stored again after [wait], and then until that works. */
    private fun readAgain(wait: Duration) {
        reading?.cancel()
        hasReadingFailed = false
        reading = scope.launch {
            launch {
                delay(READING_LIMIT)
                hasReadingFailed = true
            }
            delay(wait)
            var next = FIRST_READ_WAIT
            while (!read()) {
                delay(next)
                next = minOf(next * 2, LONGEST_READ_WAIT)
            }
            coroutineContext.cancelChildren()
            hasReadingFailed = false
        }
    }

    /** Returns whether there is nothing left to read. */
    private suspend fun read(): Boolean {
        if (uiState.status !is AccountStatus.Unreadable) return true
        val credential = storedCredential()
        // A removal that goes on needs no answer any more.
        if (isExiting || uiState.status !is AccountStatus.Unreadable) return uiState.status !is AccountStatus.Unreadable
        if (credential is StoredCredential.Unreadable) return false
        val binding = attempt { bindings.read() }
        val status = if (credential is StoredCredential.Active) signedIn(credential.session) else findOwner(credential, binding)
        session = (credential as? StoredCredential.Active)?.session
        attempt { sync?.settle() }
        uiState = uiState.copy(status = status, signInMethod = uiState.signInMethod.takeUnless { status == AccountStatus.NotSignedIn })
        if (session == null) onSession(false)
        synchronize(SyncTrigger.MANUAL)
        return true
    }

    /** Try again, and each time the app comes to the front: a read that failed is repeated at once. */
    fun retryReading() {
        if (uiState.status is AccountStatus.Unreadable) readAgain(Duration.ZERO)
    }

    /**
     * The process ended during the confirmed removal [left]. Nothing of the account is shown or read before the rest is gone
     * too. Returns false when it had not begun and something else would be lost than was agreed to, or nobody can tell: then
     * nothing is removed, and the user has to be asked again.
     */
    private suspend fun finishRemoval(left: PendingWipe): Boolean {
        uiState = uiState.copy(isSigningOut = true)
        val isRemoved = when {
            left.hasBegun -> {
                while (removal.remove(agreed = null, token = null, ::awaitRetry) != Removal.DONE) awaitRetry()
                true
            }
            left.agreed != null -> removal.remove(left.agreed, token = null, ::awaitRetry) == Removal.DONE
            else -> {
                removal.takeBack(::awaitRetry)
                false
            }
        }
        if (isRemoved) {
            signInMethods?.let { attempt { it.save(null) } }
            forgetGoogleChoice()
            if (sync != null) syncState = AccountSyncState(accountId = null, access = PlannerAccess.UNKNOWN, isBound = false)
        }
        uiState = uiState.copy(isSigningOut = false, logout = null)
        return isRemoved
    }

    /** Opens the Log out question with what waits now, and says that nothing was removed. */
    private suspend fun askAgain(problem: LogoutProblem) {
        val local = removal.look()
        uiState = uiState.copy(logout = local?.let { LogoutState(LogoutStep.ASKING, it.removesData, it.waiting, problem) })
        if (local == null) announce(AccountMessage.Kind.SIGN_OUT_FAILED)
    }

    // ---- Synchronization ----

    private fun synchronize(trigger: SyncTrigger) {
        if (sync == null) return
        runs++
        scope.launch {
            try {
                runEngine(sync, trigger)
            } finally {
                runs--
            }
        }
    }

    private suspend fun runEngine(sync: AccountSync, trigger: SyncTrigger) {
        hasStalled = attempt { sync.run(trigger) } != true
        // A refusal that was known before this run changes no state, so it would go unnoticed.
        if (syncState?.isSessionRefused == true) checkSession()
    }

    /** One last run, for a short time. The run itself goes on when nobody waits for it any more. */
    private suspend fun syncBriefly() {
        val sync = sync ?: return
        val run = scope.launch { runEngine(sync, SyncTrigger.MANUAL) }
        lastSync = run
        try {
            withTimeoutOrNull(LAST_SYNC_LIMIT) { run.join() }
        } finally {
            run.cancel()
        }
    }

    private fun onSyncState(state: AccountSyncState) {
        val before = syncState
        syncState = state
        if (!state.isSessionRefused) confirmedToken = null
        else if (before?.isSessionRefused != true) checkSession()
    }

    /** Try again, after the first synchronization failed. */
    fun retryFirstSync() {
        if (gate != PlannerGate.PREPARING || runs > 0 || uiState.isSigningOut) return
        if (syncState?.isSessionRefused == true) checkSession()
        synchronize(SyncTrigger.MANUAL)
    }

    /** What is stored. A store that fails may still hold an account. */
    private suspend fun storedCredential(): StoredCredential =
        attempt { store.load() } ?: StoredCredential.Unreadable(accountId = null, email = null)

    private fun signedIn(session: StoredSession, isOffline: Boolean = false) = AccountStatus.SignedIn(session.email, isOffline, session.name)

    /**
     * Sets [owner] from what is stored, while no session is held, and returns the status that follows. Data without a binding
     * also names its owner, which counts only where somebody was signed in: after a logout anybody may sign in.
     */
    private fun findOwner(credential: StoredCredential, binding: AccountBinding?): AccountStatus {
        val (storedId, storedEmail) = when (credential) {
            is StoredCredential.Active -> credential.session.accountId to credential.session.email
            is StoredCredential.Ended -> credential.accountId to credential.email
            is StoredCredential.Unreadable -> credential.accountId to credential.email
            StoredCredential.None -> null to null
        }
        val email = storedEmail ?: binding?.email
        unreadAccount = storedId.takeIf { credential is StoredCredential.Unreadable }
        owner = storedId ?: binding?.accountId ?: binding?.dataOwner.takeIf { credential != StoredCredential.None }
        return when {
            credential is StoredCredential.Unreadable -> AccountStatus.Unreadable(email)
            owner == null && credential == StoredCredential.None -> AccountStatus.NotSignedIn
            owner == null -> AccountStatus.Ended(email = null, isAccountReadable = false)
            credential is StoredCredential.Ended && credential.deleted -> AccountStatus.Deleted(email)
            else -> AccountStatus.Ended(email)
        }
    }

    // ---- The account ----

    /** Asks the server for the account, its email and its name, each time Profile opens. Without an answer all of it stays. */
    fun refresh() {
        if (refreshing?.isActive == true || uiState.isSigningOut) return
        refreshing = scope.launch { askForAccount() }
    }

    /**
     * Synchronization found a session refused. The server's answer to this says whether the account is deleted, and is about
     * the session stored now. An answer from before the refusal proves nothing, so the question is always a new one, and it
     * is repeated until there is an answer.
     */
    private fun checkSession() {
        checking?.cancel()
        checking = scope.launch {
            var wait = FIRST_CHECK_WAIT
            while (!askForAccount()) {
                delay(wait)
                wait = minOf(wait * 2, LONGEST_CHECK_WAIT)
            }
        }
    }

    /**
     * For a caller without a screen, after a run whose session was refused: waits, for a short time, until the server has said
     * what became of it and that is stored.
     */
    suspend fun confirmSession() {
        withTimeoutOrNull(CONFIRM_LIMIT) {
            loading.join()
            // A run is also refused for other reasons, which say nothing about the session.
            if (sync?.state?.first()?.isSessionRefused != true) return@withTimeoutOrNull
            scope.launch { askForAccount() }.join()
        }
    }

    /** Ending the session is under way, which no other answer about it may disturb. */
    private val isExiting: Boolean get() = uiState.isSigningOut || uiState.form?.progress?.isBinding == true

    /** Returns whether there is nothing left to ask: the server took the session or refused it, or there is none. */
    private suspend fun askForAccount(): Boolean {
        loading.join()
        val current = session ?: return true
        if (isExiting) return false
        val answer = api.account(current.token)
        currentCoroutineContext().ensureActive()
        if (session !== current) return session == null
        if (isExiting) return false
        when (answer) {
            is AuthResult.Ok -> {
                // The account is as before, so a deletion that got no answer has not happened.
                unclearDeletion = null
                if (answer.value.accountId == current.accountId) adopt(current, answer.value)
                // The refusal was about an earlier session or came from somewhere on the way, and holds back every later run.
                if (syncState?.isSessionRefused == true && confirmedToken != current.token) {
                    confirmedToken = current.token
                    synchronize(SyncTrigger.MANUAL)
                }
                return true
            }
            AuthResult.Offline -> uiState = uiState.copy(status = signedIn(current, isOffline = true))
            is AuthResult.Problem -> when (answer.problem) {
                AuthProblem.ACCOUNT_DELETED -> {
                    onAccountDeleted(current)
                    return true
                }
                AuthProblem.SESSION_REVOKED, AuthProblem.INVALID_CREDENTIALS -> {
                    endSession(current, deleted = false)
                    return true
                }
                else -> uiState = uiState.copy(status = signedIn(current))
            }
            AuthResult.Unexpected -> uiState = uiState.copy(status = signedIn(current))
        }
        return false
    }

    /** Shows and keeps the email and the name of [account], which is the session's. */
    private suspend fun adopt(current: StoredSession, account: Account) {
        val updated = StoredSession(current.token, current.accountId, account.email, account.name)
        uiState = uiState.copy(status = signedIn(updated))
        if (account.email == current.email && account.name == current.name) return
        session = updated
        // Not stored: both are asked for again next time.
        attempt { store.save(updated, current.accountId) }
    }

    /** On the page that asked for the deletion and got no answer, this is the answer. Anywhere else it removes nothing. */
    private suspend fun onAccountDeleted(current: StoredSession) {
        val asked = unclearDeletion?.takeIf { it.token == current.token }
        if (asked == null || uiState.form?.page != AccountPage.DELETE_PROOF) return endSession(current, deleted = true)
        request?.cancel()
        edit { copy(progress = AccountProgress.DELETING) }
        // Not in the coroutine that asked, which the next refusal would cancel.
        scope.launch {
            finishDeletion(current, asked.at)
            closeIfLeft()
        }
    }

    /** The one state an ended session leads to, whoever found it. Everything on the device stays. */
    private suspend fun endSession(current: StoredSession, deleted: Boolean) {
        if (session?.token != current.token) return
        session = null
        unclearDeletion = null
        missed = null
        if (uiState.form?.page?.needsSession == true) {
            if (request !== currentCoroutineContext()[Job]) request?.cancel()
            waiting?.cancel()
            uiState = uiState.copy(form = null)
        }
        owner = current.accountId
        uiState = uiState.copy(status = if (deleted) AccountStatus.Deleted(current.email) else AccountStatus.Ended(current.email))
        // Not stored: the next start asks the server again and gets the same answer.
        withContext(NonCancellable) {
            attempt { store.end(current, deleted) }
            if (deleted) attempt { sync?.dropSetup() }
            onSession(false)
            synchronize(SyncTrigger.MANUAL)
        }
    }

    // ---- Leaving ----

    /** This device knows an account that it can leave. */
    private val mayExit: Boolean
        get() = !isExiting && !isCommitting && uiState.status != AccountStatus.Loading && uiState.status != AccountStatus.NotSignedIn

    /**
     * "Use a different account": ends the session on the server if it can be reached and forgets it on this device, without a
     * question, because nothing is removed. The tasks here stay their owner's; while it is asked whose they are, they have
     * none afterwards. Where the account's data is on this device, it is [logOut].
     */
    fun signOut() {
        if (!mayExit) return
        if (wipe != null && isBound && !isForeign) return logOut()
        endHere(asked = null)
    }

    /**
     * Whether the data stays is decided by what is stored when nothing can change it any more ([AccountSync.leave]). [asked]
     * is the question that was answered, which stays open until this has ended.
     */
    private fun endHere(asked: LogoutState?) {
        refreshing?.cancel()
        leave()
        uiState = uiState.copy(isSigningOut = true, notice = null, logout = asked?.copy(step = LogoutStep.REMOVING, problem = null))
        scope.launch {
            // What is on its way into the account stops. The data stays here and its owner's, whatever has arrived there.
            if (sync != null && attempt { sync.unfinished() } == UnfinishedWork.SETUP) attempt { sync.endSetup() }
            val outcome = forget { session?.let { removal.revoke(it.token) } }
            uiState = uiState.copy(isSigningOut = false, logout = null)
            when (outcome) {
                LeaveOutcome.LEFT -> if (asked != null && mayEnter) show(AccountForm(AccountPage.WELCOME, info = AccountInfo.LOGGED_OUT))
                LeaveOutcome.BOUND -> logOut()
                null -> onExitFailed()
            }
        }
    }

    /** Ends the session with [endSession], forgets the credentials and keeps the data. Null when it failed; the credentials are then still there. */
    private suspend fun forget(endSession: suspend () -> Unit): LeaveOutcome? {
        val clear: suspend () -> Unit = {
            endSession()
            store.clear()
        }
        val outcome = attempt {
            if (sync != null) sync.leave({ isForeign || !removal.removesData() }, clear) else LeaveOutcome.LEFT.also { clear() }
        }
        if (outcome != LeaveOutcome.LEFT) return outcome
        onAccountLeft()
        uiState = uiState.copy(status = findOwner(StoredCredential.None, attempt { bindings.read() }), signInMethod = null)
        synchronize(SyncTrigger.MANUAL)
        return outcome
    }

    /** Nothing of the account is stored any more. */
    private suspend fun onAccountLeft() {
        signInMethods?.let { attempt { it.save(null) } }
        session = null
        unclearDeletion = null
        missed = null
        reading?.cancel()
        forgetGoogleChoice()
        onSession(false)
    }

    /** Nobody waits for the system's answer. */
    private fun forgetGoogleChoice() {
        scope.launch { attempt { google.forgetChoice() } }
    }

    private fun onExitFailed() {
        announce(AccountMessage.Kind.SIGN_OUT_FAILED)
        // Puts the schedule back, and finds out if the server has ended the session already.
        synchronize(SyncTrigger.MANUAL)
    }

    /**
     * Log out: sends the last changes for at most [LAST_SYNC_LIMIT], then asks ([LogoutState]). Nothing is removed before
     * [confirmLogout]. While it asks, this sends them again and then asks anew.
     */
    fun logOut() {
        val open = uiState.logout
        if (!mayExit || open != null && open.step != LogoutStep.ASKING) return
        leave()
        uiState = uiState.copy(logout = open?.copy(step = LogoutStep.SYNCING, problem = null) ?: LogoutState(LogoutStep.SYNCING))
        isSyncSkipped = false
        leaving = scope.launch { if (!askAboutRestore()) syncAndAsk() }
    }

    private suspend fun syncAndAsk() {
        if (session != null && removal.look()?.removesData == true && !isSyncSkipped) syncBriefly()
        val local = removal.look()
        uiState = uiState.copy(logout = local?.let { LogoutState(LogoutStep.ASKING, it.removesData, it.waiting) })
        if (local == null) announce(AccountMessage.Kind.SIGN_OUT_FAILED)
    }

    /** Says that a restore has to end before a logout, if there is one. It ends only with [continueLogout]. */
    private suspend fun askAboutRestore(): Boolean {
        if (attempt { sync?.unfinished() } != UnfinishedWork.RESTORE) return false
        uiState = uiState.copy(logout = LogoutState(LogoutStep.UNFINISHED))
        return true
    }

    /**
     * Goes on after [LogoutStep.UNFINISHED]: ends the restore with the server's help, for a short time. Without an answer the
     * user has to agree that nobody knows what the account holds.
     */
    fun continueLogout() {
        val asked = uiState.logout?.takeIf { it.step == LogoutStep.UNFINISHED } ?: return
        val sync = sync ?: return
        uiState = uiState.copy(logout = asked.copy(step = LogoutStep.RESOLVING))
        isSyncSkipped = false
        leaving = scope.launch {
            skippable { attempt { sync.endRestore() } }
            // What is stored decides, because a skipped request can have had its answer.
            if (removal.look()?.waiting?.restoreId == null) {
                uiState = uiState.copy(logout = LogoutState(LogoutStep.SYNCING))
                syncAndAsk()
            } else {
                askAgain(LogoutProblem.RESTORE_UNCLEAR)
            }
        }
    }

    /** Runs [work] until it ends or [skipLogoutSync] ends it. */
    private suspend fun skippable(work: suspend () -> Unit) {
        val job = scope.launch { work() }
        lastSync = job
        try {
            job.join()
        } finally {
            job.cancel()
        }
    }

    /** Asks at once instead of waiting for the sync, or for the answer about a restore. */
    fun skipLogoutSync() {
        val step = uiState.logout?.step
        if (step != LogoutStep.SYNCING && step != LogoutStep.RESOLVING) return
        isSyncSkipped = true
        lastSync?.cancel()
    }

    /** Leaves the question. Nothing was removed. */
    fun cancelLogout() {
        val step = uiState.logout?.step ?: return
        if (step == LogoutStep.REMOVING || step == LogoutStep.FAILED) return
        leaving?.cancel()
        // Asking the server has stopped the restore.
        if (step == LogoutStep.RESOLVING || uiState.logout?.problem == LogoutProblem.RESTORE_UNCLEAR) synchronize(SyncTrigger.MANUAL)
        uiState = uiState.copy(logout = null)
    }

    /** Profile was left, and the question belongs to it, except one that opened by itself at the start: that one needs an answer. */
    fun leaveLogout() {
        if (uiState.logout?.problem != LogoutProblem.UNFINISHED) cancelLogout()
    }

    /** Log out, as the question said. After [LogoutStep.FAILED] it goes on with the removal. */
    fun confirmLogout() {
        val asked = uiState.logout ?: return
        when (asked.step) {
            LogoutStep.SYNCING, LogoutStep.REMOVING, LogoutStep.UNFINISHED, LogoutStep.RESOLVING -> Unit
            LogoutStep.FAILED -> {
                uiState = uiState.copy(logout = asked.copy(step = LogoutStep.REMOVING))
                retryRemoval?.complete(Unit)
            }
            LogoutStep.ASKING -> if (!asked.removesData) {
                endHere(asked)
            } else {
                beginRemoval()
                uiState = uiState.copy(logout = asked.copy(step = LogoutStep.REMOVING, problem = null))
                scope.launch {
                    when (removeData(asked.waiting, session?.token)) {
                        Removal.DONE -> onRemoved(AccountForm(AccountPage.WELCOME, info = AccountInfo.LOGGED_OUT))
                        // What waits now has to be agreed to first. The removal has ended the active run, so another one follows.
                        Removal.CHANGED -> {
                            askAgain(LogoutProblem.MORE_WAITING)
                            synchronize(SyncTrigger.MANUAL)
                        }
                        Removal.FAILED -> {
                            uiState = uiState.copy(logout = asked.copy(problem = LogoutProblem.FAILED))
                            synchronize(SyncTrigger.MANUAL)
                        }
                    }
                }
            }
        }
    }

    private fun beginRemoval() {
        heldGate = gate
        refreshing?.cancel()
        uiState = uiState.copy(isSigningOut = true, notice = null)
    }

    private suspend fun removeData(agreed: WaitingChanges?, token: String?): Removal {
        val result = removal.remove(agreed, token, ::awaitRetry)
        if (result != Removal.DONE) {
            heldGate = null
            uiState = uiState.copy(isSigningOut = false)
        }
        return result
    }

    /** The removal has begun and stopped. Only [confirmLogout] or the next start goes on with it. */
    private suspend fun awaitRetry() {
        val retry = CompletableDeferred<Unit>()
        retryRemoval = retry
        uiState = uiState.copy(logout = LogoutState(LogoutStep.FAILED))
        retry.await()
    }

    /** The device is as new; [form] says why. */
    private suspend fun onRemoved(form: AccountForm) {
        onAccountLeft()
        val status = findOwner(storedCredential(), attempt { bindings.read() })
        // Not yet told by [sync], and the planner must not show again before it is.
        if (sync != null) syncState = AccountSyncState(accountId = null, access = PlannerAccess.UNKNOWN, isBound = false)
        heldGate = null
        uiState = AccountUiState(status = status, form = form, message = uiState.message)
        synchronize(SyncTrigger.MANUAL)
    }

    /**
     * Takes the data of another account off this device, which the user has agreed to lose, whatever of it waits. The session
     * stays, and its account's planner comes next. Nothing was removed when it fails.
     */
    fun removeForeignData() {
        val sync = sync ?: return
        val wipe = wipe ?: return
        if (gate != PlannerGate.FOREIGN || isExiting) return
        heldGate = PlannerGate.FOREIGN
        refreshing?.cancel()
        uiState = uiState.copy(isSigningOut = true, foreignRemoval = ForeignRemoval.RUNNING)
        scope.launch {
            val isRemoved = attempt { sync.removeForeignData(wipe::clearForeign) } == true
            // Not yet told by [sync].
            if (isRemoved && syncState?.access == PlannerAccess.FOREIGN) {
                syncState = AccountSyncState(accountId = null, access = PlannerAccess.UNKNOWN, isBound = false)
            }
            uiState = uiState.copy(isSigningOut = false, foreignRemoval = ForeignRemoval.FAILED.takeUnless { isRemoved })
            heldGate = null
            synchronize(SyncTrigger.MANUAL)
        }
    }

    private fun announce(kind: AccountMessage.Kind) {
        uiState = uiState.copy(message = AccountMessage(++lastMessageId, kind))
    }

    fun onMessageShown(message: AccountMessage) {
        if (uiState.message == message) uiState = uiState.copy(message = null)
    }

    // ---- The pages ----

    /** Whether the pages may be used at all: never while a session is stored, being stored or being ended. */
    private val mayEnter: Boolean
        get() = !uiState.isSigningOut && !isCommitting &&
            (uiState.status == AccountStatus.NotSignedIn || uiState.status is AccountStatus.Ended || uiState.status is AccountStatus.Deleted)

    /** Whether [page] may be used now. */
    private fun mayUse(page: AccountPage): Boolean = when {
        page == AccountPage.DELETED -> true
        page.needsSession -> session != null && !uiState.isSigningOut && !isCommitting
        else -> mayEnter
    }

    /** The email of this device's account, while it has one and knows it. */
    private val email: String?
        get() = when (val status = uiState.status) {
            is AccountStatus.SignedIn -> status.email
            is AccountStatus.Unreadable -> status.email
            is AccountStatus.Ended -> status.email
            is AccountStatus.Deleted -> status.email
            AccountStatus.Loading, AccountStatus.NotSignedIn -> null
        }

    /** Opens the first page, which a closed planner also shows without this, in place of an open Log out question. */
    fun open() {
        cancelLogout()
        if (!mayEnter) return
        show(AccountForm(AccountPage.WELCOME, email = email.orEmpty()))
    }

    /** Opens the signed-in account's own page, or one behind it, also in place of an open Log out question. */
    fun openAccount(page: AccountPage = AccountPage.ACCOUNT) {
        cancelLogout()
        // The proof needs what the page before it shows.
        if (page.needsSession && page != AccountPage.DELETE_PROOF && uiState.form?.progress == null) showAccountPage(page)
    }

    /** The server does not say whether an account has a password, so only a sign-in with one shows it. */
    val canChangePassword: Boolean get() = uiState.signInMethod == SignInMethod.PASSWORD

    private fun showAccountPage(page: AccountPage) {
        if (!mayUse(page)) return
        if (page == AccountPage.ADD_GOOGLE && uiState.signInMethod == SignInMethod.GOOGLE) return
        if (page == AccountPage.CHANGE_PASSWORD && !canChangePassword) return
        show(AccountForm(page, email = email.orEmpty(), name = session?.name.orEmpty()))
        if (page == AccountPage.DEVICES) checkDevices()
        if (page == AccountPage.DELETE) request = scope.launch { showWaiting() }
    }

    /** Reopens the form that was open when the process died, with its email only. */
    fun restore(saved: SavedAccountForm) {
        if (uiState.form != null) return
        scope.launch {
            loading.join()
            if (uiState.form != null) return@launch
            if (saved.page.needsSession) openAccount(saved.page)
            else if (mayEnter) show(AccountForm(allowed(saved.page), email = saved.email))
        }
    }

    fun savedForm(): SavedAccountForm? = uiState.form?.takeUnless { isLeft }?.saved()

    /** Profile shows, with the open page or, if a request went on after its page was left, with what came of it. */
    fun onProfileOpened() {
        isLeft = false
        val result = missed ?: return
        missed = null
        if (uiState.form == null && mayUse(result.page)) show(result)
    }

    /** Moves to [page], keeping the email and Google's unexpired challenges. */
    fun goTo(page: AccountPage) {
        val form = openForm() ?: return
        if (form.progress != null) return
        when {
            page == AccountPage.DELETE_PROOF -> if (form.page == AccountPage.DELETE) proveDeletion(form)
            page.needsSession -> showAccountPage(page)
            mayEnter -> show(form.next(allowed(page)))
        }
    }

    /** A device that belongs to an account offers no registration by email. */
    private fun allowed(page: AccountPage) =
        if (page == AccountPage.REGISTER && uiState.status != AccountStatus.NotSignedIn) AccountPage.WELCOME else page

    /** Back, also while a request runs, which it cancels unless it [AccountProgress.isBinding]. Leaves the pages from the first one. */
    fun back() {
        val form = uiState.form ?: return
        if (form.progress?.isBinding == true) return
        val to = when (form.page) {
            AccountPage.WELCOME, AccountPage.DELETION, AccountPage.ACCOUNT, AccountPage.DELETED -> return leave()
            AccountPage.NAME, AccountPage.METHODS, AccountPage.DEVICES, AccountPage.DELETE -> return showAccountPage(AccountPage.ACCOUNT)
            AccountPage.ADD_GOOGLE, AccountPage.CHANGE_PASSWORD -> return showAccountPage(AccountPage.METHODS)
            AccountPage.DELETE_PROOF -> return showAccountPage(AccountPage.DELETE)
            AccountPage.REGISTER, AccountPage.SIGN_IN -> AccountPage.WELCOME
            AccountPage.CODE -> if (form.isGoogleCode) AccountPage.WELCOME else AccountPage.REGISTER
            AccountPage.FORGOT -> AccountPage.SIGN_IN
            AccountPage.NEW_PASSWORD -> AccountPage.FORGOT
        }
        show(form.next(to))
    }

    /** Closes the pages, cancels their request and forgets everything typed. After a deletion was sent, once that has ended. */
    fun leave() {
        if (uiState.form?.progress?.isBinding == true) {
            isLeft = true
            return
        }
        stop()
        uiState = uiState.copy(form = null)
    }

    /** Ends everything of the open page. From here on nothing of it may decide about this device's data. */
    private fun stop() {
        request?.cancel()
        waiting?.cancel()
        unclearDeletion = null
        isLeft = false
    }

    /** The request that kept a left page open has ended, whatever its answer was. */
    private fun closeIfLeft() {
        val form = uiState.form
        if (!isLeft || form?.progress != null) return
        isLeft = false
        // A closed planner has nothing else to show than the result.
        if (form == null || gate != PlannerGate.OPEN) return
        waiting?.cancel()
        unclearDeletion = null
        missed = form.copy(password = "", newPassword = "", code = "", waitSeconds = 0, focus = null, focused = null)
        uiState = uiState.copy(form = null)
    }

    /** Shows [form] in place of the open one, whose request ends. */
    private fun show(form: AccountForm) {
        stop()
        uiState = uiState.copy(form = form.copy(focus = form.focus ?: form.firstEmptyField()))
    }

    /** The open page. In front of a closed planner the first one shows without having been opened. */
    private fun openForm(): AccountForm? =
        uiState.form ?: if (mayEnter && gate == PlannerGate.SIGN_IN) AccountForm(AccountPage.WELCOME, email = email.orEmpty()).also(::show) else null

    private fun AccountForm.next(page: AccountPage) = AccountForm(page, email = email, name = name, challenges = challenges)

    private fun AccountForm.firstEmptyField(): AccountField? =
        if (alert != null || info != null) null
        else fields().firstOrNull { text(it).isEmpty() }

    private fun AccountForm.text(field: AccountField) = when (field) {
        AccountField.NAME -> name
        AccountField.EMAIL -> email
        AccountField.PASSWORD -> password
        AccountField.CODE -> code
        AccountField.NEW_PASSWORD -> newPassword
    }

    private fun AccountForm.fields(): List<AccountField> = when (page) {
        AccountPage.REGISTER -> listOf(AccountField.NAME, AccountField.EMAIL, AccountField.PASSWORD)
        AccountPage.SIGN_IN -> listOf(AccountField.EMAIL, AccountField.PASSWORD)
        AccountPage.NAME -> listOf(AccountField.NAME)
        AccountPage.CODE -> listOf(AccountField.CODE)
        AccountPage.FORGOT -> listOf(AccountField.EMAIL)
        AccountPage.NEW_PASSWORD -> listOf(AccountField.CODE, AccountField.PASSWORD)
        AccountPage.ADD_GOOGLE -> listOf(AccountField.PASSWORD)
        AccountPage.CHANGE_PASSWORD -> listOf(AccountField.PASSWORD, AccountField.NEW_PASSWORD)
        AccountPage.DELETE_PROOF -> when (way) {
            DeletionWay.PASSWORD -> listOf(AccountField.PASSWORD)
            DeletionWay.CODE -> if (isCodeSent) listOf(AccountField.CODE) else emptyList()
            DeletionWay.GOOGLE -> emptyList()
        }
        AccountPage.WELCOME, AccountPage.DELETION, AccountPage.ACCOUNT, AccountPage.METHODS, AccountPage.DEVICES,
        AccountPage.DELETE, AccountPage.DELETED,
        -> emptyList()
    }

    private fun edit(change: AccountForm.() -> AccountForm) {
        val form = uiState.form ?: return
        uiState = uiState.copy(form = form.change())
    }

    private fun enter(field: AccountField, change: AccountForm.() -> AccountForm) = edit {
        if (progress != null) this else change().let { it.copy(errors = it.errors - field) }
    }

    fun setName(value: String) = enter(AccountField.NAME) { copy(name = value.take(NAME_MAX_LENGTH * 2)) }

    fun setEmail(value: String) = enter(AccountField.EMAIL) { copy(email = value.take(EMAIL_MAX_LENGTH)) }

    fun setPassword(value: String) = enter(AccountField.PASSWORD) { copy(password = value) }

    fun setNewPassword(value: String) = enter(AccountField.NEW_PASSWORD) { copy(newPassword = value) }

    /** Keeps at most six ASCII digits, so a pasted "123 456" works. It never submits: every try counts. */
    fun setCode(value: String) = enter(AccountField.CODE) { copy(code = value.filter { it in '0'..'9' }.take(CODE_LENGTH)) }

    fun acknowledgeFocus() = edit { copy(focus = null) }

    /** Focus went to [field]; null: to the page's message. */
    fun onFocused(field: AccountField?) = edit { copy(focused = field) }

    /** Enters the code of the next older challenge that has not expired. */
    fun useEarlierCode() = chooseChallenge { it + 1 }

    fun useNewestCode() = chooseChallenge { 0 }

    private fun chooseChallenge(index: (Int) -> Int) = edit {
        if (progress != null) return@edit this
        val usable = usable(challenges)
        copy(
            challenges = usable, challengeIndex = index(challengeIndex).coerceIn(0, maxOf(0, usable.lastIndex)),
            code = "", errors = emptyMap(), alert = null, info = null, focus = AccountField.CODE,
        )
    }

    /** The newest challenge and every earlier one whose code can still work. */
    private fun usable(challenges: List<GoogleChallenge>): List<GoogleChallenge> =
        challenges.filterIndexed { index, it -> index == 0 || clock.now() - it.receivedAt < CODE_LIFETIME }

    // ---- Requests ----

    /** The page's one filled action. Checks the fields first; nothing incomplete is sent. */
    fun submit() {
        val form = uiState.form ?: return
        if (!mayUse(form.page) || !form.canSend || form.fields().isEmpty() && form.page != AccountPage.DELETE_PROOF) return
        val sent = form.copy(
            name = cleanName(form.name), email = if (form.page.needsSession) form.email else form.email.trim().lowercase(),
        )
        val errors = fieldErrors(sent)
        if (errors.isNotEmpty()) {
            edit { copy(name = sent.name, email = sent.email, errors = errors, alert = null, info = null, focus = fields().first { it in errors }) }
            return
        }
        edit { copy(name = sent.name, email = sent.email) }
        when (form.page) {
            AccountPage.NAME -> send(AccountProgress.SAVING_NAME) { saveName(sent) }
            AccountPage.REGISTER -> send(AccountProgress.REGISTERING) { register(sent) }
            AccountPage.CODE -> send(AccountProgress.CHECKING_CODE) { if (sent.isGoogleCode) verifyGoogle(sent) else verifyEmail(sent) }
            AccountPage.SIGN_IN -> send(AccountProgress.SIGNING_IN) { signIn(sent) }
            AccountPage.FORGOT -> send(AccountProgress.SENDING) { requestReset(sent) }
            AccountPage.NEW_PASSWORD -> send(AccountProgress.CHANGING_PASSWORD) { confirmReset(sent) }
            AccountPage.ADD_GOOGLE -> addGoogle(sent.password)
            AccountPage.CHANGE_PASSWORD -> send(AccountProgress.CHANGING_PASSWORD) { changePassword(sent) }
            AccountPage.DELETE_PROOF -> submitProof(sent)
            AccountPage.WELCOME, AccountPage.DELETION, AccountPage.ACCOUNT, AccountPage.METHODS, AccountPage.DEVICES,
            AccountPage.DELETE, AccountPage.DELETED,
            -> Unit
        }
    }

    private fun fieldErrors(form: AccountForm): Map<AccountField, AccountFieldError> = buildMap {
        for (field in form.fields()) {
            val error = when (field) {
                AccountField.NAME -> when {
                    form.name.isEmpty() -> AccountFieldError.NAME_MISSING
                    countCodePoints(form.name) > NAME_MAX_LENGTH -> AccountFieldError.NAME_LONG
                    else -> null
                }
                AccountField.EMAIL -> when {
                    form.email.isEmpty() -> AccountFieldError.EMAIL_MISSING
                    !EMAIL_SHAPE.matches(form.email) -> AccountFieldError.EMAIL_INVALID
                    else -> null
                }
                AccountField.CODE -> if (form.code.length == CODE_LENGTH) null else AccountFieldError.CODE_INCOMPLETE
                // The server compares an existing password; only a new one has to follow the rules.
                AccountField.PASSWORD ->
                    passwordError(form.password, isNew = form.page == AccountPage.REGISTER || form.page == AccountPage.NEW_PASSWORD)
                AccountField.NEW_PASSWORD -> passwordError(form.newPassword, isNew = true)
            }
            if (error != null) put(field, error)
        }
    }

    private fun passwordError(password: String, isNew: Boolean): AccountFieldError? {
        val length = countCodePoints(password)
        return when {
            length == 0 -> AccountFieldError.PASSWORD_MISSING
            !isNew -> null
            length < PASSWORD_CODE_POINTS.first -> AccountFieldError.PASSWORD_SHORT
            length > PASSWORD_CODE_POINTS.last -> AccountFieldError.PASSWORD_LONG
            else -> null
        }
    }

    /** Asks for another code. For Google that is a whole new sign-in, with a new nonce and a new proof. */
    fun requestNewCode() {
        val form = uiState.form ?: return
        when {
            form.page == AccountPage.NEW_PASSWORD -> resend { api.requestReset(form.email) }
            form.page == AccountPage.DELETE_PROOF -> if (form.way == DeletionWay.CODE) sendDeletionCode()
            form.page != AccountPage.CODE -> Unit
            form.isGoogleCode -> continueWithGoogle()
            else -> resend { api.resendCode(form.email) }
        }
    }

    private fun resend(ask: suspend () -> AuthResult<Unit>) = send(AccountProgress.REQUESTING_CODE) {
        when (val answer = answer(ask)) {
            is AuthResult.Ok -> edit { copy(progress = null, code = "", info = AccountInfo.CODE_REQUESTED) }
            else -> fail(answer)
        }
    }

    /** Runs the one request of the open page. [block] ends early, without a trace, when the page is left. */
    private fun send(progress: AccountProgress, block: suspend () -> Unit) {
        val form = uiState.form ?: return
        if (!mayUse(form.page) || !form.canSend) return
        uiState = uiState.copy(
            notice = null,
            form = form.copy(progress = progress, errors = emptyMap(), alert = null, info = null, focus = null, focused = null),
        )
        request = scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                fail(AuthResult.Unexpected)
            }
            closeIfLeft()
        }
    }

    /** An answer counts only while its page is still open, even if the call itself ignored the cancellation. */
    private suspend fun <T> answer(call: suspend () -> T): T {
        val answer = call()
        currentCoroutineContext().ensureActive()
        return answer
    }

    private suspend fun register(form: AccountForm) =
        when (val answer = answer { api.register(form.email, form.password, form.name) }) {
            // The password is needed again with the code, so it stays in memory until then.
            is AuthResult.Ok -> replace(form.next(AccountPage.CODE).copy(password = form.password))
            else -> fail(answer)
        }

    private suspend fun verifyEmail(form: AccountForm) {
        val installationId = store.installationId()
        when (val answer = answer { api.verifyEmail(form.email, form.password, form.code, installationId) }) {
            is AuthResult.Ok -> accept(answer.value, SignInMethod.PASSWORD)
            else -> fail(answer)
        }
    }

    private suspend fun signIn(form: AccountForm) {
        val installationId = store.installationId()
        when (val answer = answer { api.signIn(form.email, form.password, installationId) }) {
            is AuthResult.Ok -> onSignIn(answer.value, installationId, SignInMethod.PASSWORD)
            else -> fail(answer)
        }
    }

    private suspend fun requestReset(form: AccountForm) =
        when (val answer = answer { api.requestReset(form.email) }) {
            is AuthResult.Ok -> replace(form.next(AccountPage.NEW_PASSWORD))
            else -> fail(answer)
        }

    private suspend fun confirmReset(form: AccountForm) =
        when (val answer = answer { api.confirmReset(form.email, form.code, form.password) }) {
            is AuthResult.Ok -> replace(form.next(AccountPage.SIGN_IN).copy(info = AccountInfo.PASSWORD_CHANGED))
            else -> fail(answer)
        }

    /** Google sign-in from the first page, or for a new mailbox code from the code page. */
    fun continueWithGoogle() {
        val form = openForm() ?: return
        val again = form.page == AccountPage.CODE && form.isGoogleCode
        if (!mayEnter || !form.canSend || !(again || form.page == AccountPage.WELCOME)) return
        proveWithGoogle(api::googleNonce, if (again) AccountInfo.GOOGLE_CANCELLED_KEEPS_CODE else AccountInfo.GOOGLE_CANCELLED) { proof ->
            edit { copy(progress = if (again) AccountProgress.REQUESTING_CODE else AccountProgress.SIGNING_IN) }
            val installationId = store.installationId()
            when (val answer = answer { api.googleSignIn(proof.idToken, proof.nonce, installationId) }) {
                is AuthResult.Ok -> onSignIn(answer.value, installationId, SignInMethod.GOOGLE)
                else -> fail(answer)
            }
        }
    }

    /** One answer of Google to one nonce. Both are used up by the request they prove. */
    private class GoogleProof(val idToken: String, val nonce: String)

    /** Asks Google with a nonce from [ask], as the open page's request, and goes on with [use]. [cancelled]: what a cancelled one says. */
    private fun proveWithGoogle(ask: suspend () -> AuthResult<String>, cancelled: AccountInfo, use: suspend (GoogleProof) -> Unit) {
        if (!google.isConfigured) {
            edit { copy(alert = AccountAlert.GOOGLE_NOT_CONFIGURED, info = null, errors = emptyMap()) }
            return
        }
        send(AccountProgress.WAITING_FOR_GOOGLE) {
            val nonce = when (val answer = answer(ask)) {
                is AuthResult.Ok -> answer.value
                else -> return@send fail(answer)
            }
            when (val identity = answer { google.idToken(nonce) }) {
                is GoogleIdentityResult.Token -> use(GoogleProof(identity.idToken, nonce))
                GoogleIdentityResult.Cancelled -> edit { copy(progress = null, info = cancelled) }
                GoogleIdentityResult.Unavailable -> edit { copy(progress = null, alert = AccountAlert.GOOGLE_UNAVAILABLE) }
                GoogleIdentityResult.Failed -> edit { copy(progress = null, alert = AccountAlert.GOOGLE_UNCONFIRMED) }
            }
        }
    }

    /** One try on one challenge: the server counts wrong codes, so the others are never tried by themselves. */
    private suspend fun verifyGoogle(form: AccountForm) {
        val challenge = form.challenges.getOrNull(form.challengeIndex) ?: return fail(AuthResult.Unexpected)
        when (val answer = answer { api.verifyGoogle(challenge.token, challenge.installationId, form.code) }) {
            is AuthResult.Ok -> accept(answer.value, SignInMethod.GOOGLE)
            else -> fail(answer)
        }
    }

    private suspend fun onSignIn(outcome: SignInOutcome, installationId: String, method: SignInMethod) {
        val form = uiState.form ?: return
        when (outcome) {
            is SignInOutcome.Verified -> accept(outcome.session, method)
            is SignInOutcome.MailboxChallenge -> {
                val challenges = listOf(GoogleChallenge(outcome.challengeToken, installationId, clock.now())) +
                    form.challenges.filter { clock.now() - it.receivedAt < CODE_LIFETIME }
                // A repeated request may have sent nothing: then only an earlier code works, so that one stays usable.
                val info = if (form.page == AccountPage.CODE) AccountInfo.GOOGLE_CODE_REQUESTED else null
                replace(form.next(AccountPage.CODE).copy(isGoogleCode = true, challenges = challenges, info = info))
            }
            is SignInOutcome.DeletionPending -> replace(
                AccountForm(
                    AccountPage.DELETION, email = form.email, purgeAt = outcome.purgeAt, cancellation = outcome.cancellation,
                    signedInWith = method,
                ),
            )
        }
    }

    /** Cancel deletion, on [AccountPage.DELETION]. It signs nobody in, so the page after it is the one to sign in again. */
    fun cancelDeletion() {
        val form = uiState.form ?: return
        if (form.page != AccountPage.DELETION) return
        send(AccountProgress.CANCELLING_DELETION) {
            val signIn = form.next(if (form.signedInWith == SignInMethod.GOOGLE) AccountPage.WELCOME else AccountPage.SIGN_IN)
            val expired = signIn.copy(alert = AccountAlert.CANCELLATION_EXPIRED)
            val cancellation = form.cancellation ?: return@send replace(expired)
            // The server decides whether the offer still stands; its time is not this device's.
            when (val answer = answer { api.cancelDeletion(cancellation) }) {
                is AuthResult.Ok -> {
                    onDeletionCancelled(form)
                    replace(signIn.copy(info = AccountInfo.DELETION_CANCELLED))
                }
                is AuthResult.Problem -> when (answer.problem) {
                    AuthProblem.INVALID_CREDENTIALS, AuthProblem.SESSION_REVOKED, AuthProblem.ACCOUNT_DELETED -> replace(expired)
                    else -> fail(answer)
                }
                else -> fail(answer)
            }
        }
    }

    /** This device's own account, as far as that is known, is not being deleted any more. Its session is still over. */
    private suspend fun onDeletionCancelled(form: AccountForm) {
        val status = uiState.status as? AccountStatus.Deleted ?: return
        if (form.signedInWith != SignInMethod.PASSWORD || !form.email.equals(status.email, ignoreCase = true)) return
        uiState = uiState.copy(status = AccountStatus.Ended(status.email))
        withContext(NonCancellable) { attempt { store.end(deleted = false) } }
    }

    // ---- The signed-in account ----

    private suspend fun saveName(form: AccountForm) {
        val current = session ?: return
        when (val answer = answer { api.updateAccount(current.token, form.name) }) {
            is AuthResult.Ok -> {
                if (answer.value.accountId == current.accountId) adopt(current, answer.value)
                replace(AccountForm(AccountPage.ACCOUNT, email = email.orEmpty(), info = AccountInfo.NAME_SAVED))
            }
            else -> fail(answer)
        }
    }

    /** Counts the devices again, on [AccountPage.DEVICES]. */
    fun checkDevices() {
        val current = session ?: return
        if (uiState.form?.page != AccountPage.DEVICES) return
        send(AccountProgress.CHECKING_DEVICES) {
            when (val answer = answer { api.devices(current.token) }) {
                is AuthResult.Ok -> edit { copy(progress = null, otherDevices = answer.value.count { !it.isCurrent }) }
                else -> fail(answer)
            }
        }
    }

    /** Sign out other devices, after the page has asked. */
    fun signOutOthers() {
        val current = session ?: return
        val form = uiState.form ?: return
        if (form.page != AccountPage.DEVICES || (form.otherDevices ?: 0) == 0) return
        send(AccountProgress.SIGNING_OUT_OTHERS) {
            when (val answer = answer { api.signOutOthers(current.token) }) {
                is AuthResult.Ok -> edit { copy(progress = null, otherDevices = 0, info = AccountInfo.OTHERS_SIGNED_OUT) }
                else -> {
                    // Without an answer they may be signed out all the same.
                    if (answer !is AuthResult.Problem) edit { copy(otherDevices = null) }
                    fail(answer)
                }
            }
        }
    }

    /** The session of this device stays; the server ends the others with the old password. */
    private suspend fun changePassword(form: AccountForm) {
        val current = session ?: return
        when (val answer = answer { api.changePassword(current.token, form.password, form.newPassword) }) {
            is AuthResult.Ok -> replace(AccountForm(AccountPage.METHODS, email = email.orEmpty(), info = AccountInfo.OWN_PASSWORD_CHANGED))
            is AuthResult.Problem -> fail(answer)
            else -> edit { copy(progress = null, alert = AccountAlert.PASSWORD_UNCLEAR) }
        }
    }

    private fun addGoogle(password: String) {
        val current = session ?: return
        proveWithGoogle({ api.googleNonce(current.token, GoogleNoncePurpose.LINK) }, AccountInfo.GOOGLE_CANCELLED) { proof ->
            edit { copy(progress = AccountProgress.ADDING_GOOGLE) }
            when (val answer = answer { api.linkGoogle(current.token, proof.idToken, proof.nonce, password) }) {
                is AuthResult.Ok -> replace(AccountForm(AccountPage.METHODS, email = email.orEmpty(), info = AccountInfo.GOOGLE_ADDED))
                else -> fail(answer)
            }
        }
    }

    // ---- Deleting the account ----

    /**
     * Saves what waits, for at most [LAST_SYNC_LIMIT], then counts what a deletion would lose here, on [AccountPage.DELETE]. Until
     * then nothing may be agreed to. What a restore gives up cannot be saved before it has ended.
     */
    private suspend fun showWaiting() {
        val first = answer { removal.look() } ?: return fail(AuthResult.Unexpected)
        if (!first.removesData || first.waiting.pending == 0 || first.waiting.restoreId != null) return show(first)
        edit { copy(progress = AccountProgress.SAVING_CHANGES, removesData = true, unfinished = first.unfinished) }
        syncBriefly()
        show(answer { removal.look() } ?: return fail(AuthResult.Unexpected))
    }

    private fun show(local: LocalAccount) = edit {
        copy(progress = null, waiting = local.waiting, removesData = local.removesData, unfinished = local.unfinished)
    }

    /** Continue, once [form] shows what waits. It starts with the way this device signed in, or a code, which every account can use. */
    private fun proveDeletion(form: AccountForm) {
        if (!mayUse(form.page)) return
        if (form.waiting == null) {
            if (form.alert != null) showAccountPage(AccountPage.DELETE)
            return
        }
        val way = when (uiState.signInMethod) {
            SignInMethod.PASSWORD -> DeletionWay.PASSWORD
            SignInMethod.GOOGLE -> DeletionWay.GOOGLE
            null -> DeletionWay.CODE
        }
        show(AccountForm(AccountPage.DELETE_PROOF, email = form.email, waiting = form.waiting, removesData = form.removesData, way = way))
    }

    /** Another way to prove who it is. A code that was asked for stays usable, and so does the server's wait. */
    fun chooseDeletionWay(way: DeletionWay) = edit {
        if (page != AccountPage.DELETE_PROOF || progress != null || this.way == way) return@edit this
        copy(way = way, password = "", code = "", errors = emptyMap(), alert = alert.takeIf { waitSeconds > 0 }, info = null, focused = null)
            .let { it.copy(focus = it.firstEmptyField()) }
    }

    private fun submitProof(form: AccountForm) {
        val current = session ?: return
        when (form.way) {
            DeletionWay.PASSWORD -> send(AccountProgress.DELETING) { delete(DeletionProof.Password(form.password)) }
            DeletionWay.CODE -> if (form.isCodeSent) {
                send(AccountProgress.DELETING) { delete(DeletionProof.Code(form.code)) }
            } else {
                sendDeletionCode()
            }
            DeletionWay.GOOGLE -> proveWithGoogle({ api.googleNonce(current.token, GoogleNoncePurpose.DELETION) }, AccountInfo.GOOGLE_CANCELLED) {
                edit { copy(progress = AccountProgress.DELETING) }
                delete(DeletionProof.Google(it.idToken, it.nonce))
            }
        }
    }

    private fun sendDeletionCode() {
        val current = session ?: return
        send(AccountProgress.REQUESTING_CODE) {
            when (val answer = answer { api.requestDeletionCode(current.token) }) {
                is AuthResult.Ok -> edit {
                    copy(progress = null, code = "", isCodeSent = true, info = AccountInfo.CODE_REQUESTED.takeIf { isCodeSent })
                        .let { it.copy(focus = it.firstEmptyField()) }
                }
                else -> fail(answer)
            }
        }
    }

    /** Requests the deletion that the user agreed to. The page cannot be left meanwhile ([AccountProgress.isBinding]). */
    private suspend fun delete(proof: DeletionProof) {
        val current = session ?: return
        val form = uiState.form ?: return
        val local = removal.look() ?: return fail(AuthResult.Unexpected)
        if (local.removesData != form.removesData || !local.waiting.isWithin(form.waiting ?: WaitingChanges())) {
            return replace(
                AccountForm(
                    AccountPage.DELETE, email = form.email, alert = AccountAlert.MORE_WAITING, waiting = local.waiting,
                    removesData = local.removesData, unfinished = local.unfinished,
                ),
            )
        }
        val askedAt = clock.now()
        var answer = api.requestDeletion(current.token, proof)
        if (answer == AuthResult.Offline || answer == AuthResult.Unexpected) {
            // It may be scheduled all the same, and then this session can only learn that.
            if (unclearDeletion?.token != current.token) unclearDeletion = UnclearDeletion(current.token, askedAt)
            val account = api.account(current.token)
            val problem = (account as? AuthResult.Problem)?.problem
            when {
                account is AuthResult.Ok -> unclearDeletion = null
                problem == AuthProblem.ACCOUNT_DELETED || problem == AuthProblem.SESSION_REVOKED -> answer = AuthResult.Problem(problem)
                else -> return edit { copy(progress = null, alert = AccountAlert.DELETION_UNCLEAR) }
            }
        }
        val unclear = unclearDeletion?.takeIf { it.token == current.token }
        when {
            answer is AuthResult.Ok -> finishDeletion(current, askedAt)
            unclear != null && (answer as? AuthResult.Problem)?.problem == AuthProblem.ACCOUNT_DELETED -> finishDeletion(current, unclear.at)
            else -> fail(answer)
        }
    }

    /**
     * The account is scheduled for deletion since [at], as the user wanted, so its data goes from here too. Where that is not
     * possible, or more waits than the user saw, everything stays and the device knows that the account is being deleted.
     */
    private suspend fun finishDeletion(current: StoredSession, at: Instant) {
        val form = uiState.form ?: return
        unclearDeletion = null
        val done = AccountForm(AccountPage.DELETED, email = form.email, purgeAt = at + DELETION_GRACE, removesData = form.removesData)
        if (form.removesData) {
            beginRemoval()
            edit { copy(progress = AccountProgress.REMOVING_DATA) }
            if (removeData(form.waiting ?: WaitingChanges(), token = null) == Removal.DONE) return onRemoved(done)
            // Its message, if the mark could be taken back only at a second try. There is no question to return to.
            uiState = uiState.copy(logout = null)
        } else if (attempt { sync?.dropSetup(); bindings.read() }?.state == BindingState.NONE) {
            uiState = uiState.copy(isSigningOut = true, notice = null)
            // The server has ended the session already.
            val isForgotten = forget {} == LeaveOutcome.LEFT
            uiState = uiState.copy(isSigningOut = false)
            if (isForgotten) {
                uiState = uiState.copy(form = done)
                return
            }
        }
        endSession(current, deleted = true)
    }

    /** Shows [form] from inside the request it follows from. */
    private fun replace(form: AccountForm) {
        uiState = uiState.copy(form = form.copy(focus = form.firstEmptyField()))
    }

    private enum class Acceptance { SIGNED_IN, REFUSED, UNSAVED }

    /** Takes a verified session. Storing it always finishes; what the pages show next only matters while they are open. */
    private suspend fun accept(verified: Session, method: SignInMethod) {
        val acceptance = withContext(NonCancellable) {
            isCommitting = true
            try {
                commit(verified, method)
            } finally {
                isCommitting = false
            }
        }
        currentCoroutineContext().ensureActive()
        if (acceptance == Acceptance.SIGNED_IN) return
        val form = uiState.form ?: return
        // Google's choice is on the first page, also after its mailbox code; the other one asks for a password.
        val back = if (method == SignInMethod.GOOGLE) AccountPage.WELCOME else AccountPage.SIGN_IN
        replace(form.next(back))
    }

    private suspend fun commit(verified: Session, method: SignInMethod): Acceptance {
        val binding = attempt { bindings.read() }
        // What failed at the start may be readable by now.
        if (isOwnerUnreadable) {
            storedCredential().takeUnless { it is StoredCredential.Unreadable }?.let { uiState = uiState.copy(status = findOwner(it, binding)) }
        }
        val owners = listOfNotNull(owner, binding?.accountId)
        val refusal = when {
            owners.any { it != verified.accountId } -> AccountNotice.REFUSED
            isOwnerUnreadable -> AccountNotice.ACCOUNT_UNREADABLE
            else -> null
        }
        if (refusal != null) {
            val isNewAccount = refusal == AccountNotice.REFUSED && hasSameEmail(verified, method, email ?: binding?.email)
            giveBack(verified)
            owner = owners.firstOrNull()
            val status = uiState.status.takeUnless { it == AccountStatus.NotSignedIn } ?: AccountStatus.Ended(binding?.email)
            uiState = uiState.copy(status = status, notice = if (isNewAccount) AccountNotice.REFUSED_NEW_ACCOUNT else refusal)
            return Acceptance.REFUSED
        }
        val stored = StoredSession(verified.token, verified.accountId, email = null)
        if (attempt { store.save(stored, owners.firstOrNull()) } == null) {
            giveBack(verified)
            uiState = uiState.copy(notice = AccountNotice.UNSAVED)
            return Acceptance.UNSAVED
        }
        // Only who has read it has agreed that the tasks on this device join this account.
        val agreed = verified.accountId.takeIf { joinsDeviceData }
        session = stored
        unclearDeletion = null
        missed = null
        hasStalled = false
        waiting?.cancel()
        uiState = uiState.copy(
            status = AccountStatus.SignedIn(email = null), notice = null, form = null, logout = null, signInMethod = method, foreignRemoval = null,
        )
        // Without this write the question is asked instead, and a run tries the rest again.
        attempt { sync?.settle(agreed) }
        onSession(true)
        refresh()
        signInMethods?.let { attempt { it.save(method) } }
        attempt { bindings.recordInstallation(store.installationId()) }
        synchronize(SyncTrigger.MANUAL)
        return Acceptance.SIGNED_IN
    }

    /** Whether the refused account of [verified] has [ownEmail]. Only the words of the refusal depend on it. */
    private suspend fun hasSameEmail(verified: Session, method: SignInMethod, ownEmail: String?): Boolean {
        if (ownEmail == null) return false
        val used = if (method == SignInMethod.PASSWORD) {
            uiState.form?.email
        } else {
            val answer = withTimeoutOrNull(REVOCATION_LIMIT) { api.account(verified.token) }
            (answer as? AuthResult.Ok)?.value?.takeIf { it.accountId == verified.accountId }?.email
        }
        return ownEmail.equals(used, ignoreCase = true)
    }

    /** Ends a session this device does not keep, without waiting for the answer. */
    private fun giveBack(verified: Session) {
        scope.launch { api.signOut(verified.token) }
    }

    /** Turns a refused request into what the open page says about it. One that shows that the session is over ends it. */
    private suspend fun fail(answer: AuthResult<*>) {
        val form = uiState.form
        val page = form?.page
        val current = session
        val problem = (answer as? AuthResult.Problem)?.problem
        if (current != null && page?.needsSession == true) {
            if (problem == AuthProblem.SESSION_REVOKED) return endSession(current, deleted = false)
            if (problem == AuthProblem.ACCOUNT_DELETED) return endSession(current, deleted = true)
        }
        val alert = when (answer) {
            AuthResult.Offline -> AccountAlert.OFFLINE
            is AuthResult.Problem -> when (answer.problem) {
                AuthProblem.RATE_LIMITED -> AccountAlert.RATE_LIMITED
                AuthProblem.REGISTRATION_CLOSED -> AccountAlert.CLOSED
                AuthProblem.IDENTITY_CONFLICT ->
                    if (page == AccountPage.ADD_GOOGLE) AccountAlert.GOOGLE_NOT_LINKABLE else AccountAlert.IDENTITY_CONFLICT
                AuthProblem.GOOGLE_UNAVAILABLE -> AccountAlert.GOOGLE_UNAVAILABLE
                AuthProblem.INVALID_CODE ->
                    if (form != null && AccountField.CODE in form.fields()) {
                        return failField(AccountField.CODE, AccountFieldError.CODE_WRONG)
                    } else {
                        AccountAlert.UNEXPECTED
                    }
                // Also an account whose deletion is final: it can no longer sign in.
                AuthProblem.INVALID_CREDENTIALS, AuthProblem.ACCOUNT_DELETED -> when (page) {
                    AccountPage.SIGN_IN -> return failField(AccountField.PASSWORD, AccountFieldError.CREDENTIALS_WRONG)
                    AccountPage.WELCOME, AccountPage.CODE -> AccountAlert.GOOGLE_UNCONFIRMED
                    AccountPage.ADD_GOOGLE -> return failField(AccountField.PASSWORD, AccountFieldError.LINK_PASSWORD_WRONG)
                    AccountPage.CHANGE_PASSWORD -> return failField(AccountField.PASSWORD, AccountFieldError.CURRENT_PASSWORD_WRONG)
                    AccountPage.DELETE_PROOF -> when (form.way) {
                        DeletionWay.PASSWORD -> return failField(AccountField.PASSWORD, AccountFieldError.PROOF_PASSWORD_WRONG)
                        DeletionWay.GOOGLE -> AccountAlert.GOOGLE_NOT_YOURS
                        DeletionWay.CODE -> AccountAlert.UNEXPECTED
                    }
                    else -> AccountAlert.UNEXPECTED
                }
                AuthProblem.INVALID -> when {
                    "displayName" in answer.fields && form != null && AccountField.NAME in form.fields() ->
                        return failField(AccountField.NAME, AccountFieldError.NAME_LONG)
                    "email" in answer.fields && form != null && AccountField.EMAIL in form.fields() ->
                        return failField(AccountField.EMAIL, AccountFieldError.EMAIL_INVALID)
                    // A password shorter than any account's is refused as malformed, which here means wrong.
                    "password" in answer.fields && page == AccountPage.SIGN_IN ->
                        return failField(AccountField.PASSWORD, AccountFieldError.CREDENTIALS_WRONG)
                    "password" in answer.fields && page == AccountPage.ADD_GOOGLE ->
                        return failField(AccountField.PASSWORD, AccountFieldError.LINK_PASSWORD_WRONG)
                    "password" in answer.fields && page == AccountPage.DELETE_PROOF ->
                        return failField(AccountField.PASSWORD, AccountFieldError.PROOF_PASSWORD_WRONG)
                    "currentPassword" in answer.fields && page == AccountPage.CHANGE_PASSWORD ->
                        return failField(AccountField.PASSWORD, AccountFieldError.CURRENT_PASSWORD_WRONG)
                    else -> AccountAlert.UNEXPECTED
                }
                AuthProblem.SYNC_BUSY -> AccountAlert.BUSY
                AuthProblem.SESSION_REVOKED -> AccountAlert.UNEXPECTED
            }
            else -> AccountAlert.UNEXPECTED
        }
        edit { copy(progress = null, alert = alert) }
        val wait = (answer as? AuthResult.Problem)?.retryAfterSeconds
        if (wait != null && (alert == AccountAlert.RATE_LIMITED || alert == AccountAlert.BUSY)) waitFor(wait)
    }

    private fun failField(field: AccountField, error: AccountFieldError) = edit {
        val password = if (field == AccountField.PASSWORD) "" else password
        copy(progress = null, password = password, errors = mapOf(field to error), focus = field)
    }

    private fun waitFor(seconds: Long) {
        waiting?.cancel()
        edit { copy(waitSeconds = seconds) }
        waiting = scope.launch {
            for (left in seconds - 1 downTo 0) {
                delay(1_000)
                edit { copy(waitSeconds = left, alert = if (left == 0L) null else alert) }
            }
        }
    }
}

/** What an app with these [accounts] shows; one without any, as everyday, always shows the planner. */
internal fun plannerGateOf(accounts: AccountController?): PlannerGate = accounts?.gate ?: PlannerGate.OPEN
