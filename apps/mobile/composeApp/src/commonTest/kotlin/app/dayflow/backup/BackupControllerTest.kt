package app.dayflow.backup

import app.dayflow.reminder.NotificationAccess
import app.dayflow.testing.TestClock
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/** [BackupController] on fakes: export, load and restore outcomes, and the outcome kept after cancellation (M3). */
class BackupControllerTest {
    private class FakeStore(var data: BackupSnapshot) : BackupStore, AccountBoundStore {
        var bound = false
        var failBound = false
        override suspend fun belongsToAccount() = if (failBound) error("no database") else bound
        var failReplace: Exception? = null
        var replaceGate: CompletableDeferred<Unit>? = null
        override val schemaVersion = 11
        override suspend fun readSnapshot() = data.copy(reminderDelivery = emptyList())
        var epoch = 0L
        val restoreIds = mutableListOf<Long>()
        override suspend fun replaceAll(snapshot: BackupSnapshot, restoreId: Long): Long {
            replaceGate?.await()
            failReplace?.let { throw it }
            data = snapshot.copy(reminderDelivery = emptyList())
            restoreIds += restoreId
            return ++epoch
        }
        override suspend fun currentCounts() = data.counts()
    }

    private class FakeIo : BackupFileIo {
        val files = mutableMapOf<String, ByteArray>()
        var failWrite = false
        var failRead = false
        var corruptOnWrite = false
        var writeGate: CompletableDeferred<Unit>? = null
        override suspend fun write(handle: BackupFileHandle, bytes: ByteArray) {
            writeGate?.await()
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
        var sync = ReminderSync.Done
        var failBeforeCommit: Throwable? = null
        var failAfterCommit: Throwable? = null
        override suspend fun replaceData(
            restoreId: Long,
            restoredDelivered: List<DeliveredMark>,
            commit: suspend () -> Unit,
        ): ReminderSync {
            failBeforeCommit?.let { throw it }
            commit()
            this.restoredDelivered = restoredDelivered
            failAfterCommit?.let { throw it }
            return sync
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
    private val coordinator = RestoreCoordinator(MutableStateFlow(0L), clock)

    /** Restores and acknowledges the result, so the next restore can begin. */
    private suspend fun BackupController.restoreAndAcknowledge(
        loaded: LoadOutcome.Loaded,
        access: () -> NotificationAccess,
    ): RestoreOutcome = restore(loaded, access).also {
        (coordinator.state.value as? RestoreState.Finished)?.let { finished -> coordinator.acknowledge(finished.id) }
    }

    private fun controller(context: kotlin.coroutines.CoroutineContext = kotlin.coroutines.EmptyCoroutineContext) =
        BackupController(store, io, FakeDigest, platform, coordinator, clock, context)

    private val target = BackupFileHandle("content://docs/backup.json")

    @Test
    fun exportWritesTheSnapshotWithDeliveredMarksAndReportsItsCounts() = runTest {
        val outcome = assertIs<ExportOutcome.Exported>(controller().export(target))
        val decoded = assertIs<BackupDecodeResult.Decoded>(BackupCodec.decode(io.files.getValue(target.value), FakeDigest))
        assertEquals(populatedSnapshot(), decoded.snapshot)
        assertEquals(Instant.parse("2026-12-13T10:15:00.123Z"), decoded.metadata.createdAt)
        assertEquals(BackupAppVersion("2.0", 20), decoded.metadata.appVersion)
        assertEquals(11, decoded.metadata.roomSchemaVersion)
        assertFalse(decoded.metadata.provisional)
        assertEquals(BackupFormat.VERSION, decoded.metadata.formatVersion)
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

    /** F001-4, point 8: a file that was saved is the user's, whatever happens to a later export. */
    @Test
    fun anEarlierExportStaysAsItIsWhenALaterOneFailsOrIsCancelled() = runTest {
        val backup = controller()
        assertIs<ExportOutcome.Exported>(backup.export(target))
        val saved = io.files.getValue(target.value).copyOf()
        store.data = emptySnapshot.copy(tasks = listOf(task("later")))
        val other = BackupFileHandle("content://docs/later.json")

        io.failWrite = true
        assertEquals(ExportOutcome.Failed(ExportFailure.WriteFailed), backup.export(other))
        io.failWrite = false
        io.failRead = true
        assertIs<ExportOutcome.Failed>(backup.export(other))
        io.failRead = false
        assertContentEquals(saved, io.files.getValue(target.value))

        io.writeGate = CompletableDeferred()
        val stalled = launch { backup.export(other) }
        runCurrent()
        assertTrue(stalled.isActive, "it waits for its destination")
        stalled.cancelAndJoin()
        assertContentEquals(saved, io.files.getValue(target.value))
        assertIs<BackupDecodeResult.Decoded>(BackupCodec.decode(io.files.getValue(target.value), FakeDigest))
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
        val outcome = BackupController(failing, io, FakeDigest, platform, coordinator, clock, kotlin.coroutines.EmptyCoroutineContext).export(target)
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

    /** Whatever the file holds: another one could not be restored either. */
    @Test
    fun noFileIsReadWhileTheDataBelongsToAnAccount() = runTest {
        store.bound = true
        assertEquals(LoadOutcome.Invalid(RestoreIntoAccount), controller().load(target))
        assertIs<ExportOutcome.Exported>(controller().export(target))
        assertEquals(LoadOutcome.Invalid(RestoreIntoAccount), controller().load(target))
        store.failBound = true
        assertEquals(LoadOutcome.Invalid(BackupProblem.ReadFailed), controller().load(target))
        assertEquals(listOf("Backup preview could not read the account binding"), platform.logs)
    }

    private suspend fun loaded(controller: BackupController): LoadOutcome.Loaded {
        io.files[target.value] = BackupCodec.encode(populatedSnapshot(), testMetadata, FakeDigest)
        return assertIs<LoadOutcome.Loaded>(controller.load(target))
    }

    @Test
    fun restoreReplacesTheDataAndPassesTheBackupsDeliveredMarks() = runTest {
        store.data = emptySnapshot
        val controller = controller()
        val outcome = controller.restore(loaded(controller), { NotificationAccess.Allowed })
        assertEquals(RestoreOutcome.Restored(loaded(controller).summary, notificationsUnavailable = false), outcome)
        assertEquals(populatedSnapshot().copy(reminderDelivery = emptyList()), store.data)
        assertEquals(populatedSnapshot().reminderDelivery, platform.restoredDelivered)
        assertIs<RestoreState.Finished>(coordinator.state.value)
    }

    @Test
    fun notificationsAreUnavailableOnlyWhenRemindersAreExpectedAndNotAllowed() = runTest {
        val controller = controller()
        val loaded = loaded(controller)
        fun unavailable(outcome: RestoreOutcome) = assertIs<RestoreOutcome.Restored>(outcome).notificationsUnavailable
        assertTrue(unavailable(controller.restoreAndAcknowledge(loaded) { NotificationAccess.Denied }))
        assertTrue(unavailable(controller.restoreAndAcknowledge(loaded) { NotificationAccess.NotRequested }))
        platform.expected = false
        assertEquals(false, unavailable(controller.restoreAndAcknowledge(loaded) { NotificationAccess.Denied }))
        platform.failExpected = true
        assertTrue(
            unavailable(controller.restoreAndAcknowledge(loaded) { NotificationAccess.Denied }),
            "unknown counts as expected",
        )
    }

    @Test
    fun aFailedReplacementIsFailedAndLeavesTheDataUnchanged() = runTest {
        val before = store.data
        val controller = controller()
        val loaded = loaded(controller).let { it.copy(snapshot = it.snapshot.copy(tasks = emptyList())) }
        store.failReplace = IllegalStateException("constraint")
        assertEquals(RestoreOutcome.Failed, controller.restore(loaded, { NotificationAccess.Allowed }))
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
        val job = launch(dispatcher) { controller.restore(loaded, { NotificationAccess.Allowed }) }
        runCurrent()
        job.cancel()
        store.replaceGate?.complete(Unit)
        job.join()

        assertEquals(populatedSnapshot().copy(reminderDelivery = emptyList()), store.data)
        val finished = assertIs<RestoreState.Finished>(coordinator.state.value, "the coordinator keeps the outcome")
        assertEquals(RestoreOutcome.Restored(loaded.summary, false), finished.outcome)
        assertEquals(listOf(finished.id), store.restoreIds)
    }

    @Test
    fun aRestoreRunsOnlyFromIdleAndFinishesInTheCoordinator() = runTest {
        val controller = controller()
        val loaded = loaded(controller)
        assertIs<RestoreOutcome.Restored>(controller.restore(loaded, { NotificationAccess.Allowed }))
        val finished = assertIs<RestoreState.Finished>(coordinator.state.value)
        assertEquals(listOf(finished.id), store.restoreIds, "the store got the coordinator's restore id")

        assertEquals(RestoreOutcome.Failed, controller.restore(loaded, { NotificationAccess.Allowed }))
        assertEquals(1, store.restoreIds.size, "a second restore before the acknowledgement writes nothing")
        assertTrue(coordinator.acknowledge(finished.id))
        assertEquals(RestoreState.Idle, coordinator.state.value)
    }

    @Test
    fun theOutcomeCarriesExactTimingAndAPendingReminderSync() = runTest {
        val controller = controller()
        platform.sync = ReminderSync.Pending
        val outcome = assertIs<RestoreOutcome.Restored>(
            controller.restore(loaded(controller), { NotificationAccess.Allowed }, { false }),
        )
        assertEquals(ReminderSync.Pending, outcome.reminderSync)
        assertTrue(outcome.exactTimingUnavailable)
        assertFalse(outcome.notificationsUnavailable)
    }

    @Test
    fun anExportThatWouldNotRestoreIsRefusedAsUnrestorableAndWritesNothing() = runTest {
        store.data = populatedSnapshot().copy(tasks = populatedSnapshot().tasks + task("t9", categoryId = "gone"))
        val outcome = assertIs<ExportOutcome.Failed>(controller().export(target))
        val reason = assertIs<ExportFailure.Unrestorable>(outcome.reason)
        assertEquals(BackupProblem.DanglingReference("tasks", "t9", "categories gone"), reason.problem)
        assertTrue(io.files.isEmpty(), "nothing is written")
    }

    /** An Error, which the controller's `catch (e: Exception)` blocks do not catch. */
    private class FatalTestError : Error("fatal")

    @Test
    fun anOversizedExportIsTooLargeBeforeAnySelfCheck() = runTest {
        // Over the limit and unrestorable (a dangling category): the cheap size refusal wins (review M-2).
        val notes = "\"".repeat((BackupFormat.MAX_FILE_BYTES / 4 + 1024).toInt())
        store.data = emptySnapshot.copy(tasks = listOf(task("big", categoryId = "gone").copy(notes = notes)))
        assertEquals(ExportOutcome.Failed(ExportFailure.TooLarge), controller().export(target))
        assertTrue(io.files.isEmpty(), "nothing is written")
    }

    @Test
    fun aFailureAfterTheCommitIsRestoredWithAPendingSync() = runTest {
        val controller = controller()
        val loaded = loaded(controller)
        platform.failAfterCommit = IllegalStateException("reminder work failed")

        val outcome = assertIs<RestoreOutcome.Restored>(controller.restore(loaded, { NotificationAccess.Allowed }))

        assertEquals(ReminderSync.Pending, outcome.reminderSync)
        assertEquals(outcome, assertIs<RestoreState.Finished>(coordinator.state.value).outcome, "the coordinator left Restoring")
        assertEquals(populatedSnapshot().copy(reminderDelivery = emptyList()), store.data)
    }

    @Test
    fun throwingPermissionReadsAfterTheCommitStillFinishAsRestored() = runTest {
        val controller = controller()
        val loaded = loaded(controller)

        val outcome = assertIs<RestoreOutcome.Restored>(
            controller.restore(loaded, { error("permission read failed") }, { error("alarm read failed") }),
        )

        assertTrue(outcome.notificationsUnavailable, "an unreadable permission counts as off")
        assertTrue(outcome.exactTimingUnavailable)
        assertEquals(outcome, assertIs<RestoreState.Finished>(coordinator.state.value).outcome, "the coordinator left Restoring")
    }

    @Test
    fun anErrorAfterTheCommitStillLeavesRestoringAsRestored() = runTest {
        val controller = controller()
        val loaded = loaded(controller)

        assertFailsWith<FatalTestError> { controller.restore(loaded, { throw FatalTestError() }) }

        val finished = assertIs<RestoreState.Finished>(coordinator.state.value, "the coordinator left Restoring")
        assertEquals(RestoreOutcome.Restored(loaded.summary, false, reminderSync = ReminderSync.Pending), finished.outcome)
        assertEquals(populatedSnapshot().copy(reminderDelivery = emptyList()), store.data, "the commit stands")
        assertTrue(coordinator.acknowledge(finished.id))
    }

    @Test
    fun anErrorBeforeTheCommitFinishesAsFailed() = runTest {
        val before = store.data
        val controller = controller()
        val loaded = loaded(controller).let { it.copy(snapshot = it.snapshot.copy(tasks = emptyList())) }
        platform.failBeforeCommit = FatalTestError()

        assertFailsWith<FatalTestError> { controller.restore(loaded, { NotificationAccess.Allowed }) }

        assertEquals(RestoreOutcome.Failed, assertIs<RestoreState.Finished>(coordinator.state.value).outcome)
        assertEquals(before, store.data)
    }
}
