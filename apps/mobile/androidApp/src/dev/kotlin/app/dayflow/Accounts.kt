package app.dayflow

import app.dayflow.account.AccountController
import app.dayflow.account.AndroidCredentialStore
import app.dayflow.account.KtorAuthApi
import io.ktor.client.engine.android.Android
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * The dev channel's accounts (V3-14): Ktor on the platform's HttpURLConnection, so the network security config applies to
 * it, the Keystore-encrypted credential store and Google through Credential Manager.
 */
internal fun createAccounts(host: AccountsHost): AccountController? {
    val backend = host.config.backendBaseUrl?.takeIf { host.config.accountsEnabled } ?: return null
    val google = CredentialManagerGoogle(host.application, BuildConfig.GOOGLE_SERVER_CLIENT_ID)
    return AccountController(
        api = KtorAuthApi(Android.create(), backend),
        store = AndroidCredentialStore.create(host.application),
        bindings = host.bindings,
        google = googleIdentity(host.application, google),
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    )
}
