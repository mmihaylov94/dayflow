package app.dayflow.sync.restore

import app.dayflow.account.AccountInfo
import app.dayflow.account.AccountStatus
import app.dayflow.account.AuthProblem
import app.dayflow.account.AuthResult
import app.dayflow.account.LogoutProblem
import app.dayflow.account.LogoutState
import app.dayflow.account.LogoutStep
import app.dayflow.account.UnfinishedWork
import app.dayflow.account.WaitingChanges
import app.dayflow.data.TestDatabases
import app.dayflow.data.rawRows
import app.dayflow.sync.RunOutcome
import app.dayflow.sync.migration.MigrationScene
import app.dayflow.sync.wire.SyncReply
import java.io.IOException
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Leaving the account while a restore is in progress (m8). */
@RunWith(RobolectricTestRunner::class)
class LogoutDuringRestoreTest {
    private val databases = TestDatabases()

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private suspend fun MigrationScene.askToLogOut() {
        process.wipe = removal()
        process.await("signed in") { uiState.status is AccountStatus.SignedIn }
        process.ui { logOut() }
        process.await("the restore is named") {
            uiState.logout == LogoutState(LogoutStep.UNFINISHED, removesData = true, unfinished = UnfinishedWork.RESTORE)
        }
    }

    private suspend fun MigrationScene.awaitQuestion(problem: LogoutProblem?): WaitingChanges {
        process.await("the question") { uiState.logout?.step == LogoutStep.ASKING && uiState.logout?.problem == problem }
        return process.ui { uiState.logout!!.waiting }
    }

    private suspend fun MigrationScene.confirmAndAwaitRemoval() {
        process.ui { confirmLogout() }
        process.await("removed") { uiState.form?.info == AccountInfo.LOGGED_OUT }
        assertNull(phase())
        assertEquals(emptyList(), database.rawRows("SELECT id FROM tasks"))
        assertFalse(copies.exists())
    }

    @Test
    fun aRestoreThatHasNotReachedTheAccountEndsHere() = databases.restoring {
        backup()
        process.edit("UPDATE tasks SET title = 'Before' WHERE id = 'a-planned'")
        startWaitingRestore()
        askToLogOut()
        assertEquals("uploading", phase(), "nothing has ended yet")
        process.ui { cancelLogout() }
        assertEquals("uploading", phase())
        askToLogOut()
        process.ui { continueLogout() }
        val waiting = awaitQuestion(null)
        assertNull(waiting.restoreId)
        assertEquals(0, waiting.pending, "what waited was sent before the question")
        assertNull(phase())
        assertEquals(1, uploads.documents.size)
        confirmAndAwaitRemoval()
    }

    /** The commit was sent. Its answer decides, and a restore that has happened is finished here first. */
    @Test
    fun theAccountIsAskedAboutAnOpenCommit() {
        for (hasArrived in listOf(false, true)) databases.restoring {
            backup()
            process.edit("UPDATE tasks SET title = 'Before' WHERE id = 'a-planned'")
            if (hasArrived) uploads.after = { if (it == "commit") SyncReply.NoAnswer else null }
            else uploads.before = { if (it == "commit") SyncReply.NoAnswer else null }
            startRestore()
            assertEquals(RunOutcome.OFFLINE, process.run())
            process.edit("UPDATE tasks SET notes = 'After' WHERE id = 'a-planned'")
            askToLogOut()
            goOnline()
            uploads.calls.clear()
            process.ui { continueLogout() }
            val waiting = awaitQuestion(null)
            assertFalse("commit" in uploads.calls)
            assertNull(waiting.restoreId)
            assertEquals(0, waiting.pending)
            assertConverged()
            assertEquals("After", value("tasks", "a-planned", "notes"))
            assertEquals(hasArrived, value("tasks", "a-planned", "title") != "Before")
            confirmAndAwaitRemoval()
        }
    }

