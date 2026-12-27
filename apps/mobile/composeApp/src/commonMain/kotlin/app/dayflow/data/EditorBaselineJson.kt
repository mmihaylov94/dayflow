package app.dayflow.data

import app.dayflow.goals.GoalId
import app.dayflow.task.BaselineItem
import app.dayflow.task.CategoryId
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.EditUnit
import app.dayflow.task.Keep
import app.dayflow.task.RepeatEnd
import app.dayflow.task.RepeatEndKind
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.Resolution
import app.dayflow.task.TaskBaseline
import app.dayflow.task.TaskBaselineFields
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskPriority
import app.dayflow.task.UnitRef
import app.dayflow.task.WeekStart
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * The `editor_draft_baseline` row of this draft, or null without a baseline. The fields are keyed by the `tasks` column
 * names; the repeat, which is not a task column, uses the `editor_draft` names. `items` is the JSON `null` while the
 * subtasks have not loaded. [EditorDraft.movedItems] and [EditorDraft.repeatAnswer] are extra keys, written only when
 * the draft has them; a row written before they existed reads as having none.
 */
internal fun EditorDraft.toBaselineEntity(): EditorDraftBaselineEntity? {
    val target = targetTaskId ?: return null
    val baseline = baseline ?: return null
    val fields = baseline.fields
    val end = fields.repeatEnd
    val values = buildJsonObject {
        put("title", fields.title)
        put(BASELINE_CATEGORY, fields.categoryId?.value)
        put("priority", fields.priority.id)
        put("goal_id", fields.goalId?.value)
        put("week_start", fields.weekStart.toStorage())
        put("due_date", fields.dueDate?.toStorage())
        put("planned_time", fields.plannedTime?.toStorage())
        put("reminder_at", fields.reminderAt?.toReminderStorage())
        put("content_mode", fields.contentMode.id)
        put("notes", fields.notes)
        put("repeat_rule", fields.repeat?.rule?.id)
        put("weekdays", fields.repeat?.weekdays.orEmpty().toWeekdaysStorage())
        put("repeat_end", (if (end is RepeatEnd.OnDate) RepeatEndKind.UNTIL else if (end is RepeatEnd.AfterCount) RepeatEndKind.COUNT else RepeatEndKind.NEVER).id)
        put("repeat_until", (end as? RepeatEnd.OnDate)?.date?.toStorage())
        put("repeat_count", (end as? RepeatEnd.AfterCount)?.count)
        if (movedItems.isNotEmpty()) put(MOVED_ITEMS, buildJsonArray { movedItems.forEach { add(it.value) } })
        repeatAnswer?.let { answer ->
            putJsonObject(REPEAT_ANSWER) {
                put("mine", answer.mineSeen)
                put("stored", answer.storedSeen)
                put("keep", if (answer.keep == Keep.MINE) KEEP_MINE else KEEP_STORED)
            }
        }
    }
    val items = baseline.items?.let { items ->
        buildJsonArray {
            items.forEach { item ->
                addJsonObject {
                    put("id", item.id.value)
                    put("title", item.title)
                }
            }
        }
    } ?: JsonNull
    return EditorDraftBaselineEntity(targetTaskId = target.value, fieldValues = values.toString(), items = items.toString())
}

/** This draft with the baseline [row] holds, or without one when it belongs to another task or cannot be read. */
internal fun EditorDraft.withBaseline(row: EditorDraftBaselineEntity?): EditorDraft {
    if (row == null || row.targetTaskId != targetTaskId?.value) return this
    return try {
        val values = Json.parseToJsonElement(row.fieldValues).jsonObject
        copy(baseline = row.toBaseline(), movedItems = values.movedItems(), repeatAnswer = values.repeatAnswer())
    } catch (e: IllegalArgumentException) {
        this // malformed JSON (SerializationException), a wrong JSON type, a malformed date or an inconsistent repeat
    } catch (e: IllegalStateException) {
        this // malformed weekdays or an unknown id
    }
}

private const val MOVED_ITEMS = "moved_items"
private const val REPEAT_ANSWER = "repeat_answer"
private const val KEEP_MINE = "mine"
private const val KEEP_STORED = "stored"

private fun JsonObject.movedItems(): List<ChecklistItemId> =
    this[MOVED_ITEMS]?.jsonArray.orEmpty().map { ChecklistItemId(it.jsonPrimitive.content) }

private fun JsonObject.repeatAnswer(): Resolution? {
    val answer = this[REPEAT_ANSWER]?.jsonObject ?: return null
    fun text(key: String): String? = answer[key]?.jsonPrimitive?.contentOrNull
    val keep = when (val side = text("keep")) {
        KEEP_MINE -> Keep.MINE
        KEEP_STORED -> Keep.STORED
        else -> error("Unknown side $side")
    }
    return Resolution(UnitRef(EditUnit.REPEAT), text("mine"), text("stored"), keep)
}

private fun EditorDraftBaselineEntity.toBaseline(): TaskBaseline {
    val values = Json.parseToJsonElement(fieldValues).jsonObject
    fun text(key: String): String? = values[key]?.jsonPrimitive?.contentOrNull
    fun required(key: String): String = checkNotNull(text(key)) { "The baseline has no $key" }
    val rule = text("repeat_rule")?.let { checkNotNull(RepeatRule.fromId(it)) { "Unknown repeat $it" } }
    return TaskBaseline(
        TaskBaselineFields(
            title = required("title"),
            categoryId = text(BASELINE_CATEGORY)?.let(::CategoryId),
            priority = checkNotNull(TaskPriority.fromId(required("priority"))) { "Unknown priority" },
            goalId = text("goal_id")?.let(::GoalId),
            weekStart = text("week_start")?.let { WeekStart.containing(LocalDate.parse(it)) },
            dueDate = text("due_date")?.let(LocalDate::parse),
            plannedTime = text("planned_time")?.let(LocalTime::parse),
            reminderAt = text("reminder_at")?.let(::reminderFromStorage),
            contentMode = checkNotNull(TaskContentMode.fromId(required("content_mode"))) { "Unknown content mode" },
            notes = text("notes"),
            repeat = rule?.let { RepeatSchedule(it, weekdaysFromStorage(text("weekdays"), "Editor baseline")) },
            repeatEnd = when (RepeatEndKind.fromId(required("repeat_end"))) {
                RepeatEndKind.NEVER -> RepeatEnd.Never
                RepeatEndKind.UNTIL -> RepeatEnd.OnDate(LocalDate.parse(required("repeat_until")))
                RepeatEndKind.COUNT -> RepeatEnd.AfterCount(required("repeat_count").toInt())
                null -> error("Unknown repeat end")
            },
        ),
        items = Json.parseToJsonElement(items).takeUnless { it is JsonNull }?.jsonArray?.map {
            val item: JsonObject = it.jsonObject
            BaselineItem(
                ChecklistItemId(checkNotNull(item["id"]?.jsonPrimitive?.contentOrNull) { "An item has no id" }),
                checkNotNull(item["title"]?.jsonPrimitive?.contentOrNull) { "An item has no title" },
            )
        },
    )
}
