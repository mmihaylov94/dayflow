package app.dayflow.account.wipe

import android.net.Uri
import android.os.Environment
import app.dayflow.account.AndroidCredentialStore
import app.dayflow.account.LogoutMarker
import app.dayflow.account.PlannerWipe
import app.dayflow.account.StoredCredential
import app.dayflow.account.WaitingChanges
import app.dayflow.account.WipeStep
import app.dayflow.account.waitingChanges
import app.dayflow.backup.AndroidBackupFileIo
import app.dayflow.backup.BackupAppVersion
import app.dayflow.backup.BackupController
import app.dayflow.backup.BackupFileHandle
import app.dayflow.backup.ExportOutcome
import app.dayflow.backup.LoadOutcome
import app.dayflow.backup.ReminderBackupPlatform
import app.dayflow.backup.RestoreCoordinator
import app.dayflow.backup.RestoreOutcome
import app.dayflow.backup.RestoreState
import app.dayflow.backup.Sha256BackupDigest
import app.dayflow.backup.populatedSnapshot
import app.dayflow.data.DataEpoch
import app.dayflow.data.DataSupersededException
import app.dayflow.data.PlannerWriter
import app.dayflow.data.TestDatabases
import app.dayflow.data.count
import app.dayflow.data.exec
import app.dayflow.data.hasUserData
import app.dayflow.data.launchWrite
import app.dayflow.data.rawRows
import app.dayflow.reminder.handleAlarm
import app.dayflow.task.CategoryId
import app.dayflow.task.ReconcileReason
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.testing.today
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private class ProcessDied : RuntimeException()

private val AGREED = WaitingChanges(pending = 2, conflicts = 1, newestChange = 7, conflictIds = setOf("31cdcd83"), draft = 5)

/** Everything of an account leaves the device after a confirmed logout, whatever interrupts it (AC-AU12, P-71). */
@RunWith(RobolectricTestRunner::class)
class AccountWipeTest {
    private val databases = TestDatabases()

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private fun filled(block: suspend WipeScene.(installationId: String) -> Unit) = runBlocking {
        withTimeout(60.seconds) {
            val scene = WipeScene(databases)
            scene.fill()
            scene.block(scene.process.credentials.installationId())
        }
    }

    @Test
    fun afterwardsTheDeviceIsAsNew() = filled { installation ->
        val epoch = process.epoch.value.value
        process.wipe().wipe()
        assertNew(installation)
        assertTrue(process.epoch.value.value > epoch)
    }

    /** The next account sees nothing of a restore into this one, and no export of it goes on either (M6). */
    @Test
    fun theResultOfARestoreLeavesWithTheAccount() = filled {
        val restores = process.restores
        val id = checkNotNull(restores.begin())
        restores.finish(id, RestoreOutcome.AccountRestored(summary = null))
        var whenReplaced: RestoreState? = null
        val watch = CoroutineScope(Dispatchers.Unconfined).launch { process.epoch.value.drop(1).collect { whenReplaced = restores.state.value } }
        assertFalse(process.wipe().clear(WaitingChanges()))
        assertIs<RestoreState.Finished>(restores.state.value, "nothing was removed")
        process.wipe().wipe()
        watch.cancel()
        assertEquals(RestoreState.Idle, restores.state.value)
        assertEquals<RestoreState?>(RestoreState.Idle, whenReplaced, "whoever follows the data finds no restore that explains it")
    }

    @Test
    fun aSecondWipeChangesNothing() = filled { installation ->
        process.wipe().wipe()
        process.wipe().wipe()
        assertNew(installation)
        restart()
        process.wipe().wipe()
        assertNew(installation)
    }

    /** An editor that was open, or a draft that is saved when its screen closes. */
    @Test
    fun anEditFromBeforeWritesNothing() = filled { installation ->
        val before = DataEpoch(process.epoch.value.value)
        process.wipe().wipe()
        assertFailsWith<DataSupersededException> {
            withContext(before) {
                process.tasks.createTask(TaskDraft("Late", CategoryId("work_tasks"), notes = null, weekStart = null), clock.today(), TaskId("late"))
            }
        }
        assertNew(installation)
    }

    /** New edits belong to nobody: they stay on the device, uncaptured. */
    @Test
    fun theDeviceWorksWithoutAnAccountAfterwards() = filled {
        process.wipe().wipe()
        process.tasks.createTask(TaskDraft("Mine", CategoryId("work_tasks"), notes = null, weekStart = null), clock.today(), TaskId("mine"))
        assertEquals(1, process.database.count("tasks"))
        assertEquals(0, process.database.count("sync_outbox"))
    }

