package app.dayflow.sync.wire

import app.dayflow.goals.GoalKind
import app.dayflow.goals.GoalStatus
import app.dayflow.lists.ListKind
import app.dayflow.sync.SyncEntity
import app.dayflow.task.RepeatRule
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskPriority
import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

/** A value of [entity]'s [column] that the other side cannot hold, or a column that is not synchronized. Never names the value. */
internal class UnconvertibleValueException(val entity: SyncEntity, val column: String) :
    IllegalArgumentException("${entity.wire}.$column cannot be converted")

/**
 * The [ColumnCodec] of protocol 2. [COLUMNS] lists every captured and create-only column of `SyncSchema`; a test compares
 * the two. An icon or a color is plain text, because the app stores and shows keys it does not know: the
 * server keeps an unknown color of an uploaded backup, and refusing it here would stop every later pull. The vocabularies whose
 * unknown values the app cannot read are checked.
 */
internal object WireColumnCodec : ColumnCodec {
    override fun toWire(entity: SyncEntity, column: String, stored: String?): JsonElement {
        val spec = column(entity, column)
        val wire = if (stored == null) JsonNull.takeIf { spec.nullable } else spec.format.toWire(stored)
        return wire ?: throw UnconvertibleValueException(entity, column)
    }

    override fun toStored(entity: SyncEntity, column: String, wire: JsonElement): String? {
        val spec = column(entity, column)
        if (wire is JsonNull && spec.nullable) return null
        val stored = if (wire is JsonPrimitive && wire !is JsonNull) spec.format.toStored(wire) else null
        return stored ?: throw UnconvertibleValueException(entity, column)
    }

    private fun column(entity: SyncEntity, column: String): Column =
        COLUMNS[entity]?.get(column) ?: throw UnconvertibleValueException(entity, column)
}

/** Both directions return null for a value that has no counterpart. */
private class Format(val toWire: (String) -> JsonPrimitive?, val toStored: (JsonPrimitive) -> String?)

private class Column(val format: Format, val nullable: Boolean)

private fun required(format: Format) = Column(format, nullable = false)
private fun optional(format: Format) = Column(format, nullable = true)

/** The same text on both sides, if it is [valid]. */
private fun text(valid: (String) -> Boolean) = Format(
    toWire = { stored -> if (valid(stored)) JsonPrimitive(stored) else null },
    toStored = { wire -> wire.content.takeIf { wire.isString && valid(it) } },
)

/** A JSON number in [range], stored as its decimal text. */
private fun integer(range: LongRange) = Format(
    toWire = { stored -> decimal(stored)?.takeIf { it in range }?.let { JsonPrimitive(it) } },
    toStored = { wire -> wire.content.takeIf { !wire.isString && decimal(it) in range } },
)

/** Only the text SQLite writes for an integer: no sign for zero, no leading zeros, no fraction. */
private fun decimal(text: String): Long? = text.toLongOrNull()?.takeIf { it.toString() == text }

private val DATE_TEXT = Regex("(?!0000)[0-9]{4}-[0-9]{2}-[0-9]{2}")
private val TIME_TEXT = Regex("([01][0-9]|2[0-3]):[0-5][0-9]")
private val INSTANT_TEXT = Regex("(?!0000)[0-9]{4}-[0-9]{2}-[0-9]{2}T([01][0-9]|2[0-3]):[0-5][0-9]:[0-5][0-9]\\.[0-9]{3}Z")

private fun isDate(text: String) = DATE_TEXT.matches(text) && LocalDate.Formats.ISO.parseOrNull(text) != null
private fun isTime(text: String) = TIME_TEXT.matches(text)

private val TEXT = text { true }
private val DATE = text(::isDate)
private val TIME = text(::isTime)

/** A reminder's local date and time, without a zone. */
private val WALL_CLOCK = text { it.length == 16 && it[10] == 'T' && isDate(it.take(10)) && isTime(it.drop(11)) }

/** The columns Room reads as Int. */
private val INT = integer(Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong())

/** Hundredths, within the integers a JSON number holds exactly. */
private val AMOUNT = integer(-MAX_SAFE_INTEGER..MAX_SAFE_INTEGER)
private const val MAX_SAFE_INTEGER = 9_007_199_254_740_991L

private val BOOLEAN = Format(
    toWire = { stored -> when (stored) { "0" -> JsonPrimitive(false); "1" -> JsonPrimitive(true); else -> null } },
    toStored = { wire -> if (wire.isString) null else when (wire.content) { "false" -> "0"; "true" -> "1"; else -> null } },
)

