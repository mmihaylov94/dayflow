package app.dayflow.account

import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.accept
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.readRawBytes
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.URLProtocol
import io.ktor.http.content.TextContent
import io.ktor.http.parseUrl
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.io.IOException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** The one host that may be reached without TLS: the development machine, as an Android emulator sees it. */
private const val EMULATOR_HOST = "10.0.2.2"

/**
 * Returns [baseUrl] without a trailing slash if the account client may use it: HTTPS, or plain HTTP to the emulator's
 * [EMULATOR_HOST] only. The message never repeats the value.
 */
internal fun requireAccountEndpoint(baseUrl: String): String {
    // Not Url(), whose exception repeats the text.
    val url = parseUrl(baseUrl)
    val allowed = url != null && (url.protocol == URLProtocol.HTTPS || (url.protocol == URLProtocol.HTTP && url.host == EMULATOR_HOST))
    require(allowed && url.host.isNotEmpty() && url.user == null && url.password == null) {
        "The account endpoint must use https, or http to $EMULATOR_HOST only, without credentials"
    }
    return baseUrl.trimEnd('/')
}

/**
 * [AuthApi] over HTTP on a platform [engine]. Nothing is logged and no redirect is followed, so a credential goes only
 * to [baseUrl]. Response members the app does not know are ignored; a missing member, a wrong type or a malformed
 * credential is [AuthResult.Unexpected].
 */
class KtorAuthApi(engine: HttpClientEngine, baseUrl: String) : AuthApi {
    private val base = requireAccountEndpoint(baseUrl)

    /** Unknown members are tolerated here only; backup decoding stays strict. */
    private val json = Json { ignoreUnknownKeys = true }

    private val client = HttpClient(engine) {
        expectSuccess = false
        followRedirects = false
        install(HttpTimeout) {
            connectTimeoutMillis = 10_000
            socketTimeoutMillis = 20_000
            requestTimeoutMillis = 30_000
        }
    }

    override suspend fun register(email: String, password: String, name: String) =
        post("/v1/auth/register", json.encodeToString(RegisterDto(email, password, name)), ::accepted)

    override suspend fun verifyEmail(email: String, password: String, code: String, installationId: String) =
        post("/v1/auth/verify-email", json.encodeToString(VerifyEmailDto(email, password, code, installationId)), ::session)

    override suspend fun resendCode(email: String) =
        post("/v1/auth/codes/resend", json.encodeToString(EmailDto(email)), ::accepted)

    override suspend fun signIn(email: String, password: String, installationId: String) =
        post("/v1/auth/sign-in", json.encodeToString(SignInDto(email, password, installationId))) { status, body ->
            // The contract's only 202 here is deletion recovery.
            signInOutcome(status, body).takeUnless { it is SignInOutcome.MailboxChallenge }
        }

    override suspend fun requestReset(email: String) =
        post("/v1/auth/password-reset/request", json.encodeToString(EmailDto(email)), ::accepted)

    override suspend fun confirmReset(email: String, code: String, newPassword: String) =
        post("/v1/auth/password-reset/confirm", json.encodeToString(ConfirmResetDto(email, code, newPassword)), ::noContent)

    override suspend fun signOut(token: String) =
        call(HttpMethod.Post, "/v1/auth/sign-out", body = null, bearer = token, ::noContent)

    override suspend fun account(token: String) =
        call(HttpMethod.Get, "/v1/auth/account", body = null, bearer = token, ::account)

    override suspend fun updateAccount(token: String, name: String) =
        call(HttpMethod.Patch, "/v1/account", json.encodeToString(UpdateAccountDto(name)), bearer = token, ::account)

    override suspend fun googleNonce() =
        post("/v1/auth/google/nonce", json.encodeToString(NonceRequestDto("sign_in")), ::nonce)

    override suspend fun googleSignIn(idToken: String, nonce: String, installationId: String) =
        post("/v1/auth/google", json.encodeToString(GoogleSignInDto(idToken, nonce, installationId)), ::signInOutcome)

    override suspend fun verifyGoogle(challengeToken: String, installationId: String, code: String) =
        post("/v1/auth/google/verify", json.encodeToString(VerifyGoogleDto(challengeToken, installationId, code)), ::session)

    override suspend fun devices(token: String) =
        call(HttpMethod.Get, "/v1/auth/devices", body = null, bearer = token) { status, body ->
            if (status != 200) return@call null
            json.decodeFromString<DevicesDto>(body).devices.takeIf { devices -> devices.all { UUID.matches(it.installationId) } }
                ?.map { SignedInDevice(it.installationId.lowercase(), it.current) }
        }

    override suspend fun changePassword(token: String, currentPassword: String, newPassword: String) = call(
        HttpMethod.Post, "/v1/auth/password/change", json.encodeToString(ChangePasswordDto(currentPassword, newPassword)),
        bearer = token, ::noContent,
    )

    override suspend fun signOutOthers(token: String) =
        call(HttpMethod.Post, "/v1/auth/sign-out-others", body = null, bearer = token, ::noContent)

    override suspend fun googleNonce(token: String, purpose: GoogleNoncePurpose) =
        call(HttpMethod.Post, "/v1/auth/google/nonce", json.encodeToString(NonceRequestDto(purpose.id)), bearer = token, ::nonce)

    override suspend fun linkGoogle(token: String, idToken: String, nonce: String, password: String) =
        call(
            HttpMethod.Post, "/v1/account/identities/google", json.encodeToString(GoogleLinkDto(idToken, nonce, password)),
            bearer = token, ::noContent,
        )

