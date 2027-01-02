package app.dayflow.sync.rules

import app.dayflow.data.SyncSchema
import app.dayflow.sync.RowKey
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.WireValues
import app.dayflow.sync.push.UnitChange
import app.dayflow.sync.wire.completed
import app.dayflow.task.shiftedReminder
import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * Columns that are captured, sent and compared as one value (P-95). A unit of one column has that column's name and its bare
 * value on the wire; a larger one is an object with every column.
 */
internal class MergeUnit(val name: String, val columns: List<String>) {
    /** This unit of [row] as it is on the wire. A row without one of the columns is refused: a missing value is not null. */
    fun valueIn(row: WireValues): JsonElement {
        val values = columns.associateWith { requireNotNull(row[it]) { "Column $it of unit $name is missing" } }
        return if (columns.size == 1) values.values.single() else JsonObject(values)
    }

    /** The columns of a wire [value], the reverse of [valueIn]. */
    fun columnsOf(value: JsonElement): WireValues {
        if (columns.size == 1) return JsonObject(mapOf(name to value))
        require(value is JsonObject && value.keys == columns.toSet()) { "Unit $name does not have exactly its columns" }
        return value
    }
}

/** The merge units of all eight entities: the columns are [SyncSchema]'s, so what is captured and what is merged agree. */
internal object MergeUnits {
    /** The wire name of each unit with several columns, by its entity and first column. */
    private val NAMES = mapOf(
        "task.week_start" to "schedule",
        "task.series_id" to "series_link",
        "task.content_mode" to "content",
        "task.completed_at" to "completion",
        "task_series.repeat_rule" to "recurrence",
        "task_series.reminder_offset_days" to "reminder_template",
        "task_series.content_mode" to "series_content",
        "task_checklist_item.checked_at" to "checked",
        "task_checklist_item.source_list_id" to "provenance",
        "series_checklist_item.source_list_id" to "provenance",
        "list_item.linked_task_id" to "link",
        "goal.kind" to "measure",
        "goal.start_date" to "dates",
    )

    private val byEntity: Map<SyncEntity, List<MergeUnit>> = SyncEntity.entries.associateWith { entity ->
        SyncSchema.tables.single { it.entity == entity.wire }.units.map { unit ->
            val first = unit.columns.first()
            MergeUnit(if (unit.columns.size == 1) first else NAMES.getValue("${entity.wire}.$first"), unit.columns)
        }
    }

    fun of(entity: SyncEntity): List<MergeUnit> = byEntity.getValue(entity)

    fun find(entity: SyncEntity, name: String): MergeUnit? = of(entity).firstOrNull { it.name == name }

    /** The unit that holds [column], or null for a create-only or unknown column. */
    fun holding(entity: SyncEntity, column: String): MergeUnit? = of(entity).firstOrNull { column in it.columns }

    /** What a created or deleted row touches: every unit. */
    fun allOf(key: RowKey): Set<TouchedUnit> = of(key.entity).mapTo(LinkedHashSet()) { TouchedUnit(key, it.name) }
}

internal enum class UnitOutcome { APPLIED, NOOP, CONFLICT }

/** [value] is the whole unit after the merge, in wire form: the change's value if it applied, otherwise the stored one. */
internal class MergedUnit(val outcome: UnitOutcome, val value: JsonElement)

/** Units whose set instants mean the same thing whenever they were set (M18, M19), with the columns that hold instants. */
private val INSTANT_UNITS = mapOf(
    (SyncEntity.TASK to "completion") to setOf("completed_at", "reopened_at"),
    (SyncEntity.TASK_ITEM to "checked") to setOf("checked_at"),
)

/**
 * The server's three-way merge of one unit against the [stored] row: a stored `from` takes the change, a stored `to` is
 * the same change made elsewhere, and anything else is a conflict that keeps the stored unit whole. No time decides, with
 * one direction built in: `generated_through` only advances, and never conflicts (M31).
 */
internal fun mergeUnit(entity: SyncEntity, unit: String, stored: WireValues, change: UnitChange): MergedUnit {
    val spec = requireNotNull(MergeUnits.find(entity, unit)) { "${entity.wire} has no unit $unit" }
    val current = spec.valueIn(stored)
    if (entity == SyncEntity.TASK_SERIES && unit == "generated_through") {
        val reached = current.text
        val next = change.to.text
        if (reached != null && next != null) {
            // ISO dates compare as text.
            return if (next > reached) MergedUnit(UnitOutcome.APPLIED, change.to) else MergedUnit(UnitOutcome.NOOP, current)
        }
    }
    return when {
        current == change.from -> MergedUnit(UnitOutcome.APPLIED, change.to)
        current == change.to || sameIntent(entity, spec, current, change.to) -> MergedUnit(UnitOutcome.NOOP, current)
        else -> MergedUnit(UnitOutcome.CONFLICT, current)
    }
}

/** Both sides set the same instant columns, at least one, and agree on the rest. */
private fun sameIntent(entity: SyncEntity, unit: MergeUnit, stored: JsonElement, to: JsonElement): Boolean {
    val instants = INSTANT_UNITS[entity to unit.name] ?: return false
    val left = unit.columnsOf(stored)
    val right = unit.columnsOf(to)
    return unit.columns.all { if (it in instants) left.isSet(it) == right.isSet(it) else left[it] == right[it] } &&
        instants.any(left::isSet)
}

/**
 * The merge of a reminder shift that travels inside a `schedule` change, after that unit gave [schedule]. Null when the
 * shift is not applied on its own, because its unit conflicted.
 */
internal fun mergeDependent(schedule: UnitOutcome, stored: JsonElement, shift: UnitChange): UnitOutcome? = when {
    schedule == UnitOutcome.CONFLICT -> null
    stored == shift.from -> UnitOutcome.APPLIED
    stored == shift.to -> UnitOutcome.NOOP
    else -> UnitOutcome.CONFLICT
}

/**
 * Whether a [reminder] change is only the move of the planned day in [schedule], made in the same transaction: both days
 * and both reminders are set, and the reminder moved by as many days at the same time of day.
 */
internal fun isDerivedShift(schedule: UnitChange, reminder: UnitChange): Boolean {
    val oldDue = (schedule.from as? JsonObject)?.date("due_date") ?: return false
    val newDue = (schedule.to as? JsonObject)?.date("due_date") ?: return false
    val old = reminder.from.text?.let(LocalDateTime.Formats.ISO::parseOrNull) ?: return false
    val new = reminder.to.text?.let(LocalDateTime.Formats.ISO::parseOrNull) ?: return false
    return shiftedReminder(old, oldDue, newDue) == new
}

/**
 * The units in which [values] differs from [base], as updates from one to the other: what a create with a `base` means for
 * a row that exists (M7). Create-only columns are not compared. Both must be complete images, except for columns that did
 * not exist yet when they were written, which read as their defaults.
 */
internal fun changedUnits(entity: SyncEntity, base: WireValues, values: WireValues): Map<String, UnitChange> = buildMap {
    val from = base.completed(entity)
    val to = values.completed(entity)
    MergeUnits.of(entity).forEach { unit ->
        val change = UnitChange(unit.valueIn(from), unit.valueIn(to))
        if (change.from != change.to) put(unit.name, change)
    }
}

/** Whether a delete without a revision still means the [stored] row: every captured column equals the delete's [base]. */
internal fun sameCaptured(entity: SyncEntity, stored: WireValues, base: WireValues): Boolean =
    changedUnits(entity, base, stored).isEmpty()
