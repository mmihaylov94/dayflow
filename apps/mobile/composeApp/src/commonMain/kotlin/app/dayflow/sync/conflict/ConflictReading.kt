package app.dayflow.sync.conflict

import androidx.room.deferredTransaction
import androidx.room.useReaderConnection
import app.dayflow.data.DayflowDatabase
import app.dayflow.sync.RowKey
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.WireValues
import app.dayflow.sync.push.CHANGED
import app.dayflow.sync.push.COMPLETION_CHANGED
import app.dayflow.sync.rows.CREATE
import app.dayflow.sync.rows.DELETE
import app.dayflow.sync.rules.MergeUnits
import app.dayflow.sync.rules.date
import app.dayflow.sync.rules.isSet
import app.dayflow.sync.rules.isTrue
import app.dayflow.sync.rules.number
import app.dayflow.sync.rules.text
import app.dayflow.sync.wire.WireColumnCodec
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal const val CATEGORY_DELETED = "category_deleted"
internal const val LINK_TAKEN = "link_taken"

private val ITEMS = mapOf(
    SyncEntity.TASK to ConflictItem.TASK,
    SyncEntity.TASK_ITEM to ConflictItem.SUBTASK,
    SyncEntity.TASK_SERIES to ConflictItem.SERIES,
    SyncEntity.SERIES_ITEM to ConflictItem.SERIES_SUBTASK,
    SyncEntity.LIST to ConflictItem.LIST,
    SyncEntity.LIST_ITEM to ConflictItem.LIST_ITEM,
    SyncEntity.GOAL to ConflictItem.GOAL,
    SyncEntity.CATEGORY to ConflictItem.CATEGORY,
)

private val SyncEntity.item: ConflictItem get() = ITEMS.getValue(this)

private fun nameOf(entity: SyncEntity, values: WireValues?): String? = when (entity) {
    SyncEntity.LIST, SyncEntity.GOAL, SyncEntity.CATEGORY -> values?.text("name")
    else -> values?.text("title")
}

/** The version of what a page shows of this entry: the same in every process, and another one whenever a value changes. */
internal val ConflictEntry.version: Int
    get() = listOf(
        kind.name, code, key.entity.wire, key.id, unit, local?.toString(), server?.toString(),
        snapshot?.let(ConflictPayloads::snapshotText), intent?.let(ConflictPayloads::intentText),
    ).hashCode()

/** Whether Restore brings back tasks without their repeat. */
internal val ConflictEntry.isOneOff: Boolean
    get() = intent?.isTrue("oneOff") == true || key.entity == SyncEntity.TASK_SERIES || snapshot?.rows?.get(key)?.isSet("series_id") == true

/** Whether a Deleted entry lacks something that Restore would have brought back ([fitted]). */
internal val ConflictEntry.isShortened: Boolean get() = kind == ConflictKind.DELETED && intent?.isTrue(REDUCED) == true

internal fun ConflictEntry.shortened(): ConflictEntry = copy(intent = JsonObject(intent.orEmpty() + (REDUCED to JsonPrimitive(true))))

/** The one thing a notice offers besides Dismiss. */
internal val ConflictEntry.noticeAction: ConflictAction?
    get() = when (code) {
        CHANGED -> ConflictAction.DELETE_AGAIN
        COMPLETION_CHANGED -> if ((local as? JsonObject)?.isSet("completed_at") == true) ConflictAction.COMPLETE_AGAIN else ConflictAction.REOPEN
        CATEGORY_DELETED -> ConflictAction.RECREATE.takeIf { snapshot != null }
        LINK_TAKEN -> ConflictAction.DELETE_DUPLICATE.takeIf { local?.text != null }
        else -> null
    }

