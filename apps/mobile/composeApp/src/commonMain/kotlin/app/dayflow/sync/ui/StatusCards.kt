package app.dayflow.sync.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.dayflow.account.SetupFailure
import app.dayflow.account.ui.AccountText
import app.dayflow.account.ui.PageAction
import app.dayflow.account.ui.PageButton
import app.dayflow.backup.ui.StatusSurface
import app.dayflow.planner.MenuRow
import app.dayflow.planner.PlannerIcons
import app.dayflow.sync.migration.SyncNotice

/** Test tags of the cards about the account's data. */
object StatusTestTags {
    const val FAILURE = "setup_failure"
    const val TRY_AGAIN = "setup_failure_retry"
    const val EXPORT = "setup_failure_export"

    fun notice(kind: SyncNotice.Kind) = "sync_notice_${kind.name.lowercase()}"
}

/** One status with its icon, read as one. [icon]: null for a spinner. */
@Composable
internal fun StatusLine(icon: ImageVector?, title: String, text: String, modifier: Modifier = Modifier) = Row(
    modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
) {
    val scheme = MaterialTheme.colorScheme
    if (icon == null) {
        CircularProgressIndicator(Modifier.padding(top = 2.dp).size(20.dp).clearAndSetSemantics {}, strokeWidth = 2.5.dp)
    } else {
        Icon(
            icon, contentDescription = null, tint = scheme.primary,
            modifier = Modifier.padding(top = 2.dp).size(20.dp),
        )
    }
    Column(Modifier.padding(start = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold), color = scheme.onSurface)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
    }
}

/** A card of its own on the page, for a [StatusLine] and what belongs to it. */
@Composable
internal fun StatusCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) = Surface(
    shape = RoundedCornerShape(12.dp),
    color = MaterialTheme.colorScheme.surfaceVariant,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    modifier = modifier.fillMaxWidth(),
) { Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { content() } }

/**
 * The one card about a failure to bring this device's data into its account, the same on Profile, Weekly and the Backlog (AS9).
 * It goes by itself when that has worked. [onExport]: null where no backup can be made.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FailureCard(failure: SetupFailure, onTryAgain: () -> Unit, onExport: (() -> Unit)?) = StatusCard(Modifier.testTag(StatusTestTags.FAILURE)) {
    StatusLine(PlannerIcons.ErrorOutline, FailureText.TITLE, FailureText.reason(failure))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PageButton(PageAction(FailureText.TRY_AGAIN, style = PageAction.Style.PRIMARY, onClick = onTryAgain).tagged(StatusTestTags.TRY_AGAIN))
        onExport?.let { PageButton(PageAction(AccountText.EXPORT_BACKUP, onClick = it).tagged(StatusTestTags.EXPORT)) }
    }
}

/** Opens the changes that could not be combined; nothing while there are none. Only what waits for a decision has a badge. */
@Composable
internal fun ConflictsRow(counts: ConflictCounts, onOpen: () -> Unit) {
    val summary = ConflictsText.summary(counts) ?: return
    MenuRow(ConflictsText.REVIEW, onOpen, PlannerIcons.ErrorOutline, detail = summary, badge = counts.conflicts.takeIf { it > 0 }?.toString())
}

internal val SyncNotice.Kind.icon: ImageVector
    get() = when (this) {
        SyncNotice.Kind.TOO_LATE, SyncNotice.Kind.RESTORE_CANCELLED, SyncNotice.Kind.RESTORE_TOO_LATE, SyncNotice.Kind.RESTORE_KEPT -> PlannerIcons.InfoOutline
        SyncNotice.Kind.ANSWER_LOST, SyncNotice.Kind.RESTORE_REFUSED, SyncNotice.Kind.RESTORE_DAMAGED, SyncNotice.Kind.RESTORE_PARTIAL,
        SyncNotice.Kind.CHANGE_NOT_SAVED,
        -> PlannerIcons.ErrorOutline
    }

/** Something is missing or was not done, so the planner points to it as well. */
internal val SyncNotice.Kind.isProblem: Boolean get() = icon == PlannerIcons.ErrorOutline

/** A result that stays until it is dismissed. */
@Composable
internal fun NoticeCard(notice: SyncNotice, onDismiss: () -> Unit) {
    val (title, text) = NoticeText.notice(notice)
    val scheme = MaterialTheme.colorScheme
    val isProblem = notice.kind.isProblem
    Column(Modifier.testTag(StatusTestTags.notice(notice.kind))) {
        StatusSurface(error = isProblem) {
            Icon(notice.kind.icon, contentDescription = null, tint = if (isProblem) scheme.error else scheme.primary, modifier = Modifier.size(20.dp))
            Column(Modifier.padding(start = 12.dp)) {
                Text(title, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold))
                Text(text, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
            }
        }
        // Outside the merged status, so that it is a button of its own.
        TextButton(onDismiss, Modifier.heightIn(min = 48.dp).semantics { contentDescription = "${NoticeText.DISMISS}: $title" }) { Text(NoticeText.DISMISS) }
    }
}
