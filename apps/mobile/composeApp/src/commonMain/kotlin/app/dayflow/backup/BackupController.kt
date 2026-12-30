package app.dayflow.backup

import app.dayflow.reminder.NotificationAccess
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** The result of [BackupActions.export]. */
sealed interface ExportOutcome {
    /** The file was written and read back identical; [bytes] is its size. */
    data class Exported(val summary: BackupSummary, val bytes: Int) : ExportOutcome

    data class Failed(val reason: ExportFailure) : ExportOutcome
}

/** Why an export failed. Nothing on the device changed, and only [TimedOut] and [Cancelled] can leave content in the file. */
sealed interface ExportFailure {
    /** The data could not be read from the database or the reminder record. */
    data object ReadFailed : ExportFailure

    /** The file could not be written, or reading it back did not give the written bytes. */
    data object WriteFailed : ExportFailure

    /**
     * The encoded backup is larger than [BackupFormat.MAX_FILE_BYTES], the limit a restore reads, so nothing was
     * written: this build could not restore the file.
     */
    data object TooLarge : ExportFailure

    /**
     * The export self-check failed: the encoded file would be refused on restore with [problem] (for example a task
     * whose category is missing, left by something other than Dayflow), so nothing was written (D-149, P-54).
     */
    data class Unrestorable(val problem: BackupProblem) : ExportFailure

    /** It did not end in time. The file stays, and may be incomplete. Never where nothing limits an export, as in everyday. */
    data object TimedOut : ExportFailure

    /** The user ended it in one of the account's questions. The file stays, and may be incomplete. */
    data object Cancelled : ExportFailure
}

/** The result of [BackupActions.load]. */
sealed interface LoadOutcome {
    /**
     * A decoded and validated backup, ready for the preview and [BackupActions.restore]. [currentCounts] is what this
     * device holds now, for the current-device card and the "replaces everything" copy.
     */
    data class Loaded(val summary: BackupSummary, val snapshot: BackupSnapshot, val currentCounts: BackupCounts) :
        LoadOutcome {
        /** The number of tasks on this device now. */
        val currentTasks: Int get() = currentCounts.tasks
    }

    /** The file cannot be restored; nothing was written. */
    data class Invalid(val problem: BackupProblem) : LoadOutcome
}

/** The data on this device belongs to an account, so [BackupActions.load] refuses every file: no local restore may replace it. */
data object RestoreIntoAccount : BackupProblem

/** A [BackupStore] whose data can belong to an account. While it does, [BackupStore.replaceAll] throws [RestoreIntoAccountException]. */
interface AccountBoundStore {
    suspend fun belongsToAccount(): Boolean
}

/** A local restore was refused because the data belongs to an account; the data and the data epoch are unchanged. */
class RestoreIntoAccountException : IllegalStateException("The data belongs to an account")

/** What the backup screen can do. [BackupController] implements it; the screen's ViewModel depends on this only. */
interface BackupActions {
    /** Reads one consistent snapshot of all data and writes it to [target]. */
    suspend fun export(target: BackupFileHandle): ExportOutcome

    /**
     * Reads, decodes and validates [source]; writes nothing. While the data belongs to an account it reads no file and
     * answers [RestoreIntoAccount].
     */
    suspend fun load(source: BackupFileHandle): LoadOutcome

    /**
     * Replaces all data with [loaded]'s, atomically, then reconciles reminders. It moves [RestoreCoordinator.state]
     * from Idle to Restoring and then to Finished with the outcome, which the screen shows until it is acknowledged;
     * when a restore is already running or its result is not yet acknowledged, it does nothing and returns
     * [RestoreOutcome.Failed]. Once started it runs to the end even if the caller is cancelled (the user already
     * confirmed and the screen shows progress): the data is then either fully replaced or unchanged, and the outcome
     * stays in the coordinator. [notificationAccess] and [exactTimingAllowed] are read after the commit.
     */
    suspend fun restore(
        loaded: LoadOutcome.Loaded,
        notificationAccess: () -> NotificationAccess,
        exactTimingAllowed: () -> Boolean = { true },
    ): RestoreOutcome
}

