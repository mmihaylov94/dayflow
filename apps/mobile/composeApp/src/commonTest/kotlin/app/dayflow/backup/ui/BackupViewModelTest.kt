package app.dayflow.backup.ui

import app.dayflow.backup.BackupActions
import app.dayflow.backup.BackupAppVersion
import app.dayflow.backup.BackupFileHandle
import app.dayflow.backup.BackupFileResult
import app.dayflow.backup.BackupMetadata
import app.dayflow.backup.BackupProblem
import app.dayflow.backup.BackupSummary
import app.dayflow.backup.DiscardedFile
import app.dayflow.backup.ExportFailure
import app.dayflow.backup.ExportOutcome
import app.dayflow.backup.LoadOutcome
import app.dayflow.backup.counts
import app.dayflow.backup.RestoreCoordinator
import app.dayflow.backup.RestoreOutcome
import app.dayflow.backup.RestoreState
import app.dayflow.backup.populatedSnapshot
import app.dayflow.data.DataEpochCounter
import app.dayflow.reminder.NotificationAccess
import app.dayflow.testing.TestClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone

/**
 * A scripted [BackupActions] that records every call; [restoreGate] holds a restore open. Its restore drives the real
 * [coordinator] like the backup controller: begin (Failed when another restore is not acknowledged), commit (the data
 * epoch advances), finish.
 */
internal class FakeBackupActions(val coordinator: RestoreCoordinator, val epoch: MutableStateFlow<Long>) : BackupActions {
    val calls = mutableListOf<String>()
    var exportOutcome: ExportOutcome = ExportOutcome.Exported(summary, bytes = 100)
    var loadOutcome: LoadOutcome = loaded
    val restoreOutcomes = ArrayDeque<RestoreOutcome>()
    var restoreGate: CompletableDeferred<Unit>? = null
    var exportGate: CompletableDeferred<Unit>? = null

    /** A provider that hangs does not notice that nobody wants its answer any more. */
    var ignoresCancellation = false
    val accessSeen = mutableListOf<NotificationAccess>()
    val exactSeen = mutableListOf<Boolean>()

    override suspend fun export(target: BackupFileHandle): ExportOutcome {
        calls += "export ${target.value}"
        if (ignoresCancellation) withContext(NonCancellable) { exportGate?.await() } else exportGate?.await()
        return exportOutcome
    }

    /** What [discard] finds. */
    var discarded = DiscardedFile.DELETED

    override suspend fun discard(target: BackupFileHandle): DiscardedFile {
        calls += "discard ${target.value}"
        return discarded
    }

    override suspend fun load(source: BackupFileHandle): LoadOutcome {
        calls += "load ${source.value}"
        return loadOutcome
    }

    override suspend fun restore(
        loaded: LoadOutcome.Loaded,
        notificationAccess: () -> NotificationAccess,
        exactTimingAllowed: () -> Boolean,
    ): RestoreOutcome {
        calls += "restore"
        val id = coordinator.begin() ?: return RestoreOutcome.Failed
        // Like the controller, a begun restore runs to its end even if the screen's ViewModel is cleared.
        return withContext(NonCancellable) {
            restoreGate?.await()
            accessSeen += notificationAccess()
            exactSeen += exactTimingAllowed()
            val outcome = restoreOutcomes.removeFirstOrNull() ?: RestoreOutcome.Restored(loaded.summary, false)
            if (outcome is RestoreOutcome.Restored) epoch.value += 1
            coordinator.finish(id, outcome)
            outcome
        }
    }

    companion object {
        val summary = BackupSummary(
            BackupMetadata(1, true, Instant.parse("2026-12-06T17:42:00Z"), BackupAppVersion("0.1.0", 1), 11),
            populatedSnapshot().counts(),
        )
        val loaded = LoadOutcome.Loaded(summary, populatedSnapshot(), populatedSnapshot().counts().copy(tasks = 7))
    }
}

/**
 * The backup screen's state machine (v2 section 5): AC-BR1 (leaving), BR6 (cancel writes nothing), BR9 (preview and
 * explicit confirmation), BR12 (restored with notifications off is not a failure), the picker contract (cancel, stale
 * and unpaired results), and the restore result read from the coordinator and acknowledged by Done, Back and Cancel
 * (D-147).
 */
