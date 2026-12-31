package app.dayflow.sync.restore.ui

import app.dayflow.account.AccountScene
import app.dayflow.account.LogoutProblem
import app.dayflow.account.LogoutStep
import app.dayflow.account.UnfinishedWork
import app.dayflow.account.WaitingChanges
import app.dayflow.account.accountTest
import app.dayflow.account.ui.assertPlain
import app.dayflow.backup.BackupFileHandle
import app.dayflow.backup.BackupFileResult
import app.dayflow.backup.BackupProblem
import app.dayflow.backup.ExportFailure
import app.dayflow.backup.ExportOutcome
import app.dayflow.backup.LoadOutcome
import app.dayflow.backup.RestoreCoordinator
import app.dayflow.backup.RestoreIntoAccount
import app.dayflow.backup.ui.BackupPhase
import app.dayflow.backup.ui.BackupPickerKind
import app.dayflow.backup.ui.BackupViewModel
import app.dayflow.backup.ui.FakeBackupActions
import app.dayflow.data.DataEpochCounter
import app.dayflow.leftExportText
import app.dayflow.sync.SyncStatus
import app.dayflow.sync.migration.CancelOutcome
import app.dayflow.sync.migration.SyncNotice
import app.dayflow.sync.migration.ui.FakeMigration
import app.dayflow.sync.migration.ui.SetupLine
import app.dayflow.sync.migration.ui.SetupText
import app.dayflow.sync.migration.ui.SetupViewModel
import app.dayflow.sync.restore.AccountRestoreActions
import app.dayflow.sync.restore.AccountRestorePhase
import app.dayflow.sync.restore.AccountRestoreState
import app.dayflow.sync.restore.ConfirmRestoreOutcome
import app.dayflow.sync.restore.DeviceSection
import app.dayflow.sync.restore.PrepareOutcome
import app.dayflow.sync.ui.AccountCardModel
import app.dayflow.sync.ui.ConflictCounts
import app.dayflow.sync.ui.LogoutText
import app.dayflow.sync.ui.TIMES
import app.dayflow.sync.ui.engine
import app.dayflow.sync.ui.labels
import app.dayflow.sync.ui.logoutOf
import app.dayflow.sync.ui.tap
import app.dayflow.testing.TestClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone

private const val SAM = "sam@example.invalid"
private val OFFLINE = SyncStatus.Offline(1)

/** Restoring into the account: what the Backup page asks, and what the card on Profile says until it is over. */
class RestoreScreensTest {
    private val restore = FakeRestore()
    private val clock = TestClock(Instant.parse("2026-12-28T10:00:00Z"))

    private class FakeRestore : AccountRestoreActions {
        override val state = MutableStateFlow(AccountRestoreState())
        val calls = mutableListOf<String>()
        var prepared: suspend () -> PrepareOutcome = { PrepareOutcome.Ready("one", FakeBackupActions.summary, pending = 2, SAM) }
        var confirmed: suspend () -> ConfirmRestoreOutcome = { ConfirmRestoreOutcome.STARTED }
        var cancelled = CancelOutcome.CANCELLED
        override suspend fun prepare(source: BackupFileHandle) = prepared().also { calls += "prepare ${source.value}" }
        override suspend fun discard(id: String) {
            calls += "discard $id"
        }
        override suspend fun confirm(id: String) = confirmed().also { calls += "confirm $id" }
        override suspend fun cancel() = cancelled.also { calls += "cancel" }
    }

    // ---- The Backup page ----

    private inner class Page(private val test: TestScope, isBound: Boolean = true) {
        val coordinator = RestoreCoordinator(DataEpochCounter().value, clock)
        val local = FakeBackupActions(coordinator, MutableStateFlow(0))
        var started = 0
        val model = BackupViewModel(
            local, clock, { TimeZone.UTC }, coordinator, accountRestore = restore, isBound = { isBound }, onAccountRestoreStarted = { started++ },
            coroutineScope = test.backgroundScope,
        )
        private var results = 0L

        fun choose(file: String? = "file") {
            model.chooseBackupFile()
            model.onFileResult(BackupFileResult.ImportSource(++results, file?.let(::BackupFileHandle)))
            test.runCurrent()
        }

        fun export(target: String?) {
            model.export()
            model.onFileResult(BackupFileResult.ExportTarget(++results, target?.let(::BackupFileHandle)))
            test.runCurrent()
        }

        val preview get() = assertIs<BackupPhase.AccountPreview>(model.uiState.phase)
    }

