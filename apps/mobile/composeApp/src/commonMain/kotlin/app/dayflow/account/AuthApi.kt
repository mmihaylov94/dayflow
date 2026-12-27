package app.dayflow.account

import kotlin.time.Instant

/**
 * The Dayflow account operations the app uses, as `packages/contracts/openapi/openapi.yaml` defines them. Every call
 * answers with an [AuthResult] and throws only on cancellation.
 */
interface AuthApi {
    /** Asks for a verification code. The answer never says whether one was sent. */
    suspend fun register(email: String, password: String): AuthResult<Unit>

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

/** The signed-in account. */
class Account(val accountId: String, val email: String)

/** What a sign-in answered. Only [Verified] is a session; the other two grant nothing. */
sealed interface SignInOutcome {
    class Verified(val session: Session) : SignInOutcome

    /** HTTP 202: the mailbox must be proven with a code before the account exists. */
    class MailboxChallenge(val challengeToken: String) : SignInOutcome

    /**
     * HTTP 202: the account is deleted on [purgeAt]. The answer's cancellation token is dropped at once, because this
     * version cannot cancel a deletion (V3-16).
     */
    class DeletionPending(val purgeAt: Instant) : SignInOutcome
}