class BackupViewModelTest {
    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val epoch = MutableStateFlow(0L)
    private val coordinator = RestoreCoordinator(epoch, clock)
    private val actions = FakeBackupActions(coordinator, epoch)
    private val acknowledged = mutableListOf<Long>()
    private var resultId = 0L

    private fun TestScope.vm(exportLimit: Duration? = null, coordinator: RestoreCoordinator = this@BackupViewModelTest.coordinator) = BackupViewModel(
        actions, clock, { TimeZone.UTC }, coordinator,
        acknowledgeRestore = { id ->
            acknowledged += id
            coordinator.acknowledge(id)
        },
        exportLimit = exportLimit,
        coroutineScope = backgroundScope,
    ).also { runCurrent() }

    private fun exportTarget(handle: String?) =
        BackupFileResult.ExportTarget(++resultId, handle?.let(::BackupFileHandle))

    private fun importSource(handle: String?) =
        BackupFileResult.ImportSource(++resultId, handle?.let(::BackupFileHandle))

    /** Opens the file picker and picks [handle], then lets the load finish. */
    private fun TestScope.pick(vm: BackupViewModel, handle: String = "content://backup") {
        vm.chooseBackupFile()
        vm.onFileResult(importSource(handle))
        runCurrent()
    }

    @Test
    fun theScreenOpensIdleAndCanStart() = runTest {
        val vm = vm()
        assertEquals(BackupPhase.Idle, vm.uiState.phase)
        assertTrue(vm.uiState.canStart)
        assertTrue(vm.uiState.isBackEnabled)
    }

    @Test
    fun exportRequestsTheSavePickerWithTodaysNameOnce() = runTest {
        val vm = vm()
        vm.export()
        val request = vm.uiState.pickerRequest!!
        assertEquals(BackupPickerKind.Export, request.kind)
        assertEquals("dayflow-backup-2026-12-09.json", request.suggestedName)
        assertFalse(vm.uiState.canStart, "a second tap waits for the open picker")

        vm.onPickerLaunched(request.id)
        assertNull(vm.uiState.pickerRequest)
        assertEquals(BackupPickerKind.Export, vm.uiState.awaiting, "still waiting for the answer")
    }

    @Test
    fun aSavedExportShowsItsCounts() = runTest {
        val vm = vm()
        vm.export()
        vm.onFileResult(exportTarget("content://out"))
        assertEquals(BackupPhase.Exporting, vm.uiState.phase)
        assertFalse(vm.uiState.canStart, "both actions are disabled while exporting")
        runCurrent()

        assertEquals(BackupPhase.ExportSaved(FakeBackupActions.summary.counts), vm.uiState.phase)
        assertEquals(listOf("export content://out"), actions.calls)
    }

    /** The questions that would remove the data follow it, wherever it was started and whatever was left. */
    @Test
    fun aRunningExportIsKnownUntilItsResultWasSeen() = runTest {
        val gate = CompletableDeferred<Unit>().also { actions.exportGate = it }
        actions.exportOutcome = ExportOutcome.Failed(ExportFailure.WriteFailed)
        val vm = vm()
        vm.export()
        vm.onFileResult(exportTarget("content://out"))
        runCurrent()
        vm.reset()
        vm.forgetExport()
        assertEquals(BackupPhase.Idle, vm.uiState.phase, "the Backup page starts over")
        assertEquals(ExportRun(BackupPhase.Exporting), vm.exportRun)

        advanceTimeBy(EXPORT_PATIENCE)
        runCurrent()
        assertEquals(ExportRun(BackupPhase.Exporting, isSlow = true), vm.exportRun)
        gate.complete(Unit)
        runCurrent()
        assertEquals(ExportRun(BackupPhase.ExportFailed(ExportFailure.WriteFailed)), vm.exportRun)
        assertEquals(BackupPhase.Idle, vm.uiState.phase)
        vm.forgetExport()
        assertEquals(ExportRun(), vm.exportRun)
    }

    @Test
    fun anEarlierExportThatStillRunsHidesTheResultOfALaterOne() = runTest {
        val first = CompletableDeferred<Unit>().also { actions.exportGate = it }
        val vm = vm()
        vm.export()
        vm.onFileResult(exportTarget("content://first"))
        runCurrent()
        vm.reset()
        actions.exportGate = null
        vm.export()
        vm.onFileResult(exportTarget("content://second"))
        runCurrent()
        assertIs<BackupPhase.ExportSaved>(vm.uiState.phase)
        assertEquals(BackupPhase.Exporting, vm.exportRun.phase, "the data is still being read")
        first.complete(Unit)
        runCurrent()
        assertIs<BackupPhase.ExportSaved>(vm.exportRun.phase)
    }

