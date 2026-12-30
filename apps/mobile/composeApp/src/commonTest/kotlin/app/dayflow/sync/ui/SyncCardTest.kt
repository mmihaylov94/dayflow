package app.dayflow.sync.ui

import app.dayflow.account.AccountNotice
import app.dayflow.account.AccountPage
import app.dayflow.account.AccountScene
import app.dayflow.account.AccountStatus
import app.dayflow.account.AuthProblem
import app.dayflow.account.AuthResult
import app.dayflow.account.SAM
import app.dayflow.account.SignInOutcome
import app.dayflow.account.StoredCredential
import app.dayflow.account.accountTest
import app.dayflow.account.refused
import app.dayflow.account.ui.AccountText
import app.dayflow.account.ui.PageAction
import app.dayflow.account.ui.assertPlain
import app.dayflow.planner.PlannerIcons
import app.dayflow.sync.SyncOverview
import app.dayflow.sync.SyncStatus
import app.dayflow.testing.ACCOUNT_A
import app.dayflow.testing.ACCOUNT_B
import app.dayflow.testing.EnglishTaskDateFormat
import app.dayflow.testing.FakeAuthApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant
import kotlinx.coroutines.awaitCancellation
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone

private const val EXISTING = "The tasks on this device stay only here: nothing is uploaded. " +
    "Adding them to your account comes in a later version of Dayflow."
private const val NOTHING_REMOVED = "You can keep planning, and nothing on this device was removed."

/** The account card on Profile: each state with its words and its buttons. */
class SyncCardTest {
    private var exports = 0

    private fun AccountScene.card(conflicts: Int = 0, notices: Int = 0) =
        AccountCardModel(accounts, ConflictCounts(conflicts, notices), TIMES) { exports++ }

    private fun AccountCardModel.texts() = listOfNotNull(title, notice, sync?.title, progress, conflictsRow?.summary, conflictsRow?.spoken) +
        sync?.details.orEmpty() + lines + actions.labels

    private fun AccountScene.restartAs(credential: StoredCredential) {
        store.credential = credential
        restart()
    }

    // ---- Signed in ----

    @Test
    fun everyStatusOfASignedInAccountHasItsWords() = accountTest { test ->
        val last = "Last synced today at 14:05."
        val more = "You can keep planning."
        fun check(status: SyncStatus, pending: Int, state: SyncState, title: String, vararg details: String, canSync: Boolean = true) {
            engine(test, status, pending)
            val card = card()
            val shown = assertNotNull(card.sync, "$status")
            assertEquals(listOf(state, title, details.toList()), listOf(shown.state, shown.title, shown.details))
            assertEquals(SAM, card.title)
            assertEquals(emptyList(), card.lines)
            assertEquals(listOf("Sync now", "Manage account"), card.actions.labels)
            assertEquals(listOf(canSync, true), card.actions.map { it.isEnabled }, "$status")
            card.texts().forEach(::assertPlain)
        }
        check(SyncStatus.Synced(SYNCED_AT), 0, SyncState.SYNCED, "Up to date", last)
        check(SyncStatus.Pending(3), 3, SyncState.PENDING, "3 changes waiting to sync", last)
        check(SyncStatus.Pending(1), 1, SyncState.PENDING, "1 change waiting to sync", last)
        check(SyncStatus.Syncing, 3, SyncState.SYNCING, "Syncing…", last, canSync = false)
        check(SyncStatus.Offline(0), 0, SyncState.OFFLINE, "Not connected", "Dayflow will sync when you're back online.", last)
        check(SyncStatus.Offline(1), 1, SyncState.OFFLINE, "Not connected", "Your change will sync when you're back online.", last)
        check(SyncStatus.Offline(3), 3, SyncState.OFFLINE, "Not connected", "Your 3 changes will sync when you're back online.", last)
        check(
            SyncStatus.UpgradeRequired(isNewer = false), 3, SyncState.UPGRADE, "Update Dayflow to sync",
            "This version can't sync any more. $more Your 3 changes are kept on this device.",
        )
        check(
            SyncStatus.UpgradeRequired(isNewer = true), 3, SyncState.NEWER, "This version can't sync yet",
            "It's newer than the Dayflow service. Syncing starts by itself once the service is updated. $more Your 3 changes are kept on this device.",
        )
        check(
            SyncStatus.Error, 1, SyncState.ERROR, "Couldn't sync",
            "Something went wrong. Dayflow will try again by itself. Your change is kept on this device.", last,
        )
        // Nobody asked for a sync here: the engine started it.
        check(
            SyncStatus.ResetRequired(isRunning = true), 0, SyncState.RESETTING, "Updating from your account…",
            "Dayflow is getting all your tasks again. $more", canSync = false,
        )
        check(
            SyncStatus.ResetRequired(isRunning = false), 0, SyncState.RESET_WAITING, "Waiting to update from your account",
            "Dayflow needs to get all your tasks again and starts when you're back online. $more",
        )
    }

