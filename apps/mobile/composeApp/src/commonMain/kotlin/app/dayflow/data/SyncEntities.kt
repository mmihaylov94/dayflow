package app.dayflow.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** The fixed primary key of the one row of `sync_state`, `sync_tx_context`, `sync_stage_meta` and `editor_draft_baseline`. */
internal const val SYNC_SINGLE_ROW_ID: Int = 1

/**
 * The schema v16 tables (v3 synchronization, `docs/DATA_MODEL.md` "Schema 16: sync metadata"). All eleven are
 * device-local: never synchronized, never in a backup ([BACKUP_EXCLUDED_TABLES]). JSON in them is text that only Kotlin
 * reads. Until an account is bound only `sync_state` holds a row, and [captureEnabled] stays 0, so the triggers of
 * [SyncSchema] do nothing.
 *
 * `sync_state`: one row ([SYNC_SINGLE_ROW_ID]), inserted when the tables are created and then only updated.
 * [bindingState] is `none`, `migrating` or `bound`; [installationId] is a copy that detects an OS restore;
 * [lastTxSeq] numbers the captured write transactions; [lastSyncedAt] is display only.
 */
@Entity(tableName = "sync_state")
data class SyncStateEntity(
    @PrimaryKey val id: Int = SYNC_SINGLE_ROW_ID,
    @ColumnInfo(name = "binding_state", defaultValue = "'none'") val bindingState: String,
    @ColumnInfo(name = "account_id") val accountId: String?,
    val email: String?,
    @ColumnInfo(name = "capture_enabled", defaultValue = "0") val captureEnabled: Boolean,
    @ColumnInfo(name = "installation_id") val installationId: String?,
    val cursor: Long?,
    @ColumnInfo(name = "data_generation") val dataGeneration: Long?,
    @ColumnInfo(name = "last_tx_seq", defaultValue = "0") val lastTxSeq: Long,
    @ColumnInfo(name = "upload_id") val uploadId: String?,
    @ColumnInfo(name = "upload_mode") val uploadMode: String?,
    @ColumnInfo(name = "last_synced_at") val lastSyncedAt: Long?,
)

/**
 * `sync_row_state`: the last server revision seen of a row, and whether it is a generated occurrence nobody touched. No
 * row means an unknown revision and touched, as every row from before schema 16.
 */
@Entity(tableName = "sync_row_state", primaryKeys = ["entity", "id"])
data class SyncRowStateEntity(
    val entity: String,
    val id: String,
    @ColumnInfo(name = "known_revision") val knownRevision: Long?,
    @ColumnInfo(name = "generated_untouched", defaultValue = "0") val generatedUntouched: Boolean,
)

/**
 * `sync_outbox`: the captured changes in order. [txSeq] is shared by the entries of one write transaction, [entity] the
 * wire name (`task`, `task_series`, ...), [kind] `create`, `update`, `delete` or `restore`, [origin] a [WriteOrigin] id.
 * An update entry holds one column; the values of a create or delete are in [SyncRowImageEntity]. [baseRevision] is the
 * revision a delete was based on. [groupId] and [intent] are set for an all-or-nothing group ([WriteIntent]). Without
 * a group, [intent] is a note that only this device reads: the subtask that a create restores, or that a delete of a subtask
 * hides another device's change. [opId] and [batchId] are set when a batch is frozen.
 */
@Entity(
    tableName = "sync_outbox",
    indices = [Index("batch_id"), Index("tx_seq"), Index(value = ["entity", "entity_id"])],
)
data class SyncOutboxEntity(
    @PrimaryKey(autoGenerate = true) val seq: Long = 0,
    @ColumnInfo(name = "tx_seq") val txSeq: Long,
    val entity: String,
    @ColumnInfo(name = "entity_id") val entityId: String,
    val kind: String,
    val origin: String,
    @ColumnInfo(name = "column_name") val columnName: String?,
    @ColumnInfo(name = "from_value") val fromValue: String?,
    @ColumnInfo(name = "to_value") val toValue: String?,
    @ColumnInfo(name = "base_revision") val baseRevision: Long?,
    @ColumnInfo(name = "group_id") val groupId: String?,
    val intent: String?,
    @ColumnInfo(name = "op_id") val opId: String?,
    @ColumnInfo(name = "batch_id") val batchId: String?,
)

/**
 * `sync_row_images`: the row a captured create wrote or a captured delete removed, one row per captured and create-only
 * column, keyed by the entry's `seq`. Never updated, and deleted with its entry.
 */
@Entity(tableName = "sync_row_images", primaryKeys = ["seq", "column_name"])
data class SyncRowImageEntity(
    val seq: Long,
    @ColumnInfo(name = "column_name") val columnName: String,
    val value: String?,
)