    // ---- An export that never ends (F001-4) ----

    /** Asks for a file and answers with [handle] for the request that was just made. */
    private fun BackupViewModel.exportTo(handle: String?) {
        export()
        val request = uiState.pickerRequest!!.id
        onPickerLaunched(request)
        onFileResult(BackupFileResult.ExportTarget(++resultId, handle?.let(::BackupFileHandle), request))
    }

    private fun failed(reason: ExportFailure) = BackupPhase.ExportFailed(reason)

    @Test
    fun anExportEndsAtItsLimitAndCanBeTriedAgain() = runTest {
        val stalled = CompletableDeferred<Unit>().also { actions.exportGate = it }
        actions.ignoresCancellation = true
        val vm = vm(EXPORT_LIMIT)
        vm.exportTo("content://slow")
        advanceTimeBy(EXPORT_LIMIT)
        assertEquals(ExportRun(BackupPhase.Exporting, isSlow = true), vm.exportRun)
        runCurrent()
        assertEquals(ExportRun(failed(ExportFailure.TimedOut)), vm.exportRun)
        assertEquals(failed(ExportFailure.TimedOut), vm.uiState.phase)
        assertTrue(failed(ExportFailure.TimedOut).canRetry && vm.uiState.canStart)

        actions.exportGate = null
        vm.exportTo("content://other")
        runCurrent()
        assertIs<BackupPhase.ExportSaved>(vm.exportRun.phase)
        // The first provider answers after all.
        actions.exportOutcome = ExportOutcome.Failed(ExportFailure.WriteFailed)
        stalled.complete(Unit)
        runCurrent()
        assertIs<BackupPhase.ExportSaved>(vm.exportRun.phase)
        assertIs<BackupPhase.ExportSaved>(vm.uiState.phase)
        assertEquals(listOf("export content://slow", "export content://other"), actions.calls)
    }

    @Test
    fun anExportThatEndsInTimeIsNotSaidToHaveTakenTooLong() = runTest {
        val vm = vm(EXPORT_LIMIT)
        vm.exportTo("content://out")
        runCurrent()
        advanceTimeBy(EXPORT_LIMIT * 2)
        runCurrent()
        assertIs<BackupPhase.ExportSaved>(vm.exportRun.phase)
        assertFalse(vm.exportRun.isSlow)
    }

    /** The app without accounts has nothing that waits for an export. */
    @Test
    fun withoutALimitAnExportGoesOn() = runTest {
        val gate = CompletableDeferred<Unit>().also { actions.exportGate = it }
        val vm = vm()
        vm.exportTo("content://out")
        advanceTimeBy(EXPORT_LIMIT * 10)
        runCurrent()
        assertEquals(BackupPhase.Exporting, vm.uiState.phase)
        gate.complete(Unit)
        runCurrent()
        assertIs<BackupPhase.ExportSaved>(vm.uiState.phase)
    }

    @Test
    fun aCancelledExportIsOverAtOnceAndItsLateAnswerChangesNothing() = runTest {
        for (isShown in listOf(true, false)) {
            val gate = CompletableDeferred<Unit>().also { actions.exportGate = it }
            actions.ignoresCancellation = true
            val vm = vm(EXPORT_LIMIT)
            vm.exportTo("content://out")
            runCurrent()
            if (!isShown) vm.reset()
            vm.cancelExport()
            vm.cancelExport()
            assertEquals(ExportRun(failed(ExportFailure.Cancelled)), vm.exportRun)
            assertEquals(if (isShown) failed(ExportFailure.Cancelled) else BackupPhase.Idle, vm.uiState.phase)
            assertTrue(vm.uiState.canStart)
            vm.forgetExport()
            gate.complete(Unit)
            runCurrent()
            advanceTimeBy(EXPORT_LIMIT * 2)
            runCurrent()
            assertEquals(ExportRun(), vm.exportRun, "neither its answer nor its limit")
        }
    }