    @Test
    fun noStateHasAnInternalWord() {
        val overview = SyncOverview(SyncStatus.Syncing, SYNCED_AT, pending = 0, conflicts = 0)
        SyncState.entries.forEach { state ->
            (0..2).forEach { n -> (SyncText.details(state, overview.copy(pending = n), TIMES) + SyncText.title(state, n)).forEach(::assertPlain) }
        }
    }

    @Test
    fun theLastSyncIsTodayYesterdayOrADate() {
        fun at(time: Instant?) = TIMES.lastSynced(time)
        assertEquals("Not synced yet.", at(null))
        assertEquals("Last synced yesterday at 14:05.", at(SYNCED_AT - 1.days))
        assertEquals("Last synced ${EnglishTaskDateFormat.dayMonth(LocalDate(2026, 12, 26), withYear = false)} at 14:05.", at(SYNCED_AT - 2.days))
        assertEquals("Last synced ${EnglishTaskDateFormat.dayMonth(LocalDate(2025, 12, 28), withYear = true)} at 14:05.", at(SYNCED_AT - 365.days))
        // Midnight of the device's own clock is what counts.
        val sofia = SyncTimes(EnglishTaskDateFormat, is24Hour = true, TimeZone.of("Europe/Sofia"), LocalDate(2026, 12, 29))
        assertEquals("Last synced today at 00:30.", sofia.lastSynced(Instant.parse("2026-12-28T22:30:00Z")))
    }

    @Test
    fun aFirstSyncThatWasNeverDoneSaysSo() = accountTest { test ->
        engine(test, SyncStatus.Pending(2), pending = 2, at = null)
        assertEquals(listOf("Not synced yet."), card().sync?.details)
    }

    @Test
    fun syncNowRunsOnceAndSpeaksItsResultOnce() = accountTest { test ->
        engine(test, SyncStatus.Pending(1), pending = 1)
        sync.calls.clear()
        sync.onRun = { awaitCancellation() }
        assertNull(card().news(told = "Up to date", isAsked = false), "the count is no news")
        act { card().actions.tap("Sync now") }
        assertEquals(listOf("run MANUAL"), sync.calls)
        assertFalse(card().actions.first().isEnabled)
        assertNull(card().news(told = "Up to date", isAsked = true), "it goes on")
        act { syncNow() }
        assertEquals(listOf("run MANUAL"), sync.calls)

        restart()
        engine(test, SyncStatus.Synced(SYNCED_AT))
        assertEquals("Up to date", card().news(told = "Up to date", isAsked = true))
        assertNull(card().news(told = "Up to date", isAsked = false), "runs that nobody asked for are silent")
        engine(test, SyncStatus.Pending(2), pending = 2)
        assertEquals("2 changes waiting to sync", card().news(told = "Up to date", isAsked = true))
    }

    /** As the card does: what is lasting is known from then on. */
    @Test
    fun aLastingChangeIsSpokenOnce() = accountTest { test ->
        engine(test, SyncStatus.Synced(SYNCED_AT))
        var told = card().lasting
        fun heard(status: SyncStatus, pending: Int = 0): String? {
            engine(test, status, pending)
            return card().news(told, isAsked = false).also { told = card().lasting ?: told }
        }
        assertNull(heard(SyncStatus.Pending(1), pending = 1))
        assertNull(heard(SyncStatus.Syncing, pending = 1))
        assertNull(heard(SyncStatus.Synced(SYNCED_AT + 1.days)), "only the time is new")
        assertEquals("Not connected", heard(SyncStatus.Offline(1), pending = 1))
        assertNull(heard(SyncStatus.Offline(2), pending = 2), "only the count is new")
        assertNull(heard(SyncStatus.Syncing, pending = 2), "another try")
        assertNull(heard(SyncStatus.Offline(2), pending = 2), "that failed as before")
        assertNull(heard(SyncStatus.Pending(2), pending = 2))
        assertEquals("Up to date", heard(SyncStatus.Synced(SYNCED_AT)))
        assertEquals("Couldn't sync", heard(SyncStatus.Error))
        assertEquals("Update Dayflow to sync", heard(SyncStatus.UpgradeRequired(isNewer = false)))
        assertEquals("This version can't sync yet", heard(SyncStatus.UpgradeRequired(isNewer = true)))
        assertEquals("Waiting to update from your account", heard(SyncStatus.ResetRequired(isRunning = false)))
        assertNull(heard(SyncStatus.ResetRequired(isRunning = true)))
        api.account = refused(AuthProblem.SESSION_REVOKED)
        act { refresh() }
        assertEquals("Your session has ended", card().news(told, isAsked = false))
    }