    private fun page(isBound: Boolean = true, block: Page.(TestScope) -> Unit) = runTest { Page(this, isBound).block(this) }

    @Test
    fun aFileIsPreparedShownConfirmedAndStarted() = page { test ->
        val prepared = CompletableDeferred<PrepareOutcome>()
        restore.prepared = { prepared.await() }
        choose()
        assertEquals(BackupPhase.Preparing, model.uiState.phase)
        assertFalse(model.uiState.canStart)
        prepared.complete(PrepareOutcome.Ready("one", FakeBackupActions.summary, pending = 2, SAM))
        test.runCurrent()
        assertFalse(preview.isConfirming)
        model.confirmAccountRestore()
        test.runCurrent()
        assertEquals(listOf("prepare file"), restore.calls, "not without the question")

        model.requestReplace()
        assertTrue(preview.isConfirming)
        assertFalse(model.back())
        assertFalse(preview.isConfirming)
        model.requestReplace()
        val confirmed = CompletableDeferred<ConfirmRestoreOutcome>()
        restore.confirmed = { confirmed.await() }
        model.confirmAccountRestore()
        test.runCurrent()
        assertTrue(preview.isStarting)
        assertFalse(model.uiState.isBackEnabled)
        assertFalse(model.back())
        model.reset()
        assertTrue(preview.isStarting)
        confirmed.complete(ConfirmRestoreOutcome.STARTED)
        test.runCurrent()
        assertEquals(BackupPhase.Idle, model.uiState.phase)
        assertEquals(1, started)
        assertEquals(listOf("prepare file", "confirm one"), restore.calls)
        assertEquals(emptyList(), local.calls, "nothing was restored on this device alone")
    }

    @Test
    fun withoutAConnectionItAsksAgainAndNothingIsLost() = page { test ->
        choose()
        for (outcome in listOf(ConfirmRestoreOutcome.OFFLINE, ConfirmRestoreOutcome.UNSAVED, ConfirmRestoreOutcome.FAILED)) {
            restore.confirmed = { outcome }
            model.requestReplace()
            assertNull(preview.problem)
            model.confirmAccountRestore()
            test.runCurrent()
            assertEquals(outcome, preview.problem)
            assertPlain(assertNotNull(RestoreText.problem(outcome)))
        }
        restore.confirmed = { ConfirmRestoreOutcome.CHANGED }
        model.requestReplace()
        model.confirmAccountRestore()
        test.runCurrent()
        assertEquals(BackupPhase.NotNow(RestoreText.CHANGED), model.uiState.phase)
        assertTrue(model.uiState.canStart)
        assertEquals(0, started)
    }

    @Test
    fun aCopyThatIsNotRestoredIsRemoved() = page { test ->
        choose()
        model.cancel()
        test.runCurrent()
        choose()
        model.reset()
        test.runCurrent()
        assertEquals(listOf("prepare file", "discard one", "prepare file", "discard one"), restore.calls)
        assertEquals(BackupPhase.Idle, model.uiState.phase)
    }

    @Test
    fun whateverKeepsARestoreFromStartingIsSaid() = page { _ ->
        val megabyte = 1024L * 1024
        val cases = mapOf(
            PrepareOutcome.NoSpace(33 * megabyte + 1) to BackupPhase.NotNow("Not enough free storage to restore safely; free 34 MB."),
            PrepareOutcome.Unfinished(UnfinishedWork.RESTORE) to BackupPhase.NotNow(RestoreText.RESTORE_UNFINISHED),
            PrepareOutcome.Unfinished(UnfinishedWork.SETUP) to BackupPhase.NotNow(RestoreText.SETUP_UNFINISHED),
            PrepareOutcome.Failed to BackupPhase.NotNow(RestoreText.COPY_FAILED),
            PrepareOutcome.Invalid(BackupProblem.NotABackup) to BackupPhase.Invalid(BackupProblem.NotABackup),
        )
        cases.forEach { (outcome, phase) ->
            restore.prepared = { outcome }
            choose()
            assertEquals<BackupPhase>(phase, model.uiState.phase)
            (phase as? BackupPhase.NotNow)?.let { assertPlain(it.reason) }
        }
        restore.prepared = { throw IllegalStateException("storage") }
        choose()
        assertEquals(BackupPhase.NotNow(RestoreText.COPY_FAILED), model.uiState.phase)
        assertEquals(emptyList(), local.calls)
    }

