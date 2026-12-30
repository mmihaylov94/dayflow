package app.dayflow.sync.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.dayflow.account.AccountController
import app.dayflow.account.AccountNotice
import app.dayflow.account.AccountStatus
import app.dayflow.account.ui.AccountText
import app.dayflow.account.ui.FirstSyncText
import app.dayflow.account.ui.PageAction
import app.dayflow.planner.PlannerIcons
import app.dayflow.sync.migration.MigrationPhase
import app.dayflow.sync.migration.SyncNotice
import app.dayflow.sync.migration.ui.CardStatus
import app.dayflow.sync.migration.ui.SetupCardModel
import app.dayflow.sync.migration.ui.SetupText
import app.dayflow.sync.migration.ui.SetupViewModel
import app.dayflow.planner.PoliteAnnouncement
import kotlinx.coroutines.delay

/** One status with what it means. */
internal class ShownSync(val state: SyncState, val title: String, val details: List<String>)

/** The row that opens the conflicts. [badge] counts only what waits for a decision; null shows none. */
internal class ShownConflicts(val summary: String, val badge: Int?) {
    val spoken: String get() = "${ConflictsText.TITLE}, $summary"
}

/**
 * Everything the account card on Profile shows and does for the state of [accounts], but its looks (V3-16). [conflicts] are
 * the open entries, shown whatever the account's state is, because an entry may hold the only copy of a change.
 * [onExportBackup] opens the Backup page; null where there is none. [setup] brings this device's data into the account.
 */
internal class AccountCardModel(
    private val accounts: AccountController,
    private val conflicts: ConflictCounts,
    private val times: SyncTimes,
    private val setup: SetupViewModel? = null,
    private val onExportBackup: (() -> Unit)?,
) {
    private val status = accounts.uiState.status
    private val isIdle = !accounts.uiState.isSigningOut
    private val isBound = accounts.isBound
    private val pending = accounts.overview?.pending ?: 0

    val title: String? = when (status) {
        AccountStatus.Loading -> null
        AccountStatus.NotSignedIn -> AccountText.NOT_SIGNED_IN
        is AccountStatus.SignedIn -> status.email?.let { if (isBound) it else AccountText.signedInAs(it) } ?: AccountText.SIGNED_IN
        is AccountStatus.Ended -> AccountText.SESSION_ENDED
        is AccountStatus.Deleted -> AccountText.DELETION_SCHEDULED
    }

    /** What went wrong with the last sign-in. */
    val notice: String? = accounts.uiState.notice?.let { AccountText.noticeOnProfile(it) }

    private val restoreCard = setup?.takeIf { status is AccountStatus.SignedIn && isBound }?.restoreCard(accounts.overview?.status)

    /** Hidden while a restore is under way: nothing is synchronized until it has ended, and it has a line of its own. */
    val sync: ShownSync? = accounts.syncState?.takeIf { restoreCard == null }?.let { state ->
        accounts.overview?.let { ShownSync(state, SyncText.title(state, it.pending), SyncText.details(state, it, times)) }
    }

    private val setupCard = setup?.takeIf { status is AccountStatus.SignedIn && !isBound }
        ?.let { SetupCardModel(it, accounts.overview?.status, accounts.hasUnboundData) }

    /** How far this device's data is on its way into the account, or a backup on its way there. */
    val setupStatus: CardStatus? = restoreCard?.status ?: setupCard?.status

    /** Results that stay until they are dismissed. */
    val notices: List<SyncNotice> = setup?.openNotices.orEmpty()

    val lines: List<String> = when (status) {
        AccountStatus.Loading -> emptyList()
        AccountStatus.NotSignedIn -> listOfNotNull(
            AccountText.PLAN_WITHOUT,
            (if (setup == null) EXISTING else SetupText.SIGNED_OUT).takeIf { accounts.hasUnboundData },
        )
        is AccountStatus.SignedIn -> listOfNotNull(
            AccountText.EMAIL_UNKNOWN.takeIf { status.email == null },
            EXISTING.takeIf { setup == null && accounts.hasUnboundData },
        ) + setupCard?.lines.orEmpty()
        is AccountStatus.Ended ->
            if (!status.isAccountReadable) listOf(AccountText.ACCOUNT_UNREADABLE, AccountText.TASKS_STAY)
            else listOfNotNull(
                // The email belongs to somebody else's account now, so it is no way back.
                AccountText.signInAgainWith(status.email, syncs = isBound)
                    .takeIf { accounts.uiState.notice != AccountNotice.REFUSED_NEW_ACCOUNT },
                AccountText.NOTHING_REMOVED,
                SyncText.afterSignIn(pending).takeIf { isBound && pending > 0 },
                SetupText.AFTER_SIGN_IN.takeIf { !isBound && setup != null && setup.state.phase != MigrationPhase.NONE },
            )
        is AccountStatus.Deleted -> listOf(
            AccountText.deletedBody(status.email),
            if (isBound) AccountText.DELETED_KEEPS_DATA else AccountText.TASKS_STAY,
        )
    }

    /** "Logging out…". The removal of data has the Log out question's own step. */
    val progress: String? = AccountText.SIGNING_OUT.takeIf { !isIdle && accounts.uiState.logout == null }

    val actions: List<PageAction> = buildList {
        fun offer(label: String, isEnabled: Boolean = isIdle, isPrimary: Boolean = false, onClick: () -> Unit) =
            add(PageAction(label, isEnabled, if (isPrimary) PageAction.Style.PRIMARY else PageAction.Style.PLAIN, onClick))

        fun export() {
            if (isBound && onExportBackup != null) offer(AccountText.EXPORT_BACKUP, onClick = onExportBackup)
        }
        when (status) {
            AccountStatus.Loading -> Unit
            AccountStatus.NotSignedIn -> offer(AccountText.START, isPrimary = true, onClick = accounts::open)
            is AccountStatus.SignedIn -> {
                if (isBound) offer(AccountText.SYNC_NOW, isIdle && canSync(), isPrimary = true, onClick = accounts::syncNow)
                restoreCard?.let { addAll(it.actions(isIdle && setup?.mayCancelRestore == true)) }
                setupCard?.let { addAll(it.actions(isIdle)) }
                offer(AccountText.MANAGE_ACCOUNT) { accounts.openAccount() }
            }
            is AccountStatus.Ended -> {
                offer(AccountText.SIGN_IN_AGAIN, isPrimary = true, onClick = accounts::open)
                export()
            }
            is AccountStatus.Deleted -> {
                offer(AccountText.SIGN_IN_TO_CANCEL, isPrimary = true, onClick = accounts::open)
                export()
            }
        }
    }

    val conflictsRow: ShownConflicts? = ConflictsText.summary(conflicts)?.let { ShownConflicts(it, conflicts.conflicts.takeIf { n -> n > 0 }) }

    /** A synchronization goes on, whoever asked for it. */
    val isSyncing: Boolean get() = accounts.isSyncAsked || sync?.state == SyncState.SYNCING || sync?.state == SyncState.RESETTING

    private fun canSync() = sync != null && !isSyncing

    /** The status when it lasts; null while it only comes and goes, as syncing does and what waits for it. */
    val lasting: String? = when (status) {
        is AccountStatus.Ended, is AccountStatus.Deleted -> title
        else -> setupStatus?.title ?: sync?.takeIf { it.state.isLasting }?.title
    }

    /**
     * What a screen reader is told now; null for nothing. [told] is the lasting status it knows. A Sync now that the user
     * asked for ([isAsked]) says how it ended, news or not.
     */
    fun news(told: String?, isAsked: Boolean): String? = when {
        isAsked -> if (isSyncing) null else lasting ?: sync?.title
        // The usual state, reached by a run that nobody waited for.
        told == null && sync?.state == SyncState.SYNCED -> null
        else -> lasting.takeIf { it != told }
    }

    private companion object {
        const val EXISTING = FirstSyncText.EXISTING_DATA
    }
}

