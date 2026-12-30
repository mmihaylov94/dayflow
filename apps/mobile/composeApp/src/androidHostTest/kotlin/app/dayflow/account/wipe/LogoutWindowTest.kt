package app.dayflow.account.wipe

import app.dayflow.account.AccountInfo
import app.dayflow.account.AccountPage
import app.dayflow.account.AccountStatus
import app.dayflow.account.DeletionWay
import app.dayflow.account.LogoutProblem
import app.dayflow.account.LogoutStep
import app.dayflow.account.StoredCredential
import app.dayflow.account.WipeStep
import app.dayflow.backup.BackupFileHandle
import app.dayflow.backup.BackupFileResult
import app.dayflow.backup.RestoreCoordinator
import app.dayflow.backup.ui.BackupPhase
import app.dayflow.backup.ui.BackupViewModel
import app.dayflow.backup.ui.EXPORT_LIMIT
import app.dayflow.backup.ui.ExportRun
import app.dayflow.backup.ui.FakeBackupActions
import app.dayflow.data.DataEpoch
import app.dayflow.data.DataSupersededException
import app.dayflow.data.EditorDraft
import app.dayflow.data.RoomEditorDraftStore
import app.dayflow.data.TestDatabases
import app.dayflow.data.WriteScope
import app.dayflow.data.count
import app.dayflow.data.launchWrite
import app.dayflow.data.rawRows
import app.dayflow.sync.RunOutcome
import app.dayflow.sync.SyncParts
import app.dayflow.sync.SyncTrigger
import app.dayflow.sync.TombstoneReason
import app.dayflow.sync.bootstrap.SnapshotServer
import app.dayflow.sync.conflict.RoomConflictStore
import app.dayflow.sync.pull.PlannerServer
import app.dayflow.sync.pull.RoomPullApplier
import app.dayflow.sync.rows.NOTES_TASK
import app.dayflow.sync.rows.RoomServerRowWriter
import app.dayflow.sync.rows.ServerRowReport
import app.dayflow.sync.rows.ServerRowWriter
import app.dayflow.sync.rows.ServerRows
import app.dayflow.sync.rows.gone
import app.dayflow.task.CategoryId
import app.dayflow.task.ReconcileReason
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.testing.today
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Whatever is written while a confirmed logout goes on is either in the question or never said to be saved (F001-2). */
@RunWith(RobolectricTestRunner::class)
class LogoutWindowTest {
    private val databases = TestDatabases()
    private val apps = ArrayList<App>()

    @AfterTest
    fun tearDown() {
        apps.forEach { it.end() }
        databases.closeAndDeleteAll()
    }

    private fun open(device: WipeScene) = App(device, Server(SnapshotServer(PlannerServer()))).also { apps += it }

    private suspend fun App.ask() {
        await("signed in") { uiState.status is AccountStatus.SignedIn }
        ui { logOut() }
        ui { skipLogoutSync() }
        await("the question") { uiState.logout?.step == LogoutStep.ASKING }
    }

    private suspend fun WipeScene.addTask() {
        process.tasks.createTask(TaskDraft("Late", CategoryId("work_tasks"), notes = null, weekStart = null), clock.today(), TaskId("late"))
    }

    private fun WipeScene.drafts() = RoomEditorDraftStore(process.database, process.epoch)

    /** What the open editor holds, whatever became of its stored draft. */
    private lateinit var typed: EditorDraft

    private suspend fun fill() = WipeScene(databases).also {
        it.fill()
        typed = assertNotNull(it.drafts().load()).copy(title = "Typed later", updatedAt = Instant.fromEpochMilliseconds(99))
    }

    private suspend fun WipeScene.saveDraft() = drafts().save(typed)

    /** The question came back, and everything is as it was: the session, the planner and its alarms. */
    private suspend fun App.assertAskedAgain(device: WipeScene, alarms: Int) {
        await("the question again") { uiState.logout?.problem == LogoutProblem.MORE_WAITING }
        assertEquals(emptyList(), auth.calls.filter { it.startsWith("sign-out") })
        assertIs<StoredCredential.Active>(device.process.credentials.load())
        assertNull(device.process.wipe().pending())
        assertEquals(alarms, device.alarms().size)
    }

    @Test
    fun aWriteThatEndsJustBeforeTheConfirmationIsAskedAbout() = runBlocking {
        val device = fill()
        val alarms = device.alarms().size
        val app = open(device)
        app.ask()
        val asked = app.ui { uiState.logout!!.waiting }
        device.addTask()
        app.ui { confirmLogout() }
        app.assertAskedAgain(device, alarms)
        assertEquals(asked.pending + 1, app.ui { uiState.logout?.waiting?.pending })
        assertEquals(1, device.process.database.rawRows("SELECT 1 FROM tasks WHERE id = 'late'").size)
        app.ui { confirmLogout() }
        app.await("removed") { uiState.form?.info == AccountInfo.LOGGED_OUT }
    }

