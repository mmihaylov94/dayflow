package app.dayflow.sync.ui

import app.dayflow.account.AccountScene
import app.dayflow.account.AuthProblem
import app.dayflow.account.accountTest
import app.dayflow.account.refused
import app.dayflow.account.ui.assertPlain
import app.dayflow.sync.SyncStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Which banner shows, and when it is spoken. */
class SyncBannerTest {
    private val statuses = listOf(
        SyncStatus.NotSignedIn, SyncStatus.Synced(SYNCED_AT), SyncStatus.Pending(1), SyncStatus.Syncing, SyncStatus.Offline(1),
        SyncStatus.UpgradeRequired(isNewer = false), SyncStatus.UpgradeRequired(isNewer = true), SyncStatus.Error,
        SyncStatus.ResetRequired(isRunning = true), SyncStatus.ResetRequired(isRunning = false),
    )

    private fun AccountScene.end(problem: AuthProblem) {
        api.account = refused(problem)
        act { refresh() }
    }

    @Test
    fun onlyWhatStopsSyncingHasABanner() = accountTest { test ->
        val shown = statuses.associateWith {
            engine(test, it)
            accounts.bannerCause
        }.filterValues { it != null }
        assertEquals(
            mapOf(
                SyncStatus.Offline(1) to BannerCause.OFFLINE,
                SyncStatus.UpgradeRequired(isNewer = false) to BannerCause.UPGRADE,
                SyncStatus.UpgradeRequired(isNewer = true) to BannerCause.NEWER,
            ),
            shown,
        )
    }

    @Test
    fun theAccountsOwnStateComesFirst() = accountTest { test ->
        end(AuthProblem.SESSION_REVOKED)
        statuses.forEach {
            engine(test, it)
            assertEquals(BannerCause.ENDED, accounts.bannerCause, "$it")
        }
    }

    @Test
    fun aDeletionComesFirstToo() = accountTest { test ->
        end(AuthProblem.ACCOUNT_DELETED)
        statuses.forEach {
            engine(test, it)
            assertEquals(BannerCause.DELETED, accounts.bannerCause, "$it")
        }
    }

    @Test
    fun tasksThatBelongToNoAccountHaveNone() = accountTest(isBound = false) { test ->
        statuses.forEach {
            engine(test, it)
            assertNull(accounts.bannerCause, "$it")
        }
        end(AuthProblem.SESSION_REVOKED)
        assertNull(accounts.bannerCause)
    }

    @Test
    fun theWordsAndButtonsAreTheApprovedOnes() {
        assertEquals(
            listOf(
                "This account is scheduled for deletion. Nothing syncs." to "See details",
                "Your session has ended. Sign in again to sync." to "Sign in again",
                "Update Dayflow to sync. You can keep planning." to null,
                "This version can't sync yet. You can keep planning." to null,
                "Not connected. Your changes stay on this device and sync later." to null,
            ),
            BannerCause.entries.map { it.text to it.action },
        )
        BannerCause.entries.forEach { assertPlain(it.text) }
    }

    /** Offline, the app tries again and again, and the banner goes away for each try. */
    @Test
    fun anotherTryDoesNotMakeItNews() {
        val offline = spokenAfter(null, BannerCause.OFFLINE, SyncState.OFFLINE)
        assertEquals(BannerCause.OFFLINE, offline)
        val trying = spokenAfter(offline, null, SyncState.SYNCING)
        assertEquals(BannerCause.OFFLINE, trying)
        assertNull(spokenAfter(trying, null, SyncState.SYNCED), "after a connection it is news again")
        assertEquals(BannerCause.ENDED, spokenAfter(trying, BannerCause.ENDED, null))
    }
}
