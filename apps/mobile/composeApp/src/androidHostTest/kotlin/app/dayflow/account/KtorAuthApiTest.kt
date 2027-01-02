package app.dayflow.account

import app.dayflow.contract.ContractFiles
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** [KtorAuthApi] against the shared examples in `packages/contracts/examples`, on Ktor's MockEngine. */
class KtorAuthApiTest {
    private val requests = mutableListOf<HttpRequestData>()

    private fun example(name: String) = ContractFiles.example("auth/$name.json")
    private fun member(name: String, key: String) = Json.parseToJsonElement(example(name)).jsonObject.getValue(key).jsonPrimitive.content
    private fun with(json: String, vararg members: Pair<String, JsonElement>) =
        JsonObject(Json.parseToJsonElement(json).jsonObject + members).toString()
    private fun without(json: String, key: String) = JsonObject(Json.parseToJsonElement(json).jsonObject - key).toString()

    private fun problem(code: String, status: Int = 400) =
        with(ContractFiles.example("problems/internal-error.json"), "code" to JsonPrimitive(code), "status" to JsonPrimitive(status))

    private fun api(answer: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData) =
        KtorAuthApi(MockEngine { request -> requests += request; answer(request) }, "https://api.example.invalid/")

    private fun api(status: Int, body: String = "", retryAfter: String? = null) = api {
        respond(body, HttpStatusCode.fromValue(status), if (retryAfter == null) headersOf() else headersOf(HttpHeaders.RetryAfter, retryAfter))
    }

    private fun <T> call(status: Int, body: String = "", block: suspend KtorAuthApi.() -> AuthResult<T>): AuthResult<T> =
        runBlocking { api(status, body).block() }

    private fun <T> AuthResult<T>.value(): T = assertIs<AuthResult.Ok<T>>(this).value

    private fun assertSent(path: String, exampleName: String?) {
        val request = requests.last()
        assertEquals("https://api.example.invalid$path", request.url.toString())
        if (exampleName == null) return
        assertEquals(HttpMethod.Post, request.method)
        val body = assertIs<TextContent>(request.body)
        assertEquals("application/json", body.contentType.toString())
        assertEquals(Json.parseToJsonElement(example(exampleName)), Json.parseToJsonElement(body.text))
        assertNull(request.headers[HttpHeaders.Authorization])
    }

    @Test
    fun requestsMatchTheContractExamples() {
        val email = "reader@example.invalid"
        val password = "example phrase only"
        val installation = member("SignIn", "installationId")
        call(202) { register(email, password, member("RegisterWithName", "displayName")) }.value()
        assertSent("/v1/auth/register", "RegisterWithName")
        call(200, example("Session")) { verifyEmail(email, password, "012345", installation) }.value()
        assertSent("/v1/auth/verify-email", "VerifyEmail")
        call(202) { resendCode(email) }.value()
        assertSent("/v1/auth/codes/resend", "Email")
        call(200, example("Session")) { signIn(email, password, installation) }.value()
        assertSent("/v1/auth/sign-in", "SignIn")
        call(202) { requestReset(email) }.value()
        assertSent("/v1/auth/password-reset/request", "Email")
        call(204) { confirmReset(email, "012345", "new example phrase") }.value()
        assertSent("/v1/auth/password-reset/confirm", "ConfirmReset")
        assertEquals(member("GoogleNonce", "nonce"), call(200, example("GoogleNonce")) { googleNonce() }.value())
        assertSent("/v1/auth/google/nonce", "NonceRequest")
        call(200, example("Session")) {
            googleSignIn(member("GoogleSignIn", "idToken"), member("GoogleSignIn", "nonce"), member("GoogleSignIn", "installationId"))
        }.value()
        assertSent("/v1/auth/google", "GoogleSignIn")
        call(200, example("Session")) {
            verifyGoogle(member("VerifyGoogle", "challengeToken"), member("VerifyGoogle", "installationId"), "001234")
        }.value()
        assertSent("/v1/auth/google/verify", "VerifyGoogle")
    }

