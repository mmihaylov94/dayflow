package app.dayflow.testing

import app.dayflow.account.Account
import app.dayflow.account.AccountBinding
import app.dayflow.account.AccountBindingStore
import app.dayflow.account.AuthApi
import app.dayflow.account.AuthResult
import app.dayflow.account.BindingState
import app.dayflow.account.CredentialStore
import app.dayflow.account.GoogleIdentityProvider
import app.dayflow.account.GoogleIdentityResult
import app.dayflow.account.Session
import app.dayflow.account.SignInOutcome
import app.dayflow.account.StoredCredential
import app.dayflow.account.StoredSession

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
    var nonces = 0
    var nonce: (() -> AuthResult<String>) = { AuthResult.Ok("nonce-${++nonces}") }
    var google: AuthResult<SignInOutcome> = AuthResult.Ok(SignInOutcome.Verified(session()))
    var verifyGoogle: AuthResult<Session> = AuthResult.Ok(session())

    /** The calls without the account checks and sign-outs that follow a sign-in. */
    val formCalls get() = calls.filterNot { it.startsWith("account") || it.startsWith("sign-out") }

    private suspend fun <T> answer(call: String, result: () -> T): T {
        calls += call
        beforeAnswer(call)
        return result()
    }

    override suspend fun register(email: String, password: String) = answer("register $email $password") { register }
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
    override suspend fun googleNonce() = answer("nonce") { nonce() }
    override suspend fun googleSignIn(idToken: String, nonce: String, installationId: String) =
        answer("google $idToken $nonce $installationId") { google }
    override suspend fun verifyGoogle(challengeToken: String, installationId: String, code: String) =
        answer("verify-google $challengeToken $installationId $code") { verifyGoogle }

    companion object {
        fun session(accountId: String = ACCOUNT_A, token: String = "token-a") = Session(token, accountId)
    }
}

/** A [CredentialStore] in memory. */
class FakeCredentialStore(var credential: StoredCredential = StoredCredential.None) : CredentialStore {
    var installation = INSTALLATION
    var failsToSave = false
    var failsToClear = false

    /** Runs inside [save] before anything is stored. */
    var beforeSave: suspend () -> Unit = {}

    val session: StoredSession? get() = (credential as? StoredCredential.Active)?.session

    override suspend fun installationId() = installation
    override suspend fun load() = credential

    override suspend fun save(session: StoredSession) {
        beforeSave()
        if (failsToSave) throw IllegalStateException("disk full")
        credential = StoredCredential.Active(session)
    }

    override suspend fun end(deleted: Boolean) {
        val account = session
        credential = StoredCredential.Ended(account?.accountId, account?.email, deleted)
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
    var result: ((nonce: String) -> GoogleIdentityResult) = { GoogleIdentityResult.Token("proof-for-$it") }

    override suspend fun idToken(nonce: String): GoogleIdentityResult {
        nonces += nonce
        return result(nonce)
    }
}
