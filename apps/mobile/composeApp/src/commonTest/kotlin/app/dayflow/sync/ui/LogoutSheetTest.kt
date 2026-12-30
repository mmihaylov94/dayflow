package app.dayflow.sync.ui

import app.dayflow.account.AccountInfo
import app.dayflow.account.AccountPage
import app.dayflow.account.AccountScene
import app.dayflow.account.AccountStatus
import app.dayflow.account.AuthProblem
import app.dayflow.account.AuthResult
import app.dayflow.account.LogoutStep
import app.dayflow.account.UnfinishedWork
import app.dayflow.account.WaitingChanges
import app.dayflow.account.accountTest
import app.dayflow.account.refused
import app.dayflow.account.ui.AccountText
import app.dayflow.account.ui.BackupExport
import app.dayflow.account.ui.PageAction
import app.dayflow.account.ui.assertPlain
import app.dayflow.account.ui.exportOf
import app.dayflow.backup.BackupFileHandle
import app.dayflow.backup.BackupFileResult
import app.dayflow.backup.ExportFailure
import app.dayflow.backup.ExportOutcome
import app.dayflow.backup.OpenSavePickers
import app.dayflow.backup.RestoreCoordinator
import app.dayflow.backup.RestoreOutcome
import app.dayflow.backup.RestoreState
import app.dayflow.backup.ui.BackupPhase
import app.dayflow.backup.ui.BackupViewModel
import app.dayflow.backup.ui.EXPORT_LIMIT
import app.dayflow.backup.ui.EXPORT_PATIENCE
import app.dayflow.backup.ui.FakeBackupActions
import app.dayflow.mustShowRestore
import app.dayflow.sync.SyncOverview
import app.dayflow.sync.SyncStatus
import app.dayflow.sync.bootstrap.PlannerGate
import app.dayflow.testing.TestClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.datetime.TimeZone

private const val REMOVES = "Logging out removes the account's tasks, lists, goals and reminders from this device."
private const val BACK = " They come back when you sign in again."
private const val KEPT = "Files you exported are kept."
private const val OFFLINE = "You're offline. You can still log out, but your account may count this device as signed in for a while."

/** Every step of the Log out question, and that nothing goes before its answer. */
class LogoutSheetTest {
    private var phase: BackupPhase = BackupPhase.Idle
    private var exports = 0
    private var isSlow = false

    private fun AccountScene.sheet(canStart: Boolean = phase != BackupPhase.Exporting): ShownLogout? =
        logoutOf(accounts, BackupExport(phase, canStart, isSlow) { exports++ })?.also { shown ->
            (shown.lines + shown.actions.labels + listOfNotNull(shown.title, shown.progress, shown.afterLost)).forEach(::assertPlain)
        }

    private fun AccountScene.shown() = assertNotNull(sheet())

    private fun AccountScene.end(problem: AuthProblem) {
        api.account = refused(problem)
        act { refresh() }
    }

    @Test
    fun theLastChangesAreSyncedFirstThenOneQuestionRemovesEverything() = accountTest { test ->
        engine(test, SyncStatus.Pending(2), pending = 2)
        assertNull(sheet())
        val run = CompletableDeferred<Unit>()
        sync.onRun = { run.await() }
        act { logOut() }
        shown().let {
            assertEquals("Log out" to "Syncing your latest changes first…", it.title to it.progress)
            assertEquals(listOf("Cancel"), it.actions.labels)
            assertNotNull(it.onDismiss)
        }
        engine(test, SyncStatus.Synced(SYNCED_AT))
        run.complete(Unit)
        test.runCurrent()
        shown().let {
            assertEquals("Log out?", it.title)
            assertEquals(listOf("Everything is synced. $REMOVES$BACK", KEPT), it.lines)
            assertNull(it.lost)
            assertEquals(listOf("Cancel", "Log out"), it.actions.labels)
        }
        assertNothingRemoved()
        val wiping = CompletableDeferred<Unit>()
        wipe.afterMarker = { wiping.await() }
        act { shown().actions.tap("Log out") }
        shown().let {
            assertEquals("Removing your data from this device…", it.progress)
            assertEquals(emptyList(), it.actions)
            assertNull(it.onDismiss)
        }
        wiping.complete(Unit)
        test.runCurrent()
        assertRemoved()
        assertNull(sheet())
        assertEquals(AccountPage.WELCOME to AccountInfo.LOGGED_OUT, form.page to form.info)
        assertEquals(PlannerGate.SIGN_IN, accounts.gate)
    }

