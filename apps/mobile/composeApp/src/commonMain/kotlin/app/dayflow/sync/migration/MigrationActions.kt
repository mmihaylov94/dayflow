package app.dayflow.sync.migration

import app.dayflow.backup.BackupFileHandle
import app.dayflow.backup.ExportOutcome
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * What the user can do about this device's data on its way into an account. It goes there by itself once it is that account's;
 * [answer] is only for data of which nobody has said that.
 */
interface MigrationActions {
    /** There is an automatic backup of this device's data from before it met the account's, for [exportSavedCopy]. */
    val hasSavedCopy: StateFlow<Boolean>

    /**
     * While the question is open, asks the account whether it holds anything, which changes nothing: only then there is an
     * account's planner to use instead. Null without an answer, and without a request when there is no question.
     */
    suspend fun accountHasData(): Boolean?

    /** Stores whose this device's data is and goes on with it. */
    suspend fun answer(answer: OwnerAnswer): AnswerOutcome

    /** Forgets why it gave up ([app.dayflow.account.AccountSyncState.setupFailure]) and tries again now. */
    suspend fun tryAgain()

    /** Writes the automatic backup to [target]. */
    suspend fun exportSavedCopy(target: BackupFileHandle): ExportOutcome
}

/** [ADD]: this device's data joins the account. [ACCOUNT_ONLY]: the account's takes its place, and the automatic backup keeps it. */
@Serializable
enum class OwnerAnswer {
    @SerialName("add") ADD,
    @SerialName("account_only") ACCOUNT_ONLY,
}

/** [CHANGED]: there is no such question any more, or no session. [FAILED]: it could not be stored, and nothing has changed. */
enum class AnswerOutcome { STORED, CHANGED, FAILED }

/** Things about a migration or a restore to tell the user once, which outlive the process until they are dismissed. */
interface SyncNotices {
    val open: Flow<List<SyncNotice>>

    suspend fun dismiss(id: String)
}

data class SyncNotice(val id: String, val kind: Kind, val count: Int = 0) {
    enum class Kind {
        /** The upload had finished before the cancellation, which only version 3.0.0 offered. */
        TOO_LATE,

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
        val SETUP_RESULTS = setOf(Kind.TOO_LATE)

        /** How a restore into the account ended, which the next one makes untrue. */
        val RESTORE_RESULTS = setOf(Kind.RESTORE_CANCELLED, Kind.RESTORE_TOO_LATE, Kind.RESTORE_REFUSED, Kind.RESTORE_DAMAGED)
    }
}
