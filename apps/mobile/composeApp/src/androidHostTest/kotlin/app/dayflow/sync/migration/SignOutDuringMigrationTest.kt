package app.dayflow.sync.migration

import app.dayflow.account.AccountStatus
import app.dayflow.account.AuthProblem
import app.dayflow.account.AuthResult
import app.dayflow.account.LogoutProblem
import app.dayflow.account.LogoutState
import app.dayflow.account.LogoutStep
import app.dayflow.account.StoredCredential
import app.dayflow.account.StoredSession
import app.dayflow.account.UnfinishedWork
import app.dayflow.data.TestDatabases
import app.dayflow.data.awaitMatching
import app.dayflow.sync.RunOutcome
import app.dayflow.sync.bootstrap.PlannerGate
import app.dayflow.sync.pull.ACCOUNT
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