    /** Profile opened while a sync ran: the usual end of it is no change, and anything else is. */
    @Test
    fun theFirstLastingStatusIsNewsOnlyWhenSomethingStopsSyncing() = accountTest { test ->
        engine(test, SyncStatus.Synced(SYNCED_AT))
        assertNull(card().news(told = null, isAsked = false))
        engine(test, SyncStatus.Offline(0))
        assertEquals("Not connected", card().news(told = null, isAsked = false))
    }

    /** Not by color alone, and "i" where nothing is wrong on this device. */
    @Test
    fun everyStatusHasItsIcon() {
        assertEquals(
            mapOf(
                SyncState.SYNCED to PlannerIcons.Check, SyncState.PENDING to PlannerIcons.Pending, SyncState.SYNCING to null,
                SyncState.OFFLINE to PlannerIcons.CloudOff, SyncState.UPGRADE to PlannerIcons.ErrorOutline,
                SyncState.NEWER to PlannerIcons.InfoOutline, SyncState.ERROR to PlannerIcons.ErrorOutline,
                SyncState.RESETTING to null, SyncState.RESET_WAITING to PlannerIcons.Pending,
            ),
            SyncState.entries.associateWith { it.icon },
        )
        assertEquals(
            listOf(PlannerIcons.ErrorOutline, PlannerIcons.InfoOutline, PlannerIcons.ErrorOutline, PlannerIcons.InfoOutline, PlannerIcons.CloudOff),
            BannerCause.entries.map { it.icon },
        )
    }

    /** What was asked for has not reached the engine yet, which alone says that the update runs. */
    @Test
    fun aFullUpdateThatWasAskedForWaitsUntilTheEngineWorksOnIt() = accountTest { test ->
        engine(test, SyncStatus.ResetRequired(isRunning = false))
        sync.onRun = { awaitCancellation() }
        act { card().actions.tap("Sync now") }
        assertEquals(SyncState.RESET_WAITING, card().sync?.state)
        assertFalse(card().actions.first().isEnabled)
        engine(test, SyncStatus.ResetRequired(isRunning = true))
        assertEquals(SyncState.RESETTING, card().sync?.state)
    }

    @Test
    fun manageAccountOpensItsPage() = accountTest { test ->
        engine(test, SyncStatus.Synced(SYNCED_AT))
        act { card().actions.tap("Manage account") }
        assertEquals(AccountPage.ACCOUNT, form.page)
    }

    /** The engine found the session refused, and the server has not said yet what became of it. */
    @Test
    fun aRefusedSessionNeverLooksSyncedWhileItIsBeingChecked() = accountTest { test ->
        engine(test, SyncStatus.AuthRequired(accountDeleted = false), pending = 2)
        assertEquals(SyncState.ERROR, card().sync?.state)
        api.account = AuthResult.Offline
        act { refresh() }
        assertEquals("Not connected", card().sync?.title)
        api.account = refused(AuthProblem.SESSION_REVOKED)
        act { refresh() }
        assertEquals("Your session has ended", card().title)
        assertNull(card().sync)
    }

    // ---- Not signed in, or no longer ----

    @Test
    fun withoutAnAccountTheCardOffersOne() = accountTest(isBound = false) {
        restartAs(StoredCredential.None)
        val card = card()
        assertEquals("Not signed in", card.title)
        assertEquals(listOf("You can keep planning without an account.", EXISTING), card.lines)
        assertNull(card.sync)
        assertEquals(listOf("Sign in or create an account"), card.actions.labels)
        act { card.actions.tap("Sign in or create an account") }
        assertEquals(AccountPage.WELCOME, form.page)
    }

    /** Signed in on a device whose tasks never joined the account: nothing about syncing, which does not happen. */
    @Test
    fun existingTasksAreNamedAndHaveNoStatus() = accountTest(isBound = false) { test ->
        engine(test, SyncStatus.NotSignedIn)
        val card = card()
        assertEquals("Signed in as $SAM", card.title)
        assertEquals(listOf(EXISTING), card.lines)
        assertNull(card.sync)
        assertEquals(listOf("Manage account"), card.actions.labels)
        sync.calls.clear()
        act { syncNow() }
        assertEquals(emptyList(), sync.calls)
    }

