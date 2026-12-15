package app.dayflow.backup

/** Reads and replaces all of Dayflow's database data. Production: `RoomBackupStore`. */
interface BackupStore {
    /** The database schema version, written as [BackupMetadata.roomSchemaVersion] (informational). */
    val schemaVersion: Int

    /**
     * Every row of every table, read in one read transaction, so it is one consistent snapshot even while other
     * writes run. `app_preferences` is filtered to the backed-up keys. [BackupSnapshot.reminderDelivery] is empty: the
     * delivery record is not in the database.
     */
    suspend fun readSnapshot(): BackupSnapshot

    /**
     * Replaces every table's rows with [snapshot]'s in one write transaction: deletes all rows, inserts the snapshot's
     * (derived keys rebuilt), writes the pending-restore marker [restoreId] ([PendingRestoreMarker]) and checks the row
     * counts. After the commit, still holding the writer, it advances the data epoch and returns the new epoch
     * (D-147). Any exception thrown inside the transaction (a `CancellationException` included) rolls it back, leaves
     * the data and the epoch unchanged, and is rethrown. As observed in host tests (Robolectric) with Room 2.8.5,
     * cancelling the caller does not interrupt a replacement already inside its transaction, which then commits as a
     * whole, so callers treat a confirmed restore as non-cancellable. [BackupSnapshot.reminderDelivery] is ignored.
     * It does not validate: callers validate first ([validateBackup]).
     */
    suspend fun replaceAll(snapshot: BackupSnapshot, restoreId: Long): Long

    /** What is stored now, counted like a backup (for the restore preview and the current-device card). */
    suspend fun currentCounts(): BackupCounts
}

/**
 * The pending-restore marker (D-148): `replaceAll` writes the restore id inside its transaction, so a committed restore
 * whose reminder work has not finished is recognized after process death. Its key is never backed up and a file that
 * carries it is refused. `RoomBackupStore` implements it.
 */
interface PendingRestoreMarker {
    /** The id of a committed restore whose post-commit work is not done, or null. */
    suspend fun pendingRestoreId(): Long?

    /** Removes the marker when it still holds [id]. Never superseded (it carries no data epoch). */
    suspend fun clearPendingRestore(id: Long)

    companion object {
        /** No marker store (tests and hosts without a database). */
        val None: PendingRestoreMarker = object : PendingRestoreMarker {
            override suspend fun pendingRestoreId(): Long? = null

            override suspend fun clearPendingRestore(id: Long) = Unit
        }
    }
}

/** Where a replacement is; [RestoreFaultInjector] is called at each point. */
enum class RestorePhase {
    /** Every table was emptied. */
    DELETED,

    /** One table's rows were inserted ([RestoreFaultInjector.reached]'s `insertedRows` counts all so far). */
    INSERTING,

    /** Every row was inserted and the counts match; the transaction commits next. */
    VERIFIED,
}

/**
 * A test seam inside the replacement transaction: tests throw or suspend (and get cancelled) here to prove the
 * rollback. Production uses [None].
 */
fun interface RestoreFaultInjector {
    suspend fun reached(phase: RestorePhase, insertedRows: Int)

    companion object {
        val None: RestoreFaultInjector = RestoreFaultInjector { _, _ -> }
    }
}
