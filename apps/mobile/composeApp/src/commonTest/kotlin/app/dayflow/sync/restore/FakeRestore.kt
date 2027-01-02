package app.dayflow.sync.restore

import app.dayflow.backup.BackupFileHandle
import app.dayflow.backup.ui.FakeBackupActions
import kotlinx.coroutines.flow.MutableStateFlow

/** Answers as it is told, and is where a test puts its [state]. */
internal class FakeRestore : AccountRestoreActions {
    override val state = MutableStateFlow(AccountRestoreState())
    val calls = mutableListOf<String>()
    var prepared: suspend () -> PrepareOutcome = { PrepareOutcome.Ready("one", FakeBackupActions.summary, pending = 2, "sam@example.invalid") }
    var confirmed: suspend () -> ConfirmRestoreOutcome = { ConfirmRestoreOutcome.STARTED }
    var cancelled: suspend () -> CancelOutcome = { CancelOutcome.CANCELLED }
    override suspend fun prepare(source: BackupFileHandle) = prepared().also { calls += "prepare ${source.value}" }
    override suspend fun discard(id: String) {
        calls += "discard $id"
    }
    override suspend fun confirm(id: String) = confirmed().also { calls += "confirm $id" }
    override suspend fun cancel(): CancelOutcome {
        calls += "cancel"
        return cancelled()
    }
}
