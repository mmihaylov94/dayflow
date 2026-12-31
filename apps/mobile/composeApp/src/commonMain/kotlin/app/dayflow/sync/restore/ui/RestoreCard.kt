package app.dayflow.sync.restore.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.dayflow.account.ui.PageAction
import app.dayflow.account.ui.PageButton
import app.dayflow.planner.PlannerIcons
import app.dayflow.sync.SyncStatus
import app.dayflow.sync.migration.ui.CardStatus
import app.dayflow.sync.migration.ui.UploadProgress
import app.dayflow.sync.restore.AccountRestorePhase
import app.dayflow.sync.restore.AccountRestoreState
import app.dayflow.sync.ui.StatusLine

/** Test tags of what the account card and the Backup page say about a restore into the account. */
object RestoreTestTags {
    const val STATUS = "restore_status"
    const val CANCEL = "restore_cancel"
    const val RETRY = "restore_retry"
    const val EXPORT = "restore_confirm_export"
    const val CONFIRM = "restore_confirm"
}

/** The one line while a restore is under way. */
internal enum class RestoreLine { UPLOAD, WAIT, CANCELLING, DEVICE, WAIT_DEVICE, SPACE, UNSAVED, UPGRADE, NEWER, ERROR }

/** The line for [state], or null without a restore. [sync] is what the engine says of itself, which is never shown beside it. */
internal fun restoreLineOf(state: AccountRestoreState, sync: SyncStatus?): RestoreLine? = when {
    !state.isActive -> null
    state.needsStorage -> RestoreLine.SPACE
    state.isUnsaved -> RestoreLine.UNSAVED
    sync is SyncStatus.UpgradeRequired -> if (sync.isNewer) RestoreLine.NEWER else RestoreLine.UPGRADE
    state.phase == AccountRestorePhase.CANCELLING -> RestoreLine.CANCELLING
    sync == SyncStatus.Error -> RestoreLine.ERROR
    state.phase == AccountRestorePhase.DEVICE -> if (sync is SyncStatus.Offline) RestoreLine.WAIT_DEVICE else RestoreLine.DEVICE
    else -> if (sync is SyncStatus.Offline) RestoreLine.WAIT else RestoreLine.UPLOAD
}

/** Null: a spinner. */
internal val RestoreLine.icon: ImageVector?
    get() = when (this) {
        RestoreLine.UPLOAD, RestoreLine.DEVICE -> null
        RestoreLine.WAIT, RestoreLine.WAIT_DEVICE -> PlannerIcons.CloudOff
        RestoreLine.CANCELLING -> PlannerIcons.Pending
        RestoreLine.NEWER -> PlannerIcons.InfoOutline
        RestoreLine.SPACE, RestoreLine.UNSAVED, RestoreLine.UPGRADE, RestoreLine.ERROR -> PlannerIcons.ErrorOutline
    }

/** What the account card and the Backup page say and offer while a restore is under way, everything but its looks. */
internal class RestoreCardModel(private val state: AccountRestoreState, sync: SyncStatus?, private val onCancel: () -> Unit, private val onRetry: () -> Unit) {
    private val line = restoreLineOf(state, sync)

    val status: CardStatus? = line?.let {
        val (title, text) = RestoreText.line(it)
        CardStatus(it.icon, title, text, state.percent.takeIf { _ -> line == RestoreLine.UPLOAD }, RestoreText.UPLOADING, RestoreTestTags.STATUS)
    }

    /** Once the account has the backup there is nothing to cancel any more. */
    fun actions(isFree: Boolean): List<PageAction> = listOfNotNull(
        PageAction(RestoreText.TRY_AGAIN, isFree, PageAction.Style.PRIMARY, onRetry).tagged(RestoreTestTags.RETRY)
            .takeIf { line == RestoreLine.ERROR || line == RestoreLine.SPACE || line == RestoreLine.UNSAVED },
        PageAction(RestoreText.CANCEL, isFree, PageAction.Style.PLAIN, onCancel).tagged(RestoreTestTags.CANCEL).takeIf { state.phase == AccountRestorePhase.UPLOAD },
    )
}

/** The restore under way on the Backup page, where a new one would be started. */
@Composable
internal fun RestoreStatus(card: RestoreCardModel, isFree: Boolean) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    card.status?.let { status ->
        StatusLine(status.icon, status.title, listOf(status.text), Modifier.testTag(status.tag))
        status.percent?.let { UploadProgress(it, status.progress) }
    }
    card.actions(isFree).forEach { PageButton(it, Modifier.fillMaxWidth()) }
}
