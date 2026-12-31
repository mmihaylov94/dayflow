package app.dayflow.sync.migration

import app.dayflow.backup.BackupCounts
import app.dayflow.backup.BackupFileHandle
import app.dayflow.backup.BackupProblem
import app.dayflow.backup.ExportOutcome
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** What the user can do about bringing this device's data into an account. Nothing is sent before [confirm] and an export step. */
interface MigrationActions {
    /** The stored state, so it is the same after a restart. */
    val state: StateFlow<MigrationState>

    /** Asks the account whether it holds anything. It changes nothing. */
    suspend fun look(): MigrationLook

    /**
     * Prepares the migration into the account that [look] last showed, or answers [MigrationPhase.CHOICE]. Afterwards every
     * change on this device is captured. When it fails, nothing has changed.
     */
    suspend fun confirm(choice: MigrationChoice): ConfirmOutcome

    /** Writes the automatic backup to [target] and goes on. While it fails, the migration waits. */
    suspend fun export(target: BackupFileHandle): ExportOutcome

    /** Goes on without a copy outside the app. */
    suspend fun skipExport()

    /** Gives the migration up. This device's data stays as it is. */
    suspend fun cancel(): CancelOutcome

    /** Writes the automatic backup to [target], also after the migration has ended. */
    suspend fun exportSavedCopy(target: BackupFileHandle): ExportOutcome
}

/** [UPLOAD] needs an empty account. [MERGE] adds this device's data to the account, [ACCOUNT] replaces it with the account's. */
enum class MigrationChoice { UPLOAD, MERGE, ACCOUNT }

enum class MigrationPhase {
    /** Nothing is under way. */
    NONE,

    /** Waits for [MigrationActions.export] or [MigrationActions.skipExport]. */
    EXPORT,

    /** Sending, or waiting for a connection. */
    UPLOAD,

    /** Waits for [MigrationActions.confirm] again, because the account is not what it was. */
    CHOICE,

    /** The account's data is on its way to this device. */
    DOWNLOAD,

    /** Waits for the server to say whether the cancellation came in time. */
    CANCELLING,
}

/** Why the user is asked again. */
enum class ChoiceReason {
    /** Another device has put something into the account since. */
    ACCOUNT_NOT_EMPTY,

    /** The account whose data was to replace this device's has none. */
    ACCOUNT_EMPTY,
}

/**
 * [counts] is what the automatic backup holds. [isBackupRenewed]: the first one was damaged, so another export is asked for.
 * [isCommitted]: the account has this device's data, so it is too late to cancel. [percent] is how much of the upload has
 * arrived, null while that is not known, and [isFinishing] says that all of it has. [isUnsaved]: the account's data waits,
 * because what the user did last on this device could not be stored.
 */
data class MigrationState(
    val phase: MigrationPhase = MigrationPhase.NONE,
    val choice: MigrationChoice? = null,
    val reason: ChoiceReason? = null,
    val counts: BackupCounts? = null,
    val isExported: Boolean = false,
    val isBackupRenewed: Boolean = false,
    val isCommitted: Boolean = false,
    /** There is an automatic backup for [MigrationActions.exportSavedCopy]. */
    val hasSavedCopy: Boolean = false,
    val percent: Int? = null,
    val isFinishing: Boolean = false,
    val isUnsaved: Boolean = false,
)

sealed interface MigrationLook {
    /** [counts] is what this device has. [hasAccountData]: the account holds something or has held it. */
    data class Ready(val email: String?, val counts: BackupCounts, val hasAccountData: Boolean) : MigrationLook

    /** Nobody is signed in, this device has nothing of its own, or a migration is past its question. */
    data object NotAvailable : MigrationLook

    data object Offline : MigrationLook

    data object Failed : MigrationLook
}

sealed interface ConfirmOutcome {
    data object Started : ConfirmOutcome

    /** The account, the session or this device's state is not what was shown. */
    data object Changed : ConfirmOutcome

    /** There is more data than a backup or an upload can hold. */
    data object TooLarge : ConfirmOutcome

    /** The backup would not restore, so nothing may depend on it. */
    data class Unrestorable(val problem: BackupProblem) : ConfirmOutcome

    /** The files could not be written, or the database failed. */
    data object Failed : ConfirmOutcome
}

/** [REQUESTED]: the server decides, as soon as it can be reached. [TOO_LATE]: the account has the data. */
enum class CancelOutcome { CANCELLED, REQUESTED, TOO_LATE, NOTHING }

/** Things about a migration or a restore to tell the user once, which outlive the process until they are dismissed. */
interface SyncNotices {
    val open: Flow<List<SyncNotice>>

    suspend fun dismiss(id: String)
}

/** For [Kind.DONE], [count] is the number of questions there were at first, and [open] that of the conflicts to decide now. */
data class SyncNotice(val id: String, val kind: Kind, val count: Int = 0, val open: Int = count) {
    enum class Kind {
        /** This device's data is in the account. */
        DONE,

        /** This device shows the account's data now. */
        ACCOUNT_DATA,

        CANCELLED,

        /** The upload had finished before the cancellation. */
        TOO_LATE,

        /** The server will never take the upload. */
        REFUSED,

        /** The prepared files were damaged, so the migration was cancelled. */
        DAMAGED,

        /** The data was added, but the server no longer knows what it could not take over. The automatic backup has it. */
        ANSWER_LOST,

        /** A restore into the account was cancelled, and the account was not changed. */
        RESTORE_CANCELLED,

        /** The account had the backup's data before the cancellation. */
        RESTORE_TOO_LATE,

        /** The server will never take the backup. */
        RESTORE_REFUSED,

        /** The private copy was damaged before the account had it. */
        RESTORE_DAMAGED,

        /** The draft, the collapsed categories or a display setting changed after the confirmation, and stayed. */
        RESTORE_KEPT,

        /** The private copy was damaged after the account had it, so the parts that only this device has did not come. */
        RESTORE_PARTIAL,

        /** A change that was being written while the restore was applied is not there. */
        CHANGE_NOT_SAVED,
    }

    // The parts that stayed or are missing, an answer that was lost and a write that was refused are in neither: the user
    // still has to know them.
    companion object {
        /** How a set-up ended, which the next one makes untrue. */
        val SETUP_RESULTS = setOf(Kind.DONE, Kind.ACCOUNT_DATA, Kind.CANCELLED, Kind.TOO_LATE, Kind.REFUSED, Kind.DAMAGED)

        /** How a restore into the account ended, which the next one makes untrue. */
        val RESTORE_RESULTS = setOf(Kind.RESTORE_CANCELLED, Kind.RESTORE_TOO_LATE, Kind.RESTORE_REFUSED, Kind.RESTORE_DAMAGED)
    }
}
