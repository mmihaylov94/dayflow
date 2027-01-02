package app.dayflow.live

import java.net.Socket
import java.net.URL
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The name of the account (3.1.0) as the service keeps it, over plain requests with the sessions of two devices. */
@RunWith(RobolectricTestRunner::class)
class AccountNameLiveTest : LiveTest() {
    /** The JVM's `HttpURLConnection` has no PATCH, so the request is written by hand. HTTP/1.0 answers are never chunked. */
    private suspend fun LiveScene.account(device: LiveDevice, name: String? = null): Pair<Int, JsonObject> {
        val token = device.session().token
        return withContext(Dispatchers.IO) {
            val url = URL(backend.url)
            val body = name?.let { JsonObject(mapOf("displayName" to JsonPrimitive(it))).toString().encodeToByteArray() }
            val head = listOfNotNull(
                "${if (body == null) "GET /v1/auth/account" else "PATCH /v1/account"} HTTP/1.0",
                "Host: ${url.host}:${url.port}",
                "Authorization: Bearer $token",
                body?.let { "Content-Type: application/json\r\nContent-Length: ${it.size}" },
            ).joinToString("\r\n", postfix = "\r\n\r\n")
            val text = Socket(url.host, url.port).use { socket ->
                socket.soTimeout = 30_000
                socket.getOutputStream().apply {
                    write(head.encodeToByteArray() + (body ?: ByteArray(0)))
                    flush()
                }
                socket.getInputStream().readBytes().decodeToString()
            }
            text.substringBefore("\r\n").split(' ')[1].toInt() to Json.parseToJsonElement(text.substringAfter("\r\n\r\n")).jsonObject
        }
    }

    @Test
    fun aNameSetHereIsShownThere() = live("user8", isJoined = false) {
        startWithoutAccount()
        join(a)
        join(b)
        suspend fun assertNamed(name: String?) = listOf(a, b).forEach { device ->
            val expected = mapOf(
                "accountId" to JsonPrimitive(device.session().accountId), "email" to JsonPrimitive(persona.email),
                "displayName" to (name?.let(::JsonPrimitive) ?: JsonNull),
            )
            assertEquals(200 to JsonObject(expected), account(device), device.name)
        }
        assertNamed(null)
        val planner = counts()

        // Spaces are tidied, and the answer is the account with the name as it is stored.
        val (status, answer) = account(a, "  Mira \u00A0 Holt ")
        assertEquals(200 to "Mira Holt", status to answer.string("displayName"))
        assertNamed("Mira Holt")
        assertEquals(200, account(b, "\u041C\u0438\u0440\u0430 \uD83C\uDF3F").first)
        assertNamed("\u041C\u0438\u0440\u0430 \uD83C\uDF3F")

        for (unfit in listOf("", " \n ", "x".repeat(101), "a\u0007b")) {
            assertEquals(400 to "invalid", account(a, unfit).let { it.first to it.second.string("code") }, "${unfit.length} characters")
        }
        // Another sign-in with Google leaves the user's own name.
        b.signIn(persona)
        assertNamed("\u041C\u0438\u0440\u0430 \uD83C\uDF3F")
        assertEquals(planner, counts(), "the name is not part of the planner's data")

        backend.post("/sessions/revoke", "email" to persona.email, "installationId" to b.installationId)
        assertEquals(401 to "session_revoked", account(b, "Someone else").let { it.first to it.second.string("code") })
        assertEquals("\u041C\u0438\u0440\u0430 \uD83C\uDF3F", account(a).second.string("displayName"))
    }
}