    @Test
    fun aSyncThatNeverAnswersAsksWithWhatStillWaits() = accountTest { test ->
        engine(test, SyncStatus.Syncing, pending = 2)
        sync.waiting = WaitingChanges(pending = 2, conflicts = 0)
        sync.onRun = { awaitCancellation() }
        act { logOut() }
        test.advanceTimeBy(11.seconds)
        test.runCurrent()
        shown().let {
            assertEquals("Log out and lose these?", it.title)
            assertEquals(listOf("Syncing is taking longer than usual."), it.lines)
            assertEquals(WaitingChanges(2, 0), it.lost, "zeros included")
        }
        assertNothingRemoved()
    }

    @Test
    fun offlineItAsksWithTheReasonAndCanTryAgain() = accountTest { test ->
        engine(test, SyncStatus.Offline(3), pending = 3)
        sync.waiting = WaitingChanges(pending = 3, conflicts = 1)
        act { logOut() }
        shown().let {
            assertEquals(listOf("Dayflow can't be reached right now."), it.lines)
            assertEquals(WaitingChanges(3, 1), it.lost)
            assertEquals("Logging out removes the account's data from this device, and these can't be brought back. $KEPT", it.afterLost)
            assertTrue(it.isStacked)
            assertEquals(listOf("Sync now", "Export backup", "Log out and delete local data", "Cancel"), it.actions.labels)
            assertEquals(PageAction.Style.DANGER, it.actions[2].style)
        }
        sync.calls.clear()
        sync.onRun = {
            sync.states.value = ready.copy(overview = SyncOverview(SyncStatus.Synced(SYNCED_AT), SYNCED_AT, pending = 0, conflicts = 0))
            sync.waiting = WaitingChanges()
        }
        act { shown().actions.tap("Sync now") }
        assertTrue("run MANUAL" in sync.calls)
        assertEquals("Log out?", shown().title)
        assertNothingRemoved()
    }

    @Test
    fun offlineWithNothingWaitingSaysWhatTheAccountMayStillCount() = accountTest { test ->
        engine(test, SyncStatus.Offline(0))
        act { logOut() }
        assertEquals(listOf("Nothing is waiting to sync. $REMOVES$BACK", KEPT, OFFLINE), shown().lines)
        api.signOut = AuthResult.Offline
        act { shown().actions.tap("Log out") }
        assertRemoved()
    }

    @Test
    fun anEndedSessionOffersToSignInAgain() = accountTest { test ->
        engine(test, SyncStatus.AuthRequired(accountDeleted = false), pending = 2)
        end(AuthProblem.SESSION_REVOKED)
        act { logOut() }
        shown().let {
            assertEquals(listOf("Your session has ended. To keep your changes, sign in again before you log out."), it.lines)
            assertEquals(listOf("Sign in again", "Export backup", "Log out and delete local data", "Cancel"), it.actions.labels)
        }
        act { shown().actions.tap("Sign in again") }
        assertNull(sheet())
        assertEquals(AccountPage.WELCOME, form.page)
        assertNothingRemoved()
    }

    @Test
    fun aDeletedAccountCannotSyncAndNothingComesBack() = accountTest { test ->
        engine(test, SyncStatus.AuthRequired(accountDeleted = true), pending = 1)
        end(AuthProblem.ACCOUNT_DELETED)
        act { logOut() }
        assertEquals(listOf("This account is scheduled for deletion, so nothing can sync."), shown().lines)
        assertEquals(listOf("Export backup", "Log out and delete local data", "Cancel"), shown().actions.labels)
        act { cancelLogout() }
        sync.waiting = WaitingChanges()
        act { logOut() }
        assertEquals(listOf("Nothing is waiting to sync. $REMOVES", KEPT), shown().lines)
    }

