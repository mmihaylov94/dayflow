package app.dayflow.backup

import app.dayflow.reminder.NotificationAccess
import app.dayflow.testing.TestClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/** [BackupController] on fakes: export, load and restore outcomes, and the outcome kept after cancellation (M3). */
class BackupControllerTest {
    private class FakeStore(var data: BackupSnapshot) : BackupStore {
        var failReplace: Exception? = null
        var replaceGate: CompletableDeferred<Unit>? = null
        override val schemaVersion = 11
        override suspend fun readSnapshot() = data.copy(reminderDelivery = emptyList())
        override suspend fun replaceAll(snapshot: BackupSnapshot) {
            replaceGate?.await()
            failReplace?.let { throw it }
            data = snapshot.copy(reminderDelivery = emptyList())
        }
        override suspend fun countTasks() = data.tasks.size
    }

    private class FakeIo : BackupFileIo {
        val files = mutableMapOf<String, ByteArray>()
        var failWrite = false
        var failRead = false
        var corruptOnWrite = false
        override suspend fun write(handle: BackupFileHandle, bytes: ByteArray) {
            if (failWrite) throw BackupIoException(BackupIoFailure.Failed, "denied")
            files[handle.value] = if (corruptOnWrite) bytes + "old tail".encodeToByteArray() else bytes
        }
        override suspend fun read(handle: BackupFileHandle, maxBytes: Long): ByteArray {
            if (failRead) throw BackupIoException(BackupIoFailure.Failed, "gone")
            val bytes = files[handle.value] ?: throw BackupIoException(BackupIoFailure.Failed, "missing")
            if (bytes.size > maxBytes) throw BackupIoException(BackupIoFailure.TooLarge, "big")
            return bytes
        }
    }

    private class FakePlatform : BackupPlatform {
        override val appVersion = BackupAppVersion("2.0", 20)
        var delivered = listOf(DeliveredMark("t2", "2026-12-08T09:30"))
        var restoredDelivered: List<DeliveredMark>? = null
        var expected = true
        var failExpected = false
        val logs = mutableListOf<String>()
        override suspend fun deliveredMarks() = delivered
        override suspend fun replaceData(restoredDelivered: List<DeliveredMark>, commit: suspend () -> Unit) {
            commit()
            this.restoredDelivered = restoredDelivered
        }
        override suspend fun remindersExpected(): Boolean {
            if (failExpected) error("no reminders")
            return expected
        }
        override fun log(message: String, error: Throwable?) {
            logs += message
        }
    }

    private val store = FakeStore(populatedSnapshot())
    private val io = FakeIo()
    private val platform = FakePlatform()
    private val clock = TestClock(Instant.parse("2026-12-13T10:15:00.123456Z"))

    private fun controller(context: kotlin.coroutines.CoroutineContext = kotlin.coroutines.EmptyCoroutineContext) =
        BackupController(store, io, FakeDigest, platform, clock, context)

    private val target = BackupFileHandle("content://docs/backup.json")

    @Test
    fun exportWritesTheSnapshotWithDeliveredMarksAndReportsItsCounts() = runTest {
        val outcome = assertIs<ExportOutcome.Exported>(controller().export(target))
        val decoded = assertIs<BackupDecodeResult.Decoded>(BackupCodec.decode(io.files.getValue(target.value), FakeDigest))
        assertEquals(populatedSnapshot(), decoded.snapshot)
        assertEquals(Instant.parse("2026-12-13T10:15:00.123Z"), decoded.metadata.createdAt)
        assertEquals(BackupAppVersion("2.0", 20), decoded.metadata.appVersion)
        assertEquals(11, decoded.metadata.roomSchemaVersion)
        assertTrue(decoded.metadata.provisional)
        assertEquals(3, outcome.summary.counts.tasks)
        assertEquals(io.files.getValue(target.value).size, outcome.bytes)
    }

    @Test
    fun aFailedOrUnverifiedWriteIsAWriteFailure() = runTest {
        io.failWrite = true
        assertEquals(ExportOutcome.Failed(ExportFailure.WriteFailed), controller().export(target))
        io.failWrite = false
        io.corruptOnWrite = true
        assertEquals(ExportOutcome.Failed(ExportFailure.WriteFailed), controller().export(target))
    }

    @Test
    fun anExportOverTheRestoreLimitIsRefusedBeforeWriting() = runTest {
        // Each quote in the notes is escaped twice (payload, then envelope): 4 file bytes per character.
        val notes = "\"".repeat((BackupFormat.MAX_FILE_BYTES / 4 + 1024).toInt())
        store.data = emptySnapshot.copy(tasks = listOf(task("big").copy(notes = notes)))
        assertEquals(ExportOutcome.Failed(ExportFailure.TooLarge), controller().export(target))
        assertTrue(io.files.isEmpty(), "nothing is written")
    }

