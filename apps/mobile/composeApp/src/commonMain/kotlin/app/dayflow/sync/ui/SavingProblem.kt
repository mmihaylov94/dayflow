package app.dayflow.sync.ui

import app.dayflow.account.AccountController
import app.dayflow.account.AccountStatus
import app.dayflow.sync.SyncStatus

/** Why what waits on this device cannot be saved to the account now, for the pages that ask before data is lost. */
internal enum class SavingProblem(val text: String) {
    OFFLINE("There's no connection right now."),
    UPGRADE("Update Dayflow to save them to your account."),
}

/** Null while nothing known stands in the way, and while nobody is signed in. */
internal val AccountController.savingProblem: SavingProblem?
    get() {
        val signedIn = uiState.status as? AccountStatus.SignedIn ?: return null
        val status = overview?.status.takeIf { isBound }
        return when {
            signedIn.isOffline || status is SyncStatus.Offline || status is SyncStatus.ResetRequired && !status.isRunning -> SavingProblem.OFFLINE
            status is SyncStatus.UpgradeRequired && !status.isNewer -> SavingProblem.UPGRADE
            else -> null
        }
    }