    @Test
    fun conflictsAloneAreLostTooAndNeedNoReason() = accountTest { test ->
        engine(test, SyncStatus.Synced(SYNCED_AT))
        sync.waiting = WaitingChanges(pending = 0, conflicts = 2)
        act { logOut() }
        assertEquals(WaitingChanges(0, 2) to emptyList(), shown().lost to shown().lines)
    }

    @Test
    fun anExportThatFailsOrIsCancelledRemovesNothing() = accountTest { test ->
        engine(test, SyncStatus.Offline(1), pending = 1)
        act { logOut() }
        act { shown().actions.tap("Export backup") }
        assertEquals(1, exports)
        // The system's save screen was left: the question is as it was.
        assertEquals("Log out and lose these?", shown().title)

        phase = BackupPhase.Exporting
        shown().let { shown ->
            assertEquals(emptyList(), shown.actions.filter { it.isEnabled }.labels, "the data is still being read, and its result comes first")
            assertNull(shown.onDismiss)
        }
        phase = BackupPhase.ExportFailed(ExportFailure.WriteFailed)
        shown().let { shown ->
            assertEquals(phase, shown.export)
            assertTrue(shown.actions.all { it.isEnabled })
            assertNotNull(shown.onDismiss)
        }
        assertEquals(LogoutStep.ASKING, state.logout?.step)
        assertNothingRemoved()
    }

    /** It may never end. The logout can be left then, but nothing can be removed, also not by asking again. */
    @Test
    fun aSlowExportHoldsOnlyTheRemoval() = accountTest { test ->
        engine(test, SyncStatus.Offline(1), pending = 1)
        act { logOut() }
        phase = BackupPhase.Exporting
        isSlow = true
        assertEquals(listOf("Cancel"), shown().actions.filter { it.isEnabled }.labels)
        assertEquals(phase, shown().export, "nothing says that it was saved")
        act { shown().actions.tap("Cancel") }
        assertNull(sheet())

        act { logOut() }
        assertEquals("Log out and lose these?" to phase, shown().title to shown().export)
        assertFalse(shown().actions.single { it.label == "Log out and delete local data" }.isEnabled)
        act { assertNotNull(shown().onDismiss).invoke() }
        engine(test, SyncStatus.Synced(SYNCED_AT))
        act { logOut() }
        assertEquals("Log out?" to phase, shown().title to shown().export)
        assertEquals(listOf("Cancel"), shown().actions.filter { it.isEnabled }.labels, "with nothing waiting, too")
        assertNothingRemoved()
    }

    /** The whole way over the real export: what the second question knows of the first one's. */
    @Test
    fun anExportOutlivesTheQuestionThatStartedIt() = accountTest { test ->
        val clock = TestClock(SYNCED_AT)
        val epoch = MutableStateFlow(0L)
        val coordinator = RestoreCoordinator(epoch, clock)
        val gate = CompletableDeferred<Unit>()
        val actions = FakeBackupActions(coordinator, epoch).apply {
            exportGate = gate
            exportOutcome = ExportOutcome.Failed(ExportFailure.WriteFailed)
        }
        val backup = BackupViewModel(actions, clock, { TimeZone.UTC }, coordinator, coroutineScope = test.backgroundScope)
        fun question() = assertNotNull(logoutOf(accounts, exportOf(backup)))
        engine(test, SyncStatus.Offline(1), pending = 1)
        act { logOut() }
        act { question().actions.tap("Export backup") }
        backup.onFileResult(BackupFileResult.ExportTarget(1, BackupFileHandle("content://slow")))
        test.runCurrent()
        assertNull(question().onDismiss)
        test.advanceTimeBy(EXPORT_PATIENCE)
        test.runCurrent()
        act { question().actions.tap("Cancel") }
        // As the app does when the question closes.
        backup.reset()
        backup.forgetExport()

        act { logOut() }
        assertTrue(question().actions.filter { it.isEnabled }.labels.none { it == "Log out and delete local data" || it == "Export backup" })
        gate.complete(Unit)
        test.runCurrent()
        assertEquals(BackupPhase.ExportFailed(ExportFailure.WriteFailed), question().export)
        assertTrue(question().actions.all { it.isEnabled })
        assertNothingRemoved()
    }

