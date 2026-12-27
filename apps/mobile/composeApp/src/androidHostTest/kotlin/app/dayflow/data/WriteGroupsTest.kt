package app.dayflow.data

import app.dayflow.task.CategoryId
import app.dayflow.task.RepeatEnd
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskPriority
import app.dayflow.testing.TestClock
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * What the planner's writes leave in the outbox: every step of [runPlannerScenario] with capture on, its group (or
 * none), the shape the server requires of that group, and that the entries reproduce the stored rows exactly.
 */
@RunWith(RobolectricTestRunner::class)
class WriteGroupsTest {
    private val databases = TestDatabases()
    private val clock = TestClock(Instant.parse("2026-12-07T09:00:00Z"))

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private fun Entry.intentObject(): JsonObject = Json.parseToJsonElement(checkNotNull(intent)).jsonObject

    private fun JsonObject.text(key: String): String? = getValue(key).jsonPrimitive.contentOrNull

    @Test
    fun everyWriteIsCapturedInItsGroup() = runTest {
        val database = databases.open(databases.newName())
        database.enableCapture()
        val before = database.liveRows()
        val groups = linkedMapOf<String, String>()

        runPlannerScenario(database, clock) { name, write ->
            val after = database.outbox().lastOrNull()?.seq ?: 0
            write()
            val entries = database.outbox(after)
            if (entries.isNotEmpty()) {
                assertEquals(1, entries.map { it.tx }.distinct().size, "$name is one transaction")
                assertEquals(1, entries.map { it.group to it.intent }.distinct().size, "$name is one group or none")
            }
            if (entries.firstOrNull()?.group != null) {
                val intent = entries.first().intentObject()
                groups[name] = "${intent.text("kind")}/${intent.text("type")}"
                assertServerAccepts(name, intent, entries)
            }
            assertEquals(database.liveRows(), database.replayOutbox(before), "the outbox reproduces the rows after $name")
        }

        assertEquals(
            mapOf(
                "switch to checklist" to "content/content_switch",
                "complete all" to "completion/complete",
                "untick reopens" to "completion/reopen",
                "complete all again" to "completion/complete",
                "reopen with subtasks" to "completion/reopen",
                "last tick completes" to "completion/complete",
                "convert subtask" to "convert/subtask_convert",
                "create series" to "series/series_create",
                "complete occurrence" to "completion/complete",
                "delete occurrence" to "delete/task_delete",
                "split series" to "series/series_split",
                "stop series" to "series/series_stop",
                "restart series" to "series/series_enable",
                "delete following" to "series/series_delete_following",
                "add a repeat" to "series/series_enable",
                "schedule item" to "schedule/item_schedule",
                "delete linked task" to "delete/task_delete",
                "delete task with subtasks" to "delete/task_delete",
                "delete list" to "delete/list_delete",
                "delete goal" to "delete/goal_delete",
                "delete unused category" to "delete/category_delete",
                "delete category" to "delete/category_delete",
            ),
            groups,
        )
        database.assertCaptureConsistent()
        val generated = database.outbox().filter { it.origin == "generated" }
        assertEquals(setOf("task", "task_checklist_item", "task_series"), generated.mapTo(mutableSetOf()) { it.entity })
        assertEquals(listOf("generated_through"), generated.filter { it.entity == "task_series" }.map { it.column }.distinct())
    }

