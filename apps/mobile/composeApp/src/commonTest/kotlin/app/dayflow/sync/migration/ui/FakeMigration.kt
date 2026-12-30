package app.dayflow.sync.migration.ui

import app.dayflow.backup.BackupCounts
import app.dayflow.backup.BackupFileHandle
import app.dayflow.backup.ExportFailure
import app.dayflow.backup.ExportOutcome
import app.dayflow.sync.migration.CancelOutcome
import app.dayflow.sync.migration.ConfirmOutcome
import app.dayflow.sync.migration.MigrationActions
import app.dayflow.sync.migration.MigrationChoice
import app.dayflow.sync.migration.MigrationLook
import app.dayflow.sync.migration.MigrationPhase
import app.dayflow.sync.migration.MigrationState
import app.dayflow.sync.migration.SyncNotice
import app.dayflow.sync.migration.SyncNotices
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

internal val COUNTS = BackupCounts(
    tasks = 12, completedTasks = 2, repeatingSeries = 1, subtasks = 3, lists = 2, listItems = 9, tasksWithReminders = 1, hasDraft = false,
    categories = 7, goals = 4,
)

/** Answers as it is told and keeps the state that the real one would store. */
internal class FakeMigration : MigrationActions, SyncNotices {
    override val state = MutableStateFlow(MigrationState())
    override val open = MutableStateFlow(emptyList<SyncNotice>())
    val calls = mutableListOf<String>()
    var look: suspend () -> MigrationLook = { MigrationLook.Ready("sam@example.invalid", COUNTS, hasAccountData = false) }
    var confirmed: suspend () -> ConfirmOutcome = { ConfirmOutcome.Started }
    var exported: suspend () -> ExportOutcome = { ExportOutcome.Failed(ExportFailure.WriteFailed) }
    var cancelled = CancelOutcome.CANCELLED

    override suspend fun look(): MigrationLook {
        calls += "look"
        return look.invoke()
    }

    override suspend fun confirm(choice: MigrationChoice): ConfirmOutcome {
        calls += "confirm $choice"
        val isAgain = state.value.phase == MigrationPhase.CHOICE
        return confirmed().also {
            if (it == ConfirmOutcome.Started) state.value = MigrationState(if (isAgain) MigrationPhase.UPLOAD else MigrationPhase.EXPORT, choice)
        }
    }

    override suspend fun export(target: BackupFileHandle): ExportOutcome {
        calls += "export ${target.value}"
        return exported().also { if (it is ExportOutcome.Exported) goOn() }
    }

    override suspend fun skipExport() {
        calls += "skip"
        goOn()
    }

    private fun goOn() = state.update { it.copy(phase = MigrationPhase.UPLOAD) }

    override suspend fun cancel(): CancelOutcome {
        calls += "cancel"
        state.value = MigrationState(if (cancelled == CancelOutcome.CANCELLED) MigrationPhase.NONE else MigrationPhase.CANCELLING)
        return cancelled
    }

    override suspend fun exportSavedCopy(target: BackupFileHandle): ExportOutcome {
        calls += "copy ${target.value}"
        return exported()
    }

    override suspend fun dismiss(id: String) = open.update { notices -> notices.filter { it.id != id } }
}
