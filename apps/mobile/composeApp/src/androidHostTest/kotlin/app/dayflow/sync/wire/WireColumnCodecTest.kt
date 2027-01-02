package app.dayflow.sync.wire

import app.dayflow.contract.ContractFiles
import app.dayflow.data.SyncSchema
import app.dayflow.data.TestDatabases
import app.dayflow.data.rawRows
import app.dayflow.sync.SyncEntity
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** [WireColumnCodec] against the column list of `SyncSchema`, the tables and the shared contract vocabulary. */
@RunWith(RobolectricTestRunner::class)
class WireColumnCodecTest {
    private val databases = TestDatabases()
    private val codec: ColumnCodec = WireColumnCodec

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private fun entity(table: String) = SyncEntity.entries.single { it.table == table }

    private fun json(text: String) = Json.parseToJsonElement(text)

    /** A stored value and its wire form by column; `kind` differs per entity and is given apart. */
    private val samples: Map<String, Pair<String, String>> = buildMap {
        for (name in listOf("title", "name", "notes", "unit", "description", "plan")) put(name, " Работа \"1\"\n\uD83C\uDFC3" to "\" Работа \\\"1\\\"\\n\uD83C\uDFC3\"")
        for (name in listOf("category_id", "series_id", "goal_id", "chain_id", "task_id", "list_id", "linked_task_id", "source_list_id", "source_item_id")) {
            put(name, "6a0d9e52-1c3b-4f7a-9d2e-8b4c5f6a7d10" to "\"6a0d9e52-1c3b-4f7a-9d2e-8b4c5f6a7d10\"")
        }
        for (name in listOf("week_start", "due_date", "occurrence_date", "anchor_date", "start_date", "until_date", "generated_through", "target_date")) {
            put(name, "2028-02-29" to "\"2028-02-29\"")
        }
        for (name in listOf("created_at", "completed_at", "reopened_at", "checked_at")) put(name, "1798881300007" to "\"2027-01-02T09:15:00.007Z\"")
        for (name in listOf("planned_time", "reminder_time")) put(name, "09:05" to "\"09:05\"")
        put("reminder_at", "2027-01-04T23:59" to "\"2027-01-04T23:59\"")
        for (name in listOf("target_hundredths", "current_hundredths")) put(name, "99999999999" to "99999999999")
        for (name in listOf("end_count", "due_offset_days")) put(name, "3" to "3")
        put("reminder_offset_days", "-6" to "-6")
        put("checked_by_completion", "1" to "true")
        put("priority", "high" to "\"high\"")
        put("status", "paused" to "\"paused\"")
        put("content_mode", "checklist" to "\"checklist\"")
        put("repeat_rule", "weekdays" to "\"weekdays\"")
        put("weekdays", "1,3,5" to "\"1,3,5\"")
        put("icon", "an_unknown_icon" to "\"an_unknown_icon\"")
        put("color", "an_unknown_color" to "\"an_unknown_color\"")
        put("sort_key", "0V" to "\"0V\"")
    }

    private fun sample(entity: SyncEntity, column: String) =
        if (column == "kind") if (entity == SyncEntity.GOAL) "linked_tasks" to "\"linked_tasks\"" else "checklist" to "\"checklist\""
        else samples.getValue(column)

    /** Also compares null and the storage class with the real table, so a column of a wrong kind fails. */
    @Test
    fun everySynchronizedColumnConvertsBothWays() = runTest {
        val database = databases.open(databases.newName())
        assertEquals(SyncEntity.entries.map { it.table }.toSet(), SyncSchema.tables.map { it.table }.toSet())
        for (synced in SyncSchema.tables) {
            val entity = entity(synced.table)
            val info = database.rawRows("PRAGMA table_info(${synced.table})").associateBy { it[1]!! }
            for (column in synced.imageColumns) {
                val name = "${synced.entity}.$column"
                val (stored, wire) = sample(entity, column)
                assertEquals(json(wire), codec.toWire(entity, column, stored), name)
                assertEquals(stored, codec.toStored(entity, column, json(wire)), name)

                val (_, _, type, notNull) = info.getValue(column)
                assertEquals(type == "INTEGER", stored.toLongOrNull() != null, name)
                assertFails(entity, column, if (type == "INTEGER") JsonPrimitive("x") else JsonPrimitive(7))
                if (notNull == "0") {
                    assertSame(JsonNull, codec.toWire(entity, column, null), name)
                    assertEquals(null, codec.toStored(entity, column, JsonNull), name)
                } else {
                    assertFails(entity, column, stored = null)
                    assertFails(entity, column, JsonNull)
                }
                assertFails(entity, column, JsonObject(emptyMap()))
                assertFails(entity, column, JsonArray(emptyList()))
            }
            for (column in synced.neverCaptured + "id" + "later") {
                assertFails(entity, column, stored = "1")
                assertFails(entity, column, JsonPrimitive("1"))
            }
        }
    }

    private fun assertFails(entity: SyncEntity, column: String, stored: String?) {
        val error = assertFailsWith<UnconvertibleValueException>("${entity.wire}.$column: $stored") { codec.toWire(entity, column, stored) }
        assertEquals(entity to column, error.entity to error.column)
        assertEquals("${entity.wire}.$column cannot be converted", error.message)
    }

    private fun assertFails(entity: SyncEntity, column: String, wire: JsonElement) {
        val error = assertFailsWith<UnconvertibleValueException>("${entity.wire}.$column: $wire") { codec.toStored(entity, column, wire) }
        assertEquals("${entity.wire}.$column cannot be converted", error.message)
    }