    @Test
    fun cancellingWithoutARunningExportDoesNothing() = runTest {
        val vm = vm(EXPORT_LIMIT)
        vm.cancelExport()
        assertEquals(ExportRun(), vm.exportRun)
        vm.exportTo("content://out")
        runCurrent()
        vm.cancelExport()
        assertIs<BackupPhase.ExportSaved>(vm.exportRun.phase)
    }

    // ---- An export of data that is gone (F001-A1) ----

    /** [test] with an export that was left on the Backup page and has ended, or still waits for its gate. */
    private fun withLeftExport(test: suspend TestScope.(DataEpochCounter, BackupViewModel, CompletableDeferred<Unit>, isRunning: Boolean) -> Unit) {
        for (outcome in listOf(ExportOutcome.Exported(FakeBackupActions.summary, bytes = 100), ExportOutcome.Failed(ExportFailure.WriteFailed))) {
            for (isRunning in listOf(false, true)) runTest {
                val epochs = DataEpochCounter()
                val gate = CompletableDeferred<Unit>().also { actions.exportGate = it }
                actions.exportOutcome = outcome
                actions.ignoresCancellation = true
                val vm = vm(EXPORT_LIMIT, RestoreCoordinator(epochs.value, clock))
                vm.exportTo("content://out")
                runCurrent()
                vm.reset()
                if (!isRunning) gate.complete(Unit)
                runCurrent()
                assertEquals(isRunning, vm.exportRun.phase == BackupPhase.Exporting)
                test(epochs, vm, gate, isRunning)
            }
        }
    }

    /** A logout and a deletion both advance the epoch like this. This object lives on, and the next account signs in over it. */
    @Test
    fun onceTheDataHasGoneNobodyHearsOfItsExport() = withLeftExport { epochs, vm, gate, _ ->
        epochs.advance()
        runCurrent()
        assertEquals(ExportRun(), vm.exportRun)
        gate.complete(Unit)
        advanceTimeBy(EXPORT_LIMIT * 2)
        runCurrent()
        assertEquals(ExportRun(), vm.exportRun, "neither its late answer nor its limit")
        assertEquals(BackupUiState(), vm.uiState)

        actions.exportOutcome = ExportOutcome.Exported(FakeBackupActions.summary, bytes = 100)
        vm.exportTo("content://next")
        runCurrent()
        assertIs<BackupPhase.ExportSaved>(vm.exportRun.phase, "the next account can export")
    }

    @Test
    fun aResetOfTheSameAccountKeepsTheResultOfAnExport() = withLeftExport { epochs, vm, gate, isRunning ->
        val before = vm.exportRun
        epochs.advance(keepsViews = true)
        runCurrent()
        assertEquals(before, vm.exportRun)
        gate.complete(Unit)
        runCurrent()
        if (!isRunning) assertEquals(before, vm.exportRun)
        assertTrue(vm.exportRun.phase is BackupPhase.ExportSaved || vm.exportRun.phase is BackupPhase.ExportFailed)
    }

    /** It would write the next account's data into the file that the last one chose. */
    @Test
    fun aSaveScreenThatWasOpenWhenTheDataWentSavesNothing() = runTest {
        val epochs = DataEpochCounter()
        val vm = vm(EXPORT_LIMIT, RestoreCoordinator(epochs.value, clock))
        vm.export()
        val request = vm.uiState.pickerRequest!!.id
        vm.onPickerLaunched(request)
        epochs.advance()
        runCurrent()
        vm.onFileResult(BackupFileResult.ExportTarget(++resultId, BackupFileHandle("content://out"), request))
        runCurrent()
        assertEquals(listOf("discard content://out"), actions.calls)
        assertEquals(BackupUiState() to ExportRun(), vm.uiState to vm.exportRun)
    }

    /** The same person restores a file, and may still wait for the backup of what was there before. */
    @Test
    fun aRestoreDoesNotStopAnEarlierExport() = runTest {
        val gate = CompletableDeferred<Unit>().also { actions.exportGate = it }
        val vm = vm()
        vm.exportTo("content://out")
        runCurrent()
        vm.reset()
        pick(vm)
        vm.requestReplace()
        vm.confirmReplace({ NotificationAccess.Allowed })
        runCurrent()
        assertIs<BackupPhase.Restored>(vm.uiState.phase)
        assertEquals(BackupPhase.Exporting, vm.exportRun.phase)
        gate.complete(Unit)
        runCurrent()
        assertIs<BackupPhase.ExportSaved>(vm.exportRun.phase)
        assertIs<BackupPhase.Restored>(vm.uiState.phase)
    }

