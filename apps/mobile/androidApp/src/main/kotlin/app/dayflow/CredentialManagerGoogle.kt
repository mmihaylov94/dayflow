package app.dayflow

import android.app.Activity
import android.app.Application
import android.os.Bundle
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.ClearCredentialException
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import app.dayflow.account.GoogleIdentityProvider
import app.dayflow.account.GoogleIdentityResult
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException
import java.lang.ref.WeakReference

/**
 * Google sign-in through Credential Manager (P-66), for the explicit "Continue with Google" button. [serverClientId] is
 * the web client ID, the audience the backend verifies; empty in a build without one (`dayflow.dev.googleServerClientId`).
 *
 * Create it with the application: it follows the visible activity, which Google's sheet needs.
 */
internal class CredentialManagerGoogle(
    private val application: Application,
    private val serverClientId: String,
) : GoogleIdentityProvider {
    private var activity = WeakReference<Activity>(null)

    init {
        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = follow(activity)
            override fun onActivityStarted(activity: Activity) = follow(activity)
            override fun onActivityResumed(activity: Activity) = follow(activity)
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }

    /** Google's own activities also run in this process; only the app's may host the request. */
    private fun follow(activity: Activity) {
        if (activity is MainActivity) this.activity = WeakReference(activity)
    }

    override val isConfigured: Boolean get() = serverClientId.isNotEmpty()

    override suspend fun idToken(nonce: String): GoogleIdentityResult {
        val host = activity.get()?.takeUnless { it.isFinishing || it.isDestroyed } ?: return GoogleIdentityResult.Unavailable
        val option = GetSignInWithGoogleOption.Builder(serverClientId).setNonce(nonce).build()
        return try {
            val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
            val credential = CredentialManager.create(application).getCredential(host, request).credential
            if (credential is CustomCredential && credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                GoogleIdentityResult.Token(GoogleIdTokenCredential.createFrom(credential.data).idToken)
            } else {
                GoogleIdentityResult.Failed
            }
        } catch (_: GetCredentialCancellationException) {
            GoogleIdentityResult.Cancelled
        } catch (_: NoCredentialException) {
            // No Google account on this device can be used.
            GoogleIdentityResult.Unavailable
        } catch (_: GetCredentialException) {
            // No provider, no connection or an interrupted request. The message is not kept.
            GoogleIdentityResult.Unavailable
        } catch (_: GoogleIdTokenParsingException) {
            GoogleIdentityResult.Failed
        }
    }

    override suspend fun forgetChoice() {
        if (!isConfigured) return
        try {
            CredentialManager.create(application).clearCredentialState(ClearCredentialStateRequest())
        } catch (_: ClearCredentialException) {
            // Only what the sheet offers first depends on it.
        }
    }
}