    // ---- An export that never ends (F001-4) ----

    /** The losing question over the real export, as the app wires it, whose provider hangs until [gate]. */
    private fun AccountScene.exporting(test: TestScope, gate: CompletableDeferred<Unit>?): Pair<BackupViewModel, FakeBackupActions> {
        val clock = TestClock(SYNCED_AT)
        val epoch = MutableStateFlow(0L)
        val coordinator = RestoreCoordinator(epoch, clock)
        val actions = FakeBackupActions(coordinator, epoch).apply {
            exportGate = gate
            ignoresCancellation = true
        }
        engine(test, SyncStatus.Offline(1), pending = 1)
        act { logOut() }
        return BackupViewModel(actions, clock, { TimeZone.UTC }, coordinator, exportLimit = EXPORT_LIMIT, coroutineScope = test.backgroundScope) to actions
    }

    private fun AccountScene.question(backup: BackupViewModel) = assertNotNull(logoutOf(accounts, exportOf(backup)))

    /** Opens the save screen and returns its request. */
    private fun AccountScene.openSaveScreen(backup: BackupViewModel): Long {
        act { question(backup).actions.tap("Export backup") }
        return assertNotNull(backup.uiState.pickerRequest).id.also(backup::onPickerLaunched)
    }

    private fun AccountScene.export(backup: BackupViewModel, file: String) {
        val request = openSaveScreen(backup)
        act { backup.onFileResult(BackupFileResult.ExportTarget(request, BackupFileHandle(file), request)) }
    }

    @Test
    fun aStalledExportEndsAfterTwoMinutesAndTheLogoutGoesOn() = accountTest { test ->
        val gate = CompletableDeferred<Unit>()
        val (backup, _) = exporting(test, gate)
        export(backup, "content://slow")
        test.advanceTimeBy(2.minutes)
        assertFalse(question(backup).actions.single { it.label == "Log out and delete local data" }.isEnabled)
        test.runCurrent()
        assertEquals(BackupPhase.ExportFailed(ExportFailure.TimedOut), question(backup).export)
        assertEquals(listOf("Sync now", "Export backup", "Log out and delete local data", "Cancel"), question(backup).actions.filter { it.isEnabled }.labels)
        assertNothingRemoved()
        act { question(backup).actions.tap("Log out and delete local data") }
        assertRemoved()
        gate.complete(Unit)
        test.runCurrent()
        assertEquals(BackupPhase.ExportFailed(ExportFailure.TimedOut), backup.exportRun.phase)
    }

    @Test
    fun aRunningExportCanBeCancelledAtOnce() = accountTest { test ->
        val gate = CompletableDeferred<Unit>()
        val (backup, actions) = exporting(test, gate)
        export(backup, "content://slow")
        assertEquals(listOf("Sync now", "Cancel export", "Log out and delete local data", "Cancel"), question(backup).actions.labels)
        assertEquals(listOf("Cancel export"), question(backup).actions.filter { it.isEnabled }.labels)
        act { question(backup).actions.tap("Cancel export") }
        assertEquals(BackupPhase.ExportFailed(ExportFailure.Cancelled), question(backup).export)
        assertEquals("Export cancelled. The file you chose may be incomplete.", AccountText.export(backup.exportRun.phase))
        assertTrue(question(backup).actions.all { it.isEnabled })
        assertEquals(LogoutStep.ASKING, state.logout?.step)
        assertNothingRemoved()

        // Another place, then the logout, then the first provider answers.
        actions.exportGate = null
        export(backup, "content://other")
        assertTrue(question(backup).export is BackupPhase.ExportSaved)
        act { question(backup).actions.tap("Log out and delete local data") }
        assertRemoved()
        gate.complete(Unit)
        test.runCurrent()
        assertTrue(backup.exportRun.phase is BackupPhase.ExportSaved)
    }

