package app.dayflow.account

import kotlin.time.Instant

/**
 * The Dayflow account operations the app uses, as `packages/contracts/openapi/openapi.yaml` defines them. Every call
 * answers with an [AuthResult] and throws only on cancellation.
 */
interface AuthApi {
    /** Asks for a verification code for a new account called [name]. The answer never says whether one was sent. */
    suspend fun register(email: String, password: String, name: String): AuthResult<Unit>

    /** Activates a registration with its password and code; the answer is its first session. */
    suspend fun verifyEmail(email: String, password: String, code: String, installationId: String): AuthResult<Session>

    /** Asks for another code for a pending email registration (a password reset repeats [requestReset] instead). */
    suspend fun resendCode(email: String): AuthResult<Unit>

    /** [SignInOutcome.Verified] or [SignInOutcome.DeletionPending]. */
    suspend fun signIn(email: String, password: String, installationId: String): AuthResult<SignInOutcome>

    suspend fun requestReset(email: String): AuthResult<Unit>

    /** Sets a new password. It ends every session and starts none. */
    suspend fun confirmReset(email: String, code: String, newPassword: String): AuthResult<Unit>

    /** Ends the session of [token] on the server. */
    suspend fun signOut(token: String): AuthResult<Unit>

    suspend fun account(token: String): AuthResult<Account>

    /** A single-use nonce for one Google sign-in. */
    suspend fun googleNonce(): AuthResult<String>

    suspend fun googleSignIn(idToken: String, nonce: String, installationId: String): AuthResult<SignInOutcome>

    /** Completes a new Google registration; [installationId] is the one its challenge was requested with. */
    suspend fun verifyGoogle(challengeToken: String, installationId: String, code: String): AuthResult<Session>

    // The operations below act on the signed-in account. Each may also answer SESSION_REVOKED or ACCOUNT_DELETED, which
    // end the session of [token]; INVALID_CREDENTIALS from [linkGoogle], [changePassword] or [requestDeletion] only refuses
    // the proof.

    /** Gives the account its [name]. The server cleans it as [cleanName] does; the answer is the account with what it stored. */
    suspend fun updateAccount(token: String, name: String): AuthResult<Account>

    /** The installations signed in to the account, this one included. */
    suspend fun devices(token: String): AuthResult<List<SignedInDevice>>

    /**
     * Sets [newPassword] and ends every session of the account except the one of [token]. [AuthProblem.INVALID_CREDENTIALS]:
     * [currentPassword] is wrong, or the account has none.
     */
    suspend fun changePassword(token: String, currentPassword: String, newPassword: String): AuthResult<Unit>

    /** Ends every session of the account except the one of [token]. */
    suspend fun signOutOthers(token: String): AuthResult<Unit>

    /** A single-use nonce for one [purpose], bound to the session of [token]. */
    suspend fun googleNonce(token: String, purpose: GoogleNoncePurpose): AuthResult<String>

    /**
     * Links the Google account of [idToken], which must have the account's email, after proving [password]. [nonce] is one
     * for [GoogleNoncePurpose.LINK]. [AuthProblem.INVALID_CREDENTIALS]: the password or the Google proof was refused, and
     * the server does not say which. [AuthProblem.IDENTITY_CONFLICT]: another email, or either side is already linked.
     */
    suspend fun linkGoogle(token: String, idToken: String, nonce: String, password: String): AuthResult<Unit>

    /** Asks for a code for [DeletionProof.Code]. The answer never says whether one was sent. */
    suspend fun requestDeletionCode(token: String): AuthResult<Unit>

    /**
     * Schedules the account's deletion and ends every session, this one included. A wrong password or Google account is
     * [AuthProblem.INVALID_CREDENTIALS], a wrong code [AuthProblem.INVALID_CODE]; [AuthProblem.SYNC_BUSY] changed nothing.
     * After [AuthResult.Offline] the deletion may be scheduled all the same; the session then answers
     * [AuthProblem.ACCOUNT_DELETED].
     */
    suspend fun requestDeletion(token: String, proof: DeletionProof): AuthResult<Unit>

