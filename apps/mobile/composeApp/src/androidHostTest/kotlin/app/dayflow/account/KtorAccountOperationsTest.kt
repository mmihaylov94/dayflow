package app.dayflow.account

import app.dayflow.contract.ContractFiles
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.time.Instant
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

private const val PASSWORD = "example phrase only"
private const val NEW_PASSWORD = "new example phrase"
private const val ID_TOKEN = "synthetic.google.example"

/** The operations of a signed-in account in [KtorAuthApi], against the shared examples and on Ktor's MockEngine. */
class KtorAccountOperationsTest {
    private val requests = mutableListOf<HttpRequestData>()
    private val token = member("Session", "token")
    private val nonce = member("GoogleNonce", "nonce")
    private val cancellation = DeletionCancellation(member("Recovery", "cancellationToken"), Instant.parse(member("Recovery", "expiresAt")))

    /** One operation with the success status and the problem codes that the contract lists for it. */
    private class Operation(
        val name: String,
        val success: Int,
        val problems: Set<AuthProblem>,
        val successBody: String = "",
        val run: suspend KtorAuthApi.() -> AuthResult<*>,
    )

    private val session = setOf(AuthProblem.SESSION_REVOKED, AuthProblem.ACCOUNT_DELETED, AuthProblem.RATE_LIMITED)
    private val proof = session + setOf(AuthProblem.INVALID, AuthProblem.INVALID_CREDENTIALS, AuthProblem.GOOGLE_UNAVAILABLE)

    private val operations = listOf(
        Operation("devices", 200, session, example("Devices")) { devices(token) },
        Operation("signOutOthers", 204, session) { signOutOthers(token) },
        Operation("link nonce", 200, session + AuthProblem.INVALID + AuthProblem.GOOGLE_UNAVAILABLE, example("GoogleNonce")) {
            googleNonce(token, GoogleNoncePurpose.LINK)
        },
        Operation("linkGoogle", 204, proof + AuthProblem.IDENTITY_CONFLICT) { linkGoogle(token, ID_TOKEN, nonce, PASSWORD) },
        Operation("changePassword", 204, session + AuthProblem.INVALID + AuthProblem.INVALID_CREDENTIALS) {
            changePassword(token, PASSWORD, NEW_PASSWORD)
        },
        Operation("deletionCode", 202, session) { requestDeletionCode(token) },
        Operation("requestDeletion", 202, proof + AuthProblem.INVALID_CODE + AuthProblem.SYNC_BUSY) {
            requestDeletion(token, DeletionProof.Password(PASSWORD))
        },
        Operation(
            "cancelDeletion", 204,
            setOf(AuthProblem.ACCOUNT_DELETED, AuthProblem.SESSION_REVOKED, AuthProblem.INVALID_CREDENTIALS, AuthProblem.RATE_LIMITED, AuthProblem.SYNC_BUSY),
        ) { cancelDeletion(cancellation) },
    )

    private fun example(name: String) = ContractFiles.example("auth/$name.json")
    private fun member(name: String, key: String) = Json.parseToJsonElement(example(name)).jsonObject.getValue(key).jsonPrimitive.content
    private fun with(json: String, vararg members: Pair<String, JsonElement>) =
        JsonObject(Json.parseToJsonElement(json).jsonObject + members).toString()

    private fun problem(code: String) = with(ContractFiles.example("problems/internal-error.json"), "code" to JsonPrimitive(code))

    private fun <T> call(status: Int, body: String = "", retryAfter: String? = null, block: suspend KtorAuthApi.() -> AuthResult<T>): AuthResult<T> {
        val engine = MockEngine { request ->
            requests += request
            respond(body, HttpStatusCode.fromValue(status), if (retryAfter == null) headersOf() else headersOf(HttpHeaders.RetryAfter, retryAfter))
        }
        return runBlocking { KtorAuthApi(engine, "https://api.example.invalid").block() }
    }

    private fun <T> AuthResult<T>.value(): T = assertIs<AuthResult.Ok<T>>(this).value

