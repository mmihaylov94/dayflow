package app.dayflow.live

import io.ktor.client.HttpClient
import io.ktor.client.engine.android.Android
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpResponseData
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.client.statement.readRawBytes
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.ByteArrayContent
import io.ktor.http.encodedPath
import io.ktor.http.headersOf
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Names the live test backend (the backend's AGENTS.md, "Live backend"). Without it every live test is skipped. */
internal const val LIVE_PROPERTY = "dayflow.live.backend"

/** The one host the app may reach without TLS: what the emulator calls this computer. [Network] takes its place here. */
internal const val APP_ENDPOINT = "http://10.0.2.2:3000"

/** The live backend at [url] and its control server on the next port. */
internal class LiveBackend(val url: String) {
    private val control = url.substringBeforeLast(':') + ":" + (url.substringAfterLast(':').trimEnd('/').toInt() + 1)

    init {
        require(url.startsWith("http://127.0.0.1:")) { "The live backend runs on this computer" }
    }

    suspend fun get(path: String): JsonObject = answer(path, carrier.request(control + path))

    /** Asks the control server for [path]. It answers 404 when nothing matched, which fails here. */
    suspend fun post(path: String, vararg members: Pair<String, Any>): JsonObject {
        val body = JsonObject(
            members.associate { (name, value) ->
                name to when (value) {
                    is Number -> JsonPrimitive(value)
                    is Boolean -> JsonPrimitive(value)
                    else -> JsonPrimitive(value.toString())
                }
            },
        )
        return answer(
            path,
            carrier.request(control + path) {
                method = HttpMethod.Post
                setBody(ByteArrayContent(body.toString().encodeToByteArray(), ContentType.Application.Json))
            },
        )
    }

    /** Whether [persona] has an account, which may be one that is being deleted. */
    suspend fun hasAccount(persona: Persona): Boolean =
        carrier.request("$control/account?email=${persona.email}").status == HttpStatusCode.OK

    /** Lets the time that a requested deletion can be taken back pass, and deletes what is due. */
    suspend fun purge() {
        post("/clock/advance", "days" to 31)
        post("/purge/run")
    }

    /** The code in the last message to [persona]. */
    suspend fun code(persona: Persona): String = get("/codes/latest?email=${persona.email}").string("code")

    private suspend fun answer(path: String, response: HttpResponse): JsonObject {
        val text = response.bodyAsText()
        check(response.status == HttpStatusCode.OK) { "Control $path answered ${response.status.value}: $text" }
        return Json.parseToJsonElement(text).jsonObject
    }

    companion object {
        /** The platform's own HTTP client, as the app uses it. Nothing retries. */
        val carrier: HttpClient by lazy {
            HttpClient(Android) {
                expectSuccess = false
                followRedirects = false
                engine {
                    connectTimeout = 10_000
                    socketTimeout = 90_000
                }
            }
        }
    }
}

/** One request as it left the device. */
internal class Sent(val method: String, val path: String, private val headers: Headers, val bytes: ByteArray) {
    val isPush: Boolean get() = path.startsWith("/v1/sync/push")

    /** For a request of a migration upload: `open`, `chunk`, `commit` or `abort`. */
    val step: String?
        get() = when {
            !path.startsWith("/v1/migration/uploads") -> null
            path.endsWith("/commit") -> "commit"
            path.endsWith("/abort") -> "abort"
            "/chunks/" in path -> "chunk"
            else -> "open"
        }

    val batchId: String? get() = headers["Idempotency-Key"]

    /** The body of a push. */
    val body: JsonObject get() = Json.parseToJsonElement(bytes.decodeToString()).jsonObject

    /** The operations of a push, also those inside its groups. */
    val operations: List<JsonObject> get() = operationsOf(body)

    /** The groups of a push, each with the server's status for it. */
    val groups: List<Pair<JsonObject, String>>
        get() {
            val results = Json.parseToJsonElement(checkNotNull(answer).decodeToString()).jsonObject.getValue("results").jsonArray
            return body.getValue("changes").jsonArray.zip(results) { change, result -> change.jsonObject to result.jsonObject.string("status") }
                .filter { (change, _) -> "groupId" in change }
        }

    /** What the server answered, or null when nothing came back. */
    @Volatile
    var answer: ByteArray? = null

    private fun operationsOf(change: JsonObject): List<JsonObject> =
        change["changes"]?.jsonArray?.flatMap { operationsOf(it.jsonObject) } ?: listOf(change)

    fun query(name: String): String? =
        path.substringAfter('?', "").split('&').firstOrNull { it.startsWith("$name=") }?.substringAfter('=')

    /** Without the query and the headers, which hold the token. */
    override fun toString() = "$method ${path.substringBefore('?')}"
}

/** A server's problem answer that a test puts in place of the server's own. */
internal class Refusal(val status: Int, val code: String)

/**
 * The connection of one device: [engine] carries every request to the live backend at [url]. A test can cut it, look at what
 * was sent, answer in place of the server ([onRequest]) and stop between the server's answer and the device ([onAnswer]).
 */
internal class Network(private val url: String) {
    @Volatile
    var isOnline = true

    /** The sync protocol that the requests name instead of the app's own, as those of another version do. */
    @Volatile
    var protocol: Int? = null
    val requests = CopyOnWriteArrayList<Sent>()
    val pushes: List<Sent> get() = requests.filter { it.isPush }

    @Volatile
    var onRequest: suspend (Sent) -> Refusal? = { null }

    @Volatile
    var onAnswer: suspend (Sent) -> Unit = {}

    val engine = MockEngine { request ->
        val sent = Sent(
            request.method.value,
            request.url.encodedPath + if (request.url.encodedQuery.isEmpty()) "" else "?${request.url.encodedQuery}",
            request.headers,
            request.body.toByteArray(),
        )
        if (!isOnline) throw IOException("No connection")
        requests += sent
        onRequest(sent)?.let { return@MockEngine problem(it) }
        val type = request.body.contentType
        val answer = LiveBackend.carrier.prepareRequest(url + sent.path) {
            method = request.method
            request.headers.forEach { name, values ->
                val other = protocol?.takeIf { name.equals("Dayflow-Sync-Protocol", ignoreCase = true) }
                values.forEach { headers.append(name, other?.toString() ?: it) }
            }
            if (sent.bytes.isNotEmpty()) setBody(ByteArrayContent(sent.bytes, type))
        }.execute { response ->
            if (response.status == HttpStatusCode.Unauthorized && sent.bytes.isNotEmpty()) return@execute null
            val kept = Headers.build {
                listOf(HttpHeaders.ContentType, HttpHeaders.RetryAfter).forEach { name -> response.headers[name]?.let { append(name, it) } }
            }
            Answer(response.status, kept, response.readRawBytes())
        } ?: unauthorized(request.headers, sent)
        sent.answer = answer.bytes
        onAnswer(sent)
        respond(answer.bytes, answer.status, answer.headers)
    }

    private class Answer(val status: HttpStatusCode, val headers: Headers, val bytes: ByteArray)

    /**
     * The JVM's `HttpURLConnection` gives no body for a 401 to a request whose own body it has streamed. That request
     * changed nothing, so it is sent once more from memory, only to read the answer.
     */
    private suspend fun unauthorized(headers: Headers, sent: Sent): Answer = withContext(Dispatchers.IO) {
        val connection = URL(url + sent.path).openConnection() as HttpURLConnection
        connection.requestMethod = sent.method
        headers.forEach { name, values -> connection.setRequestProperty(name, values.joinToString()) }
        connection.setRequestProperty(HttpHeaders.ContentType, "application/json")
        connection.doOutput = true
        connection.outputStream.use { it.write(sent.bytes) }
        check(connection.responseCode == HttpStatusCode.Unauthorized.value) { "The second answer was ${connection.responseCode}" }
        Answer(HttpStatusCode.Unauthorized, headersOf(HttpHeaders.ContentType, connection.contentType), connection.errorStream.use { it.readBytes() })
    }

    private fun MockRequestHandleScope.problem(refusal: Refusal): HttpResponseData = respond(
        """{"status":${refusal.status},"code":"${refusal.code}"}""",
        HttpStatusCode.fromValue(refusal.status),
        headersOf(HttpHeaders.ContentType, "application/problem+json"),
    )
}

internal fun JsonObject.string(name: String): String = getValue(name).jsonPrimitive.content

internal val JsonElement.count: Int get() = jsonPrimitive.content.toInt()
