package app.dayflow.account

/** The session kept on this device. [email] is null until the server told it. Not a data class: see [Session]. */
class StoredSession(val token: String, val accountId: String, val email: String?) {
    override fun toString(): String = "StoredSession(token=<redacted>)"
}

/** What the device knows about its account at start. */
sealed interface StoredCredential {
    /** Never signed in, or signed out. */
    data object None : StoredCredential

    class Active(val session: StoredSession) : StoredCredential

    /**
     * There was a session and it is over: revoked, expired, or unreadable because its key or file is gone. The planner's
     * data is unaffected. [accountId] is the only account that may sign in again until the user signs out; it is null
     * when nothing readable is left. [deleted]: the server said the account is being deleted.
     */
    class Ended(val accountId: String?, val email: String?, val deleted: Boolean) : StoredCredential
}

/** Keeps the session, encrypted, and the installation ID, outside every backup. */
interface CredentialStore {
    /** This installation's random UUID, created on first use and kept across sign-outs. */
    suspend fun installationId(): String

    suspend fun load(): StoredCredential

    /** Stores [session] completely, or throws and leaves no part of a new one behind. */
    suspend fun save(session: StoredSession)

    /** Forgets the token and keeps which account the device belongs to. */
    suspend fun end(deleted: Boolean)

    /** Forgets the token and the account (a sign-out). */
    suspend fun clear()
}

/** `sync_state.binding_state`. */
enum class BindingState(val id: String) {
    NONE("none"),
    MIGRATING("migrating"),
    BOUND("bound"),
    ;

    companion object {
        fun of(id: String): BindingState = entries.first { it.id == id }
    }
}

/** The part of the device-local `sync_state` that accounts read. */
class AccountBinding(val state: BindingState, val accountId: String?, val email: String?, val installationId: String?)

/** Reads the binding. Signing in never changes it: it stays [BindingState.NONE] until synchronization binds it. */
interface AccountBindingStore {
    suspend fun read(): AccountBinding

    /** Copies the installation ID beside the planner data while nothing is bound, for [restoredByOperatingSystem]. */
    suspend fun recordInstallation(installationId: String)
}

/**
 * Whether the operating system restored this database onto another installation (P-90, AC-DS4): it is not [BindingState.NONE]
 * and its own copy of the installation ID ([databaseId]) is missing or differs from the one kept outside every backup
 * ([fileId], null when that file is missing). A detection input only: nothing acts on it before V3-17.
 */
fun restoredByOperatingSystem(binding: BindingState, databaseId: String?, fileId: String?): Boolean =
    binding != BindingState.NONE && (databaseId == null || databaseId != fileId)

/** Asks the user for a Google account. */
interface GoogleIdentityProvider {
    /** False when this build has no Google client ID; then [idToken] is never called. */
    val isConfigured: Boolean

    /** One request bound to the server's single-use [nonce]. */
    suspend fun idToken(nonce: String): GoogleIdentityResult
}

sealed interface GoogleIdentityResult {
    /** Not a data class, so `toString` never shows [idToken]. */
    class Token(val idToken: String) : GoogleIdentityResult

    data object Cancelled : GoogleIdentityResult

    /** Google sign-in cannot run here now: no Play services, no account, no connection. */
    data object Unavailable : GoogleIdentityResult

    /** Google answered with something that is not a usable identity. */
    data object Failed : GoogleIdentityResult
}