/** The actions of the entry's kind while its row exists, the safest last. */
internal val ConflictEntry.kindActions: List<ConflictAction>
    get() = when (kind) {
        ConflictKind.FIELD, ConflictKind.INVARIANT -> listOf(ConflictAction.KEEP_MINE, ConflictAction.KEEP_OTHER)
        ConflictKind.DELETED -> listOf(if (isOneOff) ConflictAction.RESTORE_ONE_OFF else ConflictAction.RESTORE, ConflictAction.DISCARD)
        ConflictKind.SERIES -> listOf(ConflictAction.APPLY_AGAIN, ConflictAction.DISCARD)
        ConflictKind.COPY -> listOf(ConflictAction.DELETE_COPY, ConflictAction.KEEP_COPY)
        ConflictKind.ENDED -> listOf(ConflictAction.KEEP_ONE_OFF, ConflictAction.DISCARD)
        ConflictKind.INVALID -> listOf(ConflictAction.DISCARD)
        ConflictKind.NOTICE -> listOfNotNull(noticeAction, ConflictAction.DISMISS)
    }

/** The rows of [snapshot] that Restore brings back: the root and what belongs to it, for a series only its tasks. */
internal fun restorable(snapshot: RowSnapshot): Map<RowKey, WireValues> {
    val root = snapshot.root
    val rows = LinkedHashMap<RowKey, WireValues>()
    if (root.entity != SyncEntity.TASK_SERIES) snapshot.rows[root]?.let { rows[root] = it }
    val parents = HashSet(listOf(root))
    snapshot.rows.entries.sortedBy { it.key.entity.ordinal }.forEach { (key, values) ->
        val parent = parentColumn(key.entity)?.let(values::text) ?: return@forEach
        if (key.entity != SyncEntity.SERIES_ITEM && RowKey(checkNotNull(parentEntity(key.entity)), parent) in parents) {
            rows[key] = values
            parents += key
        }
    }
    return rows
}

/** The entries as their pages show them, read in one transaction with the current rows. */
internal class ConflictReading(private val database: DayflowDatabase, private val conflicts: ConflictStore, private val rows: PlannerRows) {
    private val dao = database.conflictDao()

    fun observe(): Flow<List<ConflictDetails>> =
        database.invalidationTracker.createFlow("sync_conflicts", *SyncEntity.entries.map { it.table }.toTypedArray())
            .map {
                database.useReaderConnection { connection ->
                    connection.deferredTransaction { dao.findEntryIds().mapNotNull { conflicts.find(it) }.map { detailsOf(it) } }
                }
            }
            .distinctUntilChanged()

    suspend fun detailsOf(entry: ConflictEntry): ConflictDetails {
        val change = IntendedChange.from(entry.intent)
        val current = rows.values(entry.key)
        val missing = isMissing(entry, change)
        return ConflictDetails(
            id = entry.id,
            kind = entry.kind,
            code = entry.code,
            createdAt = entry.createdAt,
            item = entry.key.entity.item,
            itemId = entry.key.id,
            itemName = nameOf(entry.key.entity, current) ?: nameOf(entry.key.entity, entry.snapshot?.rows?.get(entry.key))
                ?: change?.ops?.firstOrNull { it.key == entry.key }?.let { nameOf(it.key.entity, it.values ?: it.base) }
                ?: declaredDraft(change?.declared)?.title ?: change?.declared?.text("title"),
            unit = entry.unit,
            mine = mine(entry, change, current),
            other = other(entry, change),
            rule = entry.code.takeIf { entry.kind == ConflictKind.INVARIANT },
            change = change?.declared?.let { ConflictChange(it.text("type"), it.scope, it.date("occurrenceDate"), declaredDraft(it)) },
            count = entry.intent?.number("count")?.toInt(),
            isRowMissing = missing,
            actions = when {
                missing && entry.kind == ConflictKind.NOTICE -> listOf(ConflictAction.DISMISS)
                missing || change?.isReduced == true && entry.kind != ConflictKind.NOTICE -> listOf(ConflictAction.DISCARD)
                else -> entry.kindActions
            },
            version = entry.version,
            isShortened = entry.isShortened,
        )
    }

    /** Whether the row that the entry's actions need is gone. */
    private suspend fun isMissing(entry: ConflictEntry, change: IntendedChange?): Boolean = when (entry.kind) {
        ConflictKind.FIELD, ConflictKind.COPY, ConflictKind.ENDED -> !rows.exists(entry.key)
        ConflictKind.DELETED -> entry.snapshot == null || !canRestore(entry.snapshot)
        ConflictKind.SERIES, ConflictKind.INVARIANT -> change == null || !hasTarget(change)
        ConflictKind.INVALID -> false
        ConflictKind.NOTICE -> when (entry.noticeAction) {
            null, ConflictAction.RECREATE -> false
            ConflictAction.DELETE_DUPLICATE -> !rows.exists(RowKey(SyncEntity.TASK, entry.local?.text.orEmpty()))
            else -> !rows.exists(entry.key)
        }
    }

