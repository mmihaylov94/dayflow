package app.dayflow.sync.ui

import app.dayflow.account.ui.assertPlain
import app.dayflow.backup.BackupAppVersion
import app.dayflow.backup.BackupFileHandle
import app.dayflow.backup.BackupFileResult
import app.dayflow.backup.BackupMetadata
import app.dayflow.backup.BackupSummary
import app.dayflow.backup.ExportFailure
import app.dayflow.backup.ExportOutcome
import app.dayflow.backup.ui.BackupPhase
import app.dayflow.backup.ui.EXPORT_LIMIT
import app.dayflow.sync.migration.COUNTS
import app.dayflow.sync.migration.FakeMigration
import app.dayflow.sync.migration.SyncNotice
import app.dayflow.sync.restore.FakeRestore
import app.dayflow.testing.TestClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone

/** The saved copy, the results and the failure. What it says and does about a restore is in RestoreScreensTest. */
@OptIn(ExperimentalCoroutinesApi::class)
class AccountDataViewModelTest {
    private val migration = FakeMigration()
    private lateinit var data: AccountDataViewModel
    private var results = 0L

    private fun dataTest(block: suspend (TestScope) -> Unit) = runTest {
        data = AccountDataViewModel(
            migration, migration, {}, FakeRestore(), TestClock(Instant.parse("2026-12-28T10:00:00Z")), { TimeZone.UTC }, backgroundScope,
        )
        runCurrent()
        block(this)
    }

    private val exported = ExportOutcome.Exported(
        BackupSummary(BackupMetadata(3, false, Instant.parse("2026-12-28T10:00:00Z"), BackupAppVersion("3.0", 30), 16), COUNTS), 100,
    )

    private fun TestScope.export(handle: String?): Boolean {
        data.exportSavedCopy()
        val request = assertNotNull(data.uiState.pickerRequest)
        assertTrue(request.id < 0, "It must differ from every request of the Backup page")
        data.onPickerLaunched(request.id)
        assertNull(data.uiState.pickerRequest)
        return data.onFileResult(BackupFileResult.ExportTarget(++results, handle?.let(::BackupFileHandle), request.id)).also { runCurrent() }
    }

    // ---- The saved copy ----

    @Test
    fun theSavedCopyCanBeExportedFromTheBackupPage() = dataTest { test ->
        assertFalse(data.hasSavedCopy)
        migration.hasSavedCopy.value = true
        test.runCurrent()
        assertTrue(data.hasSavedCopy)
        assertTrue(test.export(null))
        assertEquals(BackupPhase.Idle, data.uiState.savedCopy)
        assertTrue(test.export("first"))
        assertEquals(BackupPhase.ExportFailed(ExportFailure.WriteFailed), data.uiState.savedCopy)
        migration.exported = { exported }
        test.export("later")
        assertEquals(listOf("copy first", "copy later"), migration.calls)
        assertEquals(BackupPhase.ExportSaved(COUNTS), data.uiState.savedCopy)
        assertNull(data.uiState.message)
        data.forgetSavedCopy()
        assertEquals(BackupPhase.Idle, data.uiState.savedCopy)
    }

    /** What was chosen for somebody else is not written to, and is left to them. */
    @Test
    fun onlyItsOwnAnswerIsUsed() = dataTest { test ->
        fun answer(request: Long?) = data.onFileResult(BackupFileResult.ExportTarget(++results, BackupFileHandle("other"), request))
        assertFalse(answer(-1))
        data.exportSavedCopy()
        assertFalse(answer(1))
        assertFalse(answer(null))
        assertFalse(data.onFileResult(BackupFileResult.ImportSource(++results, BackupFileHandle("other"))))
        test.runCurrent()
        assertEquals(emptyList(), migration.calls)
        assertTrue(answer(data.uiState.pickerRequest?.id))
    }

    /** The provider of the document may never answer, and what it says after that is not about anything on the screen. */
    @Test
    fun anExportThatTakesTooLongEndsByItself() = dataTest { test ->
        val export = CompletableDeferred<ExportOutcome>()
        // The write itself cannot be stopped; what comes after it is.
        migration.exported = {
            val outcome = withContext(NonCancellable) { export.await() }
            currentCoroutineContext().ensureActive()
            outcome
        }
        test.export("a")
        test.advanceTimeBy(EXPORT_LIMIT)
        assertEquals(BackupPhase.Exporting, data.uiState.savedCopy)
        data.exportSavedCopy()
        data.forgetSavedCopy()
        assertNull(data.uiState.pickerRequest, "one at a time")
        assertEquals(BackupPhase.Exporting, data.uiState.savedCopy)
        test.runCurrent()
        assertEquals(BackupPhase.ExportFailed(ExportFailure.TimedOut), data.uiState.savedCopy)
        export.complete(exported)
        test.runCurrent()
        assertEquals(BackupPhase.ExportFailed(ExportFailure.TimedOut), data.uiState.savedCopy)

        // A later one has the whole time again.
        val second = CompletableDeferred<ExportOutcome>()
        migration.exported = { second.await() }
        test.export("b")
        test.advanceTimeBy(EXPORT_LIMIT / 2)
        second.complete(exported)
        test.runCurrent()
        test.advanceTimeBy(EXPORT_LIMIT)
        test.runCurrent()
        assertEquals(BackupPhase.ExportSaved(COUNTS), data.uiState.savedCopy)
    }

    // ---- The failure and the results ----

    @Test
    fun anotherTryBeginsOnce() = dataTest { test ->
        val answer = CompletableDeferred<Unit>()
        migration.onTryAgain = { answer.await() }
        repeat(2) { data.tryAgain(); test.runCurrent() }
        assertEquals(listOf("try again"), migration.calls)
        answer.complete(Unit)
        test.runCurrent()
        migration.onTryAgain = { throw IllegalStateException("storage") }
        data.tryAgain()
        test.runCurrent()
        data.tryAgain()
        test.runCurrent()
        assertEquals(3, migration.calls.size)
    }

    @Test
    fun everyResultStaysUntilItIsDismissed() = dataTest { test ->
        val kinds = SyncNotice.Kind.entries
        migration.open.value = kinds.map { SyncNotice(it.name, it) }
        test.runCurrent()
        assertEquals(kinds, data.openNotices.map { it.kind })
        data.openNotices.forEach { notice -> NoticeText.notice(notice).toList().forEach(::assertPlain) }
        data.dismissNotice(kinds.first().name)
        test.runCurrent()
        assertEquals(kinds.drop(1), data.openNotices.map { it.kind })
    }

    /** They appear as soon as the account has the data, while this device may still be downloading. */
    @Test
    fun aLateCancelSaysOnlyWhatTheAccountHas() {
        fun text(kind: SyncNotice.Kind) = NoticeText.notice(SyncNotice(kind.name, kind)).second
        assertEquals("Your tasks had already been added to your account.", text(SyncNotice.Kind.TOO_LATE))
        assertEquals("Your account already had the backup's data.", text(SyncNotice.Kind.RESTORE_TOO_LATE))
    }
}
