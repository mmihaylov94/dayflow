package app.dayflow

import android.app.Application
import app.dayflow.account.GoogleIdentityProvider

/** Only the debug variant of dev can replace Google by a test double. */
@Suppress("UNUSED_PARAMETER")
internal fun googleIdentity(application: Application, google: GoogleIdentityProvider): GoogleIdentityProvider = google