    @Test
    fun anEndedSessionSaysWhatWaitsAndHowToGoOn() = accountTest { test ->
        engine(test, SyncStatus.AuthRequired(accountDeleted = false), pending = 3)
        api.account = refused(AuthProblem.SESSION_REVOKED)
        act { refresh() }
        val card = card()
        assertEquals("Your session has ended", card.title)
        assertEquals(listOf("Sign in again with $SAM to sync.", NOTHING_REMOVED, "3 changes will sync after you sign in."), card.lines)
        assertEquals(listOf("Sign in again", "Export backup"), card.actions.labels)
        assertEquals(PageAction.Style.PRIMARY, card.actions.first().style)
        card.actions.tap("Export backup")
        assertEquals(1, exports)
        engine(test, SyncStatus.AuthRequired(accountDeleted = false), pending = 1)
        assertEquals("1 change will sync after you sign in.", card().lines.last())
        engine(test, SyncStatus.AuthRequired(accountDeleted = false))
        assertEquals(NOTHING_REMOVED, card().lines.last())
        assertNothingRemoved()
    }

    @Test
    fun anEndedSessionThatNeverSyncedPromisesNoSync() = accountTest(isBound = false) {
        restartAs(StoredCredential.Ended(ACCOUNT_A, null, deleted = false))
        assertEquals(listOf("Sign in again with the same account.", NOTHING_REMOVED), card().lines)
        assertEquals(listOf("Sign in again"), card().actions.labels)
    }

    @Test
    fun anAccountThatCannotBeReadSaysHowToGetOut() = accountTest(isBound = false) {
        restartAs(StoredCredential.Ended(accountId = null, email = null, deleted = false))
        assertEquals("Your session has ended", card().title)
        assertTrue("log out on Profile first" in card().lines.first())
        assertEquals("The tasks on this device stay as they are.", card().lines.last())
    }

    @Test
    fun aDeletedAccountOffersToCancelAndABackup() = accountTest { test ->
        engine(test, SyncStatus.AuthRequired(accountDeleted = true))
        api.account = refused(AuthProblem.ACCOUNT_DELETED)
        act { refresh() }
        val card = card()
        assertEquals("This account is scheduled for deletion", card.title)
        assertEquals(
            listOf(
                "The account $SAM was deleted, so nothing syncs. To keep it, sign in within 30 days of the deletion and cancel it.",
                "Your tasks are still on this device. To remove them, log out below. Export a backup first if you want a copy.",
            ),
            card.lines,
        )
        assertEquals(listOf("Sign in to cancel the deletion", "Export backup"), card.actions.labels)
        assertNothingRemoved()
    }

    @Test
    fun aRefusedAccountIsExplainedAboveTheCardsOwnWords() = accountTest {
        api.account = refused(AuthProblem.SESSION_REVOKED)
        act { refresh() }
        api.signIn = AuthResult.Ok(SignInOutcome.Verified(FakeAuthApi.session(ACCOUNT_B)))
        signIn()
        act { leave() }
        val notice = assertNotNull(state.notice)
        assertEquals(AccountText.noticeOnProfile(notice), card().notice)
        // An email that names somebody else's account now is no way back.
        assertEquals(notice != AccountNotice.REFUSED_NEW_ACCOUNT, card().lines.any { "Sign in again" in it })
        assertEquals("Your session has ended", card().title)
        assertNothingRemoved()
    }

    // ---- Conflicts ----

    @Test
    fun theConflictsRowCountsNoticesApartAndGoesWithTheLastEntry() = accountTest { test ->
        engine(test, SyncStatus.Synced(SYNCED_AT))
        fun row(conflicts: Int, notices: Int) = card(conflicts, notices).conflictsRow
        assertNull(row(0, 0))
        assertEquals(listOf("3 conflicts to decide · 2 notices", 3), row(3, 2)?.let { listOf(it.summary, it.badge) })
        assertEquals("Sync conflicts, 1 conflict to decide", row(1, 0)?.spoken)
        val notices = assertNotNull(row(0, 1))
        assertEquals("No conflicts · 1 notice", notices.summary)
        assertNull(notices.badge)
        // An entry may hold the only copy of a change, so it is there whatever became of the account.
        restartAs(StoredCredential.None)
        assertNotNull(row(1, 0))
    }

    @Test
    fun whileLoggingOutNothingElseCanBeStarted() = accountTest(isBound = false) { test ->
        engine(test, SyncStatus.NotSignedIn)
        api.beforeAnswer = { if (it.startsWith("sign-out")) awaitCancellation() }
        act { logOut() }
        act { confirmLogout() }
        assertEquals("Logging out…", card().progress)
        assertTrue(card().actions.none { it.isEnabled })
        assertTrue(state.status is AccountStatus.SignedIn)
    }
}
