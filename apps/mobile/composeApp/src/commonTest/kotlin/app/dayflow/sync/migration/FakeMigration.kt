package app.dayflow.sync.migration

import app.dayflow.backup.BackupCounts
import app.dayflow.backup.BackupFileHandle
import app.dayflow.backup.ExportFailure
import app.dayflow.backup.ExportOutcome
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

internal val COUNTS = BackupCounts(
    tasks = 12, completedTasks = 2, repeatingSeries = 1, subtasks = 3, lists = 2, listItems = 9, tasksWithReminders = 1, hasDraft = false,
    categories = 7, goals = 4,
)

/** Answers as it is told. */
internal class FakeMigration : MigrationActions, SyncNotices {
    override val hasSavedCopy = MutableStateFlow(false)
    override val open = MutableStateFlow(emptyList<SyncNotice>())
    val calls = mutableListOf<String>()
    var exported: suspend () -> ExportOutcome = { ExportOutcome.Failed(ExportFailure.WriteFailed) }
    var hasData: suspend () -> Boolean? = { false }
    var answered: suspend () -> AnswerOutcome = { AnswerOutcome.STORED }
    var onTryAgain: suspend () -> Unit = {}

    override suspend fun accountHasData(): Boolean? {
        calls += "has data"
        return hasData()
    }

    override suspend fun answer(answer: OwnerAnswer): AnswerOutcome {
        calls += "answer $answer"
        return answered()
    }

    override suspend fun tryAgain() {
        calls += "try again"
        onTryAgain()
    }

    override suspend fun exportSavedCopy(target: BackupFileHandle): ExportOutcome {
        calls += "copy ${target.value}"
        return exported()
    }

    override suspend fun dismiss(id: String) = open.update { notices -> notices.filter { it.id != id } }
}
