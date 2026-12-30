package app.dayflow.sync.rules

import app.dayflow.sync.RowKey
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.WireValues
import app.dayflow.sync.wire.Adjustment
import app.dayflow.task.CATEGORY_NAME_MAX_CODE_POINTS
import app.dayflow.task.Keyed
import app.dayflow.task.SortKeyOrder
import app.dayflow.task.categoryNameKey
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** [state] without the dangling references, and one adjustment per rewritten value, as the server answers them. */
internal class ResolvedReferences(val state: PlannerState, val adjustments: List<Adjustment>)

/**
 * The rewrites the server makes instead of refusing (M15, M16): a task or series whose category is gone moves to the end
 * of its replacement chain, and a link to a goal that is gone is cleared. The staged apply and the outbox replay make the
 * same ones, so no dangling reference is stored. A category whose replacements form a circle stays, for the
 * [InvariantCatalog] to report.
 */
internal fun resolveReferences(merged: PlannerState): ResolvedReferences {
    val adjustments = mutableListOf<Adjustment>()
    val rows = merged.rows.mapValues { (key, row) ->
        var values = row
        fun rewrite(code: String, column: String, value: JsonElement) {
            values = JsonObject(values + (column to value))
            adjustments += Adjustment(key, code, column, value)
        }
        if (key.entity == SyncEntity.TASK || key.entity == SyncEntity.TASK_SERIES) {
            val category = row.text("category_id")
            if (category != null && RowKey(SyncEntity.CATEGORY, category) !in merged.rows) {
                merged.replacementOf(category)?.let { rewrite("category_replaced", "category_id", JsonPrimitive(it)) }
            }
        }
        val goal = if (key.entity == SyncEntity.TASK) row.text("goal_id") else null
        if (goal != null && RowKey(SyncEntity.GOAL, goal) !in merged.rows) rewrite("goal_deleted", "goal_id", JsonNull)
        values
    }
    return ResolvedReferences(PlannerState(rows, merged.tombstones), adjustments)
}

/**
 * The category that stands for [id]: itself while it exists, else the end of its replacement chain, else the account's
 * first category (C4). Null when the replacements form a circle or no category is left.
 */
internal fun PlannerState.replacementOf(id: String): String? {
    val seen = mutableSetOf<String>()
    var target: String? = id
    while (target != null) {
        val key = RowKey(SyncEntity.CATEGORY, target)
        if (key in rows) return target
        if (!seen.add(target)) return null
        target = tombstones[key]?.replacedBy
    }
    return rows.filterKeys { it.entity == SyncEntity.CATEGORY }
        .map { (key, row) -> Keyed(key.id, row.text("sort_key")) }
        .minWithOrNull(SortKeyOrder)?.id
}

/**
 * [name], or if one of [takenKeys] (`categoryNameKey` of the other categories) is its key, the next free "Name (n)" from
 * (2) on, with the stem shortened to fit (M8, M29).
 */
internal fun freeCategoryName(name: String, takenKeys: Set<String>): String {
    if (categoryNameKey(name) !in takenKeys) return name
    // A shortened stem can give the original name again, so there may be one more candidate than taken keys.
    return (2..takenKeys.size + 2).firstNotNullOf { n ->
        val suffix = " ($n)"
        (name.takeCodePoints(CATEGORY_NAME_MAX_CODE_POINTS - suffix.length).trimEnd() + suffix)
            .takeIf { categoryNameKey(it) !in takenKeys }
    }
}

/** At most [count] code points, never half of a surrogate pair. */
private fun String.takeCodePoints(count: Int): String {
    var end = 0
    repeat(count) {
        if (end >= length) return this
        end += if (this[end].isHighSurrogate() && getOrNull(end + 1)?.isLowSurrogate() == true) 2 else 1
    }
    return take(end)
}
