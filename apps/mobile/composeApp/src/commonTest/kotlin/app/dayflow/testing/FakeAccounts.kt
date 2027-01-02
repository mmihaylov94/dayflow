package app.dayflow.testing

import app.dayflow.account.Account
import app.dayflow.account.AccountBinding
import app.dayflow.account.AccountBindingStore
import app.dayflow.account.AccountSync
import app.dayflow.account.AccountSyncState
import app.dayflow.account.AccountWipe
import app.dayflow.account.AuthApi
import app.dayflow.account.AuthResult
import app.dayflow.account.BindingState
import app.dayflow.account.CredentialStore
import app.dayflow.account.DeletionCancellation
import app.dayflow.account.DeletionProof
import app.dayflow.account.GoogleIdentityProvider
import app.dayflow.account.GoogleIdentityResult
import app.dayflow.account.GoogleNoncePurpose
import app.dayflow.account.LeaveOutcome
import app.dayflow.account.PendingWipe
import app.dayflow.account.PlannerAccess
import app.dayflow.account.Session
import app.dayflow.account.SetupExit
import app.dayflow.account.SignInMethod
import app.dayflow.account.SignInMethodStore
import app.dayflow.account.SignInOutcome
import app.dayflow.account.SignedInDevice
import app.dayflow.account.StoredCredential
import app.dayflow.account.StoredSession
import app.dayflow.account.UnfinishedWork
import app.dayflow.account.WaitingChanges
import app.dayflow.sync.SyncTrigger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull

const val ACCOUNT_A = "cccbf39a-ac3b-4db8-a87e-2bcf80a494f2"
const val ACCOUNT_B = "0d2f3c55-8c3e-4a51-9a5d-1d1f0f3f8b11"
const val INSTALLATION = "31cdcd83-af57-4029-b4ac-1dad0982bbda"

/** An [AuthApi] whose answers a test sets. [calls] holds every request in order, with its values, for assertions. */
class FakeAuthApi : AuthApi {
    val calls = mutableListOf<String>()

    /** Runs inside every request before it is answered, to hold it back or to ignore a cancellation. */
    var beforeAnswer: suspend (call: String) -> Unit = {}

    var register: AuthResult<Unit> = AuthResult.Ok(Unit)
    var verifyEmail: AuthResult<Session> = AuthResult.Ok(session())
    var resend: AuthResult<Unit> = AuthResult.Ok(Unit)
    var signIn: AuthResult<SignInOutcome> = AuthResult.Ok(SignInOutcome.Verified(session()))
    var requestReset: AuthResult<Unit> = AuthResult.Ok(Unit)
    var confirmReset: AuthResult<Unit> = AuthResult.Ok(Unit)
    var signOut: AuthResult<Unit> = AuthResult.Ok(Unit)
    var account: AuthResult<Account> = AuthResult.Ok(Account(ACCOUNT_A, "sam@example.invalid"))
    /** Null: the account as it is, with the name that was sent. */
    var updateAccount: AuthResult<Account>? = null
    var nonces = 0
    var nonce: (() -> AuthResult<String>) = { AuthResult.Ok("nonce-${++nonces}") }
    var google: AuthResult<SignInOutcome> = AuthResult.Ok(SignInOutcome.Verified(session()))
    var verifyGoogle: AuthResult<Session> = AuthResult.Ok(session())
    var devices: AuthResult<List<SignedInDevice>> = AuthResult.Ok(listOf(SignedInDevice(INSTALLATION, isCurrent = true)))
    var signOutOthers: AuthResult<Unit> = AuthResult.Ok(Unit)
    var linkGoogle: AuthResult<Unit> = AuthResult.Ok(Unit)
    var changePassword: AuthResult<Unit> = AuthResult.Ok(Unit)
    var deletionCode: AuthResult<Unit> = AuthResult.Ok(Unit)
    var requestDeletion: AuthResult<Unit> = AuthResult.Ok(Unit)
    var cancelDeletion: AuthResult<Unit> = AuthResult.Ok(Unit)

    /** The calls without the account checks and sign-outs that follow a sign-in. */
    val formCalls get() = calls.filterNot { it.startsWith("account") || it.startsWith("sign-out") }

    private suspend fun <T> answer(call: String, result: () -> T): T {
        calls += call
        beforeAnswer(call)
        return result()
    }