    /** Signed out, or signed in with data that belongs to no account: as before V3-17. */
    @Test
    fun withoutAnAccountTheFileIsRestoredOnThisDevice() {
        for (isBound in listOf(false, true)) page(isBound) { _ ->
            restore.prepared = { PrepareOutcome.NotAvailable }
            choose()
            assertIs<BackupPhase.Preview>(model.uiState.phase)
            assertEquals(listOf("load file"), local.calls)
        }
    }

    /** The data belongs to an account whose session is over: nothing can be restored before the next sign-in. */
    @Test
    fun signedOutTheUserIsAskedToSignIn() = page { _ ->
        restore.prepared = { PrepareOutcome.NotAvailable }
        local.loadOutcome = LoadOutcome.Invalid(RestoreIntoAccount)
        choose()
        assertEquals(BackupPhase.NotNow(RestoreText.SIGN_IN), model.uiState.phase)
        assertPlain(RestoreText.SIGN_IN)
    }

    @Test
    fun theDataThatGoesCanBeExportedFirst() = page { test ->
        choose()
        model.requestReplace()
        export(null)
        assertEquals(BackupPhase.Idle, preview.export)
        val gate = CompletableDeferred<Unit>()
        local.exportGate = gate
        export("out")
        assertEquals(BackupPhase.Exporting, preview.export)
        model.confirmAccountRestore()
        assertFalse(preview.isStarting, "the export still reads the data")
        gate.complete(Unit)
        test.runCurrent()
        assertIs<BackupPhase.ExportSaved>(preview.export)
        assertTrue(preview.isConfirming)
        model.confirmAccountRestore()
        test.runCurrent()
        assertEquals(1, started)
    }

    /** The one of a preview that was left still runs, so the next confirmation cannot start another. */
    @Test
    fun anEarlierExportKeepsTheNextOneFromStarting() = page { test ->
        choose()
        model.requestReplace()
        val gate = CompletableDeferred<Unit>()
        local.exportGate = gate
        export("out")
        model.reset()
        test.runCurrent()
        choose()
        model.requestReplace()
        assertEquals(BackupPhase.Idle, preview.export)
        assertTrue(model.isExportRunning)
        model.export()
        assertNull(model.uiState.awaiting, "no second save screen")

        gate.complete(Unit)
        test.runCurrent()
        assertFalse(model.isExportRunning)
        model.export()
        assertEquals(BackupPickerKind.Export, model.uiState.awaiting)
    }

    /** The restore waits for it as for its own, so the question also says how it ended, and nothing says it again behind it. */
    @Test
    fun theRestoreWaitsForAnEarlierExportAndSaysHowItEnded() {
        val ends = listOf(
            ExportOutcome.Exported(FakeBackupActions.summary, bytes = 100) to BackupPhase.ExportSaved(FakeBackupActions.summary.counts),
            ExportOutcome.Failed(ExportFailure.WriteFailed) to BackupPhase.ExportFailed(ExportFailure.WriteFailed),
            null to BackupPhase.ExportFailed(ExportFailure.Cancelled),
        )
        for ((outcome, shown) in ends) for (isLeft in listOf(false, true)) page { test ->
            restore.calls.clear()
            val gate = CompletableDeferred<Unit>()
            local.exportGate = gate
            outcome?.let { local.exportOutcome = it }
            export("out")
            model.reset()
            choose()
            model.requestReplace()
            model.confirmAccountRestore()
            test.runCurrent()
            assertFalse(preview.isStarting, "the export still reads the data")
            assertTrue(preview.isConfirming)

            if (isLeft) model.dismissConfirmation()
            if (outcome == null) model.cancelExport() else gate.complete(Unit)
            test.runCurrent()
            if (isLeft) {
                assertNotNull(leftExportText(model.uiState.phase, model.exportRun.phase))
                model.requestReplace()
            } else {
                assertNull(leftExportText(model.uiState.phase, model.exportRun.phase))
            }
            assertEquals(if (isLeft) BackupPhase.Idle else shown, preview.export, "said once")
            model.confirmAccountRestore()
            test.runCurrent()
            assertEquals(1, started)
            assertEquals(listOf("prepare file", "confirm one"), restore.calls)
        }
    }

