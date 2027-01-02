package app.dayflow.sync.rules

import app.dayflow.contract.PlannerFixtures
import app.dayflow.contract.string
import app.dayflow.sync.RowKey
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.TombstoneReason
import app.dayflow.sync.wire.Tombstone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * What the shared fixtures do not reach: which rows and units make a rule count, and values no fixture has. The rules
 * themselves are run from the fixtures in `PlannerConformanceTest`.
 */
class ServerInvariantsTest {
    private val baseline = PlannerFixtures.state(null)
    private val notes = key(SyncEntity.TASK, 1)
    private val checklist = key(SyncEntity.TASK, 2)
    private val series = key(SyncEntity.TASK_SERIES, 4)
    private val step = key(SyncEntity.TASK_ITEM, 6)
    private val link = key(SyncEntity.LIST_ITEM, 11)
    private val otherLink = key(SyncEntity.LIST_ITEM, 12)
    private val goal = key(SyncEntity.GOAL, 13)
    private val work = RowKey(SyncEntity.CATEGORY, "work_tasks")

    @Test
    fun anOldBreachStaysUntilItsColumnsAreTouched() {
        // Planned for a day outside its week, as an old version could store it.
        val legacy = baseline.with(notes, "due_date" to "2027-02-01")
        assertNull(rule(legacy, legacy.with(notes, "title" to "Other"), notes to "title"))
        // The time is in the same unit, but T2 does not read it.
        assertNull(rule(legacy, legacy.with(notes, "planned_time" to "11:00"), notes to "schedule"))
        assertEquals("T2", rule(legacy, legacy.with(notes, "due_date" to "2027-02-02"), notes to "schedule"))
    }

    @Test
    fun aTouchedUnitThatDoesNotDifferIsNotJudged() {
        val legacy = baseline.with(notes, "due_date" to "2027-02-01")
        assertNull(rule(legacy, legacy, notes to "schedule"))
    }

    @Test
    fun aRuleOverTwoUnitsCountsWhicheverIsTouched() {
        val dated = baseline.with(checklist, "series_id" to series.id, "occurrence_date" to "2027-01-04")
        assertEquals("T3", rule(dated, dated.with(checklist, "week_start" to null, "due_date" to null, "planned_time" to null), checklist to "schedule"))
        val undated = baseline.with(checklist, "week_start" to null, "due_date" to null, "planned_time" to null)
        assertEquals(
            "T3",
            rule(undated, undated.with(checklist, "series_id" to series.id, "occurrence_date" to "2027-01-04"), checklist to "series_link"),
        )
    }

    @Test
    fun aChildIsJudgedWhenOnlyItsParentIsTouched() {
        val after = baseline.with(checklist, "content_mode" to "notes")
        assertEquals(Violation("C1", setOf(step, checklist)), violation(baseline, after, checklist to "content"))
        // And the other way round: the server has switched the task, the device adds a subtask.
        val switched = after.without(step)
        val added = after.rows.getValue(step)
        val result = PlannerState(switched.rows + (step to added), emptyMap())
        assertEquals("C1", ServerInvariants.check(switched, result, MergeUnits.allOf(step))?.rule)
    }

    @Test
    fun aSubtaskTickedByCompletionNeedsTheCompletion() {
        val done = baseline
            .with(checklist, "completed_at" to "2027-01-04T10:00:00.000Z")
            .with(step, "checked_at" to "2027-01-04T10:00:00.000Z", "checked_by_completion" to true)
        assertNull(rule(baseline, done, checklist to "completion", step to "checked"))
        val reopened = done.with(checklist, "completed_at" to null)
        assertEquals(Violation(UNNAMED_RULE, setOf(step, checklist)), violation(done, reopened, checklist to "completion"))
        assertEquals(UNNAMED_RULE, rule(done, done.with(step, "checked_at" to null), step to "checked"))
    }

    @Test
    fun anOrphanCountsOnlyForTheChangeThatMakesIt() {
        val orphaned = baseline.without(checklist)
        assertNull(rule(orphaned, orphaned.with(step, "title" to "Other"), step to "title"))
        assertEquals("C2", ServerInvariants.check(baseline, orphaned, MergeUnits.allOf(checklist))?.rule)
    }

    @Test
    fun aLinkToADeletedTaskMayStayButNotBeMade() {
        val linked = baseline.with(link, "linked_task_id" to notes.id)
        val deleted = linked.without(notes)
        assertNull(ServerInvariants.check(linked, deleted, MergeUnits.allOf(notes)))
        val gone = baseline.without(notes)
        assertEquals("C3", rule(gone, gone.with(link, "linked_task_id" to notes.id), link to "link"))
    }