    private suspend fun canRestore(snapshot: RowSnapshot): Boolean {
        val restored = restorable(snapshot)
        val parent = restored[snapshot.root]?.let { values -> parentColumn(snapshot.root.entity)?.let(values::text) }
        // A task's series is not needed: it comes back as a one-off task.
        return restored.isNotEmpty() && (snapshot.root.entity == SyncEntity.TASK || parent == null ||
            rows.exists(RowKey(checkNotNull(parentEntity(snapshot.root.entity)), parent)))
    }

    private suspend fun hasTarget(change: IntendedChange): Boolean {
        val intent = change.declared
        suspend fun exists(entity: SyncEntity, column: String) = rows.exists(RowKey(entity, intent?.text(column).orEmpty()))
        return when (intent?.text("type")) {
            "task_create", "series_create", "subtask_convert" -> true
            "list_delete", "items_import" -> exists(SyncEntity.LIST, "listId")
            "goal_delete" -> exists(SyncEntity.GOAL, "goalId")
            "category_delete" -> exists(SyncEntity.CATEGORY, "categoryId")
            "item_schedule" -> exists(SyncEntity.LIST_ITEM, "itemId")
            "items_untick" -> exists(SyncEntity.TASK_ITEM, "itemId")
            "occurrence_generate" -> exists(SyncEntity.TASK_SERIES, "seriesId")
            "reorder" -> when {
                intent.text("categoryId") != null -> exists(SyncEntity.CATEGORY, "categoryId")
                intent.text("taskId") != null -> exists(SyncEntity.TASK, "taskId")
                else -> exists(SyncEntity.LIST_ITEM, "itemId")
            }
            "task_save", "content_switch", "series_enable", "series_split", "series_stop", "series_delete_following", "task_delete", "complete", "reopen" ->
                exists(SyncEntity.TASK, "taskId")
            else -> change.ops.isNotEmpty() && change.ops.none { it.kind != CREATE && it.kind != DELETE && !rows.exists(it.key) }
        }
    }

    // The versions

    private suspend fun mine(entry: ConflictEntry, change: IntendedChange?, current: WireValues?): List<ConflictRow> = when (entry.kind) {
        ConflictKind.FIELD, ConflictKind.NOTICE -> unitRow(entry, entry.local) ?: snapshotRows(entry)
        ConflictKind.DELETED -> snapshotRows(entry)
        ConflictKind.COPY, ConflictKind.ENDED -> listOfNotNull(current?.let { row(entry.key, it, RowChange.NONE) })
        ConflictKind.SERIES, ConflictKind.INVALID, ConflictKind.INVARIANT -> change?.ops.orEmpty().map { op ->
            when (op.kind) {
                CREATE -> row(op.key, op.values ?: JsonObject(emptyMap()), RowChange.CREATED)
                DELETE -> row(op.key, op.base ?: JsonObject(emptyMap()), RowChange.DELETED)
                else -> units(op.key, op.units.mapValues { it.value.to }, RowChange.UPDATED)
            }
        }
    }

    /** For a change, what its rows hold now where it changed them. For a task after the end of its repeat, that repeat with its last day. */
    private suspend fun other(entry: ConflictEntry, change: IntendedChange?): List<ConflictRow> = when (entry.kind) {
        ConflictKind.FIELD, ConflictKind.NOTICE -> unitRow(entry, entry.server).orEmpty()
        ConflictKind.SERIES, ConflictKind.INVARIANT -> change?.ops.orEmpty().mapNotNull { op ->
            val now = rows.values(op.key) ?: return@mapNotNull null
            if (op.kind == CREATE || op.kind == DELETE) row(op.key, now, RowChange.NONE)
            else units(op.key, op.units.mapNotNull { (name, _) -> MergeUnits.find(op.key.entity, name)?.let { name to it.valueIn(now) } }.toMap(), RowChange.NONE)
        }
        ConflictKind.ENDED -> {
            val series = rows.values(entry.key)?.text("series_id")?.let { RowKey(SyncEntity.TASK_SERIES, it) }
            val now = series?.let { rows.values(it) }?.takeIf { it.isSet("until_date") }
            listOfNotNull(now?.let { row(series, it, RowChange.NONE) })
        }
        else -> emptyList()
    }

