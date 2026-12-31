package app.dayflow.sync.migration.ui

import app.dayflow.account.AccountScene
import app.dayflow.account.StoredCredential
import app.dayflow.account.accountTest
import app.dayflow.account.ui.assertPlain
import app.dayflow.backup.BackupAppVersion
import app.dayflow.backup.BackupFileHandle
import app.dayflow.backup.BackupFileResult
import app.dayflow.backup.BackupMetadata
import app.dayflow.backup.BackupProblem
import app.dayflow.backup.BackupSummary
import app.dayflow.backup.ExportFailure
import app.dayflow.backup.ExportOutcome
import app.dayflow.backup.ui.BackupPhase
import app.dayflow.backup.ui.EXPORT_LIMIT
import app.dayflow.sync.SyncStatus
import app.dayflow.sync.migration.CancelOutcome
import app.dayflow.sync.migration.ChoiceReason
import app.dayflow.sync.migration.ConfirmOutcome
import app.dayflow.sync.migration.MigrationChoice
import app.dayflow.sync.migration.MigrationLook
import app.dayflow.sync.migration.MigrationPhase
import app.dayflow.sync.migration.MigrationState
import app.dayflow.sync.migration.SyncNotice
import app.dayflow.sync.ui.AccountCardModel
import app.dayflow.sync.ui.ConflictCounts
import app.dayflow.sync.ui.TIMES
import app.dayflow.sync.ui.engine
import app.dayflow.sync.ui.labels
import app.dayflow.sync.ui.tap
import app.dayflow.testing.TestClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone

private const val GOES_ON = "You can keep planning. Changes are synced afterwards."
private const val SAM = "sam@example.invalid"

/** "Set up sync" on Profile and its pages: the words, what each button does, and that nothing starts before a confirmation. */
class SetupScreensTest {
    private val migration = FakeMigration()
    private var runs = 0
    private lateinit var setup: SetupViewModel

    private fun setupTest(block: suspend AccountScene.(TestScope) -> Unit) = accountTest(isBound = false) { test ->
        restartScreens(test)
        block(test)
    }

    /** A process death: only what is stored is still known. */
    private fun restartScreens(test: TestScope) {
        val scope = CoroutineScope(test.backgroundScope.coroutineContext + Job(test.backgroundScope.coroutineContext[Job]))
        setup = SetupViewModel(migration, migration, { runs++ }, clock = TestClock(Instant.parse("2026-12-28T10:00:00Z")), timeZone = { TimeZone.UTC }, coroutineScope = scope)
        test.runCurrent()
    }

    private fun AccountScene.card() = AccountCardModel(accounts, ConflictCounts(0, 0), TIMES, setup, null)

    private fun AccountCardModel.words() = listOfNotNull(setupStatus?.title, setupStatus?.text) + lines + actions.labels

    private fun page(): ShownSetup = assertNotNull(setupPageOf(setup, SAM)).also { shown ->
        (listOfNotNull(shown.heading, shown.info, shown.afterCounts, shown.progress, shown.problem) + shown.lines + shown.footer.labels +
            shown.options.flatMap { listOf(it.title, it.text) }).forEach(::assertPlain)
    }

    private fun TestScope.tap(label: String) {
        page().footer.tap(label)
        runCurrent()
    }

    private fun TestScope.choose(title: String) {
        page().options.single { it.title == title }.action.onClick()
        runCurrent()
    }

    private fun TestScope.answerPicker(handle: String?) {
        val request = assertNotNull(setup.uiState.pickerRequest)
        assertTrue(request.id < 0, "It must differ from every request of the Backup page")
        setup.onPickerLaunched(request.id)
        assertNull(setup.uiState.pickerRequest)
        setup.onFileResult(BackupFileResult.ExportTarget(1, handle?.let(::BackupFileHandle), request.id))
        runCurrent()
    }

    private val exported = ExportOutcome.Exported(
        BackupSummary(BackupMetadata(3, false, Instant.parse("2026-12-28T10:00:00Z"), BackupAppVersion("3.0", 30), 16), COUNTS), 100,
    )

    // ---- Before anything is confirmed ----