    /** The result of the restore waits behind the question, whatever becomes of the export, and is shown once. */
    @Test
    fun afterAFinishedRestoreTheQuestionStillExports() {
        val saved = ExportOutcome.Exported(FakeBackupActions.summary, bytes = 100)
        val ways = listOf<Pair<ExportOutcome?, String>>(
            saved to "saved", ExportOutcome.Failed(ExportFailure.WriteFailed) to "failed", null to "cancelled", saved to "no file", saved to "left",
        )
        for ((outcome, way) in ways) accountTest { test ->
            val gate = CompletableDeferred<Unit>()
            val (backup, actions) = exporting(test, gate)
            val coordinator = actions.coordinator
            val id = assertNotNull(coordinator.begin())
            test.runCurrent()
            assertFalse(question(backup).actions.single { it.label == "Export backup" }.isEnabled, "not while it replaces the data")
            coordinator.finish(id, RestoreOutcome.AccountRestored(FakeBackupActions.summary))
            test.runCurrent()
            assertTrue(question(backup).actions.single { it.label == "Export backup" }.isEnabled, way)

            if (way == "no file") {
                val request = openSaveScreen(backup)
                backup.onShown()
                act { backup.onFileResult(BackupFileResult.ExportTarget(request, null, request)) }
                assertEquals(BackupPhase.Idle, question(backup).export)
            } else {
                export(backup, "content://file")
                assertEquals(BackupPhase.Exporting, question(backup).export)
                when (way) {
                    "cancelled" -> act { question(backup).actions.tap("Cancel export") }
                    "left" -> {
                        test.advanceTimeBy(EXPORT_PATIENCE)
                        test.runCurrent()
                    }
                    else -> {
                        actions.exportOutcome = assertNotNull(outcome)
                        gate.complete(Unit)
                        test.runCurrent()
                    }
                }
            }
            if (way != "left") assertTrue(question(backup).actions.all { it.isEnabled }, "$way: and again")
            assertNothingRemoved()

            act { question(backup).actions.tap("Cancel") }
            assertTrue(mustShowRestore(coordinator.state.value, state.logout))
            // As the app does when the question closes and the Backup page opens.
            backup.reset()
            if (way != "left") backup.forgetExport()
            backup.onShown()
            assertEquals(id, (backup.uiState.phase as? BackupPhase.Restored)?.restoreId, way)
            backup.done()
            backup.reset()
            test.runCurrent()
            backup.onShown()
            assertEquals(BackupPhase.Idle to RestoreState.Idle, backup.uiState.phase to coordinator.state.value, way)
            if (way == "left") {
                gate.complete(Unit)
                test.runCurrent()
                assertTrue(backup.exportRun.phase is BackupPhase.ExportSaved, "leaving the result does not end the export")
            }
        }
    }

    /** Started on the Backup page, and by now nothing waits any more. */
    @Test
    fun theOrdinaryQuestionCanCancelAnExportToo() = accountTest { test ->
        val (backup, _) = exporting(test, CompletableDeferred())
        export(backup, "content://slow")
        act { cancelLogout() }
        engine(test, SyncStatus.Synced(SYNCED_AT))
        sync.waiting = WaitingChanges()
        act { logOut() }
        assertEquals("Log out?" to listOf("Cancel export", "Cancel", "Log out"), question(backup).title to question(backup).actions.labels)
        act { question(backup).actions.tap("Cancel export") }
        assertEquals(listOf("Cancel", "Log out"), question(backup).actions.filter { it.isEnabled }.labels)
        act { question(backup).actions.tap("Log out") }
        assertRemoved()
    }

