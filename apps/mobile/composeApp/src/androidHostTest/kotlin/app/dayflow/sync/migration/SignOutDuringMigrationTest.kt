package app.dayflow.sync.migration

import app.dayflow.account.AccountInfo
import app.dayflow.account.AccountStatus
import app.dayflow.account.AuthProblem
import app.dayflow.account.AuthResult
import app.dayflow.account.LeaveOutcome
import app.dayflow.account.LogoutProblem
import app.dayflow.account.LogoutState
import app.dayflow.account.LogoutStep
import app.dayflow.account.SetupExit
import app.dayflow.account.StoredCredential
import app.dayflow.account.StoredSession
import app.dayflow.account.UnfinishedWork
import app.dayflow.data.TestDatabases
import app.dayflow.data.awaitMatching
import app.dayflow.data.rawRows
import app.dayflow.sync.RunOutcome
import app.dayflow.sync.SyncTrigger
import app.dayflow.sync.bootstrap.PlannerGate
import app.dayflow.sync.pull.ACCOUNT
import app.dayflow.sync.pull.OTHER_ACCOUNT
import app.dayflow.sync.wire.SyncReply
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Leaving the account while this device's data is on its way into it (M3, m9). The planner's data stays in every case. */
@RunWith(RobolectricTestRunner::class)
class SignOutDuringMigrationTest {
    private val databases = TestDatabases()

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    /** The commit was sent and has no answer. [hasArrived]: the server applied it. */
    private suspend fun MigrationScene.leaveCommitOpen(hasArrived: Boolean) {
        process.confirm()
        uploads.before = { if (it == "commit" && !hasArrived) SyncReply.NoAnswer else null }
        uploads.after = { if (it == "commit") SyncReply.NoAnswer else null }
        process.migrations.skipExport()
        assertEquals(RunOutcome.OFFLINE, process.run())
        uploads.calls.clear()
        process.await("signed in") { uiState.status is AccountStatus.SignedIn && gate == PlannerGate.OPEN }
    }

    private suspend fun MigrationScene.awaitSignedOut(sizeBefore: Int) {
        process.await("signed out") { uiState.status == AccountStatus.NotSignedIn && !uiState.isSigningOut }
        assertReleased()
        assertEquals(sizeBefore, rows().size)
        assertEquals(StoredCredential.None, credentials.credential)
        assertEquals(PlannerGate.OPEN, process.ui { gate })
        assertEquals(emptyList(), notices())
    }

    /** Signing out says first that the set-up ends, and goes on when the user does. */
    private suspend fun MigrationScene.signOut() {
        process.ui { signOut() }
        process.await("the set-up is named") { uiState.logout == LogoutState(LogoutStep.UNFINISHED, removesData = false, unfinished = UnfinishedWork.SETUP) && !uiState.isSigningOut }
        process.ui { continueLogout() }
    }

    @Test
    fun beforeTheCommitOnlyTheSetupIsNamed() = databases.migration {
        val size = rows().size
        process.confirm()
        process.await("signed in") { uiState.status is AccountStatus.SignedIn }
        process.ui { signOut() }
        process.await("the set-up is named") { uiState.logout?.step == LogoutStep.UNFINISHED }
        process.ui { cancelLogout() }
        assertEquals("migrating", binding().first())
        assertEquals(null, process.ui { uiState.logout })
        signOut()
        awaitSignedOut(size)
        assertEquals(emptyList(), uploads.calls.toList())
    }

    @Test
    fun anOpenCommitIsEndedFirst() {
        for (hasArrived in listOf(false, true)) databases.migration {
            val size = rows().size
            leaveCommitOpen(hasArrived)
            signOut()
            awaitSignedOut(size)
            // The run at the start may have asked for the answer once more; the abort is the last word.
            assertEquals(1, uploads.calls.count { it == "abort" })
            assertEquals("abort", uploads.calls.last())
            assertTrue("sign-out token" in auth.calls)
            assertEquals(hasArrived, live().isNotEmpty())

            // The same account again: what is there already is not there twice.
            credentials.credential = StoredCredential.Active(StoredSession("again", ACCOUNT, EMAIL))
            restart()
            uploads.before = { null }
            uploads.after = { null }
            val look = assertIs<MigrationLook.Ready>(process.migrations.look())
            assertEquals(hasArrived, look.hasAccountData)
            process.migrations.confirm(if (hasArrived) MigrationChoice.MERGE else MigrationChoice.UPLOAD)
            process.migrations.skipExport()
            assertEquals(RunOutcome.COMPLETED, process.run())
            assertConverged()
            assertEquals(size, rows().size)
            assertEquals(emptyList(), entries())
        }
    }

    /** The set-up goes on while its window is open. What is stored when the user goes on decides, not what the window was about. */
    @Test
    fun aSetUpThatFinishesWhileItIsNamedLeadsToTheOrdinaryLogout() = databases.migration {
        process.wipe = removal()
        fill(mapOf(task("theirs") to rows().getValue(task("a-backlog"))))
        process.confirm(MigrationChoice.MERGE)
        process.await("signed in") { uiState.status is AccountStatus.SignedIn }
        process.ui { signOut() }
        process.await("the set-up is named") { uiState.logout?.step == LogoutStep.UNFINISHED }
        process.migrations.skipExport()
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertEquals("bound", binding().first())
        process.edit("UPDATE tasks SET title = 'Not sent' WHERE id = 'theirs'")

        process.ui { continueLogout() }
        process.await("the question") { uiState.logout?.step == LogoutStep.ASKING && !uiState.isSigningOut }
        assertTrue(process.ui { uiState.logout!!.removesData })
        assertTrue("sign-out token" !in auth.calls)
        assertIs<StoredCredential.Active>(credentials.credential)
        process.ui { confirmLogout() }
        process.await("removed") { uiState.form?.info == AccountInfo.LOGGED_OUT }
        assertEquals(emptyList(), database.rawRows("SELECT id FROM tasks"))
        assertReleased()
    }

