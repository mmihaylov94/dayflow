package app.dayflow.sync

import kotlinx.serialization.json.JsonObject

/**
 * The synchronized row types in the server's order, which puts parents before the rows that refer to them. [wire] is the
 * name in requests, `sync_outbox` and the other sync tables; [table] is the local table.
 */
internal enum class SyncEntity(val wire: String, val table: String) {
    CATEGORY("category", "categories"),
    GOAL("goal", "goals"),
    LIST("list", "lists"),
    TASK_SERIES("task_series", "task_series"),
    SERIES_ITEM("series_checklist_item", "series_checklist_items"),
    TASK("task", "tasks"),
    TASK_ITEM("task_checklist_item", "task_checklist_items"),
    LIST_ITEM("list_item", "list_items"),
}

internal data class RowKey(val entity: SyncEntity, val id: String)

/** Column values under their wire names and in wire formats. */
internal typealias WireValues = JsonObject

/** `deleted`: the row is gone for good. `replaced`: another row took its place, and the ID may be used again. */
internal enum class TombstoneReason { DELETED, REPLACED }

/** The server's current state of one row, whichever response it came in. Its text never shows the values. */
internal sealed interface ServerRow {
    val key: RowKey
    val revision: Long

    data class Live(override val key: RowKey, override val revision: Long, val values: WireValues) : ServerRow {
        override fun toString() = "Live(key=$key, revision=$revision)"
    }

    /** [replacedBy] is an ID of the same entity. */
    data class Gone(
        override val key: RowKey,
        override val revision: Long,
        val reason: TombstoneReason,
        val replacedBy: String?,
    ) : ServerRow
}

/** The signed-in session a run uses. Not a data class, so its text never shows [token]. */
internal class SyncSession(val token: String, val accountId: String, val installationId: String)

/** The stored session, or null when signed out. */
internal fun interface SessionSource {
    suspend fun current(): SyncSession?
}