    /** The screen has started it, and it reaches the database only after the confirmation. */
    @Test
    fun aWriteThatIsOnItsWayAtTheConfirmationIsAskedAbout() {
        for (isDraft in listOf(false, true)) runBlocking {
            val device = fill()
            val alarms = device.alarms().size
            val app = open(device)
            app.ask()
            val asked = app.ui { uiState.logout!!.waiting }
            val gate = CompletableDeferred<Unit>()
            val epoch = device.process.epoch.value
            val write = launchWrite(epoch, epoch.value) {
                gate.await()
                if (isDraft) device.saveDraft() else device.addTask()
            }
            app.ui { confirmLogout() }
            app.await("the removal") { uiState.logout?.step == LogoutStep.REMOVING }
            gate.complete(Unit)
            write.join()
            app.assertAskedAgain(device, alarms)
            val now = app.ui { uiState.logout!!.waiting }
            if (isDraft) assertEquals(99, now.draft) else assertEquals(asked.pending + 1, now.pending)
            app.ui { confirmLogout() }
            app.await("removed") { uiState.form?.info == AccountInfo.LOGGED_OUT }
            app.end()
        }
    }

    /** Confirms a logout and runs [write] while the server is asked to end the session. Returns how much of it was stored. */
    private fun storedDuringTheRevocation(write: suspend WipeScene.() -> Int): Int = runBlocking {
        val device = fill()
        val app = open(device)
        val isAsked = CompletableDeferred<Unit>()
        val mayAnswer = CompletableDeferred<Unit>()
        app.auth.beforeAnswer = {
            if (it.startsWith("sign-out")) {
                isAsked.complete(Unit)
                mayAnswer.await()
            }
        }
        val before = DataEpoch(device.process.epoch.value.value)
        app.ask()
        app.ui { confirmLogout() }
        isAsked.await()
        val stored = try {
            withContext(before) { device.write() }
        } catch (_: DataSupersededException) {
            0
        }
        mayAnswer.complete(Unit)
        app.await("removed") { uiState.form?.info == AccountInfo.LOGGED_OUT }
        assertEquals(0, device.process.database.count("tasks"))
        stored
    }

    @Test
    fun aChangeDuringTheRevocationIsNotLost() = assertEquals(
        0,
        storedDuringTheRevocation {
            addTask()
            process.database.count("tasks")
        },
        "it was saved and then removed without a word",
    )

    @Test
    fun aDelayedDraftDuringTheRevocationIsNotLost() = assertEquals(
        0,
        storedDuringTheRevocation {
            saveDraft()
            process.database.count("editor_draft")
        },
        "it was saved and then removed without a word",
    )

    /** It carries no epoch: it reads the series and writes their occurrences in one transaction. */
    @Test
    fun occurrencesGeneratedDuringTheRevocationAreNotLost() = assertEquals(
        0,
        storedDuringTheRevocation {
            val before = process.database.count("tasks")
            process.tasks.prepareOccurrences(clock.today(), clock.today().plus(40, DateTimeUnit.DAY))
            process.database.count("tasks") - before
        },
        "they were saved and then removed without a word",
    )

    /**
     * A pull that brings a conflict is applied as in production and stays in its transaction, holding the writer, until
     * [mayEnd]. Room lets an open transaction end even when its caller is cancelled, so it must always be completed.
     */
    private class HeldApply(private val device: WipeScene) {
        val isOpen = CompletableDeferred<Unit>()
        val mayEnd = CompletableDeferred<Unit>()

        fun adapt(parts: SyncParts): SyncParts {
            val database = device.process.database
            val rows = RoomServerRowWriter(database, RoomConflictStore(database), device.clock)
            val held = object : ServerRowWriter by rows {
                override suspend fun apply(scope: WriteScope, input: ServerRows): ServerRowReport {
                    val report = rows.apply(scope, input)
                    if (database.count("sync_conflicts") > 0) {
                        isOpen.complete(Unit)
                        mayEnd.await()
                    }
                    return report
                }
            }
            val applier = RoomPullApplier(database, device.process.epoch, held, parts.runtime, device.clock)
            return SyncParts(
                parts.api, parts.batches, parts.results, parts.stager, applier, parts.bootstrapper, parts.conflicts, parts.runtime, parts.state,
            )
        }
    }

