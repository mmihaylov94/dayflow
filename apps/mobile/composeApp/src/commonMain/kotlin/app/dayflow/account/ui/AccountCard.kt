package app.dayflow.account.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.dayflow.account.AccountController
import app.dayflow.planner.LocalTaskDateFormat
import app.dayflow.planner.rememberIs24HourFormat
import app.dayflow.sync.migration.ui.NoticeCard
import app.dayflow.sync.migration.ui.SetupViewModel
import app.dayflow.sync.migration.ui.UploadProgress
import app.dayflow.sync.ui.AccountCardModel
import app.dayflow.sync.ui.ConflictCounts
import app.dayflow.sync.ui.ConflictsRow
import app.dayflow.sync.ui.StatusLine
import app.dayflow.sync.ui.SyncStatusLine
import app.dayflow.sync.ui.SyncTimes
import app.dayflow.sync.ui.rememberStatusSpeech
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone

/**
 * The "Dayflow account" card on Profile (V3-14, V3-16; dev only): who is signed in, one status of synchronization, what can
 * be done about it, and the conflicts. It asks for the account each time it opens. Log out is Profile's own row.
 */
@Composable
internal fun AccountCard(
    accounts: AccountController,
    conflicts: ConflictCounts,
    today: LocalDate,
    onOpenConflicts: () -> Unit,
    onExportBackup: (() -> Unit)?,
    setup: SetupViewModel? = null,
) {
    LaunchedEffect(accounts) { accounts.refresh() }
    val times = SyncTimes(LocalTaskDateFormat.current, rememberIs24HourFormat(), TimeZone.currentSystemDefault(), today)
    val model = AccountCardModel(accounts, conflicts, times, setup, onExportBackup)
    val onSyncAsked = rememberStatusSpeech(model)
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                AccountText.ACCOUNT,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.semantics { heading() },
            )
            model.title?.let { Text(it, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)) }
            model.notice?.let { AccountNote(it, isError = true) }
            model.sync?.let { SyncStatusLine(it) }
            model.setupStatus?.let { status ->
                StatusLine(status.icon, status.title, listOf(status.text), Modifier.testTag(status.tag))
                status.percent?.let { UploadProgress(it, status.progress) }
            }
            model.lines.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
            model.notices.forEach { notice -> key(notice.id) { NoticeCard(notice) { setup?.dismissNotice(notice.id) } } }
            model.progress?.let { AccountProgressNote(it) }
            model.actions.forEach { action ->
                val shown = if (action.label != AccountText.SYNC_NOW) action else PageAction(action.label, action.isEnabled, action.style) {
                    onSyncAsked()
                    action.onClick()
                }
                PageButton(shown, Modifier.fillMaxWidth())
            }
            model.conflictsRow?.let { ConflictsRow(it, onOpenConflicts) }
        }
    }
}
