package app.dayflow.account

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.dayflow.task.countCodePoints
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val CODE_LENGTH = 6
private const val EMAIL_MAX_LENGTH = 254
private val PASSWORD_CODE_POINTS = 12..128
private val EMAIL_SHAPE = Regex("[^\\s@]+@[^\\s@]+\\.[^\\s@]+")

/**
 * The account of this installation and the open account page (V3-14, dev only). One per process, so a rotation keeps the
 * page; [scope] must be confined to the main thread, and every method is called there.
 *
 * - Only a verified session (HTTP 200) signs in, and only after it is stored.
 * - While a session is stored, [signOut] is the only action; nothing else sends a request.
 * - A device whose session ended still belongs to its account: another account ID is refused until Sign out, and every
 *   account is while the device's own cannot be read.
 * - One request at a time. Leaving a page cancels its request, and a late answer changes nothing.
 * - The planner is never gated and nothing is uploaded: `sync_state.binding_state` stays `none`.
 */
class AccountController(
    private val api: AuthApi,
    private val store: CredentialStore,
    private val bindings: AccountBindingStore,
    private val google: GoogleIdentityProvider,
    private val scope: CoroutineScope,
    private val clock: Clock = Clock.System,
) {
    var uiState by mutableStateOf(AccountUiState())
        private set

    private var session: StoredSession? = null

    /** The account this device belongs to while no session is stored, if it is known; see [isOwnerUnreadable]. */
    private var owner: String? = null

    /** The open page's request. */
    private var request: Job? = null
    private var waiting: Job? = null
    private var refreshing: Job? = null

    /** A verified session is being stored; that step always finishes. */
    private var isCommitting = false
    private var lastMessageId = 0L

    private val loading: Job = scope.launch { load() }

    /** The device belongs to an account that nothing readable names. */
    private val isOwnerUnreadable: Boolean get() = (uiState.status as? AccountStatus.Ended)?.isAccountReadable == false

    private suspend fun load() {
        val credential = storedCredential()
        val binding = attempt { bindings.read() }
        val status = if (credential is StoredCredential.Active) {
            session = credential.session
            AccountStatus.SignedIn(credential.session.email)
        } else {
            findOwner(credential, binding)
        }
        uiState = uiState.copy(status = status)
    }

    /** What is stored. A store that fails may still hold an account. */
    private suspend fun storedCredential(): StoredCredential =
        attempt { store.load() } ?: StoredCredential.Ended(accountId = null, email = null, deleted = false)

    /** Sets [owner] from what is stored, while no session is held, and returns the status that follows. */
    private fun findOwner(credential: StoredCredential, binding: AccountBinding?): AccountStatus {
        val (storedId, storedEmail) = when (credential) {
            is StoredCredential.Active -> credential.session.accountId to credential.session.email
            is StoredCredential.Ended -> credential.accountId to credential.email
            StoredCredential.None -> null to null
        }
        val email = storedEmail ?: binding?.email
        owner = storedId ?: binding?.accountId
        return when {
            owner == null && credential == StoredCredential.None -> AccountStatus.NotSignedIn
            owner == null -> AccountStatus.Ended(email = null, isAccountReadable = false)
            credential is StoredCredential.Ended && credential.deleted -> AccountStatus.Deleted(email)
            else -> AccountStatus.Ended(email)
        }
    }

    // ---- The account ----

    /** Asks the server for the account, each time the account card opens. Without an answer the session stays. */
    fun refresh() {
        if (refreshing?.isActive == true || uiState.isSigningOut) return
        refreshing = scope.launch {
            loading.join()
            val current = session ?: return@launch
            val answer = api.account(current.token)
            currentCoroutineContext().ensureActive()
            if (session !== current) return@launch
            when (answer) {
                is AuthResult.Ok -> if (answer.value.accountId == current.accountId) adoptEmail(current, answer.value.email)
                AuthResult.Offline -> uiState = uiState.copy(status = AccountStatus.SignedIn(current.email, isOffline = true))
                is AuthResult.Problem -> when (answer.problem) {
                    AuthProblem.ACCOUNT_DELETED -> endSession(current, deleted = true)
                    AuthProblem.SESSION_REVOKED, AuthProblem.INVALID_CREDENTIALS -> endSession(current, deleted = false)
                    else -> uiState = uiState.copy(status = AccountStatus.SignedIn(current.email))
                }
                AuthResult.Unexpected -> uiState = uiState.copy(status = AccountStatus.SignedIn(current.email))
            }
        }
    }

    private suspend fun adoptEmail(current: StoredSession, email: String) {
        uiState = uiState.copy(status = AccountStatus.SignedIn(email))
        if (email == current.email) return
        val updated = StoredSession(current.token, current.accountId, email)
        session = updated
        // Not stored: the email is asked for again next time.
        attempt { store.save(updated, current.accountId) }
    }

    private suspend fun endSession(current: StoredSession, deleted: Boolean) {
        session = null
        owner = current.accountId
        uiState = uiState.copy(status = if (deleted) AccountStatus.Deleted(current.email) else AccountStatus.Ended(current.email))
        // Not stored: the next start asks the server again and gets the same answer.
        withContext(NonCancellable) { attempt { store.end(current, deleted) } }
    }

    /**
     * Ends the session on the server if it can be reached and forgets it and the account on this device. The planner's
     * data stays: nothing is bound yet, so none of it belongs to an account. Run 2 replaces this with the full logout.
     */
    fun signOut() {
        val status = uiState.status
        if (uiState.isSigningOut || isCommitting || status == AccountStatus.Loading || status == AccountStatus.NotSignedIn) return
        refreshing?.cancel()
        leave()
        uiState = uiState.copy(isSigningOut = true, notice = null)
        scope.launch {
            val answer = session?.let { api.signOut(it.token) }
            val ended = answer == null || answer is AuthResult.Ok ||
                answer is AuthResult.Problem && answer.problem in setOf(AuthProblem.SESSION_REVOKED, AuthProblem.ACCOUNT_DELETED)
            val cleared = attempt { store.clear() } != null
            if (cleared) {
                session = null
                owner = null
                uiState = uiState.copy(status = AccountStatus.NotSignedIn)
            }
            uiState = uiState.copy(isSigningOut = false)
            announce(
                when {
                    !cleared -> AccountMessage.Kind.SIGN_OUT_FAILED
                    ended -> AccountMessage.Kind.SIGNED_OUT
                    else -> AccountMessage.Kind.SIGNED_OUT_OFFLINE
                },
            )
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
            (uiState.status == AccountStatus.NotSignedIn || uiState.status is AccountStatus.Ended)

    /** Opens the first page from the account card. */
    fun open() {
        if (!mayEnter) return
        show(AccountForm(AccountPage.WELCOME, email = (uiState.status as? AccountStatus.Ended)?.email.orEmpty()))
    }

    /** Reopens the form that was open when the process died, with its email only. */
    fun restore(saved: SavedAccountForm) {
        if (uiState.form != null) return
        scope.launch {
            loading.join()
            if (mayEnter && uiState.form == null) show(AccountForm(allowed(saved.page), email = saved.email))
        }
    }

    fun savedForm(): SavedAccountForm? = uiState.form?.saved()

    /** Moves to [page], keeping the email and Google's unexpired challenges. */
    fun goTo(page: AccountPage) {
        val form = uiState.form ?: return
        if (form.progress != null || !mayEnter) return
        show(form.next(allowed(page)))
    }

    /** A device that belongs to an account offers no registration by email. */
    private fun allowed(page: AccountPage) =
        if (page == AccountPage.REGISTER && uiState.status is AccountStatus.Ended) AccountPage.WELCOME else page

    /** Back, also while a request runs, which it cancels. Leaves the pages from the first one. */
    fun back() {
        val form = uiState.form ?: return
        val to = when (form.page) {
            AccountPage.WELCOME, AccountPage.DELETION -> return leave()
            AccountPage.REGISTER, AccountPage.SIGN_IN -> AccountPage.WELCOME
            AccountPage.CODE -> if (form.isGoogleCode) AccountPage.WELCOME else AccountPage.REGISTER
            AccountPage.FORGOT -> AccountPage.SIGN_IN
            AccountPage.NEW_PASSWORD -> AccountPage.FORGOT
        }
        show(form.next(to))
    }

    /** Closes the pages, cancels their request and forgets everything typed. */
    fun leave() {
        stop()
        uiState = uiState.copy(form = null)
    }

    private fun stop() {
        request?.cancel()
        waiting?.cancel()
    }

    /** Shows [form] in place of the open one, whose request ends. */
    private fun show(form: AccountForm) {
        stop()
        uiState = uiState.copy(form = form.copy(focus = form.focus ?: form.firstEmptyField()))
    }

    private fun AccountForm.next(page: AccountPage) = AccountForm(page, email = email, challenges = challenges)

    private fun AccountForm.firstEmptyField(): AccountField? =
        if (alert != null || info != null) null
        else fields(page).firstOrNull { text(it).isEmpty() }

    private fun AccountForm.text(field: AccountField) = when (field) {
        AccountField.EMAIL -> email
        AccountField.PASSWORD -> password
        AccountField.CODE -> code
    }

    private fun fields(page: AccountPage): List<AccountField> = when (page) {
        AccountPage.REGISTER, AccountPage.SIGN_IN -> listOf(AccountField.EMAIL, AccountField.PASSWORD)
        AccountPage.CODE -> listOf(AccountField.CODE)
        AccountPage.FORGOT -> listOf(AccountField.EMAIL)
        AccountPage.NEW_PASSWORD -> listOf(AccountField.CODE, AccountField.PASSWORD)
        AccountPage.WELCOME, AccountPage.DELETION -> emptyList()
    }

    private fun edit(change: AccountForm.() -> AccountForm) {
        val form = uiState.form ?: return
        uiState = uiState.copy(form = form.change())
    }

    private fun enter(field: AccountField, change: AccountForm.() -> AccountForm) = edit {
        if (progress != null) this else change().let { it.copy(errors = it.errors - field) }
    }

    fun setEmail(value: String) = enter(AccountField.EMAIL) { copy(email = value.take(EMAIL_MAX_LENGTH)) }

    fun setPassword(value: String) = enter(AccountField.PASSWORD) { copy(password = value) }

    /** Keeps at most six ASCII digits, so a pasted "123 456" works. It never submits: every try counts. */
    fun setCode(value: String) = enter(AccountField.CODE) { copy(code = value.filter { it in '0'..'9' }.take(CODE_LENGTH)) }

    fun acknowledgeFocus() = edit { copy(focus = null) }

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
        if (!mayEnter || !form.canSend || fields(form.page).isEmpty()) return
        val sent = form.copy(email = form.email.trim().lowercase())
        val errors = fieldErrors(sent)
        if (errors.isNotEmpty()) {
            edit { copy(email = sent.email, errors = errors, alert = null, info = null, focus = fields(page).first { it in errors }) }
            return
        }
        edit { copy(email = sent.email) }
        when (form.page) {
            AccountPage.REGISTER -> send(AccountProgress.REGISTERING) { register(sent) }
            AccountPage.CODE -> send(AccountProgress.CHECKING_CODE) { if (sent.isGoogleCode) verifyGoogle(sent) else verifyEmail(sent) }
            AccountPage.SIGN_IN -> send(AccountProgress.SIGNING_IN) { signIn(sent) }
            AccountPage.FORGOT -> send(AccountProgress.SENDING) { requestReset(sent) }
            AccountPage.NEW_PASSWORD -> send(AccountProgress.CHANGING_PASSWORD) { confirmReset(sent) }
            AccountPage.WELCOME, AccountPage.DELETION -> Unit
        }
    }

    private fun fieldErrors(form: AccountForm): Map<AccountField, AccountFieldError> = buildMap {
        for (field in fields(form.page)) {
            val error = when (field) {
                AccountField.EMAIL -> when {
                    form.email.isEmpty() -> AccountFieldError.EMAIL_MISSING
                    !EMAIL_SHAPE.matches(form.email) -> AccountFieldError.EMAIL_INVALID
                    else -> null
                }
                AccountField.CODE -> if (form.code.length == CODE_LENGTH) null else AccountFieldError.CODE_INCOMPLETE
                AccountField.PASSWORD -> {
                    val length = countCodePoints(form.password)
                    when {
                        length == 0 -> AccountFieldError.PASSWORD_MISSING
                        form.page == AccountPage.SIGN_IN -> null
                        length < PASSWORD_CODE_POINTS.first -> AccountFieldError.PASSWORD_SHORT
                        length > PASSWORD_CODE_POINTS.last -> AccountFieldError.PASSWORD_LONG
                        else -> null
                    }
                }
            }
            if (error != null) put(field, error)
        }
    }

    /** Asks for another code. For Google that is a whole new sign-in, with a new nonce and a new proof. */
    fun requestNewCode() {
        val form = uiState.form ?: return
        when {
            form.page == AccountPage.NEW_PASSWORD -> resend { api.requestReset(form.email) }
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
        if (!mayEnter || !form.canSend) return
        uiState = uiState.copy(
            notice = null,
            form = form.copy(progress = progress, errors = emptyMap(), alert = null, info = null, focus = null),
        )
        request = scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                fail(AuthResult.Unexpected)
            }
        }
    }

    /** An answer counts only while its page is still open, even if the call itself ignored the cancellation. */
    private suspend fun <T> answer(call: suspend () -> T): T {
        val answer = call()
        currentCoroutineContext().ensureActive()
        return answer
    }

    private suspend fun register(form: AccountForm) =
        when (val answer = answer { api.register(form.email, form.password) }) {
            // The password is needed again with the code, so it stays in memory until then.
            is AuthResult.Ok -> replace(form.next(AccountPage.CODE).copy(password = form.password))
            else -> fail(answer)
        }

    private suspend fun verifyEmail(form: AccountForm) {
        val installationId = store.installationId()
        when (val answer = answer { api.verifyEmail(form.email, form.password, form.code, installationId) }) {
            is AuthResult.Ok -> accept(answer.value)
            else -> fail(answer)
        }
    }

    private suspend fun signIn(form: AccountForm) {
        val installationId = store.installationId()
        when (val answer = answer { api.signIn(form.email, form.password, installationId) }) {
            is AuthResult.Ok -> onSignIn(answer.value, installationId)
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
        val form = uiState.form ?: return
        val again = form.page == AccountPage.CODE && form.isGoogleCode
        if (!mayEnter || !form.canSend || !(again || form.page == AccountPage.WELCOME)) return
        if (!google.isConfigured) {
            edit { copy(alert = AccountAlert.GOOGLE_NOT_CONFIGURED, info = null, errors = emptyMap()) }
            return
        }
        send(AccountProgress.WAITING_FOR_GOOGLE) {
            val nonce = when (val answer = answer { api.googleNonce() }) {
                is AuthResult.Ok -> answer.value
                else -> return@send fail(answer)
            }
            when (val identity = answer { google.idToken(nonce) }) {
                is GoogleIdentityResult.Token -> {
                    edit { copy(progress = if (again) AccountProgress.REQUESTING_CODE else AccountProgress.SIGNING_IN) }
                    val installationId = store.installationId()
                    when (val answer = answer { api.googleSignIn(identity.idToken, nonce, installationId) }) {
                        is AuthResult.Ok -> onSignIn(answer.value, installationId)
                        else -> fail(answer)
                    }
                }
                GoogleIdentityResult.Cancelled -> edit {
                    copy(progress = null, info = if (again) AccountInfo.GOOGLE_CANCELLED_KEEPS_CODE else AccountInfo.GOOGLE_CANCELLED)
                }
                GoogleIdentityResult.Unavailable -> edit { copy(progress = null, alert = AccountAlert.GOOGLE_UNAVAILABLE) }
                GoogleIdentityResult.Failed -> edit { copy(progress = null, alert = AccountAlert.GOOGLE_UNCONFIRMED) }
            }
        }
    }

    /** One try on one challenge: the server counts wrong codes, so the others are never tried by themselves. */
    private suspend fun verifyGoogle(form: AccountForm) {
        val challenge = form.challenges.getOrNull(form.challengeIndex) ?: return fail(AuthResult.Unexpected)
        when (val answer = answer { api.verifyGoogle(challenge.token, challenge.installationId, form.code) }) {
            is AuthResult.Ok -> accept(answer.value)
            else -> fail(answer)
        }
    }

    private suspend fun onSignIn(outcome: SignInOutcome, installationId: String) {
        val form = uiState.form ?: return
        when (outcome) {
            is SignInOutcome.Verified -> accept(outcome.session)
            is SignInOutcome.MailboxChallenge -> {
                val challenges = listOf(GoogleChallenge(outcome.challengeToken, installationId, clock.now())) +
                    form.challenges.filter { clock.now() - it.receivedAt < CODE_LIFETIME }
                // A repeated request may have sent nothing: then only an earlier code works, so that one stays usable.
                val info = if (form.page == AccountPage.CODE) AccountInfo.GOOGLE_CODE_REQUESTED else null
                replace(form.next(AccountPage.CODE).copy(isGoogleCode = true, challenges = challenges, info = info))
            }
            is SignInOutcome.DeletionPending -> replace(AccountForm(AccountPage.DELETION, purgeAt = outcome.purgeAt))
        }
    }

    /** Shows [form] from inside the request it follows from. */
    private fun replace(form: AccountForm) {
        uiState = uiState.copy(form = form.copy(focus = form.firstEmptyField()))
    }

    private enum class Acceptance { SIGNED_IN, REFUSED, UNSAVED }

    /** Takes a verified session. Storing it always finishes; what the pages show next only matters while they are open. */
    private suspend fun accept(verified: Session) {
        val acceptance = withContext(NonCancellable) {
            isCommitting = true
            try {
                commit(verified)
            } finally {
                isCommitting = false
            }
        }
        currentCoroutineContext().ensureActive()
        if (acceptance == Acceptance.SIGNED_IN) return
        val form = uiState.form ?: return
        // Asked again, the store knew the account, and that it is being deleted: only Sign out is left, on Profile.
        if (uiState.status is AccountStatus.Deleted) {
            uiState = uiState.copy(form = null)
            return
        }
        val back = if (acceptance == Acceptance.REFUSED && form.page == AccountPage.WELCOME) AccountPage.WELCOME else AccountPage.SIGN_IN
        replace(form.next(back))
    }

    private suspend fun commit(verified: Session): Acceptance {
        val binding = attempt { bindings.read() }
        // What failed at the start may be readable by now.
        if (isOwnerUnreadable) uiState = uiState.copy(status = findOwner(storedCredential(), binding))
        val owners = listOfNotNull(owner, binding?.accountId)
        val refusal = when {
            owners.any { it != verified.accountId } -> AccountNotice.REFUSED
            isOwnerUnreadable -> AccountNotice.ACCOUNT_UNREADABLE
            else -> null
        }
        if (refusal != null) {
            giveBack(verified)
            owner = owners.firstOrNull()
            val status = uiState.status.takeUnless { it == AccountStatus.NotSignedIn } ?: AccountStatus.Ended(binding?.email)
            uiState = uiState.copy(status = status, notice = refusal)
            return Acceptance.REFUSED
        }
        val stored = StoredSession(verified.token, verified.accountId, email = null)
        if (attempt { store.save(stored, owners.firstOrNull()) } == null) {
            giveBack(verified)
            uiState = uiState.copy(notice = AccountNotice.UNSAVED)
            return Acceptance.UNSAVED
        }
        session = stored
        waiting?.cancel()
        uiState = uiState.copy(status = AccountStatus.SignedIn(email = null), notice = null, form = null)
        announce(AccountMessage.Kind.SIGNED_IN)
        refresh()
        attempt { bindings.recordInstallation(store.installationId()) }
        return Acceptance.SIGNED_IN
    }

    /** Ends a session this device does not keep, without waiting for the answer. */
    private fun giveBack(verified: Session) {
        scope.launch { api.signOut(verified.token) }
    }

    /** Turns a refused request into what the open page says about it. */
    private fun fail(answer: AuthResult<*>) {
        val page = uiState.form?.page
        val alert = when (answer) {
            AuthResult.Offline -> AccountAlert.OFFLINE
            is AuthResult.Problem -> when (answer.problem) {
                AuthProblem.RATE_LIMITED -> AccountAlert.RATE_LIMITED
                AuthProblem.REGISTRATION_CLOSED -> AccountAlert.CLOSED
                AuthProblem.IDENTITY_CONFLICT -> AccountAlert.IDENTITY_CONFLICT
                AuthProblem.GOOGLE_UNAVAILABLE -> AccountAlert.GOOGLE_UNAVAILABLE
                AuthProblem.INVALID_CODE ->
                    if (page == AccountPage.CODE || page == AccountPage.NEW_PASSWORD) {
                        return failField(AccountField.CODE, AccountFieldError.CODE_WRONG)
                    } else {
                        AccountAlert.UNEXPECTED
                    }
                // Also an account whose deletion is final: it can no longer sign in.
                AuthProblem.INVALID_CREDENTIALS, AuthProblem.ACCOUNT_DELETED -> when (page) {
                    AccountPage.SIGN_IN -> return failField(AccountField.PASSWORD, AccountFieldError.CREDENTIALS_WRONG)
                    AccountPage.WELCOME, AccountPage.CODE -> AccountAlert.GOOGLE_UNCONFIRMED
                    else -> AccountAlert.UNEXPECTED
                }
                AuthProblem.INVALID -> when {
                    "email" in answer.fields && page != null && AccountField.EMAIL in fields(page) ->
                        return failField(AccountField.EMAIL, AccountFieldError.EMAIL_INVALID)
                    // A password shorter than any account's is refused as malformed, which here means wrong.
                    "password" in answer.fields && page == AccountPage.SIGN_IN ->
                        return failField(AccountField.PASSWORD, AccountFieldError.CREDENTIALS_WRONG)
                    else -> AccountAlert.UNEXPECTED
                }
                AuthProblem.SESSION_REVOKED, AuthProblem.SYNC_BUSY -> AccountAlert.UNEXPECTED
            }
            else -> AccountAlert.UNEXPECTED
        }
        edit { copy(progress = null, alert = alert) }
        val wait = (answer as? AuthResult.Problem)?.takeIf { it.problem == AuthProblem.RATE_LIMITED }?.retryAfterSeconds
        if (wait != null) waitFor(wait)
    }

    private fun failField(field: AccountField, error: AccountFieldError) = edit {
        val password = if (error == AccountFieldError.CREDENTIALS_WRONG) "" else password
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

    /** [block]'s result, or null if it failed. The error itself is dropped: it may quote a path or a value. */
    private suspend fun <T : Any> attempt(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        if (!currentCoroutineContext().isActive) throw e
        null
    } catch (_: Exception) {
        null
    }
}
