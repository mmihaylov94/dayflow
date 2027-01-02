package app.dayflow.sync.migration

import app.dayflow.account.BindingState
import app.dayflow.backup.FileSeal
import app.dayflow.data.DataEpochCounter
import app.dayflow.data.DayflowDatabase
import app.dayflow.data.MigrationRow
import app.dayflow.data.PREFERENCE_SYNC_MIGRATION
import app.dayflow.data.PlannerWriter
import app.dayflow.data.WriteOrigin
import app.dayflow.sync.wire.UploadMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * [EXPORT] is only in records of version 3.0.0, which waited there for the user. [DONE] stays until a logout, so that the
 * automatic backup can still be exported.
 */
@Serializable
internal enum class MigrationStep {
    @SerialName("export") EXPORT,
    @SerialName("upload") UPLOAD,
    @SerialName("commit") COMMIT,
    @SerialName("choice") CHOICE,
    @SerialName("download") DOWNLOAD,
    @SerialName("done") DONE,
}

/** What happens to this device's data. [ACCOUNT] exists only here: the server is never told. */
@Serializable
internal enum class MigrationMode(val id: String, val upload: UploadMode?) {
    @SerialName("initial") INITIAL("initial", UploadMode.INITIAL),
    @SerialName("merge") MERGE("merge", UploadMode.MERGE),
    @SerialName("account") ACCOUNT("account", null),
    ;

    val firstStep: MigrationStep get() = if (upload == null) MigrationStep.DOWNLOAD else MigrationStep.UPLOAD

    companion object {
        fun of(id: String?): MigrationMode? = entries.firstOrNull { it.id == id }
    }
}

@Serializable
internal data class StoredFile(val path: String, val seal: FileSeal)

/** Why a commit without an answer must not count. */
@Serializable
internal enum class CancelCause {
    @SerialName("user") USER,
    @SerialName("damaged") DAMAGED,
}

/** Why the user is asked again. */
internal enum class ChoiceReason {
    /** Another device has put something into the account since. Only version 3.0.0 stopped for it. */
    ACCOUNT_NOT_EMPTY,

    /** The account whose data was to replace this device's has none. */
    ACCOUNT_EMPTY,
}

/**
 * [id] names the directory of [backup] and [upload]. [mode] is null while the user chooses. [next] follows the export. Version
 * 3.0.0 has stored such records, also with members that this one ignores, so a new member needs a default, also in what is
 * embedded here.
 * [isCommitted]: the server has said that the upload is in the account. [cancel] allows nothing but the abort.
 */
@Serializable
internal data class MigrationRecord(
    val id: String,
    val step: MigrationStep,
    val mode: MigrationMode?,
    val backup: StoredFile,
    val upload: StoredFile? = null,
    val next: MigrationStep? = null,
    val committed: Boolean = false,
    val reason: ChoiceReason? = null,
    val cancel: CancelCause? = null,
) {
    override fun toString() = "MigrationRecord(id=$id, step=$step, mode=$mode)"
}

/** The stored state. [record] is null when there is none or it cannot be read. */
internal class StoredMigration(val row: MigrationRow, val record: MigrationRecord?) {
    val uploadId: String? get() = row.uploadId
    val mode: MigrationMode? get() = record?.mode ?: MigrationMode.of(row.uploadMode)

    /**
     * This device's own data is on its way into the account. A first download into a new installation is not that: it has no
     * record, so one that cannot be read always belongs to a migration.
     */
    val isActive: Boolean
        get() = row.bindingState == BindingState.MIGRATING.id && (row.uploadMode != null || row.record != null && record?.step != MigrationStep.DONE)

    val hasSavedCopy: Boolean get() = record != null && (isActive || record.step == MigrationStep.DONE)

    /** A commit may have been applied, and nobody here knows. */
    val isUnanswered: Boolean
        get() = isActive && uploadId != null && record?.committed != true && (record == null || record.step == MigrationStep.COMMIT)

    /**
     * Whether only the user can go on. They had agreed to add their data before an account turned out to hold some too, so that
     * goes on by itself, and a state that cannot be read is worked off by a run.
     */
    val isWaiting: Boolean
        get() = isActive && record != null && record.cancel == null && record.step == MigrationStep.CHOICE && record.reason != ChoiceReason.ACCOUNT_NOT_EMPTY
}

/** Reads and writes the state of the migration. [put] and [clear] belong into a transaction of the caller. */
internal class MigrationStore(database: DayflowDatabase, epoch: DataEpochCounter) {
    private val writer = PlannerWriter(database, epoch)
    private val dao = database.migrationDao()
    private val preferences = database.preferencesDao()

    fun observe(): Flow<StoredMigration?> = dao.observe().map { row -> row?.let(::read) }

    suspend fun find(): StoredMigration? = dao.find()?.let(::read)

    /** The migration in progress, if there is one. */
    suspend fun active(): StoredMigration? = find()?.takeIf { it.isActive }

    suspend fun put(record: MigrationRecord, uploadId: String?) {
        // Once it is done, the columns say what they say on any bound device.
        check(dao.setUpload(record.mode?.id.takeIf { record.step != MigrationStep.DONE }, uploadId) == 1) { "There is no synchronization state" }
        preferences.putValue(PREFERENCE_SYNC_MIGRATION, json.encodeToString(record))
    }

    suspend fun save(record: MigrationRecord, uploadId: String?) = writer.write(WriteOrigin.REMOTE) { put(record, uploadId) }

    private fun read(row: MigrationRow) = StoredMigration(
        row,
        row.record?.let {
            try {
                json.decodeFromString<MigrationRecord>(it)
            } catch (_: IllegalArgumentException) {
                null
            }
        },
    )

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
    }
}