    override suspend fun register(email: String, password: String, name: String) = answer("register $email $password $name") { register }
    override suspend fun verifyEmail(email: String, password: String, code: String, installationId: String) =
        answer("verify-email $email $password $code $installationId") { verifyEmail }
    override suspend fun resendCode(email: String) = answer("resend $email") { resend }
    override suspend fun signIn(email: String, password: String, installationId: String) =
        answer("sign-in $email $password $installationId") { signIn }
    override suspend fun requestReset(email: String) = answer("reset-request $email") { requestReset }
    override suspend fun confirmReset(email: String, code: String, newPassword: String) =
        answer("reset-confirm $email $code $newPassword") { confirmReset }
    override suspend fun signOut(token: String) = answer("sign-out $token") { signOut }
    override suspend fun account(token: String) = answer("account $token") { account }
    override suspend fun updateAccount(token: String, name: String) = answer("update-account $token $name") {
        updateAccount ?: (account as? AuthResult.Ok)?.value?.let { AuthResult.Ok(Account(it.accountId, it.email, name)) } ?: account
    }
    override suspend fun googleNonce() = answer("nonce") { nonce() }
    override suspend fun googleSignIn(idToken: String, nonce: String, installationId: String) =
        answer("google $idToken $nonce $installationId") { google }
    override suspend fun verifyGoogle(challengeToken: String, installationId: String, code: String) =
        answer("verify-google $challengeToken $installationId $code") { verifyGoogle }
    override suspend fun devices(token: String) = answer("devices $token") { devices }
    override suspend fun signOutOthers(token: String) = answer("others-sign-out $token") { signOutOthers }
    override suspend fun googleNonce(token: String, purpose: GoogleNoncePurpose) = answer("nonce ${purpose.id} $token") { nonce() }
    override suspend fun linkGoogle(token: String, idToken: String, nonce: String, password: String) =
        answer("link-google $token $idToken $nonce $password") { linkGoogle }
    override suspend fun changePassword(token: String, currentPassword: String, newPassword: String) =
        answer("change-password $token $currentPassword $newPassword") { changePassword }
    override suspend fun requestDeletionCode(token: String) = answer("deletion-code $token") { deletionCode }
    override suspend fun requestDeletion(token: String, proof: DeletionProof) = answer(
        "deletion $token " + when (proof) {
            is DeletionProof.Password -> "password ${proof.password}"
            is DeletionProof.Code -> "code ${proof.code}"
            is DeletionProof.Google -> "google ${proof.idToken} ${proof.nonce}"
        },
    ) { requestDeletion }
    override suspend fun cancelDeletion(cancellation: DeletionCancellation) =
        answer("cancel-deletion ${cancellation.token}") { cancelDeletion }

    companion object {
        fun session(accountId: String = ACCOUNT_A, token: String = "token-a") = Session(token, accountId)
    }
}

/** A [CredentialStore] in memory. */
class FakeCredentialStore(var credential: StoredCredential = StoredCredential.None) : CredentialStore {
    var installation = INSTALLATION
    var failsToSave = false
    var failsToClear = false

    /** What a look finds while the disk or Keystore fails for now; null: [credential]. */
    var unreadable: StoredCredential.Unreadable? = null
    var beforeLoad: suspend () -> Unit = {}

    /** Runs inside [save] before anything is stored. */
    var beforeSave: suspend () -> Unit = {}

    val session: StoredSession? get() = (credential as? StoredCredential.Active)?.session

    override suspend fun installationId() = installation
    override suspend fun load(): StoredCredential {
        beforeLoad()
        return unreadable ?: credential
    }

    override suspend fun save(session: StoredSession) {
        beforeSave()
        if (failsToSave) throw IllegalStateException("disk full")
        credential = StoredCredential.Active(session)
    }

    override suspend fun end(deleted: Boolean) {
        val account = session
        val ended = credential as? StoredCredential.Ended
        credential = StoredCredential.Ended(account?.accountId ?: ended?.accountId, account?.email ?: ended?.email, deleted)
    }

    override suspend fun clear() {
        if (failsToClear) throw IllegalStateException("read-only")
        credential = StoredCredential.None
    }
}

class FakeAccountBindings(
    var binding: AccountBinding = AccountBinding(BindingState.NONE, accountId = null, email = null, installationId = null),
) : AccountBindingStore {
    override suspend fun read() = binding
    override suspend fun recordInstallation(installationId: String) {
        binding = AccountBinding(binding.state, binding.accountId, binding.email, installationId)
    }
}

/** A [GoogleIdentityProvider] that answers with a new proof per request, named after its nonce. */
class FakeGoogle(override var isConfigured: Boolean = true) : GoogleIdentityProvider {
    val nonces = mutableListOf<String>()
    /** How often the system was told to forget which account was chosen. */
    var forgets = 0
    var result: ((nonce: String) -> GoogleIdentityResult) = { GoogleIdentityResult.Token("proof-for-$it") }

    override suspend fun idToken(nonce: String): GoogleIdentityResult {
        nonces += nonce
        return result(nonce)
    }

    override suspend fun forgetChoice() {
        forgets++
    }
}

