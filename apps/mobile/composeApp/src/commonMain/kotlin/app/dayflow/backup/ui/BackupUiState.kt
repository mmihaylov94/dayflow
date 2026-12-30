package app.dayflow.backup.ui

import app.dayflow.backup.BackupCounts
import app.dayflow.backup.BackupProblem
import app.dayflow.backup.BackupSummary
import app.dayflow.backup.ExportFailure
import app.dayflow.backup.LoadOutcome
import app.dayflow.backup.ReminderSync
import app.dayflow.sync.restore.ConfirmRestoreOutcome
import app.dayflow.sync.restore.PrepareOutcome

/**
 * What the Backup and restore screen shows (v2 section 5, prototype `backupPage()`). Picking is [Idle] with
 * [BackupUiState.awaiting] set while the system picker is open; a cancelled picker returns to [Idle] silently.
 */
sealed interface BackupPhase {
    /** The sensitivity card, "Export backup" and "Restore from backup". */
    data object Idle : BackupPhase

    /** Writing the file: both actions are disabled and "Saving backup…" shows. */
    data object Exporting : BackupPhase

    /** The file was written and read back; [counts] is what it holds. */
    data class ExportSaved(val counts: BackupCounts) : BackupPhase

    /**
     * The export ended without a backup for [reason]; nothing on the device changed. "Try again" opens the save picker again, except
     * for [ExportFailure.TooLarge] and [ExportFailure.Unrestorable], where retrying cannot help (see [canRetry]).
     */
    data class ExportFailed(val reason: ExportFailure) : BackupPhase {
        val canRetry: Boolean get() = reason != ExportFailure.TooLarge && reason !is ExportFailure.Unrestorable
    }

    /** Reading and checking the picked file; nothing is written. */
    data object Validating : BackupPhase

    /** The picked file cannot be restored; nothing was written. */
    data class Invalid(val problem: BackupProblem) : BackupPhase

    /** A valid backup's counts and the "Replaces everything" warning; [isConfirming] shows the confirmation dialog. */
    data class Preview(val loaded: LoadOutcome.Loaded, val isConfirming: Boolean = false) : BackupPhase

    /** Signed in: the private copy of the picked file is made and checked. Nothing else has changed. */
    data object Preparing : BackupPhase

    /** Signed in: the restore cannot be confirmed because of [reason]. Nothing has changed. */
    data class NotNow(val reason: String) : BackupPhase

    /**
     * Signed in: the checked private copy, and what replacing the whole account with it means. [export] is a backup saved from
     * the confirmation, [problem] why the confirmed restore did not start, and [isStarting] says that it is about to.
     */
    data class AccountPreview(
        val ready: PrepareOutcome.Ready,
        val isConfirming: Boolean = false,
        val isStarting: Boolean = false,
        val problem: ConfirmRestoreOutcome? = null,
        val export: BackupPhase = Idle,
    ) : BackupPhase

    /** The confirmed replacement is running; Back is disabled (it cannot be cancelled, decision 002 M3). */
    data object Restoring : BackupPhase

    /**
     * Every table was replaced (restore [restoreId] of the coordinator, D-147). [notificationsUnavailable] and
     * [exactTimingUnavailable] were decided after the commit (the restored data wants reminders and the access is
     * missing); each adds its line while the live access is still missing. [reminderSync] Pending adds the owner-approved
     * "Data restored. Reminders will update the next time Dayflow opens." The screen stays until Done.
     */
    data class Restored(
        /** Null after a restore into the account whose private copy could no longer be read. */
        val summary: BackupSummary?,
        val notificationsUnavailable: Boolean,
        val exactTimingUnavailable: Boolean = false,
        val reminderSync: ReminderSync = ReminderSync.Done,
        val restoreId: Long = 0L,
    ) : BackupPhase

    /**
     * The replacement failed and was rolled back: "Your data hasn't changed." [loaded] is the checked backup for "Try
     * again", kept only in this ViewModel: null after the activity was recreated without it, so only Cancel shows.
     */
    data class RestoreFailed(val loaded: LoadOutcome.Loaded?, val restoreId: Long = 0L) : BackupPhase
}

/** The system picker a request opens and a result answers. */
enum class BackupPickerKind { Export, Import }

/** A one-shot request for the host to open a picker; cleared by its [id] once launched. */
data class BackupPickerRequest(val id: Long, val kind: BackupPickerKind, val suggestedName: String)

data class BackupUiState(
    val phase: BackupPhase = BackupPhase.Idle,
    val pickerRequest: BackupPickerRequest? = null,
    /**
     * The picker the screen waits for. A result of the other kind, a repeated result or one that arrives when nothing
     * is awaited (for example after process death) is ignored.
     */
    val awaiting: BackupPickerKind? = null,
) {
    /** The toolbar arrow and system Back act; false only while restoring or about to. */
    val isBackEnabled: Boolean get() = phase !is BackupPhase.Restoring && (phase as? BackupPhase.AccountPreview)?.isStarting != true

    /** Export and restore start only from the Backup page and never while work runs. */
    val canStart: Boolean
        get() = awaiting == null && (
            phase is BackupPhase.Idle || phase is BackupPhase.ExportSaved || phase is BackupPhase.ExportFailed ||
                phase is BackupPhase.Invalid || phase is BackupPhase.NotNow
            )

    /** The result of a restore is shown, or waits behind the question of a logout. */
    val isRestoreOver: Boolean get() = phase is BackupPhase.Restored || phase is BackupPhase.RestoreFailed

    /** The account's questions offer the export over such a result too, which stays as it is ([ExportRun] follows the export). */
    val canExport: Boolean get() = canStart || awaiting == null && isRestoreOver
}