    @Test
    fun twoItemsCannotShareATask() {
        val linked = baseline.with(link, "linked_task_id" to notes.id)
        val both = linked.with(otherLink, "linked_task_id" to notes.id)
        assertEquals(Violation("C3", setOf(link, otherLink)), violation(linked, both, otherLink to "link"))
    }

    @Test
    fun aDeletedCategoryNamesAReplacementThatLeadsSomewhere() {
        val home = RowKey(SyncEntity.CATEGORY, "home")
        val before = PlannerState(
            baseline.rows + (home to JsonObject(baseline.rows.getValue(work) + ("name" to JsonPrimitive("Home")))),
            emptyMap(),
        )
        fun deleted(replacedBy: String?) =
            PlannerState(before.rows - home, mapOf(home to Tombstone(TombstoneReason.DELETED, 1, replacedBy)))
        assertNull(ServerInvariants.check(before, deleted(work.id), MergeUnits.allOf(home)))
        listOf(null, "unknown", home.id).forEach {
            assertEquals("C6", ServerInvariants.check(before, deleted(it), MergeUnits.allOf(home))?.rule, "$it")
        }
    }

    @Test
    fun theLastCategoryStays() {
        val none = PlannerState(baseline.rows - work, mapOf(work to Tombstone(TombstoneReason.DELETED, 1, "work_tasks")))
        assertEquals("C6", ServerInvariants.check(baseline, none, MergeUnits.allOf(work))?.rule)
    }

    @Test
    fun aStopNeverEndsASeriesLater() {
        val stopped = baseline.with(series, "until_date" to "2027-01-10")
        assertNull(rule(baseline, stopped, series to "recurrence"))
        assertEquals("S4", rule(stopped, stopped.with(series, "until_date" to "2027-01-11"), series to "recurrence"))
        assertEquals("S4", rule(stopped, stopped.with(series, "until_date" to null), series to "recurrence"))
        // A stop may end a piece before it began.
        assertNull(rule(stopped, stopped.with(series, "until_date" to "2027-01-03"), series to "recurrence"))
    }

    @Test
    fun theContractsLimitsHold() {
        val limits = PlannerFixtures.catalog.getValue("limits") as JsonObject
        val hundredths = limits.string("hundredths").toLong()
        assertNull(rule(baseline, baseline.with(goal, "target_hundredths" to hundredths), goal to "measure"))
        listOf(hundredths + 1, 0L, -100L).forEach {
            assertEquals("G1", rule(baseline, baseline.with(goal, "target_hundredths" to it), goal to "measure"), "$it")
        }
        assertEquals("G2", rule(baseline, baseline.with(goal, "current_hundredths" to -1L), goal to "current_hundredths"))
        assertEquals("G2", rule(baseline, baseline.with(goal, "current_hundredths" to hundredths + 1), goal to "current_hundredths"))
        val unit = limits.string("unit").toInt()
        assertNull(rule(baseline, baseline.with(goal, "unit" to "a".repeat(unit)), goal to "measure"))
        assertEquals("G3", rule(baseline, baseline.with(goal, "unit" to "a".repeat(unit + 1)), goal to "measure"))
        val name = limits.string("category").toInt()
        assertNull(rule(baseline, baseline.with(work, "name" to "a".repeat(name)), work to "name"))
        assertEquals("C6", rule(baseline, baseline.with(work, "name" to "a".repeat(name + 1)), work to "name"))
    }

    /** An outcome has nothing to measure: no target, no unit (G1). */
    @Test
    fun anOutcomeHasNoTargetAndNoUnit() {
        val before = baseline.outcome()
        assertEquals("G1", rule(before, before.with(goal, "target_hundredths" to 100L), goal to "measure"))
        assertEquals("G1", rule(before, before.with(goal, "unit" to "km"), goal to "measure"))
        assertEquals("G2", rule(before, before.with(goal, "current_hundredths" to -1L), goal to "current_hundredths"))
    }

    @Test
    fun aGoalNeverBecomesOrStopsBeingAnOutcome() {
        assertEquals("G4", rule(baseline, baseline.outcome(), goal to "measure"))
        assertEquals("G4", rule(baseline.outcome(), baseline, goal to "measure"))
        // A new one has no kind before it.
        assertNull(rule(baseline.without(goal), baseline.outcome(), goal to "measure"))
        assertNull(rule(baseline, baseline.with(goal, "kind" to "linked_tasks"), goal to "measure"))
    }

    @Test
    fun onlyAnOutcomeHasTheLaterColumns() {
        val values = mapOf("status" to "paused", "description" to "Why", "plan" to "How", "start_date" to "2027-01-04", "target_date" to "2027-01-04")
        val units = values.mapValues { (column, _) -> if (column.endsWith("date")) "dates" else column }
        values.forEach { (column, value) ->
            assertEquals("G4", rule(baseline, baseline.with(goal, column to value), goal to units.getValue(column)), column)
            assertNull(rule(baseline.outcome(), baseline.outcome().with(goal, column to value), goal to units.getValue(column)), column)
        }
    }