    @Test
    fun theSessionTravelsOnlyInTheAuthorizationHeader() {
        val token = member("Session", "token")
        val account = call(200, example("Account")) { account(token) }.value()
        assertEquals(member("Account", "accountId"), account.accountId)
        assertEquals("reader@example.invalid", account.email)
        assertEquals(member("Account", "displayName"), account.name)
        assertSent("/v1/auth/account", exampleName = null)
        call(204) { signOut(token) }.value()
        assertSent("/v1/auth/sign-out", exampleName = null)
        requests.forEach { assertEquals("Bearer $token", it.headers[HttpHeaders.Authorization]) }
    }

    @Test
    fun aNameIsSentAloneAndTheAnswerIsTheAccount() {
        val token = member("Session", "token")
        val account = call(200, example("Account")) { updateAccount(token, member("UpdateAccount", "displayName")) }.value()
        assertEquals(listOf(member("Account", "accountId"), member("Account", "displayName")), listOf(account.accountId, account.name))
        val request = requests.last()
        assertEquals(HttpMethod.Patch, request.method)
        assertEquals("https://api.example.invalid/v1/account", request.url.toString())
        assertEquals(Json.parseToJsonElement(example("UpdateAccount")), Json.parseToJsonElement(assertIs<TextContent>(request.body).text))
        assertEquals("Bearer $token", request.headers[HttpHeaders.Authorization])

        val errors = Json.parseToJsonElement("""[{"field":"displayName","code":"invalid"}]""")
        val refused = call(400, with(problem("invalid"), "errors" to errors)) { updateAccount(token, "x") }
        assertEquals(AuthResult.Problem(AuthProblem.INVALID, null, setOf("displayName")), refused)
        assertSame(AuthResult.Unexpected, call(404, "") { updateAccount(token, "x") }, "a server that knows no names")
    }

    /** An account may have no name, and a server from before the names tells none. */
    @Test
    fun anAccountWithoutANameIsOneToo() {
        for (body in listOf(without(example("Account"), "displayName"), with(example("Account"), "displayName" to JsonNull))) {
            assertNull(call(200, body) { account("t") }.value().name, body)
        }
    }

    @Test
    fun onlyHttp200IsASession() {
        val session = assertIs<SignInOutcome.Verified>(call(200, example("Session")) { signIn("a", "b", "c") }.value()).session
        assertEquals(member("Session", "token"), session.token)
        assertEquals(member("Session", "accountId"), session.accountId)
        for (status in listOf(201, 202, 204, 206)) {
            assertSame(AuthResult.Unexpected, call(status, example("Session")) { signIn("a", "b", "c") }, "$status")
            assertSame(AuthResult.Unexpected, call(status, example("Session")) { googleSignIn("a", "b", "c") }, "$status")
            assertSame(AuthResult.Unexpected, call(status, example("Session")) { verifyEmail("a", "b", "c", "d") }, "$status")
            assertSame(AuthResult.Unexpected, call(status, example("Session")) { verifyGoogle("a", "b", "c") }, "$status")
        }
    }

    @Test
    fun a202IsToldApartByItsBody() {
        val challenge = call(202, example("MailboxVerificationRequired")) { googleSignIn("a", "b", "c") }.value()
        assertEquals(member("MailboxVerificationRequired", "challengeToken"), assertIs<SignInOutcome.MailboxChallenge>(challenge).challengeToken)
        for (deletion in listOf(
            call(202, example("Recovery")) { googleSignIn("a", "b", "c") },
            call(202, example("Recovery")) { signIn("a", "b", "c") },
        )) {
            assertEquals(Instant.parse(member("Recovery", "purgeAt")), assertIs<SignInOutcome.DeletionPending>(deletion.value()).purgeAt)
        }
        val both = with(example("Recovery"), *Json.parseToJsonElement(example("MailboxVerificationRequired")).jsonObject.toList().toTypedArray())
        for (body in listOf(both, "{}", "", "[]", with(example("MailboxVerificationRequired"), "status" to JsonPrimitive("other")))) {
            assertSame(AuthResult.Unexpected, call(202, body) { googleSignIn("a", "b", "c") }, body)
        }
        assertSame(
            AuthResult.Unexpected, call(202, example("MailboxVerificationRequired")) { signIn("a", "b", "c") },
            "a password sign-in has no mailbox challenge",
        )
    }