    /** A restore of the account begins by itself while the save screen is open. The file that was made there stays empty. */
    @Test
    fun aSaveScreenThatAnswersAfterARestoreBeganSaysThatNothingWasSaved() {
        for (moment in listOf("running", "finished", "acknowledged", "released")) runTest {
            val coordinator = RestoreCoordinator(epoch, clock)
            val vm = vm(EXPORT_LIMIT, coordinator)
            vm.export()
            val request = vm.uiState.pickerRequest!!.id
            vm.onPickerLaunched(request)
            val id = coordinator.begin()!!
            runCurrent()
            if (moment == "released") coordinator.release(id)
            if (moment == "finished" || moment == "acknowledged") coordinator.finish(id, RestoreOutcome.AccountRestored(summary = null))
            runCurrent()
            if (moment == "acknowledged") vm.done()
            runCurrent()
            val before = vm.uiState.phase
            vm.onFileResult(BackupFileResult.ExportTarget(++resultId, BackupFileHandle("content://out"), request))
            runCurrent()
            assertEquals(emptyList(), actions.calls)
            assertEquals(failed(ExportFailure.WriteFailed), vm.exportRun.phase, moment)
            assertEquals(if (before == BackupPhase.Idle) failed(ExportFailure.WriteFailed) else before, vm.uiState.phase, moment)

            vm.forgetExport()
            vm.onFileResult(BackupFileResult.ExportTarget(++resultId, BackupFileHandle("content://out"), request))
            assertEquals(ExportRun(), vm.exportRun, "it is said once")
        }
    }

    /** The save screen was closed without a file, or its answer comes after a logout: there is nothing to say. */
    @Test
    fun aSaveScreenThatWasOpenWhenARestoreBeganCanHaveNothingToSay() {
        for (isLoggedOut in listOf(false, true)) runTest {
            val epochs = DataEpochCounter()
            val coordinator = RestoreCoordinator(epochs.value, clock)
            val vm = vm(EXPORT_LIMIT, coordinator)
            vm.export()
            val request = vm.uiState.pickerRequest!!.id
            vm.onPickerLaunched(request)
            val id = coordinator.begin()!!
            runCurrent()
            epochs.advance()
            runCurrent()
            coordinator.finish(id, RestoreOutcome.AccountRestored(summary = null))
            runCurrent()
            if (isLoggedOut) {
                coordinator.forgetResult()
                epochs.advance()
                runCurrent()
            }
            val handle = if (isLoggedOut) BackupFileHandle("content://out") else null
            val before = vm.uiState
            vm.onFileResult(BackupFileResult.ExportTarget(++resultId, handle, request))
            runCurrent()
            assertEquals(before to ExportRun(), vm.uiState to vm.exportRun)
            assertEquals(listOfNotNull(handle?.let { "discard ${it.value}" }), actions.calls, "whoever signs in next gets no backup of it")
        }
    }

    /** The answer of a save screen belongs to the request that opened it. */
    @Test
    fun aSaveScreenThatAnswersLateIsNotTheNextOne() = runTest {
        val vm = vm()
        vm.export()
        val first = vm.uiState.pickerRequest!!.id
        vm.onPickerLaunched(first)
        vm.onFileResult(BackupFileResult.ExportTarget(++resultId, null, first))
        assertEquals(BackupUiState(), vm.uiState, "it is gone without an answer")

        vm.export()
        val second = vm.uiState.pickerRequest!!.id
        vm.onPickerLaunched(second)
        vm.onFileResult(BackupFileResult.ExportTarget(++resultId, BackupFileHandle("content://first"), first))
        runCurrent()
        assertEquals(listOf("discard content://first"), actions.calls)
        assertEquals(BackupPickerKind.Export, vm.uiState.awaiting)
        vm.onFileResult(BackupFileResult.ExportTarget(++resultId, BackupFileHandle("content://second"), second))
        runCurrent()
        assertEquals(listOf("discard content://first", "export content://second"), actions.calls)
    }

    @Test
    fun aSaveScreenOfAnEarlierProcessSavesNothingAndLeavesNoEmptyFile() = runTest {
        val vm = vm()
        vm.onFileResult(BackupFileResult.ExportTarget(++resultId, BackupFileHandle("content://earlier"), 1))
        runCurrent()
        assertEquals(BackupUiState() to ExportRun(), vm.uiState to vm.exportRun)
        assertEquals(listOf("discard content://earlier"), actions.calls)
    }

