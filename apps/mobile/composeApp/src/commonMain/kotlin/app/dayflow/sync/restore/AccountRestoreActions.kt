package app.dayflow.sync.restore

import app.dayflow.account.UnfinishedWork
import app.dayflow.backup.BackupFileHandle
import app.dayflow.backup.BackupProblem
import app.dayflow.backup.BackupSummary
import kotlinx.coroutines.flow.StateFlow

/**
 * [UPLOAD]: the account gets the backup, or is about to. [CANCELLING]: the account has to say first whether it already has
 * it. [DEVICE]: the account has it, and this device is next.
 */
enum class AccountRestorePhase { NONE, UPLOAD, CANCELLING, DEVICE }

/**
 * The restore into the account that is in progress. [percent]: how much of the backup has arrived, while it is being sent.
 * [needsStorage]: the last try on this device failed because the storage is nearly full. [isUnsaved]: it replaced nothing,
 * because what the user did last on this device could not be stored.
 */
data class AccountRestoreState(
    val phase: AccountRestorePhase = AccountRestorePhase.NONE,
    val percent: Int? = null,
    val needsStorage: Boolean = false,
    val isUnsaved: Boolean = false,
) {
    val isActive: Boolean get() = phase != AccountRestorePhase.NONE
}

sealed interface PrepareOutcome {
    /** The private copy [id] is complete. [pending] changes on this device are not synced yet, so they would be given up. */
    data class Ready(val id: String, val summary: BackupSummary, val pending: Int, val email: String?) : PrepareOutcome

    data class NoSpace(val missingBytes: Long) : PrepareOutcome

    data class Invalid(val problem: BackupProblem) : PrepareOutcome

    /** Something else has to end first. */
    data class Unfinished(val work: UnfinishedWork) : PrepareOutcome

    /** The copy could not be made. */
    data object Failed : PrepareOutcome

    /** Nobody is signed in, or this device's data does not belong to the account. */
    data object NotAvailable : PrepareOutcome
}

/** [REQUESTED]: the server decides, as soon as it can be reached. [TOO_LATE]: the account has the data. */
enum class CancelOutcome { CANCELLED, REQUESTED, TOO_LATE, NOTHING }

enum class ConfirmRestoreOutcome {
    STARTED,

    /** The account cannot be reached, and a restore begins only with a connection. */
    OFFLINE,

    /** The copy or the account is not what the user saw. */
    CHANGED,

    /** What the user did last on this device could not be stored, so nothing began. */
    UNSAVED,

    FAILED,
}

/** What the user can do about a restore that replaces everything in the account, on every device. */
interface AccountRestoreActions {
    val state: StateFlow<AccountRestoreState>

    /** Makes the private copy of [source] and checks it. Nothing else changes. A copy made before is removed. */
    suspend fun prepare(source: BackupFileHandle): PrepareOutcome

    /** Removes the copy [id], unless it is being restored. */
    suspend fun discard(id: String)

    /** Starts the restore of the copy [id]. What the user changes from here on is kept and applied afterwards. */
    suspend fun confirm(id: String): ConfirmRestoreOutcome

    /** Cancels the restore in progress. After the account was asked to take the backup, only its answer decides. */
    suspend fun cancel(): CancelOutcome
}
