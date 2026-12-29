package app.dayflow.sync.rules

import app.dayflow.sync.RowKey
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.TombstoneReason
import app.dayflow.sync.push.UnitChange
import app.dayflow.sync.wire.Tombstone
import app.dayflow.task.categoryNameKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Unit values, the derived reminder shift, replacement chains and free names, beyond the shared fixtures. */
class MergeRulesTest {
    @Test
    fun aUnitIsBareForOneColumnAndAnObjectForMore() {
        val row = values("title" to "Prepare", "content_mode" to "notes", "notes" to null)
        val title = checkNotNull(MergeUnits.find(SyncEntity.TASK, "title"))
        assertEquals<JsonElement>(JsonPrimitive("Prepare"), title.valueIn(row))
        assertEquals(values("title" to "Prepare"), title.columnsOf(title.valueIn(row)))
        val content = checkNotNull(MergeUnits.find(SyncEntity.TASK, "content"))
        assertEquals<JsonElement>(values("content_mode" to "notes", "notes" to null), content.valueIn(row))
        assertEquals(content.valueIn(row), content.columnsOf(content.valueIn(row)))
    }

    @Test
    fun aMissingColumnIsNotTakenForNull() {
        val content = checkNotNull(MergeUnits.find(SyncEntity.TASK, "content"))
        val error = assertFailsWith<IllegalArgumentException> { content.valueIn(values("notes" to "Secret")) }
        assertFalse("Secret" in error.message.orEmpty())
        assertFailsWith<IllegalArgumentException> { content.columnsOf(values("notes" to "Secret")) }
    }

    @Test
    fun onlyAReminderMovedWithItsDayIsDerived() {
        val move = UnitChange(values("due_date" to "2027-01-04"), values("due_date" to "2027-01-06"))
        fun reminder(from: String?, to: String?) = UnitChange(JsonPrimitive(from), JsonPrimitive(to))
        assertTrue(isDerivedShift(move, reminder("2027-01-03T18:00", "2027-01-05T18:00")))
        assertFalse(isDerivedShift(move, reminder("2027-01-03T18:00", "2027-01-05T18:30")))
        assertFalse(isDerivedShift(move, reminder("2027-01-03T18:00", "2027-01-04T18:00")))
        assertFalse(isDerivedShift(move, reminder("2027-01-03T18:00", null)))
        assertFalse(isDerivedShift(move, reminder(null, "2027-01-05T18:00")))
        val unplanned = UnitChange(values("due_date" to "2027-01-04"), values("due_date" to null))
        assertFalse(isDerivedShift(unplanned, reminder("2027-01-03T18:00", "2027-01-05T18:00")))
    }

    @Test
    fun aReplacementIsTheEndOfItsChain() {
        val chain = categories(listOf("b" to "V", "c" to "F"), "x" to "y", "y" to "b")
        assertEquals("b", chain.replacementOf("x"))
        assertEquals("c", chain.replacementOf("c"))
        // Unknown, or a chain that ends in nothing: the first category in the list's order.
        assertEquals("c", chain.replacementOf("unknown"))
        assertEquals("c", categories(listOf("b" to "V", "c" to "F"), "x" to null).replacementOf("x"))
        assertNull(categories(listOf("b" to "V"), "x" to "y", "y" to "x").replacementOf("x"))
        assertNull(categories(emptyList(), "x" to null).replacementOf("x"))
    }

    @Test
    fun aCircleOfReplacementsIsLeftForTheCatalog() {
        val task = RowKey(SyncEntity.TASK, "t")
        val circle = categories(listOf("b" to "V"), "x" to "y", "y" to "x")
        val state = PlannerState(circle.rows + (task to values("category_id" to "x", "goal_id" to null)), circle.tombstones)
        val resolved = resolveReferences(state)
        assertEquals(state, resolved.state)
        assertEquals(emptyList(), resolved.adjustments)
        assertEquals("C6", ServerInvariants.check(circle, state, setOf(TouchedUnit(task, "category_id")))?.rule)
    }

    @Test
    fun aTakenNameGetsTheNextFreeNumber() {
        fun free(name: String, vararg taken: String) = freeCategoryName(name, taken.map(::categoryNameKey).toSet())
        assertEquals("Home", free("Home", "Work"))
        assertEquals("Home (2)", free("Home", "HOME"))
        assertEquals("Home (3)", free("Home", "Home", "home (2)"))
        assertEquals("a".repeat(36) + " (2)", free("a".repeat(40), "a".repeat(40)))
        // The shortened stem is the taken name itself.
        val full = "a".repeat(36) + " (2)"
        assertEquals("a".repeat(36) + " (3)", free(full, full))
        // Never half of a character outside the basic plane.
        val emoji = "\uD83C\uDFE0"
        assertEquals(emoji.repeat(36) + " (2)", free(emoji.repeat(40), emoji.repeat(40)))
    }

    private fun values(vararg columns: Pair<String, String?>) =
        JsonObject(columns.associate { (column, value) -> column to (value?.let(::JsonPrimitive) ?: JsonNull) })

    private fun categories(live: List<Pair<String, String>>, vararg replaced: Pair<String, String?>) = PlannerState(
        live.associate { (id, sortKey) -> RowKey(SyncEntity.CATEGORY, id) to values("name" to id, "sort_key" to sortKey) },
        replaced.associate { (id, by) -> RowKey(SyncEntity.CATEGORY, id) to Tombstone(TombstoneReason.DELETED, 1, by) },
    )
}