    // ---- Profile ----

    private lateinit var setup: SetupViewModel
    private var runs = 0
    private val notices = FakeMigration()

    private fun profile(block: suspend AccountScene.(TestScope) -> Unit) = accountTest { test ->
        setup = SetupViewModel(notices, notices, { runs++ }, restore, clock, { TimeZone.UTC }, test.backgroundScope)
        test.runCurrent()
        block(test)
    }

    private fun AccountScene.card() = AccountCardModel(accounts, ConflictCounts(0, 0), TIMES, setup, null)

    private fun TestScope.show(phase: AccountRestorePhase, percent: Int? = null, needsStorage: Boolean = false, isUnsaved: Boolean = false) {
        restore.state.value = AccountRestoreState(phase, percent, needsStorage, isUnsaved)
        runCurrent()
    }

    @Test
    fun theCardSaysHowFarARestoreIsInsteadOfTheSync() = profile { test ->
        engine(test, SyncStatus.Syncing, pending = 2)
        assertNotNull(card().sync)
        val cases = listOf(
            Triple(AccountRestorePhase.UPLOAD, SyncStatus.Syncing, "Uploading the backup…"),
            Triple(AccountRestorePhase.UPLOAD, OFFLINE, "The restore waits for a connection"),
            Triple(AccountRestorePhase.CANCELLING, OFFLINE, "The restore is cancelled when you're online again"),
            Triple(AccountRestorePhase.DEVICE, SyncStatus.Syncing, "Replacing the data on this device…"),
            Triple(AccountRestorePhase.DEVICE, OFFLINE, "The restore waits for a connection"),
            Triple(AccountRestorePhase.DEVICE, SyncStatus.Error, "Couldn't finish the restore"),
            Triple(AccountRestorePhase.UPLOAD, SyncStatus.UpgradeRequired(isNewer = false), SetupText.line(SetupLine.UPGRADE).first),
            Triple(AccountRestorePhase.UPLOAD, SyncStatus.UpgradeRequired(isNewer = true), "This version can't sync yet"),
        )
        for ((phase, status, title) in cases) {
            engine(test, status, pending = 2)
            test.show(phase, percent = 40)
            val card = card()
            assertEquals(title, card.setupStatus?.title, "$phase $status")
            assertNull(card.sync)
            assertFalse(card.actions.single { it.label == "Sync now" }.isEnabled)
            assertEquals(phase == AccountRestorePhase.UPLOAD, "Cancel restore" in card.actions.labels)
            assertEquals(40.takeIf { title == "Uploading the backup…" }, card.setupStatus?.percent)
            assertPlain(card.setupStatus!!.text)
        }
        assertEquals(
            "It's newer than the Dayflow service. The restore goes on by itself once the service is updated. You can keep planning.",
            card().setupStatus?.text,
        )
        engine(test, SyncStatus.Error, pending = 2)
        test.show(AccountRestorePhase.DEVICE, needsStorage = true)
        assertEquals("Not enough free storage", card().setupStatus?.title)
        card().actions.tap("Try again")
        test.runCurrent()
        assertEquals(1, runs)
        // F001-1: the last try waited for something that could not be stored. That is no matter of the connection.
        for (status in listOf(OFFLINE, SyncStatus.Error)) {
            engine(test, status, pending = 2)
            test.show(AccountRestorePhase.DEVICE, isUnsaved = true)
            assertEquals("The restore waits for your last change", card().setupStatus?.title)
            assertFalse("Cancel restore" in card().actions.labels)
        }
        card().actions.tap("Try again")
        test.runCurrent()
        assertEquals(2, runs)
        test.show(AccountRestorePhase.DEVICE, needsStorage = true, isUnsaved = true)
        assertEquals("Not enough free storage", card().setupStatus?.title, "why it could not be stored")
        RestoreLine.entries.map(RestoreText::line).forEach { (title, text) -> assertPlain(title); assertPlain(text) }
        test.show(AccountRestorePhase.NONE)
        assertNotNull(card().sync)
        assertNull(card().setupStatus)
    }