    /** What the system had just made for it would look like a backup. */
    @Test
    fun aFileThatNobodyWaitsForIsDiscardedAndThatIsToldOnce() {
        val texts = mapOf(
            DiscardedFile.DELETED to "No backup was saved. Export it again.",
            DiscardedFile.EMPTY to "No backup was saved. If the file you chose is empty, you can delete it.",
            DiscardedFile.KEPT to "No backup was saved. The file you chose wasn't changed.",
        )
        assertEquals(DiscardedFile.entries.toSet(), texts.keys)
        for ((found, text) in texts) runTest {
            val actions = FakeBackupActions(coordinator, epoch).apply { discarded = found }
            val vm = BackupViewModel(actions, clock, { TimeZone.UTC }, coordinator, coroutineScope = backgroundScope)
            val answer = BackupFileResult.ExportTarget(1, BackupFileHandle("content://late"), 1)
            vm.onFileResult(answer)
            runCurrent()
            assertEquals(text, BackupText.discarded(vm.discarded!!))
            vm.onDiscardedTold()
            vm.onFileResult(answer)
            vm.onFileResult(BackupFileResult.ExportTarget(2, null, 1))
            vm.onFileResult(BackupFileResult.ImportSource(3, BackupFileHandle("content://backup")))
            vm.onFileResult(BackupFileResult.ExportTarget(4, BackupFileHandle("content://taken"), -1), isTaken = true)
            runCurrent()
            assertEquals(null, vm.discarded, "nor is a file that somebody uses, or that was to be read")
            assertEquals(listOf("discard content://late"), actions.calls)
        }
    }

    @Test
    fun aFailedExportOffersTryAgainWhichOpensThePickerAgain() = runTest {
        actions.exportOutcome = ExportOutcome.Failed(ExportFailure.WriteFailed)
        val vm = vm()
        vm.export()
        vm.onFileResult(exportTarget("content://out"))
        runCurrent()
        val failed = assertIs<BackupPhase.ExportFailed>(vm.uiState.phase)
        assertEquals(ExportFailure.WriteFailed, failed.reason)
        assertTrue(failed.canRetry)

        vm.export()
        assertEquals(BackupPickerKind.Export, vm.uiState.pickerRequest?.kind)
    }

    @Test
    fun aTooLargeExportCarriesItsReasonAndOffersNoTryAgain() = runTest {
        actions.exportOutcome = ExportOutcome.Failed(ExportFailure.TooLarge)
        val vm = vm()
        vm.export()
        vm.onFileResult(exportTarget("content://out"))
        runCurrent()

        val failed = assertIs<BackupPhase.ExportFailed>(vm.uiState.phase)
        assertEquals(ExportFailure.TooLarge, failed.reason)
        assertFalse(failed.canRetry, "retrying cannot make the backup smaller")
        assertTrue(vm.uiState.canStart, "Restore stays available")
    }

    @Test
    fun aRestoreStartedElsewhereShowsAsRunningAndBlocksThePage() = runTest {
        val vm = vm()
        pick(vm)
        vm.requestReplace()
        val other = coordinator.begin()!!
        runCurrent()
        assertEquals(BackupPhase.Restoring, vm.uiState.phase, "the screen mirrors the coordinator")
        vm.confirmReplace({ NotificationAccess.Allowed })
        vm.export()
        assertNull(vm.uiState.pickerRequest, "nothing starts while another restore runs")

        coordinator.finish(other, RestoreOutcome.Failed)
        coordinator.acknowledge(other)
        runCurrent()
        assertEquals(BackupPhase.Idle, vm.uiState.phase, "an acknowledged result ends the shown restore")
        assertFalse("restore" in actions.calls, "no restore was started")
    }

    @Test
    fun aCancelledPickerReturnsToIdleSilentlyAndWritesNothing() = runTest {
        val vm = vm()
        vm.export()
        vm.onFileResult(exportTarget(null))
        assertEquals(BackupUiState(), vm.uiState)

        vm.chooseBackupFile()
        vm.onFileResult(importSource(null))
        runCurrent()
        assertEquals(BackupUiState(), vm.uiState)
        assertTrue(actions.calls.isEmpty(), "nothing was read or written")
    }