    // ---- Interruptions ----

    private suspend fun WipeScene.assertPending(agreed: WaitingChanges?, message: String? = null) =
        assertEquals(false to agreed, process.wipe().pending()?.let { it.hasBegun to it.agreed }, message)

    private suspend fun WipeScene.assertBegun(message: String) = assertEquals(true, process.wipe().pending()?.hasBegun, message)

    /** Such a mark, for example the empty one of an earlier build, proves nothing, so nobody may remove anything because of it. */
    @Test
    fun aMarkThatCannotBeReadHasNotBegunAndAgreesToNothing() = filled { installation ->
        val file = File(context.noBackupFilesDir, LogoutMarker.NAME)
        for (text in listOf("", "{", "{}", "null", "{\"pending\":1}", "{\"begun\":1}", "{\"begun\":false,\"other\":1}")) {
            file.writeText(text)
            assertPending(agreed = null, text)
            assertIs<StoredCredential.None>(process.credentials.load(), text)
        }
        process.wipe().begin(AGREED)
        assertPending(AGREED)
        assertFalse(SENTINEL in file.readText() || FIRST_EMAIL in file.readText())
        process.wipe().wipe()
        assertNew(installation)
    }

    /** The process died while the mark was being written: there is none. */
    @Test
    fun halfAMarkIsNone() = filled { installation ->
        File(context.noBackupFilesDir, "${LogoutMarker.NAME}.tmp").writeText("{\"begun\":true")
        assertNull(process.wipe().pending())
        assertIs<StoredCredential.Active>(process.credentials.load())
        process.wipe().wipe()
        assertNew(installation)
    }

    @Test
    fun theMarkComesBeforeAnythingElseAndCanBeTakenBack() = filled { installation ->
        val data = process.database.everything()
        val wipe = process.wipe()
        assertNull(wipe.pending())
        wipe.begin(WaitingChanges())
        wipe.begin(AGREED)
        assertPending(AGREED)
        assertEquals(data, process.database.everything())
        assertIs<StoredCredential.None>(process.credentials.load())

        wipe.cancel()
        assertNull(wipe.pending())
        assertEquals(data, process.database.everything())
        assertIs<StoredCredential.Active>(process.credentials.load())
        restart()
        assertNull(process.wipe().pending())

        process.wipe().begin(AGREED)
        restart()
        assertPending(AGREED, "the next start knows")
        process.wipe().wipe()
        assertNew(installation)
    }

    private fun WipeScene.planner() = PlannerWipe(process.database, process.epoch, clock)

    /** What a user would miss: the planner, its alarms, what was shown, and the session. */
    private suspend fun WipeScene.things() = listOf(
        process.database.everything(), alarms().map { it.dataString }.toSet(), process.store.scheduled(), process.store.delivered(),
        notificationManager.activeNotifications.map { it.tag to it.id }.toSet(), process.epoch.value.value,
    )

    @Test
    fun aRemovalOfMoreThanWasAgreedToLeavesEverything() = filled { installation ->
        val before = things()
        val waiting = process.database.waitingChanges()
        assertEquals(1 to 1, waiting.pending to waiting.conflicts)
        assertNotNull(waiting.draft)
        val wipe = process.wipe()
        val less = listOf(
            WaitingChanges(), waiting.copy(pending = 0), waiting.copy(newestChange = 0), waiting.copy(conflictIds = emptySet()), waiting.copy(draft = null),
            waiting.copy(draft = 1),
        )
        for (agreed in less) {
            wipe.begin(agreed)
            assertFalse(wipe.clear(agreed))
            assertPending(agreed)
            assertEquals(before, things(), "$agreed")
            wipe.cancel()
            assertIs<StoredCredential.Active>(process.credentials.load())
            assertEquals(before, things(), "$agreed")
        }

        wipe.begin(waiting)
        assertTrue(wipe.clear(waiting))
        assertBegun("there is no way back")
        assertFalse(process.database.hasUserData())
        assertEquals(emptyList(), alarms())
        wipe.wipe()
        assertNew(installation)
    }