    /** The last request: its route, its bearer and its exact JSON body, or none. */
    private fun assertSent(method: HttpMethod, path: String, bearer: String, body: String?) {
        val request = requests.last()
        assertEquals(method, request.method)
        assertEquals("https://api.example.invalid$path", request.url.toString())
        assertEquals("Bearer $bearer", request.headers[HttpHeaders.Authorization])
        val text = request.body as? TextContent
        assertEquals(body?.let(Json::parseToJsonElement), text?.let { Json.parseToJsonElement(it.text) })
        if (text != null) assertEquals("application/json", text.contentType.toString())
    }

    @Test
    fun requestsMatchTheContract() {
        call(200, example("Devices")) { devices(token) }.value()
        assertSent(HttpMethod.Get, "/v1/auth/devices", token, null)
        call(204) { signOutOthers(token) }.value()
        assertSent(HttpMethod.Post, "/v1/auth/sign-out-others", token, null)
        for (purpose in GoogleNoncePurpose.entries) {
            assertEquals(nonce, call(200, example("GoogleNonce")) { googleNonce(token, purpose) }.value())
            assertSent(HttpMethod.Post, "/v1/auth/google/nonce", token, """{"purpose":"${purpose.name.lowercase()}"}""")
        }
        call(204) { linkGoogle(token, ID_TOKEN, nonce, PASSWORD) }.value()
        assertSent(HttpMethod.Post, "/v1/account/identities/google", token, example("GoogleLink"))
        call(204) { changePassword(token, PASSWORD, NEW_PASSWORD) }.value()
        assertSent(HttpMethod.Post, "/v1/auth/password/change", token, example("ChangePassword"))
        call(202) { requestDeletionCode(token) }.value()
        assertSent(HttpMethod.Post, "/v1/account/deletion/code", token, null)
    }

    @Test
    fun aDeletionSendsExactlyOneProof() {
        call(202) { requestDeletion(token, DeletionProof.Password(PASSWORD)) }.value()
        assertSent(HttpMethod.Post, "/v1/account/deletion", token, example("DeletionProof"))
        call(202) { requestDeletion(token, DeletionProof.Code("012345")) }.value()
        assertSent(HttpMethod.Post, "/v1/account/deletion", token, """{"code":"012345"}""")
        call(202) { requestDeletion(token, DeletionProof.Google(ID_TOKEN, nonce)) }.value()
        assertSent(HttpMethod.Post, "/v1/account/deletion", token, """{"idToken":"$ID_TOKEN","nonce":"$nonce"}""")
    }

    @Test
    fun aPendingDeletionIsCancelledWithTheTokenOfItsSignIn() {
        val signIns = listOf<suspend KtorAuthApi.() -> AuthResult<SignInOutcome>>({ signIn("a", "b", "c") }, { googleSignIn("a", "b", "c") })
        for (signIn in signIns) {
            val pending = assertIs<SignInOutcome.DeletionPending>(call(202, example("Recovery"), block = signIn).value())
            assertEquals(Instant.parse(member("Recovery", "purgeAt")), pending.purgeAt)
            val given = assertNotNull(pending.cancellation)
            assertEquals(cancellation.expiresAt, given.expiresAt)
            call(204) { cancelDeletion(given) }.value()
            assertSent(HttpMethod.Delete, "/v1/account/deletion", member("Recovery", "cancellationToken"), null)
        }
        for (broken in listOf("cancellationToken" to "short", "expiresAt" to "soon", "purgeAt" to "soon")) {
            val body = with(example("Recovery"), broken.first to JsonPrimitive(broken.second))
            assertSame(AuthResult.Unexpected, call(202, body) { signIn("a", "b", "c") }, broken.first)
        }
    }

