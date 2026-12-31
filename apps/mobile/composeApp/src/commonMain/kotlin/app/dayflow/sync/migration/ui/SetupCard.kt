package app.dayflow.sync.migration.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.dayflow.account.ui.PageAction
import app.dayflow.backup.ui.StatusSurface
import app.dayflow.planner.PlannerIcons
import app.dayflow.sync.SyncStatus
import app.dayflow.sync.migration.ChoiceReason
import app.dayflow.sync.migration.MigrationPhase
import app.dayflow.sync.migration.MigrationState
import app.dayflow.sync.migration.SyncNotice

/** Test tags of the set-up and of what the account card says about it and about a restore. */
object SetupTestTags {
    const val START = "setup_start"
    const val CONTINUE = "setup_continue"
    const val CANCEL = "setup_cancel"
    const val RETRY = "setup_retry"
    const val STATUS = "setup_status"
    const val PAGE = "setup_page"
    const val PRIMARY = "setup_page_primary"
    const val SECONDARY = "setup_page_secondary"
    const val USE_ACCOUNT = "setup_use_account"
    const val ADD_DEVICE = "setup_add_device"
    const val SKIP_CONFIRM = "setup_skip_confirm"

    fun notice(kind: SyncNotice.Kind) = "sync_notice_${kind.name.lowercase()}"
}

/** The one line on the account card while a set-up is under way. */
internal enum class SetupLine {
    UPLOAD, WAIT, WAIT_DOWNLOAD, UNSAVED, FINISH, DOWNLOAD, CANCELLING, EXPORT, CHOICE, CHOICE_EMPTY, FRESH_EXPORT, UPGRADE, NEWER, ERROR
}

/**
 * The line for [state], or null while nothing is under way. [sync] is what the engine says of itself: a waiting set-up is
 * neither "Syncing" nor "Not connected" to the user.
 */
internal fun setupLineOf(state: MigrationState, sync: SyncStatus?): SetupLine? {
    val waiting = when (state.phase) {
        MigrationPhase.NONE -> return null
        MigrationPhase.EXPORT -> return if (state.isBackupRenewed) SetupLine.FRESH_EXPORT else SetupLine.EXPORT
        MigrationPhase.CHOICE -> return if (state.reason == ChoiceReason.ACCOUNT_EMPTY) SetupLine.CHOICE_EMPTY else SetupLine.CHOICE
        MigrationPhase.CANCELLING -> SetupLine.CANCELLING
        MigrationPhase.UPLOAD -> SetupLine.WAIT
        MigrationPhase.DOWNLOAD -> if (state.isUnsaved) return SetupLine.UNSAVED else SetupLine.WAIT_DOWNLOAD
    }
    return when (sync) {
        is SyncStatus.UpgradeRequired -> if (sync.isNewer) SetupLine.NEWER else SetupLine.UPGRADE
        SyncStatus.Error -> if (state.phase == MigrationPhase.CANCELLING) waiting else SetupLine.ERROR
        is SyncStatus.Offline -> waiting
        else -> when (state.phase) {
            MigrationPhase.CANCELLING -> waiting
            MigrationPhase.DOWNLOAD -> SetupLine.DOWNLOAD
            else -> if (state.isFinishing) SetupLine.FINISH else SetupLine.UPLOAD
        }
    }
}

/** Null: a spinner. */
internal val SetupLine.icon: ImageVector?
    get() = when (this) {
        SetupLine.UPLOAD, SetupLine.FINISH, SetupLine.DOWNLOAD -> null
        SetupLine.WAIT, SetupLine.WAIT_DOWNLOAD -> PlannerIcons.CloudOff
        SetupLine.CANCELLING, SetupLine.EXPORT -> PlannerIcons.Pending
        SetupLine.CHOICE, SetupLine.CHOICE_EMPTY, SetupLine.NEWER -> PlannerIcons.InfoOutline
        SetupLine.UNSAVED, SetupLine.FRESH_EXPORT, SetupLine.UPGRADE, SetupLine.ERROR -> PlannerIcons.ErrorOutline
    }

/** One status with its icon, title and text. [percent]: how far [progress] is, if that is known. */
internal class CardStatus(
    val icon: ImageVector?,
    val title: String,
    val text: String,
    val percent: Int? = null,
    val progress: String = SetupText.UPLOADING,
    val tag: String = SetupTestTags.STATUS,
)

/**
 * What the account card says and offers about bringing this device's data into the account, everything but its looks. It is
 * only asked while someone is signed in and the data belongs to no account ([hasUnboundData]).
 */
