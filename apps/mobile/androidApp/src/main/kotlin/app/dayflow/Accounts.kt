package app.dayflow

import android.content.Context
import app.dayflow.account.AccountController
import app.dayflow.account.AndroidCredentialStore
import app.dayflow.account.KtorAuthApi
import app.dayflow.account.SignInMethodFile
import app.dayflow.account.createAccountWipe
import app.dayflow.data.createAccountSync
import app.dayflow.task.ReconcileReason
import io.ktor.client.engine.android.Android
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Dayflow's accounts (V3-14): Ktor on the platform's HttpURLConnection, so the network security config applies to
 * it, the Keystore-encrypted credential store and Google through Credential Manager.
 */
internal fun createAccounts(host: AccountsHost): AccountController? {
    val backend = host.config.backendBaseUrl?.takeIf { host.config.accountsEnabled } ?: return null
    val credentials = credentialStore(host.application)
    val google = CredentialManagerGoogle(host.application, BuildConfig.GOOGLE_SERVER_CLIENT_ID)
    return AccountController(
        api = KtorAuthApi(Android.create(), backend),
        store = credentials,
        bindings = host.bindings,
        google = googleIdentity(host.application, google),
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
        sync = host.sync?.let { createAccountSync(host.storage, credentials, it) },
        wipe = host.sync?.let {
            val app = host.application as DayflowApplication
            createAccountWipe(app, host.storage, app.reminderReconciler, credentials, it.scheduler, app.restoreCoordinator)
        },
        // A session that ended pauses the reminders, and one that was stored brings back what was missed.
        onSession = { isSignedIn ->
            (host.application as DayflowApplication).requestReminderCheck(if (isSignedIn) ReconcileReason.SignedIn else ReconcileReason.DataChanged)
        },
        signInMethods = SignInMethodFile(File(host.application.noBackupFilesDir, "${AndroidCredentialStore.DIRECTORY}/sign-in-method")),
    )
}

private var sharedStore: AndroidCredentialStore? = null

/** The process's one store for accounts and synchronization: its lock keeps their reads and writes apart only within one instance. */
@Synchronized
internal fun credentialStore(context: Context): AndroidCredentialStore =
    sharedStore ?: AndroidCredentialStore.create(context).also { sharedStore = it }
