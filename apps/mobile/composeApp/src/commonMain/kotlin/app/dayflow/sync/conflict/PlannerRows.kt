package app.dayflow.sync.conflict

import androidx.sqlite.SQLiteException
import app.dayflow.data.DayflowDatabase
import app.dayflow.data.GroupKind
import app.dayflow.data.MAX_TRANSACTION_CHANGES
import app.dayflow.data.PlannerWriter
import app.dayflow.data.WriteIntent
import app.dayflow.data.WriteOrigin
import app.dayflow.data.WriteScope
import app.dayflow.sync.RowKey
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.TombstoneReason
import app.dayflow.sync.WireValues
import app.dayflow.sync.rows.CREATE
import app.dayflow.sync.rows.DELETE
import app.dayflow.sync.rows.LocalPlanner
import app.dayflow.sync.rows.StoredRow
import app.dayflow.sync.rows.UPDATE
import app.dayflow.sync.rows.deleteRow
import app.dayflow.sync.rows.findRows
import app.dayflow.sync.rows.storedOf
import app.dayflow.sync.rows.wireOf
import app.dayflow.sync.rows.writeRow
import app.dayflow.sync.rules.MergeUnits
import app.dayflow.sync.rules.PlannerState
import app.dayflow.sync.rules.ServerInvariants
import app.dayflow.sync.rules.TouchedUnit
import app.dayflow.sync.rules.freeCategoryName
import app.dayflow.sync.rules.replacementOf
import app.dayflow.task.categoryNameKey
import kotlin.time.Clock
import kotlinx.serialization.json.JsonElement

/**
 * One database transaction around several planner transactions, each of which is captured on its own: what a repository
 * writes and the closing of the entry commit or roll back together. SQLite nests them as savepoints, so an exception that is
 * caught inside takes back only the part it left.
 */
internal class SharedTransaction(database: DayflowDatabase, private val writer: PlannerWriter) {
    private val dao = database.syncDao()

    /** The [WriteScope] captures nothing: planner rows change only through a repository or a [PlannerWriter] in [block]. */
    suspend fun <R> run(block: suspend WriteScope.() -> R): R = writer.write(WriteOrigin.REMOTE) {
        // Only one change context can be open. Each planner transaction inside opens its own.
        dao.closeContext()
        block()
    }
}

/** A change that cannot be made on the current rows; thrown so that its transaction rolls back. [rule] can have no name. */
internal class UnfitChangeException(val rule: String?) : Exception("The change does not fit the current rows")

/** A change of a row that is gone; thrown so that its transaction rolls back. */
internal class MissingRowException : Exception("The row of the change does not exist")

/**
 * The planner's rows as a resolution reads and writes them where no repository operation says it: the values of one unit, or
 * whole rows that come back. Every write is captured as the user's own and checked against the server's rules, so nothing is
 * sent that would only be refused again.
 */
