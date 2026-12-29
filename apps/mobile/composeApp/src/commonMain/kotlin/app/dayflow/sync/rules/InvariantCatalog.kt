package app.dayflow.sync.rules

import app.dayflow.sync.RowKey
import app.dayflow.sync.WireValues
import app.dayflow.sync.wire.Tombstone

/**
 * The rows and tombstones a check needs, by key; not the whole planner. A row that is not here counts as deleted, so a
 * state for a check or for [resolveReferences] must hold, before and after the change:
 * - every category and category tombstone, when the change touches a category, a task or a series;
 * - the changed rows and their children, and what each of them names: parent, series, goal, linked task;
 * - the tasks of a changed or named series, every series of a changed series' chain, and the list items linked to a
 *   changed or linked task.
 */
internal data class PlannerState(val rows: Map<RowKey, WireValues>, val tombstones: Map<RowKey, Tombstone>) {
    /** Never the values. */
    override fun toString() = "PlannerState(rows=${rows.size}, tombstones=${tombstones.size})"
}

/** A merge unit that a change wrote. A created or deleted row touches all of its units ([MergeUnits.allOf]). */
internal data class TouchedUnit(val key: RowKey, val unit: String)

/** [rule] is the contract's rule ID, or [UNNAMED_RULE], and [keys] the rows that break it together. */
internal data class Violation(val rule: String, val keys: Set<RowKey>)

/** The code the server answers instead of a rule ID for a merged state that breaks a rule outside the catalog. */
internal const val UNNAMED_RULE = "invalid"

/** The server's planner rules, checked on the device with the same answers (`packages/contracts/conformance`). */
internal interface InvariantCatalog {
    /**
     * The first rule that [after] breaks and [touched] is responsible for. What [before], the server's rows without the
     * change, already broke may stay: a rule counts only when the change touches a column it reads and one of those differs.
     */
    fun check(before: PlannerState, after: PlannerState, touched: Set<TouchedUnit>): Violation?
}
