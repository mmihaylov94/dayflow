package app.dayflow.contract

import android.database.sqlite.SQLiteDatabase
import app.dayflow.task.Keyed
import app.dayflow.task.SortKeyOrder
import app.dayflow.task.SortKeys
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * AC-BE9, AC-SY13 (local): Kotlin and SQLite order by the same shared vectors (`conformance/ordering.json`) as the
 * backend's TypeScript and PostgreSQL. Every section of the file is run; a new one fails [everySectionIsRun].
 */
@RunWith(RobolectricTestRunner::class)
class OrderingConformanceTest {
    private val vectors = Json.parseToJsonElement(ContractFiles.conformance("ordering.json")).jsonObject

    private fun section(name: String): List<JsonObject> = vectors.getValue(name).jsonArray.map { it.jsonObject }

    private fun JsonObject.text(name: String): String = getValue(name).jsonPrimitive.content

    private fun JsonObject.bound(name: String): String? = getValue(name).takeUnless { it is JsonNull }?.jsonPrimitive?.content

    private fun strings(element: JsonElement): List<String> = element.jsonArray.map { it.jsonPrimitive.content }

    private val rows = section("rows").map { Keyed(it.text("id"), it.text("sort_key")) }
    private val expected = strings(vectors.getValue("expected"))

    @Test
    fun everySectionIsRun() {
        assertEquals(setOf("rows", "expected", "insertions", "initial", "repeated", "invalid"), vectors.keys)
    }

    @Test
    fun kotlinSortsTheRowsByKeyThenId() {
        assertTrue(rows.all { SortKeys.isValid(it.key!!) })
        assertEquals(expected, rows.sortedWith(SortKeyOrder).map { it.id })
        assertEquals(expected, rows.reversed().sortedWith(SortKeyOrder).map { it.id })
    }

    @Test
    fun sqliteSortsTheRowsAsKotlinDoes() {
        SQLiteDatabase.create(null).use { database ->
            database.execSQL("CREATE TABLE ordered (id TEXT NOT NULL, sort_key TEXT NOT NULL, PRIMARY KEY(id))")
            rows.forEach { database.execSQL("INSERT INTO ordered (id, sort_key) VALUES (?, ?)", arrayOf(it.id, it.key)) }
            val read = database.rawQuery("SELECT id FROM ordered ORDER BY sort_key, id", null).use { cursor ->
                buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
            }
            assertEquals(expected, read)
        }
    }

    @Test
    fun insertionsGetTheSharedKeys() {
        section("insertions").forEach { assertEquals(it.text("key"), SortKeys.between(it.bound("left"), it.bound("right")), "$it") }
    }

    @Test
    fun initialKeysAreTheSharedKeys() {
        section("initial").forEach { vector ->
            val keys = strings(vector.getValue("keys"))
            assertEquals(vector.text("count").toInt(), keys.size)
            assertEquals(keys, SortKeys.initial(keys.size))
        }
    }

    @Test
    fun repeatedInsertionsNextToEitherNeighborAlwaysFit() {
        val repeated = vectors.getValue("repeated").jsonObject
        for (keepLeft in listOf(true, false)) {
            var left = repeated.text("left")
            var right = repeated.text("right")
            repeat(repeated.text("count").toInt()) {
                val key = SortKeys.between(left, right)
                assertTrue(SortKeys.isValid(key) && left < key && key < right)
                if (keepLeft) right = key else left = key
            }
        }
    }

    @Test
    fun invalidBoundsAreRefused() {
        section("invalid").forEach {
            assertFailsWith<IllegalArgumentException>("$it") { SortKeys.between(it.bound("left"), it.bound("right")) }
        }
    }
}