    /** Another trigger comes while the server ends the session: before the commit was sent, and with the data in the account. */
    @Test
    fun nothingBindsWhileTheSessionEnds() {
        for (hasArrived in listOf(false, true)) databases.migration {
            process.wipe = removal()
            val size = rows().size
            fill(mapOf(task("theirs") to rows().getValue(task("a-backlog"))))
            process.confirm(MigrationChoice.MERGE)
            if (hasArrived) server.onSnapshot = { SyncReply.NoAnswer } else uploads.before = { if (it == "chunk") SyncReply.NoAnswer else null }
            process.migrations.skipExport()
            assertEquals(RunOutcome.OFFLINE, process.run())
            process.await("signed in") { uiState.status is AccountStatus.SignedIn }
            var outcome: RunOutcome? = null
            auth.beforeAnswer = { call ->
                if (call == "sign-out token") {
                    server.onSnapshot = { null }
                    uploads.before = { null }
                    outcome = process.engine.run(SyncTrigger.MANUAL)
                }
            }
            signOut()
            awaitSignedOut(size)
            assertEquals(RunOutcome.CANCELLED, outcome)
            assertTrue(task("theirs") !in rows(), "nothing of the account stays")
        }
    }

    /** The last look says what is stored then: a run after the answer has sent the commit. */
    @Test
    fun aCommitSentAfterTheAnswerIsAskedAbout() = databases.migration {
        leaveCommitOpen(hasArrived = true)
        uploads.before = { SyncReply.NoAnswer }
        val stored = credentials.credential
        assertEquals(LeaveOutcome.UNCLEAR, process.background { process.sync.leave(isAgreed = false, mayLeave = { true }) { credentials.credential = StoredCredential.None } })
        assertEquals(stored, credentials.credential)
        assertEquals("migrating", binding().first())
        assertEquals(LeaveOutcome.BOUND, process.background { process.sync.leave(isAgreed = true, mayLeave = { false }) { error("It must not go on") } })
        assertEquals("migrating", binding().first())
        uploads.before = { null }
        uploads.after = { null }
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertConverged()
    }

    private val question = LogoutState(LogoutStep.ASKING, removesData = false, problem = LogoutProblem.UPLOAD_UNCLEAR)

    @Test
    fun withoutAnAnswerTheUserDecides() = databases.migration {
        val size = rows().size
        leaveCommitOpen(hasArrived = true)
        uploads.before = { SyncReply.NoAnswer }
        signOut()
        process.await("the question") { uiState.logout == question && !uiState.isSigningOut }
        assertIs<StoredCredential.Active>(credentials.credential)
        assertTrue("sign-out token" !in auth.calls, "the session is still needed")
        assertEquals("migrating", binding().first())
        process.ui { confirmLogout() }
        awaitSignedOut(size)
    }

    /** An answer that names another account is none: whether this account has the data stays open. */
    @Test
    fun anAnswerForAnotherAccountSettlesNothing() = databases.migration {
        leaveCommitOpen(hasArrived = true)
        uploads.after = { null }
        uploads.answersFor = OTHER_ACCOUNT
        assertEquals(SetupExit.UNCLEAR, process.background { process.migrations.endSetup() })
        assertEquals(MigrationStep.COMMIT to false, process.store.find()?.record?.let { it.step to it.committed })
        assertEquals("migrating", binding().first())
    }

    @Test
    fun stayingGoesOnWithTheUpload() = databases.migration {
        leaveCommitOpen(hasArrived = true)
        uploads.before = { SyncReply.NoAnswer }
        signOut()
        process.await("the question") { uiState.logout == question }
        uploads.before = { null }
        uploads.after = { null }
        process.ui { cancelLogout() }
        process.await("bound") { isBound && uiState.logout == null }
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertConverged()
    }

    /** m9: the account is gone, so nothing of the migration may keep the next one out. */
    @Test
    fun aDeletedAccountEndsTheMigration() = databases.migration {
        val size = rows().size
        leaveCommitOpen(hasArrived = false)
        auth.account = AuthResult.Problem(AuthProblem.ACCOUNT_DELETED)
        process.ui { refresh() }
        process.await("deleted") { uiState.status is AccountStatus.Deleted }
        awaitMatching(process.store.observe()) { it?.isActive == false }
        process.migrations.sweep()
        assertReleased()
        assertEquals(size, rows().size)
    }

    /** An empty planner during the upload is still this device's planner. */
    @Test
    fun deletingTheLastTaskKeepsThePlannerOpen() = databases.migration {
        process.confirm()
        process.await("open") { gate == PlannerGate.OPEN }
        process.edit(
            *listOf("editor_draft", "editor_draft_items", "editor_draft_removed_items", "checklist_trips", "checklist_trip_items", "task_checklist_items",
                "series_checklist_items", "list_items", "tasks", "task_series", "lists", "goals").map { "DELETE FROM $it" }.toTypedArray(),
            "DELETE FROM categories WHERE id = 'a-user'",
        )
        assertTrue(process.coordinator.isPlannerReady())
        process.migrations.skipExport()
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertEquals(PlannerGate.OPEN, process.ui { gate })
        assertConverged()
    }
}
