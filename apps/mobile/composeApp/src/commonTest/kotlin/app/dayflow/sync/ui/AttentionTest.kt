package app.dayflow.sync.ui

import app.dayflow.account.AccountScene
import app.dayflow.account.AuthProblem
import app.dayflow.account.AuthResult
import app.dayflow.account.SetupFailure
import app.dayflow.account.accountTest
import app.dayflow.account.refused
import app.dayflow.account.ui.assertPlain
import app.dayflow.sync.SyncStatus
import app.dayflow.sync.migration.FakeMigration
import app.dayflow.sync.migration.SyncNotice
import app.dayflow.sync.restore.AccountRestorePhase
import app.dayflow.sync.restore.AccountRestoreState
import app.dayflow.sync.restore.FakeRestore
import app.dayflow.testing.TestClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Instant
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.datetime.TimeZone

/** What shows above the tasks and why, and when it is spoken. */
class AttentionTest {
    private val statuses = listOf(
        SyncStatus.NotSignedIn, SyncStatus.Synced(SYNCED_AT), SyncStatus.Pending(1), SyncStatus.Syncing, SyncStatus.Offline(1),
        SyncStatus.UpgradeRequired(isNewer = false), SyncStatus.UpgradeRequired(isNewer = true), SyncStatus.Error,
        SyncStatus.ResetRequired(isRunning = true), SyncStatus.ResetRequired(isRunning = false),
    )
    private val upgrade = SyncStatus.UpgradeRequired(isNewer = false)
    private val migration = FakeMigration()
    private val restore = FakeRestore()
    private lateinit var data: AccountDataViewModel

    private fun attentionTest(isBound: Boolean = true, block: suspend AccountScene.(TestScope) -> Unit) = accountTest(isBound) { test ->
        data = AccountDataViewModel(migration, migration, {}, restore, TestClock(Instant.parse("2026-12-28T10:00:00Z")), { TimeZone.UTC }, test.backgroundScope)
        test.runCurrent()
        block(test)
    }

    private fun AccountScene.attention(conflicts: Int = 0) = attentionOf(accounts, data, conflicts)

    private fun AccountScene.fail(test: TestScope, failure: SetupFailure?) {
        sync.states.value = ready.copy(setupFailure = failure)
        test.runCurrent()
    }

    private fun TestScope.notify(vararg kinds: SyncNotice.Kind) {
        migration.open.value = kinds.map { SyncNotice(it.name, it) }
        runCurrent()
    }

    /** Above all a missing connection is not: what was changed is safe and goes by itself. */
    @Test
    fun onlyAnUpdateIsWorthABannerOfAllThatCanKeepADeviceBehind() = attentionTest { test ->
        val shown = statuses.associateWith {
            engine(test, it, pending = 1)
            attention()
        }.filterValues { it != null }
        assertEquals(mapOf<SyncStatus, Attention?>(upgrade to Attention.Upgrade), shown)
        assertEquals("Update Dayflow to keep your tasks up to date on all your devices. Your changes are saved on this device until then.", Attention.Upgrade.text)
        assertPlain(Attention.Upgrade.text)
    }

    /** AS9: one card for whatever keeps the tasks of this device out of the account. */
    @Test
    fun everyFailureHasItsReason() = attentionTest(isBound = false) { test ->
        val reasons = mapOf(
            SetupFailure.STORAGE to "Something went wrong on this device. Try again. If it keeps happening, free up some space.",
            SetupFailure.DAMAGED to "The copy Dayflow made of them was damaged.",
            SetupFailure.REFUSED to "Your account didn't accept them.",
            SetupFailure.TOO_LARGE to "They're too large to add.",
            SetupFailure.UNRESTORABLE to "Dayflow couldn't make a backup of them that can be restored, so it didn't add them.",
        )
        assertEquals(SetupFailure.entries.toSet(), reasons.keys)
        reasons.forEach { (failure, reason) ->
            fail(test, failure)
            val shown = assertIs<Attention.Failed>(attention(conflicts = 3))
            assertEquals(failure, shown.failure)
            assertEquals("Your tasks aren't in your account yet. $reason", shown.text)
            assertPlain(shown.text)
        }
        // Once the next try has worked, and where nobody may see the planner.
        fail(test, null)
        assertNull(attention())
        fail(test, SetupFailure.REFUSED)
        api.account = refused(AuthProblem.SESSION_REVOKED)
        act { refresh() }
        assertNull(attention())
    }