    @Test
    fun anUnreadableDatabaseIsAReadFailure() = runTest {
        val failing = object : BackupStore by store {
            override suspend fun readSnapshot(): BackupSnapshot = error("disk")
        }
        val outcome = BackupController(failing, io, FakeDigest, platform, clock, kotlin.coroutines.EmptyCoroutineContext).export(target)
        assertEquals(ExportOutcome.Failed(ExportFailure.ReadFailed), outcome)
        assertTrue(io.files.isEmpty())
    }

    @Test
    fun loadReturnsTheSummaryAndTheCurrentTaskCount() = runTest {
        io.files[target.value] = BackupCodec.encode(populatedSnapshot(), testMetadata, FakeDigest)
        store.data = emptySnapshot.copy(tasks = listOf(task("x1"), task("x2"), task("x3"), task("x4")))
        val loaded = assertIs<LoadOutcome.Loaded>(controller().load(target))
        assertEquals(BackupSummary(testMetadata, assertIs<BackupValidation.Valid>(validateBackup(populatedSnapshot())).counts), loaded.summary)
        assertEquals(4, loaded.currentTasks)
        assertEquals(populatedSnapshot(), loaded.snapshot)
    }

    @Test
    fun loadReportsReadSizeDecodeAndValidationProblems() = runTest {
        val controller = controller()
        assertEquals(LoadOutcome.Invalid(BackupProblem.ReadFailed), controller.load(target))
        io.files[target.value] = ByteArray((BackupFormat.MAX_FILE_BYTES + 1).toInt())
        assertEquals(LoadOutcome.Invalid(BackupProblem.TooLarge), controller.load(target))
        io.files[target.value] = "{\"format\":".encodeToByteArray()
        assertEquals(LoadOutcome.Invalid(BackupProblem.Truncated), controller.load(target))
        val dangling = populatedSnapshot().copy(listItems = listOf(listItem("li9", "l9")))
        io.files[target.value] = BackupCodec.encode(dangling, testMetadata, FakeDigest)
        assertIs<BackupProblem.DanglingReference>(assertIs<LoadOutcome.Invalid>(controller.load(target)).problem)
    }

    private suspend fun loaded(controller: BackupController): LoadOutcome.Loaded {
        io.files[target.value] = BackupCodec.encode(populatedSnapshot(), testMetadata, FakeDigest)
        return assertIs<LoadOutcome.Loaded>(controller.load(target))
    }

    @Test
    fun restoreReplacesTheDataAndPassesTheBackupsDeliveredMarks() = runTest {
        store.data = emptySnapshot
        val controller = controller()
        val outcome = controller.restore(loaded(controller)) { NotificationAccess.Allowed }
        assertEquals(RestoreOutcome.Restored(loaded(controller).summary, notificationsUnavailable = false), outcome)
        assertEquals(populatedSnapshot().copy(reminderDelivery = emptyList()), store.data)
        assertEquals(populatedSnapshot().reminderDelivery, platform.restoredDelivered)
    }

    @Test
    fun notificationsAreUnavailableOnlyWhenRemindersAreExpectedAndNotAllowed() = runTest {
        val controller = controller()
        val loaded = loaded(controller)
        fun unavailable(outcome: RestoreOutcome) = assertIs<RestoreOutcome.Restored>(outcome).notificationsUnavailable
        assertTrue(unavailable(controller.restore(loaded) { NotificationAccess.Denied }))
        assertTrue(unavailable(controller.restore(loaded) { NotificationAccess.NotRequested }))
        platform.expected = false
        assertEquals(false, unavailable(controller.restore(loaded) { NotificationAccess.Denied }))
        platform.failExpected = true
        assertTrue(unavailable(controller.restore(loaded) { NotificationAccess.Denied }), "unknown counts as expected")
    }

    @Test
    fun aFailedReplacementIsFailedAndLeavesTheDataUnchanged() = runTest {
        val before = store.data
        val controller = controller()
        val loaded = loaded(controller).let { it.copy(snapshot = it.snapshot.copy(tasks = emptyList())) }
        store.failReplace = IllegalStateException("constraint")
        assertEquals(RestoreOutcome.Failed, controller.restore(loaded) { NotificationAccess.Allowed })
        assertEquals(before, store.data)
        assertNull(platform.restoredDelivered)
    }

    @Test
    fun aRestoreWhoseCallerIsCancelledStillFinishesAndKeepsItsOutcome() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        store.data = emptySnapshot
        val controller = controller(dispatcher)
        val loaded = loaded(controller)
        store.replaceGate = CompletableDeferred()
        val job = launch(dispatcher) { controller.restore(loaded) { NotificationAccess.Allowed } }
        runCurrent()
        job.cancel()
        store.replaceGate?.complete(Unit)
        job.join()

        assertEquals(populatedSnapshot().copy(reminderDelivery = emptyList()), store.data)
        assertEquals(RestoreOutcome.Restored(loaded.summary, false), controller.takeUnreportedRestore())
        assertNull(controller.takeUnreportedRestore(), "reported once")
        assertTrue(platform.logs.any { it.startsWith("Backup restore finished after its screen was closed") })
    }
}