    @Test
    fun aDeviceWithDataOffersTheSetUpAndPromisesNothingElse() = setupTest { test ->
        val card = card()
        assertEquals(listOf("This device's data isn't synced yet.", "Nothing is uploaded until you confirm it."), card.lines)
        assertEquals(listOf("Set up sync", "Manage account"), card.actions.labels)
        assertNull(card.setupStatus)
        store.credential = StoredCredential.None
        restart()
        assertTrue("After you sign in, you choose whether to add them to your account." in card().lines.last())
        assertEquals(emptyList(), migration.calls)
        // A bound device has nothing to set up, whatever is stored of an earlier time.
        sync.states.value = ready.copy(isBound = true)
        test.runCurrent()
        assertNull(card().setupStatus)
    }

    @Test
    fun anEmptyAccountAsksWhoseDataItIsThenForABackup() = setupTest { test ->
        val look = CompletableDeferred<MigrationLook>()
        migration.look = { look.await() }
        card().actions.tap("Set up sync")
        test.runCurrent()
        assertEquals("Checking your account…" to "Looking for data in your account…", page().heading to page().progress)
        look.complete(MigrationLook.Ready(SAM, COUNTS, hasAccountData = false))
        test.runCurrent()
        page().let {
            assertEquals("Upload this device's data to $SAM?", it.heading)
            assertEquals(listOf("Only continue if this data belongs in that account."), it.lines)
            assertEquals(listOf("Tasks" to 12, "Lists" to 2, "Goals" to 4, "Categories" to 7), SetupText.counts(assertNotNull(it.counts)))
            assertEquals(listOf("Not now", "Continue"), it.footer.labels)
        }
        test.tap("Not now")
        assertNull(setup.uiState.page)
        assertEquals(listOf("look"), migration.calls)

        setup.open()
        test.runCurrent()
        val prepared = CompletableDeferred<ConfirmOutcome>()
        migration.confirmed = { prepared.await() }
        test.tap("Continue")
        assertEquals("Making a backup of this device's data…", page().progress)
        assertTrue(page().footer.none { it.isEnabled })
        prepared.complete(ConfirmOutcome.Started)
        test.runCurrent()
        assertEquals("Export a backup first" to listOf("Skip", "Export backup"), page().heading to page().footer.labels)

        test.tap("Export backup")
        test.answerPicker(null)
        assertEquals(BackupPhase.Idle, page().export)
        test.tap("Export backup")
        test.answerPicker("a")
        assertEquals(BackupPhase.ExportFailed(ExportFailure.WriteFailed), page().export)
        migration.exported = { exported }
        test.tap("Export backup")
        test.answerPicker("b")
        assertNull(setup.uiState.page)
        assertEquals("Backup saved", setup.uiState.message)
        assertEquals(listOf("look", "look", "confirm UPLOAD", "export a", "export b"), migration.calls)
    }

    @Test
    fun anAccountWithDataOffersBothWaysAndWarnsBeforeTheReplacement() = setupTest { test ->
        migration.look = { MigrationLook.Ready(SAM, COUNTS, hasAccountData = true) }
        setup.open()
        test.runCurrent()
        assertEquals("Your account already has data", page().heading)
        assertEquals(listOf("Use account data on this device", "Add this device's data"), page().options.map { it.title })
        assertEquals(listOf("Not now"), page().footer.labels)
        test.choose("Use account data on this device")
        test.tap("Skip")
        assertTrue(setup.uiState.isAskingToSkip)
        assertEquals(
            listOf(
                "You won't be able to roll back to the previous version.", "This device's data will be replaced by the account's.",
                "Dayflow still keeps its own copy on this device until you log out.",
            ),
            skipLines(setup.uiState.page),
        )
        setup.dismissSkip()
        assertEquals(listOf("look", "confirm ACCOUNT"), migration.calls)
        setup.askToSkip()
        setup.skip()
        test.runCurrent()
        assertEquals("skip", migration.calls.last())
        assertNull(setup.uiState.page)

        migration.state.value = MigrationState()
        setup.open()
        test.runCurrent()
        test.choose("Add this device's data")
        assertEquals("confirm MERGE", migration.calls.last())
        assertEquals(2, skipLines(setup.uiState.page).size)
    }