    /** It could not be counted, and afterwards it would be refused without a word. */
    @Test
    fun aWriteThatIsStillOnItsWayStopsTheRemoval() = filled {
        val before = things()
        val agreed = process.database.waitingChanges()
        val gate = CompletableDeferred<Unit>()
        coroutineScope {
            val write = launchWrite(process.epoch.value, process.epoch.value.value) { gate.await() }
            assertFalse(planner().clear(agreed))
            assertEquals(before, things())
            gate.complete(Unit)
            write.join()
        }
        assertTrue(planner().clear(agreed))
    }

    /** What is counted as lost is counted in the transaction that removes it. */
    @Test
    fun aWriteThatCommitsFirstIsCounted() = filled {
        val agreed = process.database.waitingChanges()
        val isWriting = CompletableDeferred<Unit>()
        val mayCommit = CompletableDeferred<Unit>()
        val isCleared = coroutineScope {
            launch(Dispatchers.Default) {
                PlannerWriter(process.database, process.epoch).write {
                    isWriting.complete(Unit)
                    mayCommit.await()
                    process.database.exec("INSERT INTO sync_outbox (tx_seq, entity, entity_id, kind, origin) VALUES (8, 'task', 'later', 'create', 'user')")
                }
            }
            isWriting.await()
            val clear = async(Dispatchers.Default) { planner().clear(agreed) }
            mayCommit.complete(Unit)
            clear.await()
        }
        assertFalse(isCleared)
        assertEquals(1, process.database.rawRows("SELECT 1 FROM sync_outbox WHERE entity_id = 'later'").size)
        assertTrue(process.database.hasUserData())
    }

    /** The process ends after the planner was removed and before that was noted. The next start looks at what waits, and nothing does. */
    @Test
    fun aRemovalThatWasNotNotedIsStillAgreedTo() = filled { installation ->
        val agreed = process.database.waitingChanges()
        process.wipe().begin(agreed)
        assertTrue(process.wipe { throw ProcessDied() }.clear(agreed))
        restart()
        assertPending(agreed)
        assertTrue(process.database.waitingChanges().isWithin(agreed))
        process.wipe().wipe()
        assertNew(installation)
    }

    /** Whatever comes after the commit, a cancellation too: the planner is gone, and nobody may say that it is not (F001-A5). */
    @Test
    fun aStopAfterTheDataWentIsStillARemoval() {
        for (stop in listOf(CancellationException("stopped"), ProcessDied())) filled { installation ->
            val agreed = process.database.waitingChanges()
            process.wipe().begin(agreed)
            assertTrue(process.wipe { throw stop }.clear(agreed), "$stop")
            assertFalse(process.database.hasUserData())
            process.wipe().wipe()
            assertNew(installation)
        }
    }

    @Test
    fun aCrashAfterEachStepIsFinishedByTheNextStart() {
        for (step in WipeStep.entries) filled { installation ->
            val alarm = futureAlarm()
            val died = process.wipe { if (it == step) throw ProcessDied() }
            assertFailsWith<ProcessDied>("$step") { died.wipe() }
            restart()
            assertBegun("$step")
            process.wipe().begin(AGREED)
            assertBegun("$step: there is no way back to a question")
            assertIs<StoredCredential.None>(process.credentials.load(), "$step: nobody can synchronize")

            // The phone restarts, or an alarm fires, before the rest is done.
            val alarms = alarms().size
            val shown = notificationManager.activeNotifications.size
            clock.now = Instant.parse("2026-12-08T09:30:00Z")
            handleAlarm(process.reminders, alarm)
            process.reminders.reconcile(ReconcileReason.Boot)
            assertEquals(0, process.posts, "$step")
            assertEquals(listOf(alarms, shown), listOf(alarms().size, notificationManager.activeNotifications.size), "$step")

            process.wipe().wipe()
            assertNew(installation)
        }
    }

    /** The same process may try again too, as "Try again" does. */
    @Test
    fun aFailedStepCanBeRepeated() = filled { installation ->
        var failures = 3
        val wipe = process.wipe { if (it == WipeStep.CREDENTIALS && failures-- > 0) throw IllegalStateException("disk full") }
        repeat(3) { assertFailsWith<IllegalStateException> { wipe.wipe() } }
        wipe.wipe()
        assertNew(installation)
    }

    // ---- Reminders ----

