package app.dayflow.sync.restore.ui

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.dayflow.account.ui.PageAction
import app.dayflow.account.ui.PageButton
import app.dayflow.planner.PlannerIcons
import app.dayflow.sync.SyncStatus
import app.dayflow.sync.restore.AccountRestorePhase
import app.dayflow.sync.restore.AccountRestoreState
import app.dayflow.sync.ui.StatusCard
import app.dayflow.sync.ui.StatusLine

/** Test tags of what the Backup page says about a restore into the account. */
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

/** What the Backup page says and offers while a restore is under way, everything but its looks. [isFree]: nothing is being cancelled. */
internal class RestoreCardModel(
    private val state: AccountRestoreState,
    sync: SyncStatus?,
    private val isFree: Boolean,
    private val onCancel: () -> Unit,
    private val onRetry: () -> Unit,
) {
    val line: RestoreLine? = restoreLineOf(state, sync)

    /** How much of the backup has arrived, if that is known. */
    val percent: Int? = state.percent.takeIf { line == RestoreLine.UPLOAD }

    /** Once the account has the backup there is nothing to cancel any more. */
    val actions: List<PageAction> = listOfNotNull(
        PageAction(RestoreText.TRY_AGAIN, isFree, PageAction.Style.PRIMARY, onClick = onRetry).tagged(RestoreTestTags.RETRY)
            .takeIf { line == RestoreLine.ERROR || line == RestoreLine.SPACE || line == RestoreLine.UNSAVED },
        PageAction(RestoreText.CANCEL, isFree, PageAction.Style.PLAIN, onClick = onCancel).tagged(RestoreTestTags.CANCEL).takeIf { state.phase == AccountRestorePhase.UPLOAD },
    )
}

/** The restore under way, first on the Backup page. It is what the user has just started or came to see, so it takes focus. */
@Composable
internal fun RestoreStatus(card: RestoreCardModel) {
    val line = card.line ?: return
    val (title, text) = RestoreText.line(line)
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { focus.requestFocus() }
    }
    StatusCard {
        StatusLine(
            line.icon, title, text,
            Modifier.testTag(RestoreTestTags.STATUS).focusRequester(focus).focusable().semantics { liveRegion = LiveRegionMode.Polite },
        )
        card.percent?.let { Progress(it) }
        card.actions.forEach { PageButton(it, Modifier.fillMaxWidth()) }
    }
}

/** For those who see it and for those who hear it. It is no live region, or every step would be spoken. */
@Composable
private fun Progress(percent: Int) = Column(
    Modifier.fillMaxWidth().clearAndSetSemantics {
        contentDescription = RestoreText.PROGRESS
        progressBarRangeInfo = ProgressBarRangeInfo(percent.toFloat(), 0f..100f)
    },
    verticalArrangement = Arrangement.spacedBy(4.dp),
) {
    LinearProgressIndicator(progress = { percent / 100f }, modifier = Modifier.fillMaxWidth())
    Text(RestoreText.percent(percent), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
