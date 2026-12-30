package app.dayflow.backup.ui

import app.dayflow.backup.BackupCounts
import app.dayflow.backup.BackupProblem
import app.dayflow.backup.BackupSummary
import app.dayflow.backup.ExportFailure
import app.dayflow.backup.LoadOutcome
import app.dayflow.backup.ReminderSync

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

    /** The confirmed replacement is running; Back is disabled (it cannot be cancelled, decision 002 M3). */
    data object Restoring : BackupPhase

    /**
     * Every table was replaced (restore [restoreId] of the coordinator, D-147). [notificationsUnavailable] and
     * [exactTimingUnavailable] were decided after the commit (the restored data wants reminders and the access is
     * missing); each adds its line while the live access is still missing. [reminderSync] Pending adds the owner-approved
     * "Data restored. Reminders will update the next time Dayflow opens." The screen stays until Done.
     */
    data class Restored(
        val summary: BackupSummary,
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
    /** The toolbar arrow and system Back act; false only while restoring. */
    val isBackEnabled: Boolean get() = phase !is BackupPhase.Restoring

    /** Export and restore start only from the Backup page and never while work runs. */
    val canStart: Boolean
        get() = awaiting == null && (
            phase is BackupPhase.Idle || phase is BackupPhase.ExportSaved || phase is BackupPhase.ExportFailed ||
                phase is BackupPhase.Invalid
            )
}