    @Test
    fun anAlarmDuringOrAfterTheWipeShowsNothing() = filled { installation ->
        val alarm = futureAlarm()
        clock.now = Instant.parse("2026-12-08T09:30:00Z")
        val posts = process.posts
        process.wipe().begin(AGREED)
        handleAlarm(process.reminders, alarm)
        val fired = CompletableDeferred<Unit>()
        coroutineScope {
            val late = async(Dispatchers.Default) {
                fired.await()
                handleAlarm(process.reminders, alarm)
            }
            process.wipe { if (it == WipeStep.DATABASE) fired.complete(Unit) }.wipe()
            late.await()
        }
        handleAlarm(process.reminders, alarm)
        assertEquals(posts, process.posts)
        assertNew(installation)
    }

    /** What an alarm did not show while the mark was set is shown once the mark is taken back. */
    @Test
    fun aReminderThatWasHeldBackIsNotLost() = filled {
        val alarm = futureAlarm()
        val posts = process.posts
        val wipe = process.wipe()
        wipe.begin(AGREED)
        clock.now = Instant.parse("2026-12-08T09:30:00Z")
        handleAlarm(process.reminders, alarm)
        assertEquals(posts, process.posts)
        clock.advanceBy(1.minutes)
        wipe.cancel()
        assertEquals(posts + 1, process.posts)
        assertTrue(TaskId("t2") in process.store.delivered())
    }

    // ---- A local restore ----

    /** An account's data refuses a local restore anyway; this is the lock alone. */
    @Test
    fun aRunningRestoreEndsFirstAndALaterOneIsRefused() = filled { installation ->
        process.database.exec("UPDATE sync_state SET capture_enabled = 0, binding_state = 'none'")
        val isRestoring = CompletableDeferred<Unit>()
        val mayCommit = CompletableDeferred<Unit>()
        var isCleared = false
        coroutineScope {
            val restore = async(Dispatchers.Default) {
                process.reminders.replaceData(2L, emptyMap()) {
                    isRestoring.complete(Unit)
                    mayCommit.await()
                    process.backup.replaceAll(populatedSnapshot(), 2L)
                }
            }
            isRestoring.await()
            val wipe = async(Dispatchers.Default) { process.wipe { if (it == WipeStep.DATABASE) isCleared = true }.wipe() }
            delay(200.milliseconds)
            assertFalse(isCleared)
            mayCommit.complete(Unit)
            restore.await()
            wipe.await()
        }
        assertNew(installation)

        process.wipe().begin(AGREED)
        assertFailsWith<IllegalStateException> {
            process.reminders.replaceData(3L, emptyMap()) { process.backup.replaceAll(populatedSnapshot(), 3L) }
        }
        process.wipe().wipe()
        assertNew(installation)
    }

    // ---- What stays ----

    @Test
    fun anExportedFileStaysAndCanBeRestored() = filled { installation ->
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        // Names that the app's own directories have too.
        val files = listOf("dayflow.json", "sync/backup.json", "restore/r1/payload").map { File(downloads, it) } +
            File(context.getExternalFilesDir(null), "sync/backup.json")
        fun handle(file: File) = BackupFileHandle(Uri.fromFile(file).toString())
        val backups = BackupController(
            process.backup, AndroidBackupFileIo(context), Sha256BackupDigest, ReminderBackupPlatform(process.reminders, BackupAppVersion("test", 1)),
            RestoreCoordinator(process.epoch.value, clock), clock,
        )
        for (file in files) {
            checkNotNull(file.parentFile).mkdirs()
            assertIs<ExportOutcome.Exported>(backups.export(handle(file)))
        }
        val bytes = files.map { it.readBytes() }
        val tasks = process.database.count("tasks")

        process.wipe().wipe()
        assertNew(installation)
        files.zip(bytes) { file, before -> assertContentEquals(before, file.readBytes()) }
        assertEquals(tasks, assertIs<LoadOutcome.Loaded>(backups.load(handle(files.first()))).snapshot.tasks.size)
    }

    /** The store the app really uses, whose cipher needs a Keystore that the host does not have. */
    @Test
    fun theAppsStoreNamesNoAccountWhileTheMarkIsSet() = filled {
        val store = AndroidCredentialStore.create(context)
        File(context.noBackupFilesDir, "account/session.bin").delete()
        assertIs<StoredCredential.Ended>(store.load())
        marker.confirm(AGREED)
        assertIs<StoredCredential.None>(store.load())
        marker.clear()
        assertIs<StoredCredential.Ended>(store.load())
        assertEquals(1, process.database.rawRows("SELECT 1 FROM sync_state WHERE binding_state = 'bound'").size)
    }
}