    @Test
    fun anOutcomesDatesAndStatusAreReal() {
        val before = baseline.outcome()
        fun dates(start: String?, target: String?) = rule(before.with(goal, "plan" to "How"), before.with(goal, "start_date" to start, "target_date" to target), goal to "dates")
        listOf("2027-01-04" to null, null to "2027-01-04", "2027-01-04" to "2027-01-04", "2027-01-04" to "2027-03-01").forEach { (start, target) ->
            assertNull(dates(start, target), "$start $target")
        }
        assertEquals("G5", dates("2027-03-01", "2027-01-04"))
        assertEquals("G5", dates("2027-02-30", null))
        assertEquals("G5", dates(null, "soon"))
        assertEquals("G5", rule(before, before.with(goal, "status" to "someday"), goal to "status"))
    }

    @Test
    fun anOutcomesTextsAreNotBlankAndNotTooLong() {
        val before = baseline.outcome()
        val longest = (PlannerFixtures.catalog.getValue("limits") as JsonObject).string("goal_text").toInt()
        listOf("description", "plan").forEach { column ->
            assertNull(rule(before, before.with(goal, column to "\uD83C\uDFC3".repeat(longest)), goal to column))
            assertEquals(UNNAMED_RULE, rule(before, before.with(goal, column to "a".repeat(longest + 1)), goal to column))
            assertEquals(UNNAMED_RULE, rule(before, before.with(goal, column to " "), goal to column))
        }
    }

    /** D-220. An unknown color of an uploaded backup stays until the color itself is changed. */
    @Test
    fun aColorIsANameOrACustomColor() {
        fun rule(from: String, to: String) = rule(baseline.with(work, "color" to from), baseline.with(work, "color" to to), work to "color")
        listOf("teal", "#3A7BD5", "#000000").forEach { assertNull(rule("plum", it), it) }
        listOf("magenta", "#3a7bd5", "#3AB", "#3A7BD5FF", "").forEach { assertEquals(UNNAMED_RULE, rule("plum", it), it) }
        assertNull(rule("ultraviolet", "ultraviolet"))
        assertEquals(UNNAMED_RULE, rule("teal", "ultraviolet"))
        val odd = baseline.with(work, "color" to "#3ab")
        assertNull(rule(odd, odd.with(work, "name" to "Job"), work to "name"))
    }

    /** A pending target and a server's kind can meet in one goal: a negative or malformed amount is a breach, not a crash. */
    @Test
    fun aMalformedAmountIsABreach() {
        val linked = baseline.with(goal, "kind" to "linked_tasks", "target_hundredths" to -100L)
        assertEquals("G1", rule(baseline, linked, goal to "measure"))
        assertEquals("G1", rule(baseline, baseline.with(goal, "target_hundredths" to "100"), goal to "measure"))
        assertEquals("T2", rule(baseline, baseline.with(notes, "due_date" to "2027-13-01"), notes to "schedule"))
    }

    @Test
    fun theStateNeverShowsContent() {
        val text = baseline.toString()
        assertFalse("Prepare" in text)
        assertFalse(notes.id in text)
    }

    private fun key(entity: SyncEntity, number: Int) =
        RowKey(entity, "10000000-0000-4000-8000-" + number.toString().padStart(12, '0'))

    private fun violation(before: PlannerState, after: PlannerState, vararg touched: Pair<RowKey, String>): Violation? {
        touched.forEach { (key, unit) -> checkNotNull(MergeUnits.find(key.entity, unit)) { "No unit $unit" } }
        return ServerInvariants.check(before, after, touched.map { (key, unit) -> TouchedUnit(key, unit) }.toSet())
    }

    private fun rule(before: PlannerState, after: PlannerState, vararg touched: Pair<RowKey, String>): String? =
        violation(before, after, *touched)?.rule

    private fun PlannerState.with(key: RowKey, vararg values: Pair<String, Any?>): PlannerState {
        val written = values.associate { (column, value) ->
            column to when (value) {
                null -> JsonNull
                is Boolean -> JsonPrimitive(value)
                is Number -> JsonPrimitive(value)
                else -> JsonPrimitive(value as String)
            }
        }
        return PlannerState(rows + (key to JsonObject(rows.getValue(key) + written)), tombstones)
    }

    private fun PlannerState.outcome() = with(goal, "kind" to "outcome", "target_hundredths" to 0L, "current_hundredths" to 0L, "unit" to null)

    private fun PlannerState.without(key: RowKey) = PlannerState(rows - key, tombstones)
}