internal class PlannerRows(
    database: DayflowDatabase,
    private val writer: PlannerWriter,
    private val shared: SharedTransaction,
    private val clock: Clock,
    private val limit: Int = MAX_TRANSACTION_CHANGES,
) {
    private val dao = database.serverRowDao()

    suspend fun row(key: RowKey): StoredRow? = dao.findRows(key.entity, listOf(key.id))[key.id]

    suspend fun exists(key: RowKey): Boolean = row(key) != null

    /** The current values of [key] in wire form, or null. */
    suspend fun values(key: RowKey): WireValues? = row(key)?.let { wireOf(key.entity, it.values) }

    /** The category that stands for [id] now, or null when none is left. */
    suspend fun liveCategory(id: String): String? = categories(LocalPlanner(dao)).replacementOf(id)

    private suspend fun categories(local: LocalPlanner) = PlannerState(
        local.categories().associateWith { key -> wireOf(key.entity, checkNotNull(local.row(key)).values) },
        local.categoryTombstones(),
    )

    /** The ID of [key] while the server still accepts it, otherwise a new one: a deleted ID never comes back (D-206). */
    suspend fun freeId(key: RowKey): String = if (isTaken(key)) newId() else key.id

    private suspend fun isTaken(key: RowKey): Boolean {
        val local = LocalPlanner(dao)
        return local.row(key) != null || local.tombstone(key)?.reason == TombstoneReason.DELETED || local.entries(key).any { it.kind == DELETE }
    }

    /**
     * [rows] ready to be written as new ones: with free IDs, without links to what is gone, and in the category that stands for
     * a missing one. With [oneOff] no task belongs to a series. A row whose parent exists neither here nor in [rows] is left out.
     */
    suspend fun asNew(rows: Map<RowKey, WireValues>, oneOff: Boolean): Map<RowKey, StoredRow> {
        val ordered = rows.entries.sortedBy { it.key.entity.ordinal }
        val ids = ordered.associate { (key, _) -> key to RowKey(key.entity, freeId(key)) }
        val found = LinkedHashMap<RowKey, StoredRow>()
        val links = HashSet<String>()
        suspend fun reference(entity: SyncEntity, id: String): String? {
            val key = RowKey(entity, id)
            val renamed = ids[key] ?: return id.takeIf { exists(key) }
            return renamed.id.takeIf { renamed in found }
        }
        for ((key, wire) in ordered) {
            var row = StoredRow(storedOf(key.entity, wire) ?: throw UnfitChangeException(null), clock.now().toEpochMilliseconds())
            row["category_id"]?.let { id ->
                row = row.with("category_id" to (reference(SyncEntity.CATEGORY, id) ?: liveCategory(id) ?: throw UnfitChangeException(null)))
            }
            if ("goal_id" in row.values) row = row.with("goal_id" to row["goal_id"]?.let { reference(SyncEntity.GOAL, it) })
            when (key.entity) {
                SyncEntity.CATEGORY -> {
                    val taken = categoryNames() + found.filterKeys { it.entity == SyncEntity.CATEGORY }.values.map { categoryNameKey(it["name"].orEmpty()) }
                    row = row.with("name" to freeCategoryName(row["name"].orEmpty(), taken))
                }
                SyncEntity.TASK_SERIES -> if (row["chain_id"] == key.id) row = row.with("chain_id" to ids.getValue(key).id)
                SyncEntity.TASK -> {
                    val series = row["series_id"]?.takeIf { !oneOff }?.let { reference(SyncEntity.TASK_SERIES, it) }
                    val isFree = series != null && dao.findTaskOn(series, row["occurrence_date"].orEmpty()) == null
                    row = if (isFree) row.with("series_id" to series) else row.with("series_id" to null, "occurrence_date" to null)
                }
                SyncEntity.SERIES_ITEM -> row = row.with("series_id" to (reference(SyncEntity.TASK_SERIES, row["series_id"].orEmpty()) ?: continue))
                SyncEntity.TASK_ITEM -> row = row.with("task_id" to (reference(SyncEntity.TASK, row["task_id"].orEmpty()) ?: continue))
                SyncEntity.LIST_ITEM -> {
                    row = row.with("list_id" to (reference(SyncEntity.LIST, row["list_id"].orEmpty()) ?: continue))
                    // One item links to a task at most; a link to a missing one reads as none.
                    val task = row["linked_task_id"]?.let { reference(SyncEntity.TASK, it) }?.takeIf { dao.findItemsLinkedTo(it).isEmpty() && links.add(it) }
                    row = row.with("linked_task_id" to task)
                }
                SyncEntity.GOAL, SyncEntity.LIST -> Unit
            }
            found[ids.getValue(key)] = row
        }
        return found
    }

    /** Writes [rows] from [asNew], parents first, in transactions the server takes in one batch each. */
    suspend fun insert(rows: Map<RowKey, StoredRow>) = checked(rows.keys.flatMapTo(LinkedHashSet()) { MergeUnits.allOf(it) }) {
        rows.entries.chunked(limit).forEach { part ->
            writer.write { part.forEach { (key, row) -> dao.writeRow(key, row, exists = false) } }
        }
    }

    /** Makes each of [ops] on the current rows, all or nothing: an update writes its whole units, a create a new row. */
    suspend fun apply(ops: List<IntendedOp>) {
        val created = asNew(ops.filter { it.kind == CREATE }.associate { it.key to (it.values ?: throw UnfitChangeException(null)) }, oneOff = false)
        val updated = ops.filter { it.kind == UPDATE }.sortedBy { it.key.entity.ordinal }.associate { op ->
            op.key to with(op.key, row(op.key) ?: throw MissingRowException(), op.units.mapValues { it.value.to })
        }
        val deleted = ops.filter { it.kind == DELETE && exists(it.key) }.map { it.key }.sortedByDescending { it.entity.ordinal }
        val touched = (created.keys + deleted).flatMapTo(LinkedHashSet()) { MergeUnits.allOf(it) }
        ops.filter { it.kind == UPDATE }.forEach { op -> op.units.keys.forEach { touched += TouchedUnit(op.key, it) } }
        checked(touched) {
            writer.write {
                if (created.size + updated.size + deleted.size > limit) group(WriteIntent(GroupKind.EDIT, "restore"))
                (created + updated).entries.sortedBy { it.key.entity.ordinal }.forEach { (key, row) -> dao.writeRow(key, row, exists = key in updated) }
                deleted.forEach { dao.deleteRow(it) }
            }
        }
    }

    private suspend fun with(key: RowKey, row: StoredRow, units: Map<String, JsonElement>): StoredRow {
        val columns = LinkedHashMap<String, JsonElement>()
        units.forEach { (name, value) ->
            val unit = MergeUnits.find(key.entity, name) ?: throw UnfitChangeException(null)
            columns += try {
                unit.columnsOf(value)
            } catch (e: IllegalArgumentException) {
                throw UnfitChangeException(null)
            }
        }
        var values = storedOf(key.entity, WireValues(wireOf(key.entity, row.values) + columns)) ?: throw UnfitChangeException(null)
        if (key.entity == SyncEntity.CATEGORY && "name" in units) {
            values = values + ("name" to freeCategoryName(values["name"].orEmpty(), categoryNames(except = key.id)))
        }
        return StoredRow(values, clock.now().toEpochMilliseconds())
    }

    private suspend fun categoryNames(except: String? = null): Set<String> =
        dao.findAllCategories().filter { it.id != except }.mapTo(HashSet()) { it.nameKey }

    /** Runs [write] and rolls it back when the rows then break a rule about what it [touched]. */
    private suspend fun checked(touched: Set<TouchedUnit>, write: suspend () -> Unit) {
        val keys = touched.mapTo(LinkedHashSet()) { it.key }
        val before = around(keys)
        try {
            shared.run {
                write()
                ServerInvariants.check(before, around(keys), touched)?.let { throw UnfitChangeException(it.rule) }
            }
        } catch (e: SQLiteException) {
            // A unique value is taken.
            if ("UNIQUE" in e.message.orEmpty()) throw UnfitChangeException(null)
            throw e
        }
    }

    /** [keys] with the rows whose rules read them or that their own rules read. */
    private suspend fun around(keys: Set<RowKey>): PlannerState {
        val local = LocalPlanner(dao)
        local.load(keys)
        val all = LinkedHashSet(keys)
        keys.forEach { all += local.related(it) }
        // A subtask's rules read its task, whose rules read its series.
        (all - keys).filter { it.entity == SyncEntity.TASK || it.entity == SyncEntity.TASK_SERIES }.forEach { all += local.parents(it) }
        val categories = categories(local)
        local.load(all)
        val rows = LinkedHashMap(categories.rows)
        all.forEach { key -> local.row(key)?.let { rows[key] = wireOf(key.entity, it.values) } }
        return PlannerState(rows, categories.tombstones)
    }

    private suspend fun LocalPlanner.parents(key: RowKey): Set<RowKey> {
        val row = row(key) ?: return emptySet()
        return REFERENCES.mapNotNullTo(LinkedHashSet()) { (column, entity) -> row[column]?.let { RowKey(entity, it) } }
    }

    private suspend fun LocalPlanner.related(key: RowKey): Set<RowKey> {
        val found = LinkedHashSet(parents(key))
        found += children(key)
        when (key.entity) {
            SyncEntity.TASK -> found += linkedTo(key.id)
            SyncEntity.LIST_ITEM -> row(key)?.get("linked_task_id")?.let { found += linkedTo(it) }
            SyncEntity.GOAL -> found += withGoal(key)
            SyncEntity.TASK_SERIES -> {
                found += occurrences(key)
                row(key)?.get("chain_id")?.let { found += chain(it) }
            }
            else -> Unit
        }
        return found
    }

    private companion object {
        val REFERENCES = mapOf(
            "series_id" to SyncEntity.TASK_SERIES,
            "task_id" to SyncEntity.TASK,
            "list_id" to SyncEntity.LIST,
            "goal_id" to SyncEntity.GOAL,
            "linked_task_id" to SyncEntity.TASK,
        )
    }
}