    @Test
    fun aResultWithNothingPendingTheOtherKindOrARepeatIsIgnored() = runTest {
        val vm = vm()
        // After process death the fresh screen awaits nothing.
        vm.onFileResult(importSource("content://late"))
        runCurrent()
        assertEquals(BackupUiState(), vm.uiState)

        vm.chooseBackupFile()
        vm.onFileResult(exportTarget("content://wrong-kind"))
        runCurrent()
        assertEquals(BackupPickerKind.Import, vm.uiState.awaiting, "the other kind is ignored")

        val answer = importSource("content://backup")
        vm.onFileResult(answer)
        runCurrent()
        vm.cancel()
        vm.onFileResult(answer)
        runCurrent()
        assertEquals(BackupPhase.Idle, vm.uiState.phase, "a repeated answer is handled once")
        assertEquals(listOf("discard content://wrong-kind", "load content://backup"), actions.calls)
    }

    @Test
    fun anInvalidFileShowsItsProblemAndChooseAnotherFileOpensThePicker() = runTest {
        actions.loadOutcome = LoadOutcome.Invalid(BackupProblem.Truncated)
        val vm = vm()
        vm.chooseBackupFile()
        vm.onFileResult(importSource("content://partial"))
        assertEquals(BackupPhase.Validating, vm.uiState.phase)
        runCurrent()
        assertEquals(BackupPhase.Invalid(BackupProblem.Truncated), vm.uiState.phase)

        vm.chooseBackupFile()
        assertEquals(BackupPickerKind.Import, vm.uiState.pickerRequest?.kind)
    }

    @Test
    fun thePreviewShowsTheFileAndRestoringNeedsExplicitConfirmation() = runTest {
        val vm = vm()
        pick(vm)
        val preview = assertIs<BackupPhase.Preview>(vm.uiState.phase)
        assertEquals(FakeBackupActions.loaded, preview.loaded)
        assertFalse(preview.isConfirming)

        vm.confirmReplace({ NotificationAccess.Allowed })
        runCurrent()
        assertFalse("restore" in actions.calls, "no restore without the dialog")

        vm.requestReplace()
        assertTrue(assertIs<BackupPhase.Preview>(vm.uiState.phase).isConfirming)
        vm.dismissConfirmation()
        assertFalse(assertIs<BackupPhase.Preview>(vm.uiState.phase).isConfirming)
        vm.cancel()
        runCurrent()
        assertEquals(BackupPhase.Idle, vm.uiState.phase)
        assertFalse("restore" in actions.calls, "cancelling the preview or the dialog writes nothing")
        assertEquals(RestoreState.Idle, coordinator.state.value)
        assertTrue(acknowledged.isEmpty())
    }

    @Test
    fun aConfirmedRestoreHoldsBackThenReportsRestoredFromTheCoordinator() = runTest {
        val gate = CompletableDeferred<Unit>()
        actions.restoreGate = gate
        val vm = vm()
        pick(vm)
        vm.requestReplace()
        vm.confirmReplace({ NotificationAccess.Allowed })
        runCurrent()

        assertEquals(BackupPhase.Restoring, vm.uiState.phase)
        assertIs<RestoreState.Restoring>(coordinator.state.value)
        assertFalse(vm.uiState.isBackEnabled)
        assertFalse(vm.back(), "Back does nothing while restoring")
        assertEquals(BackupPhase.Restoring, vm.uiState.phase)
        vm.cancel()
        assertEquals(BackupPhase.Restoring, vm.uiState.phase)

        gate.complete(Unit)
        runCurrent()
        val finished = assertIs<RestoreState.Finished>(coordinator.state.value)
        assertEquals(BackupPhase.Restored(FakeBackupActions.summary, false, restoreId = finished.id), vm.uiState.phase)
        assertEquals(1L, epoch.value, "the restore committed once")
        assertTrue(acknowledged.isEmpty(), "the result waits for Done")
        assertEquals(listOf("load content://backup", "restore"), actions.calls)
    }

    @Test
    fun restoredWithNotificationsOffIsNotAFailure() = runTest {
        actions.restoreOutcomes += RestoreOutcome.Restored(FakeBackupActions.summary, notificationsUnavailable = true)
        val vm = vm()
        pick(vm)
        vm.requestReplace()
        vm.confirmReplace({ NotificationAccess.Denied })
        runCurrent()

        val restored = assertIs<BackupPhase.Restored>(vm.uiState.phase)
        assertTrue(restored.notificationsUnavailable)
        assertEquals(listOf(NotificationAccess.Denied), actions.accessSeen, "the access is read through the lambda")
        assertIs<RestoreState.Finished>(coordinator.state.value)
    }

