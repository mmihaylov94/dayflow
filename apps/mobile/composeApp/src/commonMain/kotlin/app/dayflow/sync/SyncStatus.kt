package app.dayflow.sync

import app.dayflow.account.BindingState
import app.dayflow.data.SyncOverviewRow
import kotlin.time.Instant

/** What the user is told about synchronization. Counts are distinct changed items, not outbox entries. */
sealed interface SyncStatus {
    data object NotSignedIn : SyncStatus

    data class Synced(val at: Instant?) : SyncStatus

    data class Pending(val count: Int) : SyncStatus

    data object Syncing : SyncStatus

    data class Offline(val count: Int) : SyncStatus

    /** Planning continues, but nothing syncs until the user signs in. [accountDeleted]: the server confirmed the deletion. */
    data class AuthRequired(val accountDeleted: Boolean) : SyncStatus

    /** The server does not take this version: it is too old, or [isNewer] than the service (D-172). */
    data class UpgradeRequired(val isNewer: Boolean) : SyncStatus

    data object Error : SyncStatus

    /** All data has to come from the account again: the engine works on it now ([isRunning]), or a later run will. */
    data class ResetRequired(val isRunning: Boolean) : SyncStatus
}

/** [conflicts] counts the open entries, notices included. */
data class SyncOverview(val status: SyncStatus, val lastSyncedAt: Instant?, val pending: Int, val conflicts: Int)

/** What the engine last saw of the stored session; [accountId] is null when there was none. */
internal class SeenSession(val accountId: String?)

/**
 * The one status that is shown, by priority: what the user has to do comes before what the engine is doing, and that before
 * what is waiting. [session] is null until the first run has looked. A session that is gone does not hide what waits:
 * [SyncOverview.pending] is always counted.
 */
internal fun overviewOf(row: SyncOverviewRow?, isRunning: Boolean, session: SeenSession?): SyncOverview {
    if (row == null) return SyncOverview(SyncStatus.NotSignedIn, null, 0, 0)
    val runtime = SyncRuntime.of(row.runtime)
    val block = SyncBlock.of(runtime.blocked)
    val at = row.lastSyncedAt?.let(Instant::fromEpochMilliseconds)
    val status = when {
        row.bindingState == BindingState.NONE.id -> SyncStatus.NotSignedIn
        block == SyncBlock.DELETED -> SyncStatus.AuthRequired(accountDeleted = true)
        block == SyncBlock.AUTH || session != null && session.accountId == null -> SyncStatus.AuthRequired(accountDeleted = false)
        block == SyncBlock.UPGRADE -> SyncStatus.UpgradeRequired(runtime.newer)
        runtime.reset || runtime.resync -> SyncStatus.ResetRequired(isRunning)
        isRunning -> SyncStatus.Syncing
        block != null || runtime.serverErrors >= SERVER_ERRORS_BEFORE_ERROR -> SyncStatus.Error
        // A full resynchronization did not bring the missing reference either.
        runtime.resyncTried -> SyncStatus.Error
        session != null && session.accountId != row.accountId -> SyncStatus.Error
        runtime.attempt > 0 -> SyncStatus.Offline(row.pending)
        row.pending > 0 -> SyncStatus.Pending(row.pending)
        else -> SyncStatus.Synced(at)
    }
    return SyncOverview(status, at, row.pending, row.conflicts)
}