    @Test
    fun withoutAnAnswerOrARightBackupNothingBegins() = setupTest { test ->
        migration.look = { MigrationLook.Offline }
        setup.open()
        test.runCurrent()
        assertEquals("You're not connected", page().heading)
        assertEquals(listOf("Connect to the internet to set up sync.", "Nothing on this device has changed."), page().lines)
        migration.look = { MigrationLook.Failed }
        test.tap("Try again")
        assertEquals("Couldn't check your account", page().heading)
        migration.look = { MigrationLook.Ready(SAM, COUNTS, hasAccountData = false) }
        test.tap("Try again")
        val unrestorable = ConfirmOutcome.Unrestorable(BackupProblem.Corrupt)
        assertEquals(
            "Dayflow couldn't make a backup of this device's data, so nothing was uploaded. Nothing on this device has changed.",
            SetupText.problem(unrestorable),
        )
        listOf(ConfirmOutcome.Failed, ConfirmOutcome.TooLarge, ConfirmOutcome.Changed, unrestorable).forEach { outcome ->
            migration.confirmed = { outcome }
            test.tap("Continue")
            assertEquals(SetupText.problem(outcome), page().problem)
            assertEquals(MigrationPhase.NONE, migration.state.value.phase)
            test.tap("Try again")
            assertNull(page().problem)
        }
        // The device has nothing of its own any more, so there is nothing to ask.
        migration.look = { MigrationLook.NotAvailable }
        setup.open()
        test.runCurrent()
        assertNull(setup.uiState.page)
    }

    // ---- Afterwards ----

    @Test
    fun everyStoredStateHasItsWordsAndButtonsAlsoAfterARestart() = setupTest { test ->
        fun check(state: MigrationState, status: SyncStatus, title: String, text: String, vararg buttons: String) {
            migration.state.value = state
            restartScreens(test)
            engine(test, status)
            val card = card()
            assertEquals(title to text, card.setupStatus?.let { it.title to it.text }, "$state $status")
            assertEquals(buttons.toList() + "Manage account", card.actions.labels, "$state $status")
            assertEquals(emptyList(), card.lines)
            assertNull(card.sync, "Neither Pending nor Syncing nor Offline may stand in for it")
            card.words().forEach(::assertPlain)
        }
        val syncing = SyncStatus.Syncing
        val offline = SyncStatus.Offline(4)
        val upload = MigrationState(MigrationPhase.UPLOAD, MigrationChoice.UPLOAD, percent = 40)
        check(upload, syncing, "Uploading this device's data…", GOES_ON, "Cancel")
        assertEquals(40, card().setupStatus?.percent)
        check(upload, SyncStatus.Pending(4), "Uploading this device's data…", GOES_ON, "Cancel")
        check(upload, offline, "Waiting for a connection", "The upload goes on by itself. $GOES_ON", "Cancel")
        check(upload.copy(isFinishing = true), syncing, "Finishing…", GOES_ON, "Cancel")
        val download = MigrationState(MigrationPhase.DOWNLOAD, MigrationChoice.ACCOUNT)
        check(download, syncing, "Getting your account's data…", GOES_ON, "Cancel")
        check(download, offline, "Waiting for a connection", "Setting up sync goes on by itself. $GOES_ON", "Cancel")
        check(
            download.copy(isUnsaved = true), offline, "Setting up sync waits for your last change",
            "This device gets your account's data once your last change here is saved. If a task, goal, list or category is still open, save it or discard it, then try again.",
            "Try again", "Cancel",
        )
        check(download.copy(isCommitted = true), syncing, "Getting your account's data…", GOES_ON)
        check(
            MigrationState(MigrationPhase.CANCELLING), offline, "Cancels when you're online again",
            "Dayflow has to ask your account whether the upload already arrived.",
        )
        check(
            MigrationState(MigrationPhase.EXPORT), syncing, "Setting up sync isn't finished", "Export a backup first, or skip it. Nothing is uploaded yet.",
            "Continue", "Cancel",
        )
        check(
            MigrationState(MigrationPhase.EXPORT, isBackupRenewed = true, isCommitted = true), syncing, "Setting up sync needs a new backup",
            "The copy Dayflow made can't be read any more. Export a backup to go on. Nothing on this device was changed.", "Continue",
        )
        check(
            MigrationState(MigrationPhase.CHOICE, reason = ChoiceReason.ACCOUNT_NOT_EMPTY), syncing, "Setting up sync needs your choice",
            "Your account has data of its own now. Nothing was uploaded.", "Continue", "Cancel",
        )
        check(
            MigrationState(MigrationPhase.CHOICE, reason = ChoiceReason.ACCOUNT_EMPTY), syncing, "Setting up sync needs your choice",
            "Your account is empty now. Nothing on this device has changed.", "Continue", "Cancel",
        )
        check(
            upload, SyncStatus.Error, "Couldn't set up sync", "Something went wrong. Dayflow will try again by itself. Your tasks are still on this device.",
            "Try again", "Cancel",
        )
        card().actions.tap("Try again")
        test.runCurrent()
        assertEquals(1, runs)
        check(
            upload, SyncStatus.UpgradeRequired(isNewer = false), "Update Dayflow to sync",
            "This version can't sync any more. You can keep planning. Your tasks are still on this device.", "Cancel",
        )
        check(
            upload, SyncStatus.UpgradeRequired(isNewer = true), "This version can't sync yet",
            "It's newer than the Dayflow service. Setting up sync goes on by itself once the service is updated. You can keep planning.", "Cancel",
        )
    }