    private suspend fun unitRow(entry: ConflictEntry, value: JsonElement?): List<ConflictRow>? {
        val unit = entry.unit ?: return null
        return listOf(units(entry.key, mapOf(unit to (value ?: return emptyList())), RowChange.NONE))
    }

    private suspend fun snapshotRows(entry: ConflictEntry): List<ConflictRow> {
        val snapshot = entry.snapshot ?: return emptyList()
        val shown = if (entry.kind == ConflictKind.DELETED) restorable(snapshot) else snapshot.rows
        return shown.map { (key, values) -> row(key, values, RowChange.NONE) }
    }

    private suspend fun units(key: RowKey, units: Map<String, JsonElement>, change: RowChange): ConflictRow {
        val columns = LinkedHashMap<String, JsonElement>()
        units.forEach { (name, value) ->
            val unit = MergeUnits.find(key.entity, name)
            columns += if (unit != null && (unit.columns.size == 1 || (value as? JsonObject)?.keys == unit.columns.toSet())) unit.columnsOf(value)
            else JsonObject(mapOf(name to value))
        }
        return ConflictRow(key.entity.item, key.id, nameOf(key.entity, rows.values(key)), change, shown(key.entity, JsonObject(columns)))
    }

    private suspend fun row(key: RowKey, values: WireValues, change: RowChange) =
        ConflictRow(key.entity.item, key.id, nameOf(key.entity, values), change, shown(key.entity, values))

    private suspend fun shown(entity: SyncEntity, values: WireValues): List<ConflictValue> =
        values.filterKeys { it !in HIDDEN }.map { (column, value) -> ConflictValue(column, shown(entity, column, value)) }

    private suspend fun shown(entity: SyncEntity, column: String, value: JsonElement): ShownValue {
        if (value is JsonNull) return ShownValue.None
        val text = try {
            WireColumnCodec.toStored(entity, column, value) ?: return ShownValue.None
        } catch (e: IllegalArgumentException) {
            return ShownValue.Unreadable
        }
        REFERENCES[column]?.let { target ->
            return ShownValue.Reference(target.item, text, nameOf(target, rows.values(RowKey(target, text))))
        }
        return when (column) {
            in DAYS -> LocalDate.Formats.ISO.parseOrNull(text)?.let(ShownValue::Day)
            in TIMES -> LocalTime.Formats.ISO.parseOrNull(text)?.let(ShownValue::Time)
            "reminder_at" -> LocalDateTime.Formats.ISO.parseOrNull(text)?.let(ShownValue::DayTime)
            in MOMENTS -> text.toLongOrNull()?.let { ShownValue.Moment(Instant.fromEpochMilliseconds(it)) }
            in NUMBERS -> text.toLongOrNull()?.let(ShownValue::Number)
            "checked_by_completion" -> ShownValue.Flag(text == "1")
            "sort_key" -> ShownValue.Unreadable
            else -> ShownValue.Text(text)
        } ?: ShownValue.Unreadable
    }

    private companion object {
        /** What only the app needs. */
        val HIDDEN = setOf("created_at", "generated_through", "chain_id", "source_list_id", "source_item_id")
        val DAYS = setOf("week_start", "due_date", "occurrence_date", "anchor_date", "start_date", "until_date", "target_date")
        val TIMES = setOf("planned_time", "reminder_time")
        val MOMENTS = setOf("completed_at", "reopened_at", "checked_at")
        val NUMBERS = setOf("target_hundredths", "current_hundredths", "end_count", "due_offset_days", "reminder_offset_days")
        val REFERENCES = mapOf(
            "category_id" to SyncEntity.CATEGORY,
            "goal_id" to SyncEntity.GOAL,
            "series_id" to SyncEntity.TASK_SERIES,
            "task_id" to SyncEntity.TASK,
            "list_id" to SyncEntity.LIST,
            "linked_task_id" to SyncEntity.TASK,
        )
    }
}