    /** The app is in front again, and the save screen has not said anything. */
    @Test
    fun aSaveScreenThatNeverAnswersHoldsNothing() = accountTest { test ->
        val (backup, actions) = exporting(test, gate = null)
        val pickers = OpenSavePickers()
        val request = openSaveScreen(backup).also(pickers::onOpened)
        assertFalse(question(backup).actions.single { it.label == "Export backup" }.isEnabled)
        backup.onFileResult(BackupFileResult.ExportTarget(1, null, pickers.giveUp()))
        assertTrue(question(backup).actions.all { it.isEnabled })

        val second = openSaveScreen(backup).also(pickers::onOpened)
        assertEquals(second, pickers.onAnswered())
        act { backup.onFileResult(BackupFileResult.ExportTarget(2, BackupFileHandle("content://first"), pickers.onAnswered())) }
        assertEquals(emptyList(), actions.calls, "the answer of request $request was taken for request $second")
        act { backup.onFileResult(BackupFileResult.ExportTarget(3, BackupFileHandle("content://second"), second)) }
        assertEquals(listOf("export content://second"), actions.calls)
        assertNothingRemoved()
    }

    /** No sync keeps it, so nothing is said about syncing. */
    @Test
    fun aDraftAloneIsLostToo() = accountTest { test ->
        engine(test, SyncStatus.Offline(0))
        sync.waiting = WaitingChanges(draft = 7)
        act { logOut() }
        shown().let {
            assertEquals("Log out and lose these?" to emptyList(), it.title to it.lines)
            assertEquals(WaitingChanges(draft = 7), it.lost)
            assertEquals(listOf("Export backup", "Log out and delete local data", "Cancel"), it.actions.labels)
        }
        assertEquals(
            listOf("Changes not synced" to 0, "Conflicts not decided" to 0, "Unsaved task draft" to 1), AccountText.counts(WaitingChanges(draft = 7)),
        )
        assertEquals(2, AccountText.counts(WaitingChanges(pending = 1)).size, "without a draft nothing is said of one")
    }

    @Test
    fun cancellingOrAProcessDeathRemovesNothing() = accountTest { test ->
        engine(test, SyncStatus.Offline(1), pending = 1)
        act { logOut() }
        act { assertNotNull(shown().onDismiss).invoke() }
        assertNull(sheet())
        act { logOut() }
        restart()
        assertNull(sheet())
        assertFalse(state.isSigningOut)
        assertNothingRemoved()
    }

    @Test
    fun tasksThatNeverJoinedTheAccountStay() = accountTest(isBound = false) { test ->
        engine(test, SyncStatus.NotSignedIn)
        act { logOut() }
        shown().let {
            assertEquals("Log out?", it.title)
            assertEquals(listOf("The tasks on this device stay here, because they aren't part of your account."), it.lines)
            assertEquals(listOf("Cancel", "Log out"), it.actions.labels)
        }
        act { shown().actions.tap("Log out") }
        assertEquals(AccountStatus.NotSignedIn, state.status)
        assertEquals(0, wipe.wipes)
        assertEquals(PlannerGate.OPEN, accounts.gate)
    }

    /** What was uploaded is asked for before the session ends, and without an answer the user decides. */
    @Test
    fun aSetupIsCancelledFirstAndAnUnclearUploadIsAskedAbout() = accountTest(isBound = false) { test ->
        engine(test, SyncStatus.NotSignedIn)
        sync.work = UnfinishedWork.SETUP
        sync.onEndSetup = { awaitCancellation() }
        act { logOut() }
        shown().let {
            assertEquals("Setting up sync is unfinished" to null, it.title to it.progress)
            assertEquals(listOf("Dayflow first cancels it. The tasks on this device stay here."), it.lines)
            assertEquals(listOf("Cancel", "Continue"), it.actions.labels)
        }
        act { shown().actions.tap("Continue") }
        shown().let {
            assertEquals("Log out" to "Cancelling the upload…", it.title to it.progress)
            assertEquals(listOf("Cancel", "Skip"), it.actions.labels)
            assertNotNull(it.onDismiss)
        }
        act { shown().actions.tap("Skip") }
        shown().let {
            assertEquals("Log out now?" to null, it.title to it.progress)
            assertEquals(
                listOf(
                    "There is no answer yet. Your account may already contain this device's data.",
                    "The tasks on this device stay here either way.",
                ),
                it.lines,
            )
            assertNull(it.lost)
            assertEquals(listOf("Cancel", "Log out"), it.actions.labels)
        }
        act { shown().actions.tap("Log out") }
        assertEquals(AccountStatus.NotSignedIn, state.status)
        assertEquals(0, wipe.wipes)
    }

