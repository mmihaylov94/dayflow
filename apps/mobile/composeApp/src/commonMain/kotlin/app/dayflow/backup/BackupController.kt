package app.dayflow.backup

import app.dayflow.reminder.NotificationAccess
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/** The result of [BackupActions.export]. */
sealed interface ExportOutcome {
    /** The file was written and read back identical; [bytes] is its size. */
    data class Exported(val summary: BackupSummary, val bytes: Int) : ExportOutcome

    data class Failed(val reason: ExportFailure) : ExportOutcome
}

/** Why an export failed. Nothing on the device changed. */
enum class ExportFailure {
    /** The data could not be read from the database or the reminder record. */
    ReadFailed,

    /** The file could not be written, or reading it back did not give the written bytes. */
    WriteFailed,

    /**
     * The encoded backup is larger than [BackupFormat.MAX_FILE_BYTES], the limit a restore reads, so nothing was
     * written: this build could not restore the file.
     */
    TooLarge,
}

/** The result of [BackupActions.load]. */
sealed interface LoadOutcome {
    /**
     * A decoded and validated backup, ready for the preview and [BackupActions.restore]. [currentTasks] is the number of
     * tasks on this device now, for "replaces everything" copy.
     */
    data class Loaded(val summary: BackupSummary, val snapshot: BackupSnapshot, val currentTasks: Int) : LoadOutcome

    /** The file cannot be restored; nothing was written. */
    data class Invalid(val problem: BackupProblem) : LoadOutcome
}

/** The result of [BackupActions.restore]. */
sealed interface RestoreOutcome {
    /**
     * Every table was replaced and reminders were reconciled. [notificationsUnavailable] is decided after the commit:
     * the restored data has an unfinished task with a future reminder or an active series reminder template, and
     * notifications are not allowed. It is never a failure.
     */
    data class Restored(val summary: BackupSummary, val notificationsUnavailable: Boolean) : RestoreOutcome

    /** The replacement failed and was rolled back: the data on this device is unchanged. */
    data object Failed : RestoreOutcome
}

/** What the backup screen can do. [BackupController] implements it; the screen's ViewModel depends on this only. */
interface BackupActions {
    /** Reads one consistent snapshot of all data and writes it to [target]. */
    suspend fun export(target: BackupFileHandle): ExportOutcome

    /** Reads, decodes and validates [source]; writes nothing. */
    suspend fun load(source: BackupFileHandle): LoadOutcome

    /**
     * Replaces all data with [loaded]'s, atomically, then reconciles reminders. Once started it runs to the end even if
     * the caller is cancelled (the user already confirmed and the screen shows progress): the data is then either fully
     * replaced or unchanged. When the caller was cancelled, the outcome is kept for [takeUnreportedRestore] and logged.
     * [notificationAccess] is read after the commit.
     */
    suspend fun restore(loaded: LoadOutcome.Loaded, notificationAccess: () -> NotificationAccess): RestoreOutcome

    /** The outcome of a restore whose caller was cancelled before it could report it, once; then null. */
    fun takeUnreportedRestore(): RestoreOutcome?
}

/**
 * The backup use cases on the platform seams. Decoding and validation run on [workContext] outside the reminder lock
 * (minor 12); the lock covers only the commit, the delivery-mark merge and the reconcile ([BackupPlatform.replaceData]).
 */
class BackupController(
    private val store: BackupStore,
    private val io: BackupFileIo,
    private val digest: BackupDigest,
    private val platform: BackupPlatform,
    private val clock: Clock = Clock.System,
    private val workContext: CoroutineContext = Dispatchers.Default,
) : BackupActions {
    private val unreported = MutableStateFlow<RestoreOutcome?>(null)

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
        if (bytes.size > BackupFormat.MAX_FILE_BYTES) {
            platform.log("Backup export is ${bytes.size} bytes, over the restore limit; nothing written", null)
            return ExportOutcome.Failed(ExportFailure.TooLarge)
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
        val currentTasks = try {
            store.countTasks()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            platform.log("Backup preview could not count the current tasks", e)
            return LoadOutcome.Invalid(BackupProblem.ReadFailed)
        }
        return LoadOutcome.Loaded(BackupSummary(decoded.metadata, counts), decoded.snapshot, currentTasks)
    }

    override suspend fun restore(
        loaded: LoadOutcome.Loaded,
        notificationAccess: () -> NotificationAccess,
    ): RestoreOutcome {
        val outcome = withContext(NonCancellable) { replace(loaded, notificationAccess) }
        if (!currentCoroutineContext().isActive) {
            // M3: the caller went away while the restore ran; the data is replaced (or unchanged) either way.
            unreported.value = outcome
            platform.log("Backup restore finished after its screen was closed: $outcome", null)
        }
        return outcome
    }

    override fun takeUnreportedRestore(): RestoreOutcome? = unreported.getAndUpdate { null }

    private suspend fun replace(
        loaded: LoadOutcome.Loaded,
        notificationAccess: () -> NotificationAccess,
    ): RestoreOutcome {
        try {
            platform.replaceData(loaded.snapshot.reminderDelivery) { store.replaceAll(loaded.snapshot) }
        } catch (e: Exception) {
            platform.log("Backup restore failed and was rolled back", e)
            return RestoreOutcome.Failed
        }
        val expected = try {
            platform.remindersExpected()
        } catch (e: Exception) {
            platform.log("Backup restore could not check the restored reminders", e)
            true // say so whenever notifications are off, rather than miss it
        }
        return RestoreOutcome.Restored(loaded.summary, expected && notificationAccess() != NotificationAccess.Allowed)
    }

    private fun currentMetadata(now: Instant) = BackupMetadata(
        formatVersion = BackupFormat.VERSION,
        provisional = BackupFormat.PROVISIONAL,
        createdAt = Instant.fromEpochMilliseconds(now.toEpochMilliseconds()),
        appVersion = platform.appVersion,
        roomSchemaVersion = store.schemaVersion,
    )
}
