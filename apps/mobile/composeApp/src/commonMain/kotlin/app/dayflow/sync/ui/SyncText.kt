package app.dayflow.sync.ui

import app.dayflow.account.AccountController
import app.dayflow.account.AccountStatus
import app.dayflow.planner.TaskDateFormat
import app.dayflow.sync.SyncOverview
import app.dayflow.sync.SyncStatus
import kotlin.time.Instant
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime

/**
 * What the account card says about synchronization while someone is signed in and the tasks belong to the account. The ended
 * session and the deleted account are statuses of the account itself. [NEWER]: this version is ahead of the service, while
 * [UPGRADE] is behind it.
 */
internal enum class SyncState { SYNCED, PENDING, SYNCING, OFFLINE, UPGRADE, NEWER, ERROR, RESETTING, RESET_WAITING }

/** Null while there is nothing to say: nobody is signed in, the tasks belong to no account, or nothing is known yet. */
internal val AccountController.syncState: SyncState?
    get() {
        val signedIn = uiState.status as? AccountStatus.SignedIn
        if (signedIn == null || !isBound) return null
        return when (val status = overview?.status) {
            null, SyncStatus.NotSignedIn -> null
            is SyncStatus.Synced -> SyncState.SYNCED
            is SyncStatus.Pending -> SyncState.PENDING
            SyncStatus.Syncing -> SyncState.SYNCING
            is SyncStatus.Offline -> SyncState.OFFLINE
            // The account is still being asked whether the session really ended, so nothing may look synced.
            is SyncStatus.AuthRequired -> if (isSyncAsked) SyncState.SYNCING else if (signedIn.isOffline) SyncState.OFFLINE else SyncState.ERROR
            is SyncStatus.UpgradeRequired -> if (status.isNewer) SyncState.NEWER else SyncState.UPGRADE
            SyncStatus.Error -> SyncState.ERROR
            is SyncStatus.ResetRequired -> if (status.isRunning) SyncState.RESETTING else SyncState.RESET_WAITING
        }
    }

/** When the last synchronization was, on the device's clock. */
internal class SyncTimes(
    private val format: TaskDateFormat,
    private val is24Hour: Boolean,
    private val zone: TimeZone,
    private val today: LocalDate,
) {
    fun lastSynced(at: Instant?): String {
        if (at == null) return "Not synced yet."
        val local = at.toLocalDateTime(zone)
        val day = when (local.date) {
            today -> "today"
            today.minus(1, DateTimeUnit.DAY) -> "yesterday"
            else -> format.dayMonth(local.date, withYear = local.date.year != today.year)
        }
        return "Last synced $day at ${format.time(local.time, is24Hour)}."
    }
}

/** The words about synchronization on the account card, as approved in the prototype (V3-16). */
internal object SyncText {
    const val NOT_CONNECTED = "Not connected"
    const val UPGRADE = "Update Dayflow to sync"
    const val NEWER = "This version can't sync yet"
    const val ERROR = "Couldn't sync"

    /** What the user can do about a replacement that waits: text may be open that has no other place yet. */
    const val SAVE_OPEN = "If a task, goal, list or category is still open, save it or discard it, then try again."

    fun changes(count: Int): String = if (count == 1) "1 change" else "$count changes"

    fun title(state: SyncState, pending: Int): String = when (state) {
        SyncState.SYNCED -> "Up to date"
        SyncState.PENDING -> "${changes(pending)} waiting to sync"
        SyncState.SYNCING -> "Syncing…"
        SyncState.OFFLINE -> NOT_CONNECTED
        SyncState.UPGRADE -> UPGRADE
        SyncState.NEWER -> NEWER
        SyncState.ERROR -> ERROR
        SyncState.RESETTING -> "Updating from your account…"
        SyncState.RESET_WAITING -> "Waiting to update from your account"
    }

    /** The lines under the title. */
    fun details(state: SyncState, overview: SyncOverview, times: SyncTimes): List<String> {
        val lastSynced = times.lastSynced(overview.lastSyncedAt)
        val kept = keptHere(overview.pending)
        return when (state) {
            SyncState.SYNCED, SyncState.PENDING, SyncState.SYNCING -> listOf(lastSynced)
            SyncState.OFFLINE -> listOf(whenOnline(overview.pending), lastSynced)
            SyncState.UPGRADE -> listOf("This version can't sync any more. You can keep planning.$kept")
            SyncState.NEWER -> listOf(
                "It's newer than the Dayflow service. Syncing starts by itself once the service is updated. You can keep planning.$kept",
            )
            SyncState.ERROR -> listOf("Something went wrong. Dayflow will try again by itself.$kept", lastSynced)
            SyncState.RESETTING -> listOf("Dayflow is getting all your tasks again. You can keep planning.$kept")
            SyncState.RESET_WAITING -> listOf(
                "Dayflow needs to get all your tasks again and starts when you're back online. You can keep planning.$kept",
            )
        }
    }

    /** What waits on a device whose session has ended. */
    fun afterSignIn(pending: Int): String = "${changes(pending)} will sync after you sign in."

    private fun whenOnline(pending: Int): String = when (pending) {
        0 -> "Dayflow will sync when you're back online."
        1 -> "Your change will sync when you're back online."
        else -> "Your $pending changes will sync when you're back online."
    }

    private fun keptHere(pending: Int): String = when (pending) {
        0 -> ""
        1 -> " Your change is kept on this device."
        else -> " Your $pending changes are kept on this device."
    }

    /** Why the last changes cannot sync now, for the pages that ask before data is lost; null while nothing stands in the way. */
    fun problem(state: SyncState?): String? = when (state) {
        SyncState.OFFLINE, SyncState.UPGRADE, SyncState.NEWER, SyncState.ERROR, SyncState.RESET_WAITING -> title(state, pending = 0)
        null, SyncState.SYNCED, SyncState.PENDING, SyncState.SYNCING, SyncState.RESETTING -> null
    }
}