/**
 * The backup use cases on the platform seams. Decoding and validation run on [workContext] outside the reminder lock
 * (minor 12); the lock covers only the commit, the delivery-mark merge and the reconcile ([BackupPlatform.replaceData]).
 * [coordinator] holds the restore state and outcome for the UI (D-147).
 */
class BackupController(
    private val store: BackupStore,
    private val io: BackupFileIo,
    private val digest: BackupDigest,
    private val platform: BackupPlatform,
    private val coordinator: RestoreCoordinator,
    private val clock: Clock = Clock.System,
    private val workContext: CoroutineContext = Dispatchers.Default,
) : BackupActions {
    override suspend fun export(target: BackupFileHandle): ExportOutcome {
        val snapshot = try {
            store.readSnapshot().copy(reminderDelivery = platform.deliveredMarks().sortedBy { it.taskId })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            platform.log("Backup export could not read the data", e)
            return ExportOutcome.Failed(ExportFailure.ReadFailed)
        }
        val metadata = currentMetadata(clock.now())
        val bytes = withContext(workContext) { BackupCodec.encode(snapshot, metadata, digest) }
        // The cheap size refusal first: the self-check decodes the whole file again in memory.
        if (bytes.size > BackupFormat.MAX_FILE_BYTES) {
            platform.log("Backup export is ${bytes.size} bytes, over the restore limit; nothing written", null)
            return ExportOutcome.Failed(ExportFailure.TooLarge)
        }
        // Self-check (owner answer Q1's premise): never save a file this build would refuse to restore.
        selfCheck(bytes)?.let { problem ->
            platform.log("Backup export refused: the data would not restore ($problem); nothing written", null)
            return ExportOutcome.Failed(ExportFailure.Unrestorable(problem))
        }
        try {
            io.write(target, bytes)
            // Read back: proves the provider kept exactly these bytes (no truncation failure or trailing old content).
            val written = io.read(target, BackupFormat.MAX_FILE_BYTES)
            if (!written.contentEquals(bytes)) {
                platform.log("Backup export read back different bytes", null)
                return ExportOutcome.Failed(ExportFailure.WriteFailed)
            }
        } catch (e: BackupIoException) {
            platform.log("Backup export could not write the file", e)
            return ExportOutcome.Failed(ExportFailure.WriteFailed)
        }
        return ExportOutcome.Exported(BackupSummary(metadata, snapshot.counts()), bytes.size)
    }

    override suspend fun load(source: BackupFileHandle): LoadOutcome {
        val belongsToAccount = readForPreview("read the account binding") { (store as? AccountBoundStore)?.belongsToAccount() ?: false }
            ?: return LoadOutcome.Invalid(BackupProblem.ReadFailed)
        if (belongsToAccount) return LoadOutcome.Invalid(RestoreIntoAccount)
        val bytes = try {
            io.read(source, BackupFormat.MAX_FILE_BYTES)
        } catch (e: BackupIoException) {
            return LoadOutcome.Invalid(
                if (e.failure == BackupIoFailure.TooLarge) BackupProblem.TooLarge else BackupProblem.ReadFailed,
            )
        }
        val decoded = when (val result = withContext(workContext) { BackupCodec.decode(bytes, digest) }) {
            is BackupDecodeResult.Failed -> return LoadOutcome.Invalid(result.problem)
            is BackupDecodeResult.Decoded -> result
        }
        val counts = when (val validation = withContext(workContext) { validateBackup(decoded.snapshot) }) {
            is BackupValidation.Invalid -> return LoadOutcome.Invalid(validation.problem)
            is BackupValidation.Valid -> validation.counts
        }
        val currentCounts = readForPreview("count the current tasks") { store.currentCounts() }
            ?: return LoadOutcome.Invalid(BackupProblem.ReadFailed)
        return LoadOutcome.Loaded(BackupSummary(decoded.metadata, counts), decoded.snapshot, currentCounts)
    }

    /** [read] of this device's data for the preview, or null (and a log line) when it fails. */
    private suspend fun <T : Any> readForPreview(what: String, read: suspend () -> T): T? = try {
        read()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        platform.log("Backup preview could not $what", e)
        null
    }

    override suspend fun restore(
        loaded: LoadOutcome.Loaded,
        notificationAccess: () -> NotificationAccess,
        exactTimingAllowed: () -> Boolean,
    ): RestoreOutcome {
        val id = coordinator.begin() ?: run {
            platform.log("Backup restore ignored: another restore is running or not yet acknowledged", null)
            return RestoreOutcome.Failed
        }
        // The coordinator always leaves Restoring (review M-1): whatever throws, even an Error, the finally reports
        // Restored (reminder work Pending) once the commit happened, otherwise Failed.
        return withContext(NonCancellable) {
            val progress = RestoreProgress()
            var outcome: RestoreOutcome? = null
            try {
                replace(id, loaded, notificationAccess, exactTimingAllowed, progress).also { outcome = it }
            } finally {
                coordinator.finish(
                    id,
                    outcome ?: if (progress.committed) {
                        RestoreOutcome.Restored(loaded.summary, notificationsUnavailable = false, reminderSync = ReminderSync.Pending)
                    } else {
                        RestoreOutcome.Failed
                    },
                )
            }
        }
    }

    /** Whether the restore's transaction committed: from then on its outcome is Restored, never Failed. */
    private class RestoreProgress {
        var committed = false
    }

    private suspend fun replace(
        id: Long,
        loaded: LoadOutcome.Loaded,
        notificationAccess: () -> NotificationAccess,
        exactTimingAllowed: () -> Boolean,
        progress: RestoreProgress,
    ): RestoreOutcome {
        val sync = try {
            platform.replaceData(id, loaded.snapshot.reminderDelivery) {
                store.replaceAll(loaded.snapshot, id)
                progress.committed = true
            }
        } catch (e: Exception) {
            if (!progress.committed) {
                // An account can be bound between the preview and the confirmation; [load] explains it the next time.
                val refused = e is RestoreIntoAccountException
                platform.log(if (refused) "Backup restore refused: the data belongs to an account" else "Backup restore failed and was rolled back", e)
                return RestoreOutcome.Failed
            }
            platform.log("Backup restore committed; the reminder work after it failed and is retried", e)
            ReminderSync.Pending
        }
        val expected = guarded("check the restored reminders") { platform.remindersExpected() }
        // An unreadable setting counts as off: say so rather than miss it.
        val notificationsOff = guarded("read the notification permission") { notificationAccess() != NotificationAccess.Allowed }
        val exactTimingOff = guarded("read the exact alarm permission") { !exactTimingAllowed() }
        return RestoreOutcome.Restored(
            summary = loaded.summary,
            notificationsUnavailable = expected && notificationsOff,
            exactTimingUnavailable = expected && exactTimingOff,
            reminderSync = sync,
        )
    }

    /** [read], or true (and a log line) when it throws an [Exception]; the restore has committed by then. */
    private suspend fun guarded(what: String, read: suspend () -> Boolean): Boolean = try {
        read()
    } catch (e: Exception) {
        platform.log("Backup restore could not $what", e)
        true
    }

    /** Decodes and validates [bytes] in memory; the problem a restore would report, or null. */
    private suspend fun selfCheck(bytes: ByteArray): BackupProblem? = withContext(workContext) {
        when (val decoded = BackupCodec.decode(bytes, digest)) {
            is BackupDecodeResult.Failed -> decoded.problem
            is BackupDecodeResult.Decoded -> (validateBackup(decoded.snapshot) as? BackupValidation.Invalid)?.problem
        }
    }

    private fun currentMetadata(now: Instant) = BackupMetadata(
        formatVersion = BackupFormat.VERSION,
        provisional = BackupFormat.PROVISIONAL,
        createdAt = Instant.fromEpochMilliseconds(now.toEpochMilliseconds()),
        appVersion = platform.appVersion,
        roomSchemaVersion = store.schemaVersion,
    )
}