/** `sync_tx_context`: what the running write transaction is ([SyncWriteContext]); empty outside one. */
@Entity(tableName = "sync_tx_context")
data class SyncTxContextEntity(
    @PrimaryKey val id: Int = SYNC_SINGLE_ROW_ID,
    val origin: String,
    @ColumnInfo(name = "group_id") val groupId: String?,
    val intent: String?,
    @ColumnInfo(name = "tx_seq") val txSeq: Long,
)

/** `sync_tombstones`: rows the server deleted ([reason] `deleted`) or superseded (`replaced`, by [replacedBy]). */
@Entity(tableName = "sync_tombstones", primaryKeys = ["entity", "id"])
data class SyncTombstoneEntity(
    val entity: String,
    val id: String,
    val revision: Long,
    val reason: String,
    @ColumnInfo(name = "replaced_by") val replacedBy: String?,
    @ColumnInfo(name = "stored_at") val storedAt: Long,
)

/** `sync_conflicts`: conflict entries and notices for the user; [snapshot] is a row with its children as JSON text. */
@Entity(tableName = "sync_conflicts")
data class SyncConflictEntity(
    @PrimaryKey val id: String,
    val kind: String,
    val code: String?,
    val entity: String,
    @ColumnInfo(name = "entity_id") val entityId: String,
    @ColumnInfo(name = "column_name") val columnName: String?,
    @ColumnInfo(name = "local_value") val localValue: String?,
    @ColumnInfo(name = "server_value") val serverValue: String?,
    val snapshot: String?,
    @ColumnInfo(name = "group_id") val groupId: String?,
    val intent: String?,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)

/** `sync_stage_rows`: pulled rows waiting for their apply; [rowValues] is JSON text. */
@Entity(tableName = "sync_stage_rows", primaryKeys = ["entity", "id"])
data class SyncStageRowEntity(
    val entity: String,
    val id: String,
    val revision: Long,
    val deleted: Boolean,
    val reason: String?,
    @ColumnInfo(name = "replaced_by") val replacedBy: String?,
    @ColumnInfo(name = "row_values") val rowValues: String?,
)

/** `sync_stage_meta`: where a `pull` or `snapshot` ([kind]) resumes after process death. */
@Entity(tableName = "sync_stage_meta")
data class SyncStageMetaEntity(
    @PrimaryKey val id: Int = SYNC_SINGLE_ROW_ID,
    val kind: String,
    @ColumnInfo(name = "data_generation") val dataGeneration: Long?,
    @ColumnInfo(name = "start_revision") val startRevision: Long?,
    @ColumnInfo(name = "up_to") val upTo: Long?,
    @ColumnInfo(name = "next_cursor") val nextCursor: Long?,
    @ColumnInfo(name = "next_key") val nextKey: String?,
)

/** `sync_replace_journal`: the one signed-in restore in progress (P-93). */
@Entity(tableName = "sync_replace_journal")
data class SyncReplaceJournalEntity(
    @PrimaryKey @ColumnInfo(name = "restore_id") val restoreId: String,
    val phase: String,
    @ColumnInfo(name = "cutoff_tx_seq") val cutoffTxSeq: Long,
    @ColumnInfo(name = "payload_sha256") val payloadSha256: String,
    @ColumnInfo(name = "payload_size") val payloadSize: Long,
    @ColumnInfo(name = "upload_sha256") val uploadSha256: String,
    @ColumnInfo(name = "upload_size") val uploadSize: Long,
    @ColumnInfo(name = "upload_id") val uploadId: String?,
    @ColumnInfo(name = "local_restore_id") val localRestoreId: Long?,
    @ColumnInfo(name = "draft_fingerprint") val draftFingerprint: String,
    @ColumnInfo(name = "collapsed_fingerprint") val collapsedFingerprint: String,
    @ColumnInfo(name = "preferences_fingerprint") val preferencesFingerprint: String,
    @ColumnInfo(name = "cancel_requested", defaultValue = "0") val cancelRequested: Boolean,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)

/**
 * `editor_draft_baseline`: the stored values an edit draft of [targetTaskId] opened with (P-79). [fieldValues] is a JSON
 * object keyed by the `tasks` column names (the category under [BASELINE_CATEGORY]) and [items] the subtasks, both text.
 * Without such values the row holds only the draft's sync conflict; for a new task [targetTaskId] is then its new ID.
 */
@Entity(tableName = "editor_draft_baseline")
data class EditorDraftBaselineEntity(
    @PrimaryKey val id: Int = SYNC_SINGLE_ROW_ID,
    @ColumnInfo(name = "target_task_id") val targetTaskId: String,
    @ColumnInfo(name = "field_values") val fieldValues: String,
    val items: String,
)

/** The key of the category id in [EditorDraftBaselineEntity.fieldValues]. */
internal const val BASELINE_CATEGORY = "category_id"