    /**
     * Cancels a scheduled deletion. It starts no session: the user signs in again.
     * [AuthProblem.INVALID_CREDENTIALS]: [cancellation] no longer works, and only another sign-in gives a new one.
     */
    suspend fun cancelDeletion(cancellation: DeletionCancellation): AuthResult<Unit>
}

/** The answer of one account operation. No text of an answer or an error is kept, so none can reach a log. */
sealed interface AuthResult<out T> {
    /** The documented success. Not a data class: [value] may hold a credential, which `toString` must not show. */
    class Ok<T>(val value: T) : AuthResult<T>

    /** A documented problem; [fields] are the invalid request fields the server named. */
    data class Problem(
        val problem: AuthProblem,
        val retryAfterSeconds: Long? = null,
        val fields: Set<String> = emptySet(),
    ) : AuthResult<Nothing>

    /** No answer: no connection, a refused connection or a timeout. */
    data object Offline : AuthResult<Nothing>

    /** An answer outside the contract, or a problem with no meaning here. */
    data object Unexpected : AuthResult<Nothing>
}

/** The problem codes the account pages tell apart. A code is stable; titles and status phrases are never compared. */
enum class AuthProblem(val code: String) {
    INVALID("invalid"),
    INVALID_CODE("invalid_code"),
    INVALID_CREDENTIALS("invalid_credentials"),
    REGISTRATION_CLOSED("registration_closed"),
    IDENTITY_CONFLICT("identity_conflict"),
    SESSION_REVOKED("session_revoked"),
    ACCOUNT_DELETED("account_deleted"),
    RATE_LIMITED("rate_limited"),
    GOOGLE_UNAVAILABLE("google_unavailable"),
    SYNC_BUSY("sync_busy"),
    ;

    companion object {
        fun of(code: String): AuthProblem? = entries.find { it.code == code }
    }
}

/** A verified session (HTTP 200 only). Not a data class, so `toString` never shows [token]. */
class Session(val token: String, val accountId: String)

/** The signed-in account. [name] is null while it has none, and from a server that knows no names. It never identifies anybody. */
class Account(val accountId: String, val email: String, val name: String? = null)

/** One installation with a live session. The contract gives no name, model or time for it. */
data class SignedInDevice(val installationId: String, val isCurrent: Boolean)

/** What a signed-in session asks a Google nonce for. A nonce works for its own purpose only. */
enum class GoogleNoncePurpose(val id: String) {
    LINK("link"),
    DELETION("deletion"),
}

/** Proves who asks for the deletion. None is a data class, so `toString` never shows a credential. */
sealed interface DeletionProof {
    class Password(val password: String) : DeletionProof

    /** The code [AuthApi.requestDeletionCode] asked for. */
    class Code(val code: String) : DeletionProof

    /** The Google account already linked, with a [nonce] for [GoogleNoncePurpose.DELETION]. */
    class Google(val idToken: String, val nonce: String) : DeletionProof
}

/**
 * The right to cancel one scheduled deletion, until [expiresAt] by the server's clock (five minutes at most). It is no
 * session. Keep it in memory only and never store it. Not a data class, so `toString` never shows [token].
 */
class DeletionCancellation(val token: String, val expiresAt: Instant)

/** What a sign-in answered. Only [Verified] is a session; the other two grant nothing. */
sealed interface SignInOutcome {
    class Verified(val session: Session) : SignInOutcome

    /** HTTP 202: the mailbox must be proven with a code before the account exists. */
    class MailboxChallenge(val challengeToken: String) : SignInOutcome

    /**
     * HTTP 202: the account is deleted on [purgeAt], unless [cancellation] is used before it expires. The server always
     * gives one; null means that there is none to use, so the user has to sign in again to cancel.
     */
    class DeletionPending(val purgeAt: Instant, val cancellation: DeletionCancellation? = null) : SignInOutcome
}