    @Test
    fun oneShowsAtATimeTheMostUrgentFirst() = attentionTest { test ->
        assertNull(attention())
        assertEquals("One change needs your decision.", attention(conflicts = 1)?.text)
        assertEquals("3 changes need your decision.", attention(conflicts = 3)?.text)

        test.notify(SyncNotice.Kind.RESTORE_KEPT, SyncNotice.Kind.TOO_LATE, SyncNotice.Kind.RESTORE_CANCELLED, SyncNotice.Kind.RESTORE_TOO_LATE)
        assertIs<Attention.Conflicts>(attention(conflicts = 1), "what went as it should is on the Backup page alone")
        for ((kind, text) in mapOf(
            SyncNotice.Kind.ANSWER_LOST to "Some items kept your account's version.",
            SyncNotice.Kind.CHANGE_NOT_SAVED to "One change wasn't saved.",
            SyncNotice.Kind.RESTORE_REFUSED to "Your account didn't accept the backup.",
            SyncNotice.Kind.RESTORE_DAMAGED to "The restore couldn't be finished.",
            SyncNotice.Kind.RESTORE_PARTIAL to "Part of the backup is missing here.",
        )) {
            test.notify(SyncNotice.Kind.RESTORE_KEPT, kind)
            assertEquals(text, assertIs<Attention.Problem>(attention(conflicts = 1)).text)
        }

        fail(test, SetupFailure.STORAGE)
        assertIs<Attention.Failed>(attention(conflicts = 1))
        engine(test, upgrade)
        assertEquals(Attention.Upgrade, attention(conflicts = 1))
        restore.state.value = AccountRestoreState(AccountRestorePhase.UPLOAD)
        test.runCurrent()
        assertEquals(Attention.Restoring, attention(conflicts = 1))
        assertEquals("Restoring a backup. Changes you make now are kept.", Attention.Restoring.text)
    }

    /** The app tries again and again, and the banner goes away for each try. */
    @Test
    fun anotherTryDoesNotMakeTheUpdateNews() {
        val told = spokenAfter(null, Attention.Upgrade, isTrying = false)
        assertEquals("upgrade", told)
        assertEquals("upgrade", spokenAfter(told, null, isTrying = true))
        assertNull(spokenAfter(told, null, isTrying = false), "once it has worked it is news again")
        val restoring = spokenAfter(told, Attention.Restoring, isTrying = true)
        assertEquals("restoring", restoring)
        // The user asked for another try, so it is said that it failed as before.
        assertNull(spokenAfter(Attention.Failed(SetupFailure.STORAGE).key, null, isTrying = true))
    }

    // ---- What keeps the last changes from the account ----

    @Test
    fun whatKeepsTheLastChangesIsAConnectionOrAnUpdate() = attentionTest { test ->
        val problems = statuses.associateWith {
            engine(test, it, pending = 1)
            accounts.savingProblem
        }.filterValues { it != null }
        assertEquals(
            mapOf(
                SyncStatus.Offline(1) to SavingProblem.OFFLINE, upgrade to SavingProblem.UPGRADE,
                SyncStatus.ResetRequired(isRunning = false) to SavingProblem.OFFLINE,
            ),
            problems,
        )
        SavingProblem.entries.forEach { assertPlain(it.text) }
    }

    /** The engine found the session refused, and the server has not said yet what became of it. */
    @Test
    fun aRefusedSessionThatCannotBeAskedAboutIsAMissingConnection() = attentionTest { test ->
        engine(test, SyncStatus.AuthRequired(accountDeleted = false), pending = 2)
        api.account = AuthResult.Offline
        act { refresh() }
        assertEquals(SavingProblem.OFFLINE, accounts.savingProblem)
        api.account = refused(AuthProblem.SESSION_REVOKED)
        act { refresh() }
        assertNull(accounts.savingProblem)
        assertNotNull(accounts.overview)
    }
}
