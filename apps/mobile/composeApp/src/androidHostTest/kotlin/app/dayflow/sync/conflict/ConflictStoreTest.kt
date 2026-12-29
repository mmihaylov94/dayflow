package app.dayflow.sync.conflict

import app.dayflow.data.DataEpochCounter
import app.dayflow.data.PlannerWriter
import app.dayflow.data.TestDatabases
import app.dayflow.data.WriteOrigin
import app.dayflow.data.exec
import app.dayflow.data.rawRows
import app.dayflow.sync.RowKey
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.push.UnitChange
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ConflictStoreTest {
    private val databases = TestDatabases()
    private val database by lazy { databases.open(databases.newName()) }
    private val store by lazy { RoomConflictStore(database) }

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private val task = RowKey(SyncEntity.TASK, "task")
    private val step = RowKey(SyncEntity.TASK_ITEM, "step")
    private val otherStep = RowKey(SyncEntity.TASK_ITEM, "other step")

    private fun text(value: String): JsonElement = JsonPrimitive(value)

    private fun entry(
        id: String,
        kind: ConflictKind,
        key: RowKey = task,
        unit: String? = null,
        local: JsonElement? = null,
        server: JsonElement? = null,
        snapshot: RowSnapshot? = null,
        intent: JsonObject? = null,
        at: Long = 1,
    ) = ConflictEntry(id, kind, "code", key, unit, local, server, snapshot, null, intent, Instant.fromEpochMilliseconds(at))

    private suspend fun put(entry: ConflictEntry) =
        PlannerWriter(database, DataEpochCounter()).write(WriteOrigin.REMOTE) { store.put(this, entry) }

    private suspend fun all() = store.observe().first()

    private fun removed(id: String, key: RowKey, title: String, at: Long, vararg others: RowKey): ConflictEntry {
        fun values(row: RowKey) = JsonObject(
            mapOf("title" to text(title)) + if (row.entity == SyncEntity.TASK_ITEM) mapOf("task_id" to text(task.id)) else mapOf("series_id" to JsonNull),
        )
        return entry(id, ConflictKind.DELETED, key, snapshot = RowSnapshot(key, (listOf(key) + others).associateWith(::values)), at = at)
    }

    @Test
    fun everyKindOfEntryRoundTrips() = runBlocking {
        val values = JsonObject(
            mapOf(
                "title" to text("Кафе \"☕\"\n{}"),
                "notes" to JsonNull,
                "checked" to JsonPrimitive(true),
                "count" to JsonPrimitive(12),
                "list" to JsonArray(listOf(text("null"), JsonNull)),
            ),
        )
        val change = IntendedChange(
            declared = JsonObject(mapOf("type" to text("task_save"))),
            ops = listOf(
                IntendedOp(task, "update", units = mapOf("title" to UnitChange(text("a"), text("b")), "notes" to UnitChange(JsonNull, text("true")))),
                IntendedOp(step, "create", values = values),
                IntendedOp(otherStep, "delete", base = values),
            ),
            txSeqs = setOf(4, 9),
        )
        val expected = ConflictKind.entries.mapIndexed { index, kind ->
            entry(
                "$index", kind, RowKey(SyncEntity.entries[index], "row $index"), "unit", JsonNull, values,
                RowSnapshot(task, mapOf(task to values, step to JsonObject(emptyMap()))), change.toJson(), index.toLong(),
            ).copy(groupId = "group")
        } + entry("bare", ConflictKind.NOTICE, at = 100)
        expected.forEach { put(it) }

        assertEquals(expected, all())
        assertEquals(expected.first(), store.find("0"))
        assertEquals(change, IntendedChange.from(store.find("0")?.intent))
        assertNull(store.find("none"))
    }

    @Test
    fun aUnitHasOneOpenEntry() = runBlocking {
        put(entry("first", ConflictKind.FIELD, unit = "title", local = text("a"), server = text("b"), at = 1))
        put(entry("notes", ConflictKind.FIELD, unit = "notes", local = text("a"), server = text("b"), at = 2))
        assertEquals("first", put(entry("second", ConflictKind.FIELD, unit = "title", local = text("c"), server = text("d"), at = 3)))
        assertEquals(
            listOf(entry("first", ConflictKind.FIELD, unit = "title", local = text("c"), server = text("d"), at = 1), checkNotNull(store.find("notes"))),
            all(),
        )
    }

    @Test
    fun aRowAndItsChildrenHaveOneDeletedEntry() = runBlocking {
        put(removed("child", step, "First", 1))
        put(removed("other child", otherStep, "First", 2))
        assertEquals(2, all().size, "two children of a row that is still there are two questions")

        assertEquals("child", put(removed("parent", task, "Second", 3, step)))

        val entry = all().single()
        assertEquals(Triple("child", task, 1L), Triple(entry.id, entry.key, entry.createdAt.toEpochMilliseconds()))
        assertEquals(task, entry.snapshot?.root)
        assertEquals(setOf(task, step, otherStep), entry.snapshot?.rows?.keys)
        assertEquals(text("Second"), entry.snapshot?.rows?.get(step)?.get("title"), "the newest values win")
        assertEquals(text("First"), entry.snapshot?.rows?.get(otherStep)?.get("title"), "and nothing is lost")
    }

    @Test
    fun aChildJoinsTheEntryOfItsParent() = runBlocking {
        put(removed("parent", task, "First", 1))
        put(removed("child", step, "Second", 2))
        val entry = all().single()
        assertEquals("parent" to task, entry.id to entry.key)
        assertEquals(setOf(task, step), entry.snapshot?.rows?.keys)
    }

    @Test
    fun otherKindsAreNeverMerged() = runBlocking {
        (ConflictKind.entries - ConflictKind.FIELD - ConflictKind.DELETED).forEach { kind ->
            put(entry("$kind 1", kind))
            put(entry("$kind 2", kind))
        }
        assertEquals(12, all().size)
    }

    @Test
    fun anEntryIsReplacedByItsIdAndClosed() = runBlocking {
        put(entry("one", ConflictKind.INVALID, at = 1))
        put(entry("one", ConflictKind.INVALID, local = text("later"), at = 5))
        assertEquals(entry("one", ConflictKind.INVALID, local = text("later"), at = 1), all().single())
        PlannerWriter(database, DataEpochCounter()).write(WriteOrigin.REMOTE) { store.close(this, "one") }
        assertEquals(emptyList(), all())
    }

    @Test
    fun onlyInvalidEntriesParkTransactions() = runBlocking {
        val parked = IntendedChange(null, emptyList(), setOf(7, 3)).toJson()
        put(entry("parked", ConflictKind.INVALID, intent = parked))
        put(entry("answered", ConflictKind.INVALID, intent = IntendedChange(null, emptyList()).toJson()))
        put(entry("invariant", ConflictKind.INVARIANT, intent = parked))
        assertEquals(mapOf("parked" to setOf(3L, 7L)), store.parkedTxSeqs())
    }

    // Stored text that this version cannot read.

    private val sound = mapOf(
        "kind" to "'field'", "entity" to "'task'", "column_name" to "'title'", "local_value" to "'\"a\"'", "server_value" to "'\"b\"'",
        "snapshot" to """'{"v":1,"root":{"entity":"task","id":"task"},"rows":[]}'""", "intent" to """'{"v":1,"ops":[]}'""",
    )

    private suspend fun insert(id: String, columns: Map<String, String>) = database.exec(
        "INSERT INTO sync_conflicts (id, entity_id, created_at, ${columns.keys.joinToString()}) VALUES ('$id', 'task', 1, ${columns.values.joinToString()})",
    )

    @Test
    fun damagedOrLaterTextGivesAGenericEntry() = runBlocking {
        insert("sound", sound)
        assertEquals(ConflictKind.FIELD, assertNotNull(store.find("sound")).kind)
        val damaged = listOf(
            "kind" to "later_kind",
            "entity" to "later_entity",
            "local_value" to "",
            "local_value" to "bare",
            "server_value" to "{\"a\":",
            "server_value" to "{\"a\":bare}",
            "snapshot" to "[]",
            "snapshot" to "{\"v\":1}",
            "snapshot" to """{"v":2,"root":{"entity":"task","id":"task"},"rows":[]}""",
            "snapshot" to """{"root":{"entity":"task","id":"task"},"rows":[]}""",
            "snapshot" to """{"v":1,"root":{"entity":"later","id":"task"},"rows":[]}""",
            "snapshot" to """{"v":1,"root":{"entity":"task","id":"task"},"rows":{}}""",
            "snapshot" to """{"v":1,"root":{"entity":"task","id":"task"},"rows":[{"entity":"task","id":"task","values":[]}]}""",
            "intent" to "null",
            "intent" to "{\"v\":9}",
            "intent" to "{\"v\":1",
        )
        damaged.forEachIndexed { index, (column, text) -> insert("$index", sound + (column to "'$text'")) }

        assertEquals(damaged.size + 1, all().size)
        damaged.forEachIndexed { index, case ->
            val entry = assertNotNull(store.find("$index"), "$case")
            assertEquals(ConflictKind.INVALID to UNREADABLE_ENTRY, entry.kind to entry.code, "$case")
            assertEquals(listOf(null, null, null, null, null), listOf(entry.unit, entry.local, entry.server, entry.snapshot, entry.intent), "$case")
        }
        assertEquals(emptyMap(), store.parkedTxSeqs())
    }

    @Test
    fun aMergeNeverOverwritesTextItCannotRead() = runBlocking {
        insert("damaged", sound + ("local_value" to "'bare'"))
        val before = database.rawRows("SELECT * FROM sync_conflicts")
        assertEquals("new", put(entry("new", ConflictKind.FIELD, unit = "title", local = text("a"), server = text("b"))))
        assertEquals(before, database.rawRows("SELECT * FROM sync_conflicts WHERE id = 'damaged'"))
    }

    @Test
    fun anIntentWithAnUnreadableOperationIsNotUsedInPart() {
        val op = """{"entity":"task","id":"a","kind":"update","fields":{"title":{"from":"a","to":"b"}}}"""
        fun change(second: String) = IntendedChange.from(ConflictPayloads.intent("""{"v":1,"ops":[$op,$second]}"""))
        assertEquals(2, change(op)?.ops?.size)
        listOf(
            "1", """{"entity":"later","id":"a","kind":"update"}""", """{"entity":"task","id":"a"}""",
            """{"entity":"task","id":"a","kind":"update","fields":{"title":{"from":"a"}}}""", """{"entity":"task","id":"a","kind":"create","values":[]}""",
        ).forEach { assertNull(change(it), it) }
        assertNull(IntendedChange.from(null))
        assertNull(IntendedChange.from(JsonObject(emptyMap())))
    }
}