    @Test
    fun theBaselineRowsRoundTrip() {
        val baseline = json(ContractFiles.conformance("baseline.json")).jsonObject
        for (synced in SyncSchema.tables) {
            for (row in baseline.getValue(synced.table).jsonArray.map { it.jsonObject.completed(entity(synced.table)) }) {
                assertEquals(synced.imageColumns.toSet(), row.keys - "id" - synced.neverCaptured.toSet(), synced.table)
                for (column in synced.imageColumns) {
                    val stored = codec.toStored(entity(synced.table), column, row.getValue(column))
                    assertEquals(row.getValue(column), codec.toWire(entity(synced.table), column, stored), "${synced.table}.$column")
                }
            }
        }
    }

    /** D-220: a custom color goes both ways unchanged, and so does any text the server kept from an uploaded backup. */
    @Test
    fun aColorIsNeverRefused() {
        for (color in listOf("plum", "#3A7BD5", "ultraviolet", "#3ab")) {
            assertEquals(JsonPrimitive(color), codec.toWire(SyncEntity.CATEGORY, "color", color))
            assertEquals(color, codec.toStored(SyncEntity.CATEGORY, "color", JsonPrimitive(color)))
        }
    }

    @Test
    fun theVocabulariesAreTheContracts() {
        val vocabulary = json(ContractFiles.conformance("catalog.json")).jsonObject.getValue("vocabulary").jsonObject
        val columns = mapOf(
            "priority" to listOf(SyncEntity.TASK to "priority", SyncEntity.TASK_SERIES to "priority"),
            "content_mode" to listOf(SyncEntity.TASK to "content_mode", SyncEntity.TASK_SERIES to "content_mode"),
            "repeat_rule" to listOf(SyncEntity.TASK_SERIES to "repeat_rule"),
            "list_kind" to listOf(SyncEntity.LIST to "kind"),
            "goal_kind" to listOf(SyncEntity.GOAL to "kind"),
            "goal_status" to listOf(SyncEntity.GOAL to "status"),
        )
        for ((name, uses) in columns) {
            for ((entity, column) in uses) {
                for (value in vocabulary.getValue(name).jsonArray.map { it.jsonPrimitive }) {
                    assertEquals(value, codec.toWire(entity, column, value.content))
                    assertEquals(value.content, codec.toStored(entity, column, value))
                }
                assertFails(entity, column, stored = "HIGH")
                assertFails(entity, column, JsonPrimitive("later"))
            }
        }
    }

    @Test
    fun theFormerShoppingKindIsSentAsAChecklist() {
        assertEquals(JsonPrimitive("checklist"), codec.toWire(SyncEntity.LIST, "kind", "shopping"))
        assertFails(SyncEntity.LIST, "kind", JsonPrimitive("shopping"))
    }

    @Test
    fun instantsKeepEveryMillisecond() {
        val instants = mapOf(
            "0" to "1970-01-01T00:00:00.000Z", "-1" to "1969-12-31T23:59:59.999Z", "1798881300120" to "2027-01-02T09:15:00.120Z",
            "253402300799999" to "9999-12-31T23:59:59.999Z",
        )
        for ((stored, wire) in instants) {
            assertEquals(JsonPrimitive(wire), codec.toWire(SyncEntity.TASK, "completed_at", stored))
            assertEquals(stored, codec.toStored(SyncEntity.TASK, "completed_at", JsonPrimitive(wire)))
        }
    }

    @Test
    fun malformedValuesAreReported() {
        val stored = mapOf(
            "due_date" to listOf("", "2027-2-3", "2027-02-29", "0000-01-01", "+12027-01-01", "2027-01-04T00:00"),
            "planned_time" to listOf("9:05", "24:00", "09:60", "09:05:00"),
            "reminder_at" to listOf("2027-01-04", "2027-01-04 09:00", "2027-02-30T09:00", "2027-01-04T09:00:00"),
            "completed_at" to listOf("", "1.5", "007", "-0", "1e3", "soon", "253402300800000", "${Long.MIN_VALUE}", "${Long.MAX_VALUE}"),
        )
        for ((column, values) in stored) for (value in values) assertFails(SyncEntity.TASK, column, stored = value)
        for (value in listOf("2", "-1", "true", "")) assertFails(SyncEntity.TASK_ITEM, "checked_by_completion", stored = value)
        assertFails(SyncEntity.GOAL, "target_hundredths", stored = "9007199254740992")
        assertFails(SyncEntity.TASK_SERIES, "end_count", stored = "2147483648")

        val instants = listOf(
            "2027-01-02T09:15:00Z", "2027-01-02T09:15:00.1Z", "2027-01-02T09:15:00.000000Z", "2027-01-02T09:15:00.000+02:00", "2027-02-30T09:15:00.000Z",
        )
        for (value in instants) assertFails(SyncEntity.TASK, "completed_at", JsonPrimitive(value))
        for (number in listOf("1.0", "1e2", "2147483648", "\"3\"", "true")) assertFails(SyncEntity.TASK_SERIES, "end_count", json(number))
        for (flag in listOf("\"true\"", "1", "0")) assertFails(SyncEntity.TASK_ITEM, "checked_by_completion", json(flag))
    }

    @Test
    fun anErrorDoesNotShowTheValue() {
        val error = assertFailsWith<UnconvertibleValueException> { codec.toWire(SyncEntity.TASK, "due_date", "synthetic value") }
        assertFalse("synthetic" in error.toString())
    }
}