    @Test
    fun aCancelThatEndsHereIsSaidAtOnce() = profile { test ->
        test.show(AccountRestorePhase.UPLOAD)
        card().actions.tap("Cancel restore")
        test.runCurrent()
        assertEquals("The restore was cancelled", setup.uiState.message)
        setup.onMessageShown()
        restore.cancelled = CancelOutcome.REQUESTED
        card().actions.tap("Cancel restore")
        test.runCurrent()
        assertNull(setup.uiState.message, "the account has the last word")
        assertEquals(listOf("cancel", "cancel"), restore.calls)
    }

    @Test
    fun theNoticeNamesWhatStayed() {
        fun text(vararg sections: DeviceSection) = SetupText.notice(SyncNotice("n", SyncNotice.Kind.RESTORE_KEPT, sections.sumOf { it.flag })).second
        assertEquals("Your newer task draft stays as it was, because you changed it after confirming the restore.", text(DeviceSection.DRAFT))
        assertEquals("Your collapsed categories stay as they were, because you changed them after confirming the restore.", text(DeviceSection.COLLAPSED))
        assertEquals(
            "Your newer task draft and Show completed stay as they were, because you changed them after confirming the restore.",
            text(DeviceSection.DRAFT, DeviceSection.PREFERENCES),
        )
        assertEquals(
            "Your newer task draft, collapsed categories and Show completed stay as they were, because you changed them after confirming the restore.",
            text(),
        )
    }

    // ---- Log out ----

    @Test
    fun aLogoutNamesTheUnfinishedWorkFirst() = profile { test ->
        engine(test, OFFLINE, pending = 1)
        sync.waiting = WaitingChanges(pending = 1, restoreId = "one")
        sync.work = UnfinishedWork.RESTORE
        act { logOut() }
        assertEquals(LogoutStep.UNFINISHED, accounts.uiState.logout?.step)
        assertNotNull(logoutOf(accounts, null)).let {
            assertEquals(LogoutText.RESTORE_UNFINISHED, it.title)
            assertEquals(listOf("Cancel", "Continue"), it.actions.labels)
            it.lines.forEach(::assertPlain)
        }
        assertEquals(0, sync.restoreEnds)
        val answer = CompletableDeferred<Unit>()
        sync.onEndRestore = { answer.await() }
        act { continueLogout() }
        assertEquals(listOf("Cancel", "Skip"), assertNotNull(logoutOf(accounts, null)).actions.labels)
        act { skipLogoutSync() }
        test.runCurrent()
        val asked = assertNotNull(accounts.uiState.logout)
        assertEquals(LogoutStep.ASKING to LogoutProblem.RESTORE_UNCLEAR, asked.step to asked.problem)
        assertNotNull(logoutOf(accounts, null)).let { shown ->
            assertTrue(LogoutText.RESTORE_DISCARDED in shown.lines + listOfNotNull(shown.afterLost), "$shown")
            assertFalse("Sync now" in shown.actions.labels)
        }

        // Once it has ended, the usual question follows.
        act { cancelLogout() }
        sync.onEndRestore = {
            sync.waiting = WaitingChanges(pending = 1)
            sync.work = null
        }
        act { logOut() }
        act { continueLogout() }
        test.runCurrent()
        assertEquals(LogoutStep.ASKING to null, accounts.uiState.logout?.let { it.step to it.problem })
        assertNull(accounts.uiState.logout?.waiting?.restoreId)
    }
}