    /** The removal stopped halfway, also in an earlier process: the planner is closed, and finishing it is all that is left. */
    @Test
    fun aRemovalThatStoppedCanBeFinishedAlsoAfterARestart() = accountTest { test ->
        engine(test, SyncStatus.Synced(SYNCED_AT))
        var isBroken = true
        wipe.afterMarker = { if (isBroken) throw IllegalStateException("storage") }
        act { logOut() }
        act { shown().actions.tap("Log out") }
        fun assertFailed() = shown().let {
            assertEquals("Couldn't finish logging out", it.title)
            assertEquals(listOf("Try again"), it.actions.labels)
            assertNull(it.onDismiss)
        }
        assertFailed()
        restart()
        assertEquals(PlannerGate.LOADING, accounts.gate)
        assertFailed()
        isBroken = false
        act { shown().actions.tap("Try again") }
        assertRemoved()
        assertNull(sheet())
    }

    @Test
    fun theRemovalOfALeftDeletionIsNotCalledALogout() = accountTest {
        val wiping = CompletableDeferred<Unit>()
        wipe.afterMarker = { wiping.await() }
        at(AccountPage.DELETE_PROOF)
        confirmDeletion()
        assertNull(sheet(), "its own page says it")
        act { leave() }
        assertEquals("Account deletion" to "Removing your data from this device…", shown().title to shown().progress)
        assertNull(shown().onDismiss)
        act { wiping.complete(Unit) }
        assertRemoved()
        assertNull(sheet())
    }

    @Test
    fun anUnfinishedRemovalShowsItsProgressOnTheNextStart() = accountTest {
        wipe.isMarked = true
        wipe.hasBegun = true
        wipe.afterMarker = { awaitCancellation() }
        restart()
        assertEquals("Removing your data from this device…", shown().progress)
        assertEquals(emptyList(), shown().actions)
    }

    /** The snackbar would be behind the question. */
    @Test
    fun aQuestionThatReturnsSaysWhy() = accountTest { test ->
        val unsent = "Something went wrong while syncing."
        engine(test, SyncStatus.Error, pending = 1)
        act { logOut() }
        sync.failsToLeave = true
        act { shown().actions.tap("Log out and delete local data") }
        assertEquals(listOf("Something went wrong, so you weren't logged out and nothing was removed. Try again.", unsent), shown().lines)
        assertNull(state.message)

        sync.failsToLeave = false
        sync.waiting = WaitingChanges(pending = 2)
        act { shown().actions.tap("Log out and delete local data") }
        assertEquals(
            listOf("Something changed on this device in the meantime, so nothing was removed. Check again what would be lost.", unsent),
            shown().lines,
        )
        assertEquals(WaitingChanges(pending = 2), shown().lost)

        sync.waiting = WaitingChanges()
        act { shown().actions.tap("Sync now") }
        assertEquals(1, shown().lines.count { "nothing" in it.lowercase() }, "only what is lost, after another sync")
        assertNothingRemoved()
    }

    @Test
    fun aQuestionOfTheNextStartSaysThatNothingIsGone() = accountTest {
        wipe.isMarked = true
        wipe.agreed = WaitingChanges(pending = 1)
        sync.waiting = WaitingChanges(pending = 2)
        restart()
        assertEquals("Log out and lose these?", shown().title)
        assertEquals("Dayflow closed before it finished logging out, and nothing was removed. Check again what would be lost.", shown().lines.first())
        assertEquals(WaitingChanges(pending = 2), shown().lost)
        assertTrue("Cancel" in shown().actions.labels)
        assertNothingRemoved()
    }

    @Test
    fun everyReasonIsPlain() {
        SyncState.entries.mapNotNull { LogoutText.reason(AccountStatus.SignedIn(null), it) }.forEach(::assertPlain)
        assertNull(LogoutText.reason(AccountStatus.SignedIn(null), SyncState.PENDING))
    }
}