internal class SetupCardModel(private val setup: SetupViewModel, sync: SyncStatus?, private val hasUnboundData: Boolean) {
    private val line = setupLineOf(setup.state, sync)
    private val isIdle = !setup.uiState.isWorking

    val status: CardStatus? = line?.let {
        val (title, text) = SetupText.line(it)
        CardStatus(it.icon, title, text, setup.state.percent.takeIf { _ -> line == SetupLine.UPLOAD })
    }

    val lines: List<String> =
        if (line == null && hasUnboundData) listOf(SetupText.NOT_SET_UP, SetupText.NOT_WITHOUT_CONFIRMATION) else emptyList()

    fun actions(isFree: Boolean): List<PageAction> {
        fun action(label: String, tag: String, isPrimary: Boolean = false, onClick: () -> Unit) =
            PageAction(label, isFree && isIdle, if (isPrimary) PageAction.Style.PRIMARY else PageAction.Style.PLAIN, onClick).tagged(tag)
        val cancel = action(SetupText.CANCEL, SetupTestTags.CANCEL, onClick = setup::cancel).takeUnless { setup.state.isCommitted }
        return when (line) {
            null -> if (hasUnboundData) listOf(action(SetupText.TITLE, SetupTestTags.START, isPrimary = true, onClick = setup::open)) else emptyList()
            SetupLine.EXPORT, SetupLine.CHOICE, SetupLine.CHOICE_EMPTY, SetupLine.FRESH_EXPORT ->
                listOfNotNull(action(SetupText.CONTINUE, SetupTestTags.CONTINUE, isPrimary = true, onClick = setup::goOn), cancel)
            SetupLine.ERROR, SetupLine.UNSAVED -> listOfNotNull(action(SetupText.TRY_AGAIN, SetupTestTags.RETRY, isPrimary = true, onClick = setup::retry), cancel)
            SetupLine.UPLOAD, SetupLine.WAIT, SetupLine.WAIT_DOWNLOAD, SetupLine.FINISH, SetupLine.DOWNLOAD, SetupLine.UPGRADE,
            SetupLine.NEWER,
            -> listOfNotNull(cancel)
            SetupLine.CANCELLING -> emptyList()
        }
    }
}

/** How much has arrived, for those who see it and for those who hear it. It is no live region: the card speaks what lasts. */
@Composable
internal fun UploadProgress(percent: Int, label: String) = Column(
    Modifier.fillMaxWidth().clearAndSetSemantics {
        contentDescription = label
        progressBarRangeInfo = ProgressBarRangeInfo(percent.toFloat(), 0f..100f)
    },
    verticalArrangement = Arrangement.spacedBy(4.dp),
) {
    LinearProgressIndicator(progress = { percent / 100f }, modifier = Modifier.fillMaxWidth())
    Text(SetupText.percent(percent), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private val SyncNotice.Kind.icon: ImageVector
    get() = when (this) {
        SyncNotice.Kind.DONE, SyncNotice.Kind.ACCOUNT_DATA -> PlannerIcons.Check
        SyncNotice.Kind.CANCELLED, SyncNotice.Kind.TOO_LATE, SyncNotice.Kind.ANSWER_LOST, SyncNotice.Kind.RESTORE_CANCELLED,
        SyncNotice.Kind.RESTORE_TOO_LATE, SyncNotice.Kind.RESTORE_KEPT,
        -> PlannerIcons.InfoOutline
        SyncNotice.Kind.REFUSED, SyncNotice.Kind.DAMAGED, SyncNotice.Kind.RESTORE_REFUSED, SyncNotice.Kind.RESTORE_DAMAGED,
        SyncNotice.Kind.RESTORE_PARTIAL, SyncNotice.Kind.CHANGE_NOT_SAVED,
        -> PlannerIcons.ErrorOutline
    }

/** A result that stays until it is dismissed. */
@Composable
internal fun NoticeCard(notice: SyncNotice, onDismiss: () -> Unit) {
    val (title, text) = SetupText.notice(notice)
    val scheme = MaterialTheme.colorScheme
    val isProblem = notice.kind.icon == PlannerIcons.ErrorOutline
    Column(Modifier.testTag(SetupTestTags.notice(notice.kind))) {
        StatusSurface(error = isProblem) {
            Icon(notice.kind.icon, contentDescription = null, tint = if (isProblem) scheme.error else scheme.primary, modifier = Modifier.size(20.dp))
            Column(Modifier.padding(start = 12.dp)) {
                Text(title, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold))
                Text(text, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
            }
        }
        // Outside the merged status, so that it is a button of its own.
        TextButton(onDismiss, Modifier.heightIn(min = 48.dp).semantics { contentDescription = "${SetupText.DISMISS}: $title" }) { Text(SetupText.DISMISS) }
    }
}