    @Test
    fun aFailedRestoreSaysNothingChangedAndTryAgainRestoresTheSameFile() = runTest {
        actions.restoreOutcomes += RestoreOutcome.Failed
        val vm = vm()
        pick(vm)
        vm.requestReplace()
        vm.confirmReplace({ NotificationAccess.Allowed })
        runCurrent()
        val finished = assertIs<RestoreState.Finished>(coordinator.state.value)
        assertEquals(BackupPhase.RestoreFailed(FakeBackupActions.loaded, finished.id), vm.uiState.phase)
        assertEquals(0L, epoch.value, "nothing changed")

        vm.retryRestore({ NotificationAccess.Allowed })
        runCurrent()
        assertIs<BackupPhase.Restored>(vm.uiState.phase)
        assertEquals(2, actions.calls.count { it == "restore" })
    }

    @Test
    fun doneAndBackAfterARestoreFinishItInThePlanner() = runTest {
        val vm = vm()
        pick(vm)
        vm.requestReplace()
        vm.confirmReplace({ NotificationAccess.Allowed })
        runCurrent()
        val first = assertIs<BackupPhase.Restored>(vm.uiState.phase).restoreId
        vm.done()
        runCurrent()
        assertEquals(BackupPhase.Idle, vm.uiState.phase)
        assertEquals(listOf(first), acknowledged)
        assertEquals(RestoreState.Idle, coordinator.state.value)

        pick(vm)
        vm.requestReplace()
        vm.confirmReplace({ NotificationAccess.Allowed })
        runCurrent()
        val second = assertIs<BackupPhase.Restored>(vm.uiState.phase).restoreId
        assertFalse(vm.back(), "Back after a restore is Done; the planner navigates")
        assertEquals(listOf(first, second), acknowledged)
        assertEquals(RestoreState.Idle, coordinator.state.value)
    }

    @Test
    fun cancelOnAFailedRestoreAcknowledgesItAndReturnsToThePage() = runTest {
        actions.restoreOutcomes += RestoreOutcome.Failed
        val vm = vm()
        pick(vm)
        vm.requestReplace()
        vm.confirmReplace({ NotificationAccess.Allowed })
        runCurrent()
        val failed = assertIs<BackupPhase.RestoreFailed>(vm.uiState.phase)

        assertFalse(vm.back(), "Back on a failure is Cancel")
        runCurrent()
        assertEquals(BackupPhase.Idle, vm.uiState.phase)
        assertEquals(listOf(failed.restoreId), acknowledged)
        assertEquals(RestoreState.Idle, coordinator.state.value)
        vm.retryRestore({ NotificationAccess.Allowed })
        runCurrent()
        assertEquals(1, actions.calls.count { it == "restore" }, "Try again is gone after Cancel")
    }

    @Test
    fun backLeavesFromThePageAndStepsBackFromARestoreStep() = runTest {
        val vm = vm()
        assertTrue(vm.back(), "the Backup page closes to Profile")

        pick(vm)
        vm.requestReplace()
        assertFalse(vm.back())
        assertFalse(assertIs<BackupPhase.Preview>(vm.uiState.phase).isConfirming, "the dialog closes first")
        assertFalse(vm.back())
        assertEquals(BackupPhase.Idle, vm.uiState.phase, "then the preview returns to the page")
        assertFalse("restore" in actions.calls)
    }

    @Test
    fun leavingDuringValidationDropsItsResult() = runTest {
        val vm = vm()
        vm.chooseBackupFile()
        vm.onFileResult(importSource("content://backup"))
        vm.reset()
        runCurrent()
        assertEquals(BackupUiState(), vm.uiState)
    }

    @Test
    fun theExactTimingAnswerIsReadThroughItsLambda() = runTest {
        val vm = vm()
        pick(vm)
        vm.requestReplace()
        vm.confirmReplace({ NotificationAccess.Allowed }, { false })
        runCurrent()
        assertIs<BackupPhase.Restored>(vm.uiState.phase)
        assertEquals(listOf(false), actions.exactSeen)
    }
}