    override suspend fun requestDeletionCode(token: String) =
        call(HttpMethod.Post, "/v1/account/deletion/code", body = null, bearer = token, ::accepted)

    override suspend fun requestDeletion(token: String, proof: DeletionProof): AuthResult<Unit> {
        val dto = when (proof) {
            is DeletionProof.Password -> DeletionProofDto(password = proof.password)
            is DeletionProof.Code -> DeletionProofDto(code = proof.code)
            is DeletionProof.Google -> DeletionProofDto(idToken = proof.idToken, nonce = proof.nonce)
        }
        return call(HttpMethod.Post, "/v1/account/deletion", json.encodeToString(dto), bearer = token, ::accepted)
    }

    override suspend fun cancelDeletion(cancellation: DeletionCancellation) =
        call(HttpMethod.Delete, "/v1/account/deletion", body = null, bearer = cancellation.token, ::noContent)

    private fun accepted(status: Int, body: String): Unit? = if (status == 202) Unit else null

    private fun noContent(status: Int, body: String): Unit? = if (status == 204) Unit else null

    private fun account(status: Int, body: String): Account? =
        if (status != 200) null
        else json.decodeFromString<AccountDto>(body).takeIf { UUID.matches(it.accountId) && it.email.isNotEmpty() }
            ?.let { Account(it.accountId.lowercase(), it.email, it.displayName?.ifEmpty { null }) }

    private fun nonce(status: Int, body: String): String? =
        if (status != 200) null else json.decodeFromString<GoogleNonceDto>(body).nonce.takeIf(CREDENTIAL::matches)

    /** A session comes with HTTP 200 only, whatever another status carries. */
    private fun session(status: Int, body: String): Session? {
        if (status != 200) return null
        val dto = json.decodeFromString<SessionDto>(body)
        return if (CREDENTIAL.matches(dto.token) && UUID.matches(dto.accountId)) Session(dto.token, dto.accountId.lowercase()) else null
    }

    /**
     * 200 is a session. The two meanings of 202 are told apart by their body: a `challengeToken` asks for a mailbox
     * code, a `cancellationToken` belongs to an account being deleted. Neither or both is not an answer.
     */
    private fun signInOutcome(status: Int, body: String): SignInOutcome? {
        if (status == 200) return session(status, body)?.let(SignInOutcome::Verified)
        if (status != 202) return null
        val members = json.parseToJsonElement(body) as? JsonObject ?: return null
        val challenge = "challengeToken" in members
        if (challenge == ("cancellationToken" in members)) return null
        if (challenge) {
            val dto = json.decodeFromString<MailboxVerificationDto>(body)
            return dto.challengeToken.takeIf { dto.status == MAILBOX_STATUS && CREDENTIAL.matches(it) }
                ?.let(SignInOutcome::MailboxChallenge)
        }
        val dto = json.decodeFromString<RecoveryDto>(body)
        val purgeAt = Instant.parseOrNull(dto.purgeAt)
        val expiresAt = Instant.parseOrNull(dto.expiresAt)
        if (!CREDENTIAL.matches(dto.cancellationToken) || purgeAt == null || expiresAt == null) return null
        return SignInOutcome.DeletionPending(purgeAt, DeletionCancellation(dto.cancellationToken, expiresAt))
    }

    private suspend fun <T : Any> post(path: String, body: String, read: (Int, String) -> T?): AuthResult<T> =
        call(HttpMethod.Post, path, body, bearer = null, read)

    /** One request. [read] gets a 2xx status and body and returns null, or throws, for anything not in the contract. */
    private suspend fun <T : Any> call(
        method: HttpMethod,
        path: String,
        body: String?,
        bearer: String?,
        read: (Int, String) -> T?,
    ): AuthResult<T> = try {
        val response = client.request(base + path) {
            this.method = method
            accept(ContentType.Application.Json)
            accept(ContentType.Application.ProblemJson)
            if (bearer != null) bearerAuth(bearer)
            if (body != null) setBody(TextContent(body, ContentType.Application.Json))
        }
        val text = response.readRawBytes().decodeToString()
        val status = response.status.value
        if (status in 200..299) {
            read(status, text)?.let { AuthResult.Ok(it) } ?: AuthResult.Unexpected
        } else {
            problem(text, response.headers[HttpHeaders.RetryAfter])
        }
    } catch (_: CancellationException) {
        // The caller's own cancellation ends it here; one that only ended the request inside the client is no answer.
        currentCoroutineContext().ensureActive()
        AuthResult.Offline
    } catch (_: IOException) {
        AuthResult.Offline
    } catch (_: Exception) {
        AuthResult.Unexpected
    }

    private fun problem(body: String, retryAfter: String?): AuthResult<Nothing> {
        val dto = json.decodeFromString<ProblemDto>(body)
        val problem = AuthProblem.of(dto.code) ?: return AuthResult.Unexpected
        return AuthResult.Problem(problem, retryAfter?.trim()?.toLongOrNull()?.takeIf { it > 0 }, dto.errors.map { it.field }.toSet())
    }

    private companion object {
        const val MAILBOX_STATUS = "mailbox_verification_required"

        /** A 256-bit value in base64url without padding: every token, nonce and challenge of the contract. */
        val CREDENTIAL = Regex("[A-Za-z0-9_-]{43}")
        val UUID = Regex("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")
    }
}