/** An [AccountSync] whose state a test sets. [calls] holds what was asked of it, in order. */
class FakeAccountSync(var needsData: Boolean = false) : AccountSync {
    val states = MutableStateFlow<AccountSyncState?>(null)
    val calls = mutableListOf<String>()
    var waiting = WaitingChanges()
    var failsToLeave = false

    var failsToSettle = false

    /** What a run says of itself: false when it ended without a result and without a reason. */
    var hasResult = true

    /** Runs inside every run, to hold it back or to change what the server or the device has. */
    var onRun: suspend (SyncTrigger) -> Unit = {}

    /** While a removal goes on, nothing can start a run. */
    var isStopped = false
        private set

    override val state = states.filterNotNull()

    /** What the last [settle] was told that the user has agreed to. */
    var agreedAccount: String? = null
        private set

    override suspend fun settle(agreedAccount: String?): Boolean {
        calls += "settle"
        this.agreedAccount = agreedAccount
        if (failsToSettle) throw IllegalStateException("storage")
        return needsData
    }

    override suspend fun run(trigger: SyncTrigger): Boolean {
        calls += "run $trigger"
        if (!isStopped) onRun(trigger)
        return hasResult
    }

    override suspend fun leave(mayLeave: suspend () -> Boolean, forget: suspend () -> Unit): LeaveOutcome {
        calls += "leave"
        if (failsToLeave) throw IllegalStateException("storage")
        if (!mayLeave()) return LeaveOutcome.BOUND
        forget()
        return LeaveOutcome.LEFT
    }

    override suspend fun waiting() = waiting

    /** What has to end before a logout, and how the end of a restore goes. */
    var work: UnfinishedWork? = null
    var onEndRestore: suspend () -> Unit = {}
    var restoreEnds = 0
        private set

    override suspend fun unfinished() = work

    var onEndSetup: suspend () -> SetupExit = { SetupExit.NONE }

    override suspend fun endSetup() = onEndSetup()

    override suspend fun endRestore(): Boolean {
        restoreEnds++
        onEndRestore()
        return work == null
    }

    override suspend fun removeForeignData(clear: suspend () -> Boolean): Boolean {
        calls += "remove foreign data"
        return clear()
    }

    override suspend fun remove(block: suspend () -> Boolean): Boolean {
        calls += "stop"
        if (failsToLeave) throw IllegalStateException("storage")
        isStopped = true
        try {
            return block()
        } finally {
            isStopped = false
        }
    }
}

/** An [AccountWipe] that empties the other fakes. [isMarked], [hasBegun] and [agreed] outlive a process, as the real marker does. */
class FakeAccountWipe(private val store: FakeCredentialStore, private val bindings: FakeAccountBindings, private val sync: FakeAccountSync) : AccountWipe {
    var isMarked = false
    var hasBegun = false
    var agreed: WaitingChanges? = null

    /** How often the removal finished. */
    var wipes = 0

    /** Runs before the marker is written. */
    var beforeMarker: suspend () -> Unit = {}

    /** Runs before the look at what waits, which decides whether the data goes. */
    var beforeData: suspend () -> Unit = {}

    /** How often the data went after such a look. */
    var clears = 0

    /** Runs with the marker written, before the rest is removed. */
    var afterMarker: suspend () -> Unit = {}

    /** Runs before the marker is taken back. */
    var beforeCancel: suspend () -> Unit = {}

    override suspend fun pending() = if (isMarked) PendingWipe(hasBegun, agreed) else null

    override suspend fun begin(agreed: WaitingChanges) {
        if (isMarked) return
        beforeMarker()
        isMarked = true
        this.agreed = agreed
    }

    override suspend fun cancel() {
        beforeCancel()
        isMarked = false
        agreed = null
    }

    override suspend fun clear(agreed: WaitingChanges): Boolean {
        beforeData()
        if (!sync.waiting.isWithin(agreed)) return false
        removeData()
        clears++
        hasBegun = true
        return true
    }

    /** How often another account's data went. */
    var foreignClears = 0

    override suspend fun clearForeign(): Boolean {
        beforeData()
        removeData()
        foreignClears++
        return true
    }

    private fun removeData() {
        bindings.binding = AccountBinding(BindingState.NONE, accountId = null, email = null, installationId = null)
        sync.waiting = WaitingChanges()
        sync.states.value = AccountSyncState(accountId = null, access = PlannerAccess.UNKNOWN, isBound = false)
    }

    override suspend fun wipe() {
        isMarked = true
        hasBegun = true
        afterMarker()
        removeData()
        store.credential = StoredCredential.None
        isMarked = false
        hasBegun = false
        agreed = null
        wipes++
    }
}

class FakeSignInMethods(var method: SignInMethod? = null) : SignInMethodStore {
    override suspend fun load() = method
    override suspend fun save(method: SignInMethod?) {
        this.method = method
    }
}