    /**
     * An apply is in its transaction when the logout is confirmed, or, with [isAfterTheMark], when the confirmed logout has
     * looked at what waits and ends the synchronization. The logout waits for it, and the conflict that it wrote is asked about.
     */
    private fun logOutDuringAnApply(isAfterTheMark: Boolean) = runBlocking {
        val device = WipeScene(databases)
        val planner = PlannerServer()
        val apply = HeldApply(device)
        val isPulling = CompletableDeferred<Unit>()
        val mayPull = CompletableDeferred<Unit>()
        val isRemoved = AtomicBoolean()
        suspend fun openTheApply() {
            mayPull.complete(Unit)
            withTimeout(20.seconds) { apply.isOpen.await() }
        }
        val app = App(
            device, Server(SnapshotServer(planner)), { if (it == WipeStep.DATABASE) isRemoved.set(true) }, apply::adapt,
            beforeShutDown = { if (isAfterTheMark) openTheApply() },
        ).also { apps += it }
        try {
            app.signInAsTheSecond()
            withTimeout(20.seconds) { assertEquals(RunOutcome.COMPLETED, app.engine.run(SyncTrigger.MANUAL)) }
            // The last sync has sent everything. Now the user completes a task that another device replaces.
            planner.intercept = {
                if (!isPulling.isCompleted) {
                    device.process.tasks.completeTask(TaskId(NOTES_TASK.id))
                    planner.commit(gone(NOTES_TASK, 0, reason = TombstoneReason.REPLACED))
                    isPulling.complete(Unit)
                    mayPull.await()
                }
                null
            }
            app.ui { logOut() }
            withTimeout(20.seconds) { isPulling.await() }
            app.ui { skipLogoutSync() }
            app.await("the question") { uiState.logout?.step == LogoutStep.ASKING }
            assertEquals(1 to 0, app.ui { uiState.logout!!.waiting.let { it.pending to it.conflicts } })

            var check: Job? = null
            if (!isAfterTheMark) {
                openTheApply()
                // It holds the lock of the reminders and waits for the same writer.
                check = launch(Dispatchers.Default, CoroutineStart.UNDISPATCHED) { device.process.reminders.reconcile(ReconcileReason.TimeChanged) }
            }
            app.ui { confirmLogout() }
            withTimeout(20.seconds) { apply.isOpen.await() }
            app.settle()
            assertEquals(LogoutStep.REMOVING, app.ui { uiState.logout?.step }, "it waits")
            assertEquals(isAfterTheMark, device.marker.isSet)
            assertFalse(isRemoved.get())
            apply.mayEnd.complete(Unit)
            app.await("the question again") { uiState.logout?.problem == LogoutProblem.MORE_WAITING }
            assertFalse(isRemoved.get())
            assertEquals(1, app.ui { uiState.logout?.waiting?.conflicts })
            assertEquals(1, device.process.database.count("sync_conflicts"))
            assertTrue(device.process.database.count("tasks") > 0)
            assertIs<StoredCredential.Active>(device.process.credentials.load())
            assertNull(device.process.wipe().pending())
            withTimeout(20.seconds) { check?.join() }

            app.ui { confirmLogout() }
            app.await("removed") { uiState.form?.info == AccountInfo.LOGGED_OUT }
            assertTrue(isRemoved.get())
            assertEquals(listOf(0, 0, 0), listOf("tasks", "sync_conflicts", "sync_outbox").map { device.process.database.count(it) })
        } finally {
            mayPull.complete(Unit)
            apply.mayEnd.complete(Unit)
        }
    }

    @Test
    fun anApplyThatIsOpenAtTheConfirmationIsWaitedForAndCounted() = logOutDuringAnApply(isAfterTheMark = false)

    @Test
    fun anApplyThatIsOpenWhenTheSynchronizationEndsIsWaitedForAndCounted() = logOutDuringAnApply(isAfterTheMark = true)

    /** The Backup page's object lives on after the planner has gone, so the next account would hear of it (F001-A1). */
    @Test
    fun anExportOfTheAccountIsForgottenWithItsData() {
        for (isDeletion in listOf(false, true)) for (isRunning in listOf(false, true)) runBlocking {
            val device = fill()
            val app = open(device)
            val epoch = device.process.epoch.value
            val gate = CompletableDeferred<Unit>()
            val coordinator = RestoreCoordinator(epoch, device.clock)
            val actions = FakeBackupActions(coordinator, MutableStateFlow(0)).apply {
                exportGate = gate
                ignoresCancellation = true
            }
            val backup = app.ui {
                BackupViewModel(actions, device.clock, { TimeZone.UTC }, coordinator, exportLimit = EXPORT_LIMIT, coroutineScope = app.uiScope())
            }
            app.ui {
                backup.export()
                backup.onFileResult(BackupFileResult.ExportTarget(1, BackupFileHandle("content://out")))
                backup.reset()
            }
            if (!isRunning) gate.complete(Unit)
            app.await("the export") { (backup.exportRun.phase == BackupPhase.Exporting) == isRunning }

            if (isDeletion) {
                app.await("signed in") { uiState.status is AccountStatus.SignedIn }
                app.ui { openAccount(AccountPage.DELETE) }
                app.await("what waits") { uiState.form?.waiting != null && uiState.form?.progress == null }
                app.ui {
                    goTo(AccountPage.DELETE_PROOF)
                    chooseDeletionWay(DeletionWay.PASSWORD)
                    setPassword("twelve letters")
                    submit()
                }
                app.await("deleted") { uiState.form?.page == AccountPage.DELETED }
            } else {
                app.ask()
                app.ui { confirmLogout() }
                app.await("removed") { uiState.form?.info == AccountInfo.LOGGED_OUT }
            }
            app.await("forgotten") { backup.exportRun == ExportRun() }
            gate.complete(Unit)
            app.settle()
            assertEquals(ExportRun(), app.ui { backup.exportRun })
            app.end()
            device.process.wipe().wipe()
        }
    }
}