/** Epoch milliseconds here, UTC text with exactly three decimals there. */
private val INSTANT = Format(
    toWire = { stored ->
        decimal(stored)?.let { millis ->
            val second = Instant.fromEpochSeconds(millis.floorDiv(1000L)).toString().removeSuffix("Z")
            "$second.${millis.mod(1000L).toString().padStart(3, '0')}Z".takeIf(INSTANT_TEXT::matches)?.let { JsonPrimitive(it) }
        }
    },
    toStored = { wire ->
        wire.content.takeIf { wire.isString && INSTANT_TEXT.matches(it) }?.let(Instant::parseOrNull)?.toEpochMilliseconds()?.toString()
    },
)

private val PRIORITY = text { TaskPriority.fromId(it) != null }
private val CONTENT_MODE = text { TaskContentMode.fromId(it) != null }
private val REPEAT_RULE = text { RepeatRule.fromId(it) != null }
private val GOAL_KIND = text { GoalKind.fromId(it) != null }
private val GOAL_STATUS = text { GoalStatus.fromId(it) != null }

/** The former `shopping` kind, which a restored backup can still hold, reads as a checklist here and is sent as one. */
private val LIST_KIND = Format(
    toWire = { stored -> ListKind.fromId(stored)?.let { JsonPrimitive(it.id) } },
    toStored = { wire -> wire.content.takeIf { wire.isString && ListKind.fromId(it)?.id == it } },
)

private val COLUMNS: Map<SyncEntity, Map<String, Column>> = mapOf(
    SyncEntity.CATEGORY to mapOf(
        "name" to required(TEXT),
        "icon" to required(TEXT),
        "color" to required(TEXT),
        "sort_key" to required(TEXT),
        "created_at" to required(INSTANT),
    ),
    SyncEntity.GOAL to mapOf(
        "name" to required(TEXT),
        "kind" to required(GOAL_KIND),
        "target_hundredths" to required(AMOUNT),
        "current_hundredths" to required(AMOUNT),
        "unit" to optional(TEXT),
        "status" to required(GOAL_STATUS),
        "description" to optional(TEXT),
        "plan" to optional(TEXT),
        "start_date" to optional(DATE),
        "target_date" to optional(DATE),
        "created_at" to required(INSTANT),
    ),
    SyncEntity.LIST to mapOf(
        "name" to required(TEXT),
        "kind" to required(LIST_KIND),
        "created_at" to required(INSTANT),
    ),
    SyncEntity.TASK_SERIES to mapOf(
        "title" to required(TEXT),
        "category_id" to required(TEXT),
        "priority" to required(PRIORITY),
        "content_mode" to required(CONTENT_MODE),
        "notes" to optional(TEXT),
        "repeat_rule" to required(REPEAT_RULE),
        "weekdays" to optional(TEXT),
        "anchor_date" to required(DATE),
        "start_date" to required(DATE),
        "until_date" to optional(DATE),
        "end_count" to optional(INT),
        "due_offset_days" to optional(INT),
        "planned_time" to optional(TIME),
        "reminder_offset_days" to optional(INT),
        "reminder_time" to optional(TIME),
        "generated_through" to required(DATE),
        "chain_id" to required(TEXT),
        "created_at" to required(INSTANT),
    ),
    SyncEntity.SERIES_ITEM to mapOf(
        "series_id" to required(TEXT),
        "title" to required(TEXT),
        "sort_key" to required(TEXT),
        "source_list_id" to optional(TEXT),
        "source_item_id" to optional(TEXT),
        "created_at" to required(INSTANT),
    ),
    SyncEntity.TASK to mapOf(
        "title" to required(TEXT),
        "category_id" to required(TEXT),
        "priority" to required(PRIORITY),
        "content_mode" to required(CONTENT_MODE),
        "notes" to optional(TEXT),
        "week_start" to optional(DATE),
        "due_date" to optional(DATE),
        "planned_time" to optional(TIME),
        "series_id" to optional(TEXT),
        "occurrence_date" to optional(DATE),
        "completed_at" to optional(INSTANT),
        "reopened_at" to optional(INSTANT),
        "reminder_at" to optional(WALL_CLOCK),
        "goal_id" to optional(TEXT),
        "created_at" to required(INSTANT),
    ),
    SyncEntity.TASK_ITEM to mapOf(
        "task_id" to required(TEXT),
        "title" to required(TEXT),
        "sort_key" to required(TEXT),
        "checked_at" to optional(INSTANT),
        "checked_by_completion" to required(BOOLEAN),
        "source_list_id" to optional(TEXT),
        "source_item_id" to optional(TEXT),
        "created_at" to required(INSTANT),
    ),
    SyncEntity.LIST_ITEM to mapOf(
        "list_id" to required(TEXT),
        "title" to required(TEXT),
        "sort_key" to required(TEXT),
        "linked_task_id" to optional(TEXT),
        "checked_at" to optional(INSTANT),
        "created_at" to required(INSTANT),
    ),
)
