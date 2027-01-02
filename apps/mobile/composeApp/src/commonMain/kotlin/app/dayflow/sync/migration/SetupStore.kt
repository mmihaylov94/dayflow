package app.dayflow.sync.migration

import app.dayflow.account.SetupFailure
import app.dayflow.data.DataEpochCounter
import app.dayflow.data.DayflowDatabase
import app.dayflow.data.PREFERENCE_ACCOUNT_SETUP
import app.dayflow.data.PREFERENCE_DATA_OWNER
import app.dayflow.data.PlannerWriter
import app.dayflow.data.WriteOrigin
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** So many damaged documents in total end the automatic tries, and so many failures of this device in a row are worth a message. */
internal const val FAILURES_BEFORE_MESSAGE = 3

/**
 * What is known about bringing this device's data into [account], besides the migration in progress. [ask]: whose the data is
 * has to be asked, even where an owner is stored. [choice] is the answer while it is still needed: only
 * [OwnerAnswer.ACCOUNT_ONLY], because the other one is the stored owner. [notEmpty]: the account holds or has held something, so
 * nothing is ever sent as if it were empty. [damaged] counts the prepared documents that were damaged before the account had
 * them, and [localFailures] the failures of this device in a row. [failure] is what the user is told. All but
 * [SetupFailure.STORAGE] also end the automatic tries, until the installed build is no longer [appVersion].
 */
@Serializable
internal data class SetupRecord(
    val account: String,
    val ask: Boolean = false,
    val choice: OwnerAnswer? = null,
    val notEmpty: Boolean = false,
    val damaged: Int = 0,
    val localFailures: Int = 0,
    val failure: SetupFailure? = null,
    val appVersion: Long = 0,
) {
    /** Only another version, or the user, can try again. */
    val isBlocked: Boolean get() = failure != null && failure != SetupFailure.STORAGE

    fun blocked(failure: SetupFailure, appVersion: Long) = copy(failure = failure, appVersion = appVersion)

    fun afterDamage(appVersion: Long): SetupRecord =
        copy(damaged = damaged + 1).let { if (it.damaged >= FAILURES_BEFORE_MESSAGE) it.blocked(SetupFailure.DAMAGED, appVersion) else it }

    fun afterLocalFailure(): SetupRecord = copy(localFailures = localFailures + 1)
        .let { if (it.localFailures >= FAILURES_BEFORE_MESSAGE && !isBlocked) it.copy(failure = SetupFailure.STORAGE) else it }

    /** This device works again. */
    fun afterLocalSuccess(): SetupRecord = copy(localFailures = 0, failure = failure.takeIf { isBlocked })

    /** Everything may be tried again. */
    fun withoutFailures(): SetupRecord = copy(damaged = 0, localFailures = 0, failure = null, appVersion = 0)
}

/**
 * Whose the data of an unbound device is, and the [SetupRecord]: two values in `app_preferences`, never in a backup. They
 * outlive the end of a binding and a local restore. [putOwner], [deleteOwner], [put] and [delete] belong into a transaction of
 * the caller.
 */
internal class SetupStore(database: DayflowDatabase, epoch: DataEpochCounter) {
    private val writer = PlannerWriter(database, epoch)
    private val preferences = database.preferencesDao()

    suspend fun owner(): String? = preferences.findValue(PREFERENCE_DATA_OWNER)

    /** What is stored about [accountId]; the defaults when there is nothing, or only something about another account. */
    suspend fun find(accountId: String): SetupRecord = read(preferences.findValue(PREFERENCE_ACCOUNT_SETUP), accountId)

    suspend fun putOwner(accountId: String) = preferences.putValue(PREFERENCE_DATA_OWNER, accountId)

    suspend fun deleteOwner() {
        preferences.deleteValue(PREFERENCE_DATA_OWNER)
    }

    suspend fun put(record: SetupRecord) = preferences.putValue(PREFERENCE_ACCOUNT_SETUP, json.encodeToString(record))

    suspend fun delete() {
        preferences.deleteValue(PREFERENCE_ACCOUNT_SETUP)
    }

    /** From now on the data goes into [accountId], or is replaced by what that has: the question is answered. In a transaction of the caller. */
    suspend fun settle(accountId: String, mode: MigrationMode) {
        val isReplaced = mode == MigrationMode.ACCOUNT
        if (isReplaced) deleteOwner() else putOwner(accountId)
        val setup = find(accountId)
        put(
            setup.copy(
                ask = false, choice = OwnerAnswer.ACCOUNT_ONLY.takeIf { isReplaced }, notEmpty = setup.notEmpty || mode == MigrationMode.MERGE,
            ).afterLocalSuccess(),
        )
    }

    /** One transaction of its own. It writes nothing when nothing changes. */
    suspend fun update(accountId: String, change: (SetupRecord) -> SetupRecord): SetupRecord {
        val seen = find(accountId)
        if (change(seen) == seen) return seen
        return writer.write(WriteOrigin.REMOTE) { change(find(accountId)).also { put(it) } }
    }

    /** Whether nothing may be tried for [accountId]. A reason that another version than [appVersion] stored is over. */
    suspend fun isBlocked(accountId: String, appVersion: Long): Boolean =
        update(accountId) { if (it.isBlocked && it.appVersion != appVersion) it.withoutFailures() else it }.isBlocked

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /** A value that cannot be read asks: nobody knows any more whether the user has answered. */
        fun read(text: String?, accountId: String): SetupRecord = try {
            text?.let { json.decodeFromString<SetupRecord>(it) }?.takeIf { it.account == accountId } ?: SetupRecord(accountId)
        } catch (_: IllegalArgumentException) {
            SetupRecord(accountId, ask = true)
        }
    }
}