private val SyncState.isLasting: Boolean
    get() = when (this) {
        SyncState.PENDING, SyncState.SYNCING, SyncState.RESETTING -> false
        SyncState.SYNCED, SyncState.OFFLINE, SyncState.UPGRADE, SyncState.NEWER, SyncState.ERROR, SyncState.RESET_WAITING -> true
    }

/** Null: a spinner. */
internal val SyncState.icon: ImageVector?
    get() = when (this) {
        SyncState.SYNCED -> PlannerIcons.Check
        SyncState.PENDING, SyncState.RESET_WAITING -> PlannerIcons.Pending
        SyncState.SYNCING, SyncState.RESETTING -> null
        SyncState.OFFLINE -> PlannerIcons.CloudOff
        SyncState.NEWER -> PlannerIcons.InfoOutline
        SyncState.UPGRADE, SyncState.ERROR -> PlannerIcons.ErrorOutline
    }

/** The status with its icon, read as one. It is no live region, because it also shows what comes and goes: [rememberStatusSpeech]. */
@Composable
internal fun SyncStatusLine(sync: ShownSync) = StatusLine(sync.state.icon, sync.title, sync.details)

/** [icon]: null for a spinner. */
@Composable
internal fun StatusLine(icon: ImageVector?, title: String, details: List<String>, modifier: Modifier = Modifier) = Row(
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
        Text(title, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold))
        details.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant) }
    }
}

/** Opens the conflicts, as the other rows on Profile open their pages. */
@Composable
internal fun ConflictsRow(row: ShownConflicts, onOpen: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        onClick = onOpen,
        shape = RoundedCornerShape(12.dp),
        color = scheme.surface,
        border = BorderStroke(1.dp, scheme.outline.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth().clearAndSetSemantics {
            role = Role.Button
            contentDescription = row.spoken
            onClick { onOpen(); true }
        },
    ) {
        Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 13.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(ConflictsText.TITLE, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium))
                Text(row.summary, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
            }
            if (row.badge != null) {
                Surface(shape = CircleShape, color = scheme.primary, contentColor = scheme.onPrimary) {
                    Text(
                        row.badge.toString(),
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }
            Icon(
                PlannerIcons.ChevronRight, contentDescription = null, tint = scheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp).size(20.dp),
            )
        }
    }
}

/**
 * Speaks each lasting change of the status politely and once, and the result of the user's own Sync now. The status on
 * arrival is no change. Returns what to call when the user asks for a sync.
 */
@Composable
internal fun rememberStatusSpeech(model: AccountCardModel): () -> Unit {
    var isAsked by rememberSaveable { mutableStateOf(false) }
    var told by rememberSaveable { mutableStateOf(model.lasting) }
    var spoken by rememberSaveable { mutableStateOf<String?>(null) }
    val lasting = model.lasting
    val news = model.news(told, isAsked)
    LaunchedEffect(news, lasting) {
        // What is waiting is counted a moment after a run ends, and what is gone by then was no lasting change.
        if (news != null) delay(SETTLE_MILLIS)
        told = lasting ?: told
        if (news == null) return@LaunchedEffect
        isAsked = false
        spoken = news
    }
    LaunchedEffect(spoken) {
        if (spoken == null) return@LaunchedEffect
        delay(SPOKEN_MILLIS)
        spoken = null
    }
    PoliteAnnouncement(spoken)
    return { isAsked = true }
}

private const val SETTLE_MILLIS = 300L
/** Long enough for a screen reader to notice what is spoken. */
internal const val SPOKEN_MILLIS = 1_500L