    @Test
    fun devicesTellThisOneFromTheOthers() {
        val other = "0D2F3C55-8C3E-4A51-9A5D-1D1F0F3F8B11"
        val current = "31cdcd83-af57-4029-b4ac-1dad0982bbda"
        assertEquals(listOf(SignedInDevice(current, isCurrent = true)), call(200, example("Devices")) { devices(token) }.value())
        val two = """{"devices":[{"installationId":"$other","current":false,"later":1},{"installationId":"$current","current":true}],"later":1}"""
        assertEquals(
            listOf(SignedInDevice(other.lowercase(), isCurrent = false), SignedInDevice(current, isCurrent = true)),
            call(200, two) { devices(token) }.value(),
        )
        val wrong = listOf(
            """{"devices":[{"installationId":"me","current":true}]}""", """{"devices":[{"installationId":"$current"}]}""",
            """{"devices":[{"installationId":"$current","current":1}]}""", """{"devices":null}""", "{}", "[]", "",
        )
        for (body in wrong) assertSame(AuthResult.Unexpected, call(200, body) { devices(token) }, body)
    }

    @Test
    fun everyListedProblemIsTyped() {
        for (operation in operations) {
            for (problem in operation.problems) {
                val answer = call(400, problem(problem.code)) { operation.run(this) }
                assertEquals<Any>(AuthResult.Problem(problem), answer, "${operation.name} ${problem.code}")
            }
            // The app never sends these, and the user can do nothing about them.
            for (code in listOf("payload_too_large", "unsupported_media_type", "internal", "new_code")) {
                assertSame<Any>(AuthResult.Unexpected, call(400, problem(code)) { operation.run(this) }, "${operation.name} $code")
            }
        }
        val busy = AuthResult.Problem(AuthProblem.SYNC_BUSY, retryAfterSeconds = 5)
        assertEquals<Any>(busy, call(503, problem("sync_busy"), "5") { requestDeletion(token, DeletionProof.Code("012345")) })
        assertEquals<Any>(busy, call(503, problem("sync_busy"), "5") { cancelDeletion(cancellation) })
    }

    @Test
    fun onlyTheDocumentedStatusIsASuccess() {
        for (operation in operations) {
            for (status in listOf(200, 201, 202, 204)) {
                val answer = call(status, operation.successBody) { operation.run(this) }
                if (status == operation.success) assertIs<AuthResult.Ok<*>>(answer, operation.name)
                else assertSame<Any>(AuthResult.Unexpected, answer, "${operation.name} $status")
            }
        }
    }

    @Test
    fun noAnswerIsOffline() {
        for (operation in operations) {
            val api = KtorAuthApi(MockEngine { throw IOException("refused") }, "https://api.example.invalid")
            assertSame<Any>(AuthResult.Offline, runBlocking { operation.run(api) }, operation.name)
        }
    }

    @Test
    fun noTextShowsACredential() {
        val pending = SignInOutcome.DeletionPending(Instant.parse(member("Recovery", "purgeAt")), cancellation)
        val code = "012345"
        val shown = listOf(
            cancellation, pending, AuthResult.Ok(pending), DeletionProof.Password(PASSWORD), DeletionProof.Code(code),
            DeletionProof.Google(ID_TOKEN, nonce), DeletionProofDto(PASSWORD, code, ID_TOKEN, nonce), GoogleLinkDto(ID_TOKEN, nonce, PASSWORD), ChangePasswordDto(PASSWORD, NEW_PASSWORD),
            // An answer that breaks the contract and repeats the credential.
            call(202, with(example("Recovery"), "purgeAt" to JsonPrimitive(cancellation.token))) { signIn("a", "b", "c") },
            call(401, with(problem("invalid_credentials"), "detail" to JsonPrimitive(cancellation.token))) { cancelDeletion(cancellation) },
        ).map { it.toString() }
        for (text in shown) for (secret in listOf(cancellation.token, PASSWORD, NEW_PASSWORD, ID_TOKEN, nonce)) assertFalse(secret in text, text)
        // Six digits could be part of an object's hash, so the code is looked for only as a named value.
        for (text in shown) assertFalse("code=$code" in text, text)
    }
}