    @Test
    fun aChangedAccountIsAskedAboutAgainAndAnEmptyOneIsUploadedTo() = setupTest { test ->
        migration.state.value = MigrationState(MigrationPhase.CHOICE, reason = ChoiceReason.ACCOUNT_NOT_EMPTY)
        test.runCurrent()
        card().actions.tap("Continue")
        assertEquals("Another device added data to your account in the meantime. Nothing was uploaded.", page().info)
        assertEquals(listOf("Cancel"), page().footer.labels)
        test.choose("Add this device's data")
        assertEquals("confirm MERGE", migration.calls.last())
        // The backup has been exported or skipped already.
        assertNull(setup.uiState.page)

        migration.state.value = MigrationState(MigrationPhase.CHOICE, reason = ChoiceReason.ACCOUNT_EMPTY)
        test.runCurrent()
        setup.goOn()
        assertEquals("What should happen now?" to listOf("Add this device's data"), page().heading to page().options.map { it.title })
        test.choose("Add this device's data")
        assertEquals("confirm UPLOAD", migration.calls.last())
    }

    @Test
    fun aDamagedCopyAsksForANewBackupThatCannotBeSkipped() = setupTest { test ->
        migration.state.value = MigrationState(MigrationPhase.EXPORT, MigrationChoice.ACCOUNT, isBackupRenewed = true)
        test.runCurrent()
        setup.goOn()
        assertEquals(SetupText.FRESH_EXPORT_BODY, page().lines.first())
        assertEquals(listOf("Cancel", "Export backup"), page().footer.labels)
        val export = CompletableDeferred<ExportOutcome>()
        migration.exported = { export.await() }
        test.tap("Export backup")
        test.answerPicker("a")
        assertEquals(listOf("Cancel", "Cancel export"), page().footer.labels)
        assertEquals(listOf(false, true), page().footer.map { it.isEnabled })
        test.tap("Cancel export")
        assertEquals(BackupPhase.ExportFailed(ExportFailure.Cancelled), page().export)
        assertEquals(MigrationPhase.EXPORT, migration.state.value.phase)
        test.tap("Cancel")
        assertEquals("cancel", migration.calls.last())
        assertEquals("Setting up sync was cancelled", setup.uiState.message)
    }

    /** The provider of the document may never answer, and what it says after that is not about anything on the screen. */
    @Test
    fun anExportThatTakesTooLongEndsByItself() = setupTest { test ->
        migration.state.value = MigrationState(MigrationPhase.EXPORT, MigrationChoice.UPLOAD)
        test.runCurrent()
        setup.goOn()
        val export = CompletableDeferred<ExportOutcome>()
        // The write itself cannot be stopped; what comes after it is.
        migration.exported = {
            val outcome = withContext(NonCancellable) { export.await() }
            currentCoroutineContext().ensureActive()
            outcome
        }
        test.tap("Export backup")
        test.answerPicker("a")
        test.advanceTimeBy(EXPORT_LIMIT)
        assertEquals(BackupPhase.Exporting, page().export)
        test.runCurrent()
        assertEquals(BackupPhase.ExportFailed(ExportFailure.TimedOut), page().export)
        export.complete(exported)
        test.runCurrent()
        assertEquals(BackupPhase.ExportFailed(ExportFailure.TimedOut), page().export)
        assertNull(setup.uiState.message)

        // A later one has the whole time again.
        val second = CompletableDeferred<ExportOutcome>()
        migration.exported = { second.await() }
        test.tap("Export backup")
        test.answerPicker("b")
        test.advanceTimeBy(EXPORT_LIMIT / 2)
        second.complete(exported)
        test.runCurrent()
        assertNull(setup.uiState.page)
        test.advanceTimeBy(EXPORT_LIMIT)
        assertEquals("Backup saved", setup.uiState.message)
    }

