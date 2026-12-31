package app.dayflow.sync.restore

import app.dayflow.account.AccountInfo
import app.dayflow.account.AccountStatus
import app.dayflow.account.LogoutStep
import app.dayflow.backup.BackupFileHandle
import app.dayflow.backup.BackupFileIo
import app.dayflow.data.TestDatabases
import app.dayflow.data.rawRows
import app.dayflow.sync.RunOutcome
import app.dayflow.sync.migration.CancelOutcome
import app.dayflow.sync.migration.MigrationScene
import app.dayflow.sync.migration.MigrationStep
import app.dayflow.sync.migration.migration
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A document in another app that does not answer. Nothing else waits for it, and what it answers later changes nothing. */
@RunWith(RobolectricTestRunner::class)
class HangingDocumentTest {
    private val databases = TestDatabases()

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    /** Whoever asks it waits until [answer], also after a cancellation, as in a call into another process. */
    private class Provider {
        val asked = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<Unit>()

        suspend fun hang() = withContext(NonCancellable) {
            asked.complete(Unit)
            answer.await()
        }
    }

    /** Runs [block] while the export of the set-up hangs; its argument lets the document answer and waits for the end. */
    private suspend fun MigrationScene.whileExporting(block: suspend (Deferred<Any>, answer: suspend () -> Unit) -> Unit) = coroutineScope {
        val provider = Provider()
        exports = object : BackupFileIo by documents {
            override suspend fun write(handle: BackupFileHandle, bytes: ByteArray) {
                provider.hang()
                documents.write(handle, bytes)
            }
        }
        val export = async(Dispatchers.Default) { process.migrations.export(BackupFileHandle("late")) }
        provider.asked.await()
        try {
            block(export) {
                provider.answer.complete(Unit)
                export.join()
            }
        } finally {
            provider.answer.complete(Unit)
        }
    }

    private suspend fun MigrationScene.stored(): List<Any?> =
        binding() + database.rawRows("SELECT `key`, value FROM app_preferences ORDER BY `key`") + database.rawRows("SELECT * FROM sync_outbox")

    @Test
    fun theSetUpCanBeSkippedAndSynchronizedMeanwhile() = databases.migration {
        process.confirm()
        whileExporting { _, answer ->
            assertEquals(RunOutcome.NOT_BOUND, process.run(), "a run is not held up")
            process.background { process.migrations.skipExport() }
            assertEquals(RunOutcome.COMPLETED, process.run())
            assertConverged()
            val before = stored()
            answer()
            assertEquals(before, stored())
            assertEquals(false, process.store.find()?.record?.exported)
        }
    }

    /** The next set-up asks for its own export, and the late one is no answer to it. */
    @Test
    fun theSetUpCanBeCancelledAndBegunAgainMeanwhile() {
        for (isGivenUp in listOf(false, true)) databases.migration {
            process.confirm()
            whileExporting { export, answer ->
                if (isGivenUp) export.cancel()
                assertEquals(CancelOutcome.CANCELLED, process.background { process.migrations.cancel() })
                assertReleased()
                process.confirm()
                val before = stored()
                answer()
                assertEquals(before, stored())
                assertEquals(MigrationStep.EXPORT, process.step())
            }
        }
    }

    @Test
    fun theUserCanLogOutOfTheSetUpMeanwhile() = databases.migration {
        process.confirm()
        process.await("signed in") { uiState.status is AccountStatus.SignedIn }
        whileExporting { _, answer ->
            process.ui { signOut() }
            process.await("the set-up is named") { uiState.logout?.step == LogoutStep.UNFINISHED }
            process.ui { continueLogout() }
            process.await("signed out") { uiState.status == AccountStatus.NotSignedIn && !uiState.isSigningOut }
            assertReleased()
            val before = stored()
            answer()
            assertEquals(before, stored())
            assertReleased()
        }
    }

    /** Runs [block] while the copy of the chosen backup hangs. The next choice is answered at once. */
    private suspend fun MigrationScene.whileCopying(block: suspend (Deferred<PrepareOutcome>, answer: suspend () -> Unit) -> Unit) = coroutineScope {
        backup()
        val provider = Provider()
        onCopy = {
            onCopy = {}
            provider.hang()
        }
        val copy = async(Dispatchers.Default) { process.restore.prepare(BackupFileHandle(BACKUP)) }
        provider.asked.await()
        try {
            block(copy) {
                provider.answer.complete(Unit)
                copy.join()
            }
        } finally {
            provider.answer.complete(Unit)
        }
    }

    private fun MigrationScene.copied(): List<String> = copies.list().orEmpty().toList()

    @Test
    fun anotherFileCanBeChosenAndSynchronizationGoesOnMeanwhile() = databases.restoring {
        whileCopying { first, answer ->
            process.edit("UPDATE tasks SET title = 'Sent' WHERE id = 'a-planned'")
            assertEquals(RunOutcome.COMPLETED, process.run())
            assertConverged()
            val ready = assertIs<PrepareOutcome.Ready>(process.background { process.restore.prepare(BackupFileHandle(BACKUP)) })
            answer()
            assertEquals(PrepareOutcome.Failed, first.await())
            assertEquals(listOf(ready.id), copied())
            assertEquals(ConfirmRestoreOutcome.STARTED, process.restore.confirm(ready.id))
            assertEquals(RunOutcome.COMPLETED, process.run())
            assertRestored()
        }
    }

    @Test
    fun aChoiceThatWasGivenUpLeavesNoCopy() = databases.restoring {
        whileCopying { copy, answer ->
            copy.cancel()
            answer()
            assertTrue(copy.isCancelled)
            assertEquals(emptyList(), copied())
        }
    }

    @Test
    fun theUserCanLogOutWhileABackupIsCopied() = databases.restoring {
        process.wipe = removal()
        process.await("signed in") { uiState.status is AccountStatus.SignedIn }
        whileCopying { copy, answer ->
            process.ui { logOut() }
            process.await("the question") { uiState.logout?.step == LogoutStep.ASKING }
            process.ui { confirmLogout() }
            process.await("removed") { uiState.form?.info == AccountInfo.LOGGED_OUT }
            answer()
            assertTrue(copy.await() !is PrepareOutcome.Ready)
            assertEquals(emptyList(), copied())
            assertNull(process.journals.find())
            assertEquals("none", binding().first())
        }
    }
}
