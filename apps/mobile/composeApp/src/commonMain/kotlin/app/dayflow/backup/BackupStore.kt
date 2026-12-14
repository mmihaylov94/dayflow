package app.dayflow.backup

/** Reads and replaces all of Dayflow's database data. Production: `RoomBackupStore`. */
interface BackupStore {
    /** The database schema version, written as [BackupMetadata.roomSchemaVersion] (informational). */
    val schemaVersion: Int

    /**
     * Every row of every table, read in one read transaction, so it is one consistent snapshot even while other
     * writes run. [BackupSnapshot.reminderDelivery] is empty: the delivery record is not in the database.
     */
    suspend fun readSnapshot(): BackupSnapshot

    /**
     * Replaces every table's rows with [snapshot]'s in one write transaction: deletes all rows, inserts the snapshot's
     * and checks the row counts. Any exception thrown inside it (a `CancellationException` included) rolls the
     * transaction back and leaves the data unchanged; the exception is rethrown. As observed in host tests
     * (Robolectric) with Room 2.8.5, cancelling the caller does not interrupt a replacement already inside its
     * transaction, which then commits as a whole, so callers treat a confirmed restore as non-cancellable.
     * [BackupSnapshot.reminderDelivery] is ignored. It does not validate: callers validate first ([validateBackup]).
     */
    suspend fun replaceAll(snapshot: BackupSnapshot)

    /** The number of tasks stored now (for the restore preview). */
    suspend fun countTasks(): Int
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