    @Test
    fun aCancellationThatTheAccountHasToDecideClaimsNothing() = setupTest { test ->
        migration.state.value = MigrationState(MigrationPhase.UPLOAD, isFinishing = true)
        migration.cancelled = CancelOutcome.REQUESTED
        test.runCurrent()
        card().actions.tap("Cancel")
        test.runCurrent()
        assertNull(setup.uiState.message)
        assertEquals("Cancels when you're online again", card().setupStatus?.title)
        assertEquals(listOf("Manage account"), card().actions.labels)
    }

    @Test
    fun aPageThatIsDecidedElsewhereCloses() = setupTest { test ->
        migration.state.value = MigrationState(MigrationPhase.EXPORT)
        test.runCurrent()
        setup.goOn()
        migration.state.value = MigrationState()
        test.runCurrent()
        assertNull(setup.uiState.page)
    }

    // ---- Results ----

    @Test
    fun everyResultStaysUntilItIsDismissed() = setupTest { test ->
        val kinds = SyncNotice.Kind.entries
        migration.open.value = kinds.map { SyncNotice(it.name, it) } + SyncNotice("many", SyncNotice.Kind.DONE, count = 3)
        restartScreens(test)
        assertEquals(kinds.size + 1, card().notices.size)
        card().notices.forEach { notice -> SetupText.notice(notice).toList().forEach(::assertPlain) }
        assertEquals("3 differences need your decision. Open Sync conflicts below.", SetupText.notice(card().notices.last()).second)
        setup.dismissNotice("many")
        test.runCurrent()
        assertEquals(kinds, card().notices.map { it.kind })
    }

    /** It stays until it is dismissed, also while the card above says that later changes wait. */
    @Test
    fun theResultClaimsNothingAboutLaterChanges() {
        fun text(kind: SyncNotice.Kind, count: Int = 0, open: Int = 0) = SetupText.notice(SyncNotice("n", kind, count, open = open))
        assertEquals("Sync is set up" to "What was on this device is in your account now.", text(SyncNotice.Kind.DONE))
        assertEquals("Sync is set up" to "No differences are left to decide.", text(SyncNotice.Kind.DONE, count = 3))
        assertEquals("Sync is set up" to "1 difference needs your decision. Open Sync conflicts below.", text(SyncNotice.Kind.DONE, count = 3, open = 1))
        assertEquals("Sync is set up", text(SyncNotice.Kind.ANSWER_LOST).first)
    }

    /** They appear as soon as the account has the data, while this device may still be downloading. */
    @Test
    fun aLateCancelSaysOnlyWhatTheAccountHas() {
        fun text(kind: SyncNotice.Kind) = SetupText.notice(SyncNotice(kind.name, kind)).second
        assertEquals("Your data had already arrived in your account.", text(SyncNotice.Kind.TOO_LATE))
        assertEquals("Your account already had the backup's data.", text(SyncNotice.Kind.RESTORE_TOO_LATE))
    }

    @Test
    fun theAutomaticBackupCanBeExportedFromTheBackupPage() = setupTest { test ->
        migration.state.value = MigrationState(hasSavedCopy = true)
        migration.exported = { exported }
        test.runCurrent()
        setup.exportSavedCopy()
        test.answerPicker("later")
        assertEquals(listOf("copy later"), migration.calls)
        assertEquals(BackupPhase.ExportSaved(COUNTS), setup.uiState.savedCopy)
        assertNull(setup.uiState.message)
        setup.forgetSavedCopy()
        assertEquals(BackupPhase.Idle, setup.uiState.savedCopy)
    }
}
