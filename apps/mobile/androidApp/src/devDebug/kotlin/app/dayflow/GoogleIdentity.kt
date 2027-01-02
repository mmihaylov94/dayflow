package app.dayflow

import android.app.Application
import app.dayflow.account.GoogleIdentityProvider
import app.dayflow.account.GoogleIdentityResult
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject

/** Google, unless someone with adb access to this debuggable app selected [GoogleDouble]. */
internal fun googleIdentity(application: Application, google: GoogleIdentityProvider): GoogleIdentityProvider =
    SelectableGoogle(google, GoogleDouble(File(application.filesDir, "google-double")))

/** Asks which one to use at every tap. The real provider is passed through untouched. */
private class SelectableGoogle(private val google: GoogleIdentityProvider, private val double: GoogleDouble) : GoogleIdentityProvider {
    private val selected: GoogleIdentityProvider get() = if (double.isConfigured) double else google

    override val isConfigured: Boolean get() = selected.isConfigured

    override suspend fun idToken(nonce: String): GoogleIdentityResult = selected.idToken(nonce)

    override suspend fun forgetChoice() = selected.forgetChoice()
}

/**
 * A stand-in for Google in emulator checks (V3-14), compiled into devDebug only. It is on while [selection], a private
 * file of the app, holds a word: `cancelled`, `unavailable` or `failed` give that outcome, and anything else is a persona
 * of the backend's live test suite, whose control service on the development machine signs an ID token for it. Such a
 * token is worthless to any backend that verifies Google's keys.
 *
 * `adb -s <serial> shell "run-as app.dayflow.dev sh -c 'mkdir -p files && echo user1 > files/google-double'"`
 */
private class GoogleDouble(private val selection: File) : GoogleIdentityProvider {
    private fun word(): String = try {
        selection.readText().trim()
    } catch (_: IOException) {
        ""
    }

    override val isConfigured: Boolean get() = word().isNotEmpty()

    override suspend fun idToken(nonce: String): GoogleIdentityResult = when (val word = word()) {
        "cancelled" -> GoogleIdentityResult.Cancelled
        "unavailable" -> GoogleIdentityResult.Unavailable
        "failed" -> GoogleIdentityResult.Failed
        else -> withContext(Dispatchers.IO) { request(word, nonce) }
    }

    private fun request(persona: String, nonce: String): GoogleIdentityResult {
        val connection = URL(CONTROL_SERVICE).openConnection() as HttpURLConnection
        return try {
            connection.connectTimeout = 5_000
            connection.readTimeout = 5_000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            val body = JSONObject().put("persona", persona).put("nonce", nonce).toString()
            connection.outputStream.use { it.write(body.toByteArray()) }
            if (connection.responseCode != 200) return GoogleIdentityResult.Failed
            GoogleIdentityResult.Token(JSONObject(connection.inputStream.use { it.readBytes().decodeToString() }).getString("idToken"))
        } catch (_: IOException) {
            GoogleIdentityResult.Unavailable
        } catch (_: JSONException) {
            GoogleIdentityResult.Failed
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val CONTROL_SERVICE = "http://10.0.2.2:3001/google/token"
    }
}