    /** m8: without an answer the user decides, and knows that nobody can say what the account holds. */
    @Test
    fun withoutAnAnswerTheUserDecides() {
        for (isStaying in listOf(true, false)) databases.restoring {
            backup()
            uploads.after = { if (it == "commit") SyncReply.NoAnswer else null }
            startRestore()
            assertEquals(RunOutcome.OFFLINE, process.run())
            goOffline()
            server.onSnapshot = { SyncReply.NoAnswer }
            askToLogOut()
            process.ui { continueLogout() }
            assertNotNull(awaitQuestion(LogoutProblem.RESTORE_UNCLEAR).restoreId)
            assertEquals("committing", phase())
            assertTrue(database.rawRows("SELECT 1 FROM tasks").isNotEmpty())
            if (isStaying) {
                goOnline()
                server.onSnapshot = { null }
                process.ui { cancelLogout() }
                process.background { while (phase() != null) delay(5) }
                assertEquals(RunOutcome.COMPLETED, process.run())
                assertRestored()
            } else {
                confirmAndAwaitRemoval()
            }
        }
    }

    /** A21: the account was deleted elsewhere. The restore cannot go on, and the planner stays until the user removes it. */
    @Test
    fun aDeletedAccountLeavesThePlannerToTheUser() {
        for (hasArrived in listOf(false, true)) databases.restoring {
            backup()
            uploads.before = { if (it == "commit" && !hasArrived) SyncReply.NoAnswer else null }
            uploads.after = { if (it == "commit") SyncReply.NoAnswer else null }
            startRestore()
            assertEquals(RunOutcome.OFFLINE, process.run())
            uploads.before = { SyncReply.Problem(401, "session_revoked") }
            auth.account = AuthResult.Problem(AuthProblem.ACCOUNT_DELETED)
            process.wipe = removal()
            process.ui { refresh() }
            process.await("deleted") { uiState.status is AccountStatus.Deleted }
            assertEquals(RunOutcome.NOT_BOUND, process.run())
            assertEquals("committing", phase())
            process.edit("UPDATE tasks SET title = 'Still here' WHERE id = 'a-planned'")
            assertEquals("Still here", value("tasks", "a-planned", "title"))

            process.ui { logOut() }
            process.await("the restore is named") { uiState.logout?.step == LogoutStep.UNFINISHED }
            process.ui { continueLogout() }
            awaitQuestion(LogoutProblem.RESTORE_UNCLEAR)
            confirmAndAwaitRemoval()
        }
    }

    /**
     * This device's part waits for a draft that cannot be stored. The user can still leave, and reads that the restore is not
     * finished; one who stays has the text and the restore as before.
     */
    @Test
    fun aRestoreThatWaitsForTheLastChangeCanBeLeft() {
        for (isStaying in listOf(true, false)) databases.restoring {
            backup()
            val planner = openPlanner()
            startWaitingRestore()
            planner.drafts.failure = IOException("refused")
            planner.type("Typed")
            goOnline()
            assertEquals(RunOutcome.OFFLINE, process.run())
            assertEquals("server-replaced", phase())
            uploads.calls.clear()
            askToLogOut()
            process.ui { continueLogout() }
            assertNotNull(awaitQuestion(LogoutProblem.RESTORE_UNCLEAR).restoreId)
            assertEquals("server-replaced", phase())
            assertEquals("Typed", planner.title())
            assertEquals(emptyList(), uploads.calls.toList(), "the account has answered already")
            if (isStaying) {
                planner.drafts.failure = null
                process.ui { cancelLogout() }
                process.background { while (phase() != null) delay(5) }
                assertEquals("Typed", storedTitle())
                assertEquals(emptyList(), uploads.calls.toList())
            } else {
                confirmAndAwaitRemoval()
                planner.await("nothing of the account is on the screen") { it.editor == null }
                assertNull(storedTitle())
            }
        }
    }
}