    @Test
    fun unknownMembersAreIgnoredAndWrongAnswersAreUnexpected() {
        val session = example("Session")
        call(200, with(session, "later" to JsonPrimitive(1))) { signIn("a", "b", "c") }.value()
        val wrong = listOf(
            without(session, "token"), without(session, "accountId"), with(session, "token" to JsonPrimitive(7)),
            with(session, "token" to JsonPrimitive("short")), with(session, "accountId" to JsonPrimitive("me")), "null", "<html>", "",
        )
        wrong.forEach { assertSame(AuthResult.Unexpected, call(200, it) { signIn("a", "b", "c") }, it) }
        assertSame(AuthResult.Unexpected, call(200, without(example("Account"), "email")) { account("t") })
        assertSame(AuthResult.Unexpected, call(200, with(example("GoogleNonce"), "nonce" to JsonPrimitive("n"))) { googleNonce() })
        assertSame(AuthResult.Unexpected, call(202, with(example("Recovery"), "purgeAt" to JsonPrimitive("soon"))) { signIn("a", "b", "c") })
        assertSame(AuthResult.Unexpected, call(200) { register("a", "b", "c") }, "only the documented status")
    }

    @Test
    fun problemsMapByCodeWhateverTheStatus() {
        assertEquals(
            AuthResult.Problem(AuthProblem.REGISTRATION_CLOSED),
            call(403, example("RegistrationClosed")) { register("a", "b", "c") },
        )
        for (known in AuthProblem.entries) {
            assertEquals(AuthResult.Problem(known), call(400, problem(known.code)) { register("a", "b", "c") })
        }
        for (body in listOf(ContractFiles.example("problems/internal-error.json"), problem("new_code"), "{}", "<html>", without(problem("invalid"), "code"))) {
            assertSame(AuthResult.Unexpected, call(500, body) { register("a", "b", "c") }, body)
        }
        val errors = Json.parseToJsonElement("""[{"field":"email","code":"invalid"}]""")
        assertEquals(setOf("email"), assertIs<AuthResult.Problem>(call(400, with(problem("invalid"), "errors" to errors)) { register("a", "b", "c") }).fields)
    }

    @Test
    fun theWaitIsReadWhenTheServerNamesOne() {
        fun wait(header: String?) = runBlocking { api(429, problem("rate_limited", 429), header).register("a", "b", "c") }
        assertEquals(AuthResult.Problem(AuthProblem.RATE_LIMITED, 20), wait("20"))
        for (header in listOf(null, "0", "-5", "Wed, 21 Oct 2026 07:28:00 GMT")) {
            assertEquals(AuthResult.Problem(AuthProblem.RATE_LIMITED), wait(header))
        }
    }

    @Test
    fun noAnswerIsOfflineAndARedirectIsNotFollowed() {
        assertSame(AuthResult.Offline, runBlocking { api { throw IOException("refused") }.register("a", "b", "c") })
        val redirecting = api { respond("", HttpStatusCode.TemporaryRedirect, headersOf(HttpHeaders.Location, "https://elsewhere.example.invalid/")) }
        requests.clear()
        assertSame(AuthResult.Unexpected, runBlocking { redirecting.signOut("token") })
        assertEquals(1, requests.size)
    }

    @Test
    fun aCancelledCallerGetsTheCancellation() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val api = api { started.complete(Unit); awaitCancellation() }
        var answer: AuthResult<Unit>? = null
        val call = async { api.register("a", "b", "c").also { answer = it } }
        started.await()
        call.cancel()
        assertFailsWith<CancellationException> { call.await() }
        assertNull(answer, "a cancellation is never turned into an answer")
    }

    @Test
    fun onlyHttpsOrTheEmulatorHostIsAnEndpoint() {
        for (url in listOf("https://dayflow.example.invalid", "https://dayflow.example.invalid:8443/api/", "http://10.0.2.2:3000", "http://10.0.2.2")) {
            assertEquals(url.trimEnd('/'), requireAccountEndpoint(url))
        }
        for (url in listOf(
            "http://dayflow.example.invalid", "http://localhost:3000", "http://127.0.0.1:3000", "http://10.0.2.20", "http://10.0.2.2.example.invalid",
            "http://10.0.2.2@example.invalid", "https://user:secret@example.invalid", "ws://10.0.2.2", "10.0.2.2:3000", "",
        )) {
            val error = assertFailsWith<IllegalArgumentException>(url) { requireAccountEndpoint(url) }
            assertTrue("secret" !in error.message.orEmpty())
        }
    }
}
