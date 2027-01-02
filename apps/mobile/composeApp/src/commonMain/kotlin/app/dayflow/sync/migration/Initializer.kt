package app.dayflow.sync.migration

import app.dayflow.account.SetupFailure
import app.dayflow.account.attempt
import app.dayflow.backup.BackupPlatform
import app.dayflow.backup.DeliveredMark
import app.dayflow.data.DayflowDatabase
import app.dayflow.data.hasUserData
import app.dayflow.sync.SyncSession
import app.dayflow.sync.bootstrap.BindingStep
import app.dayflow.sync.bootstrap.RoomBindingCoordinator
import app.dayflow.sync.wire.SyncApi
import app.dayflow.sync.wire.SyncReply
import kotlin.uuid.Uuid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

internal sealed interface Initialization {
    /** The migration is stored and the device is bound, so the same run goes on with it. */
    data object Begun : Initialization

    /** Nothing may be tried now ([SetupRecord.isBlocked]), or this device is no longer what the run saw. */
    data object Stopped : Initialization

    /** This device failed, for example its storage. Nothing has changed. */
    data object LocalFailure : Initialization

    /** The account could not be looked at. Nothing has changed. */
    class Refused(val reply: SyncReply<Nothing>) : Initialization
}

/** What came of writing the files of a migration and binding the device. */
internal enum class Preparation(val failure: SetupFailure? = null) {
    STARTED,

    /** The session or this device's state is not what it was. */
    CHANGED,

    /** There is more data than a backup or an upload can hold. */
    TOO_LARGE(SetupFailure.TOO_LARGE),

    /** The backup would not restore, so nothing may depend on it. */
    UNRESTORABLE(SetupFailure.UNRESTORABLE),

    /** The files could not be written, or the database failed. */
    FAILED,
}

/** Whether the account of [session] holds anything or has held it: a row or a tombstone. */
internal suspend fun SyncApi.holdsData(session: SyncSession): SyncReply<Boolean> =
    when (val reply = snapshot(session.token, generation = null, after = null, limit = 1)) {
        // An answer for another account says nothing about this one.
        is SyncReply.Ok -> if (reply.value.accountId == session.accountId) SyncReply.Ok(reply.value.rows.isNotEmpty()) else SyncReply.Unreadable
        is SyncReply.Problem -> reply
        SyncReply.NoAnswer -> SyncReply.NoAnswer
        SyncReply.Unreadable -> SyncReply.Unreadable
    }

/**
 * Begins to bring this device's data into the account that it belongs to, or to replace it where the user wants only the
 * account's ([BindingStep.INITIALIZE]). Everything here assumes the engine's lock and never takes it, so a run can call it.
 */
internal class Initializer(
    private val database: DayflowDatabase,
    private val coordinator: RoomBindingCoordinator,
    private val store: MigrationStore,
    private val setups: SetupStore,
    private val files: MigrationFiles,
    private val syncApi: SyncApi,
    private val platform: BackupPlatform,
    /** As the engine's: another value than the stored one is an update. */
    private val appVersion: Long,
) {
    suspend fun begin(session: SyncSession, email: String?): Initialization = try {
        if (setups.isBlocked(session.accountId, appVersion)) Initialization.Stopped else start(session, email)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        platform.log("The data of this device could not be looked at", e)
        localFailure(session)
    }

    private suspend fun start(session: SyncSession, email: String?): Initialization {
        val setup = setups.find(session.accountId)
        val mode = when {
            setup.choice == OwnerAnswer.ACCOUNT_ONLY -> MigrationMode.ACCOUNT
            setup.notEmpty -> MigrationMode.MERGE
            else -> when (val reply = syncApi.holdsData(session)) {
                is SyncReply.Ok -> if (reply.value) MigrationMode.MERGE else MigrationMode.INITIAL
                is SyncReply.Problem -> return Initialization.Refused(reply)
                SyncReply.NoAnswer -> return Initialization.Refused(SyncReply.NoAnswer)
                SyncReply.Unreadable -> return Initialization.Refused(SyncReply.Unreadable)
            }
        }
        // The reminder lock comes before the database's writer everywhere.
        val marks = attempt { platform.deliveredMarks() } ?: return localFailure(session)
        val outcome = prepare(session, email, mode, marks)
        outcome.failure?.let { failure -> setups.update(session.accountId) { it.blocked(failure, appVersion) } }
        return when (outcome) {
            Preparation.STARTED -> Initialization.Begun
            Preparation.FAILED -> localFailure(session)
            Preparation.CHANGED, Preparation.TOO_LARGE, Preparation.UNRESTORABLE -> Initialization.Stopped
        }
    }

    private suspend fun localFailure(session: SyncSession): Initialization {
        attempt { setups.update(session.accountId, SetupRecord::afterLocalFailure) }
        return Initialization.LocalFailure
    }

    /**
     * Writes the automatic backup and the document, and binds the device with the migration at its first step, in one transaction.
     * Unless it is [Preparation.STARTED], nothing has changed and no file is left.
     */
    suspend fun prepare(session: SyncSession, email: String?, mode: MigrationMode, marks: List<DeliveredMark>): Preparation {
        val id = Uuid.random().toString()
        var isPrepared = false
        val outcome = try {
            sweepFiles()
            coordinator.beginMigration(session, email) {
                if (!database.hasUserData()) throw PreparationException(Preparation.CHANGED)
                val prepared = files.prepare(id, marks)
                store.put(MigrationRecord(id, mode.firstStep, mode, prepared.backup, prepared.upload), uploadId = null)
                setups.settle(session.accountId, mode)
                isPrepared = true
            }
            if (isPrepared) Preparation.STARTED else Preparation.CHANGED
        } catch (e: CancellationException) {
            // The transaction may have committed before the caller left, so what is stored decides about the files.
            withContext(NonCancellable) { attempt { sweepFiles() } }
            throw e
        } catch (e: PreparationException) {
            e.outcome
        } catch (e: Exception) {
            platform.log("The migration could not be prepared", e)
            Preparation.FAILED
        }
        if (outcome != Preparation.STARTED) attempt { sweepFiles() }
        return outcome
    }

    /** A record that cannot be read is worked off without its files. */
    private suspend fun sweepFiles() = files.sweep(keep = store.find()?.record)
}