    /** What the server requires of a group of each kind before it applies it. */
    private fun assertServerAccepts(name: String, intent: JsonObject, entries: List<Entry>) {
        val changes = entries.groupBy { it.entity to it.id }.mapValues { (_, all) -> all.map { it.kind }.toSet() }
        assertTrue(changes.values.none { "create" in it && "delete" in it }, "$name creates and deletes no row at once")
        when (intent.text("kind")) {
            "convert" -> {
                val removed = entries.filter { it.entity == "task_checklist_item" && it.kind == "delete" }
                assertEquals(listOf("p-copy"), removed.map { it.id }, name)
                assertEquals("t-pack", intent.text("sourceTaskId"), name)
                assertTrue(entries.any { it.entity == "task" && it.kind == "create" }, name)
            }
            "schedule" -> {
                assertEquals(setOf("task" to "create", "list_item" to "update"), entries.map { it.entity to it.kind }.toSet(), name)
                assertEquals(2, changes.size, name)
            }
            "content" -> assertTrue(entries.any { it.column == "content_mode" }, name)
            "completion" -> {
                assertTrue(entries.any { it.entity == "task" && it.column == "completed_at" }, name)
                assertTrue(entries.any { it.entity == "task_checklist_item" }, name)
            }
            "delete" -> assertTrue(entries.any { it.kind == "delete" }, name)
            "series" -> assertTrue(entries.any { it.entity == "task_series" }, name)
        }
    }

    @Test
    fun anIntentHoldsTheDraftWithoutItsChecklist() {
        val draft = TaskDraft(
            title = "Tea",
            categoryId = CategoryId("random"),
            notes = "hidden",
            weekStart = weekOf("2026-12-07"),
            dueDate = date("2026-12-08"),
            repeat = RepeatSchedule(RepeatRule.DAILY),
            reminderAt = at("2026-12-08T08:30"),
            contentMode = TaskContentMode.CHECKLIST,
            checklist = listOf(checklistDraftItem("Secret item")),
            priority = TaskPriority.HIGH,
            plannedTime = LocalTime(9, 0),
            repeatEnd = RepeatEnd.AfterCount(4),
        )
        val stored = buildJsonObject { putDraft(draft) }.getValue("draft").jsonObject
        assertEquals(
            Json.parseToJsonElement(
                """
                {"title": "Tea", "categoryId": "random", "contentMode": "checklist", "notes": null, "weekStart": "2026-12-07",
                 "dueDate": "2026-12-08", "plannedTime": "09:00", "reminderAt": "2026-12-08T08:30", "priority": "high",
                 "goalId": null, "repeat": {"rule": "daily", "weekdays": []}, "repeatEnd": {"kind": "count", "count": 4}}
                """,
            ),
            stored,
        )
        val until = buildJsonObject { putDraft(draft.copy(contentMode = TaskContentMode.NOTES, repeatEnd = RepeatEnd.OnDate(date("2026-12-20")))) }
            .getValue("draft").jsonObject
        assertEquals("hidden", until.text("notes"))
        assertEquals("""{"kind":"until","until":"2026-12-20"}""", until.getValue("repeatEnd").toString())
        val single = buildJsonObject { putDraft(draft.copy(repeat = null, repeatEnd = RepeatEnd.Never, notes = null, contentMode = TaskContentMode.NOTES)) }
        val padded = draft.copy(title = "  Tea ".padEnd(100_000), notes = " ".repeat(100_000), contentMode = TaskContentMode.NOTES)
        assertEquals(listOf("Tea", null), buildJsonObject { putDraft(padded) }.getValue("draft").jsonObject.let { listOf(it.text("title"), it.text("notes")) })
        assertEquals(JsonNull, single.getValue("draft").jsonObject.getValue("notes"))
        assertTrue("repeat" !in single.getValue("draft").jsonObject)
    }

    /** The server refuses an intent over 64 KiB; control characters are the longest text JSON makes of the notes limit. */
    @Test
    fun theLongestIntentFitsTheServersLimit() {
        listOf("\u0001", "\uD83C\uDF31", "Щ", "\"").forEach { character ->
            val draft = TaskDraft(character.repeat(200), CategoryId("c".repeat(64)), character.repeat(10_000), weekOf("2026-12-07"), date("2026-12-08"))
            val intent = WriteIntent(GroupKind.CONVERT, "subtask_convert", "t".repeat(64)) { putDraft(draft) }.toJson()
            assertTrue(intent.encodeToByteArray().size <= 64 * 1024, "${intent.encodeToByteArray().size} bytes of '$character'")
        }
    }
}
