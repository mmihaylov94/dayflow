package app.dayflow.backup

import app.dayflow.data.BACKUP_ROOM_SCHEMA_VERSION
import kotlin.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * A deterministic stand-in for SHA-256 in shared tests: four FNV-1a 64-bit passes with different seeds, 64 lowercase
 * hex digits. Any byte change changes it, which is all the codec relies on.
 */
object FakeDigest : BackupDigest {
    override fun sha256Hex(bytes: ByteArray): String = (0 until 4).joinToString("") { pass ->
        var hash = -0x340d631b7bdddcdbL xor pass.toLong()
        bytes.forEach { byte ->
            hash = hash xor (byte.toLong() and 0xff)
            hash *= 0x100000001b3L
        }
        hash.toULong().toString(16).padStart(16, '0')
    }
}

val testMetadata = BackupMetadata(
    formatVersion = BackupFormat.VERSION,
    provisional = BackupFormat.PROVISIONAL,
    createdAt = Instant.parse("2026-12-13T10:15:00Z"),
    appVersion = BackupAppVersion("1.0", 1),
    roomSchemaVersion = BACKUP_ROOM_SCHEMA_VERSION,
)

fun task(
    id: String,
    seriesId: String? = null,
    occurrenceDate: String? = null,
    title: String = "Task $id",
    categoryId: String = "work_tasks",
    weekStart: String? = "2026-12-07",
    completedAt: Long? = null,
    reminderAt: String? = null,
    contentMode: String = "notes",
    priority: String = "medium",
    goalId: String? = null,
) = TaskRecord(
    id = id, title = title, categoryId = categoryId, notes = null, weekStart = weekStart, createdAt = 1_000,
    updatedAt = 2_000, completedAt = completedAt, dueDate = null, seriesId = seriesId, occurrenceDate = occurrenceDate,
    reminderAt = reminderAt, reopenedAt = null, contentMode = contentMode, priority = priority, plannedTime = null,
    goalId = goalId,
)

fun series(id: String, repeatRule: String = "weekly", weekdays: String? = null) = SeriesRecord(
    id = id, chainId = id, title = "Series $id", categoryId = "fitness", notes = null, repeatRule = repeatRule,
    anchorDate = "2026-12-07", startDate = "2026-12-07", untilDate = null, generatedThrough = "2026-12-20",
    createdAt = 1_000, updatedAt = 2_000, reminderOffsetDays = null, reminderTime = null, contentMode = "notes",
    weekdays = weekdays, dueOffsetDays = 0, priority = "high", plannedTime = null, endCount = 5,
).withRecoveredCountEnd() // a count is stored with the until it stands for, as the app writes it

fun subtask(id: String, taskId: String) = TaskChecklistItemRecord(
    id, taskId, "Subtask $id", 0, null, false, "list-src", "item-src", 1_000, 2_000,
)

fun seriesSubtask(id: String, seriesId: String) = SeriesChecklistItemRecord(
    id, seriesId, "Template $id", 0, null, null, 1_000, 2_000,
)

fun list(id: String, kind: String = "list") = ListRecord(id, "List $id", kind, 1_000, 2_000)

fun listItem(id: String, listId: String, linkedTaskId: String? = null) = ListItemRecord(
    id, listId, "Item $id", 0, null, linkedTaskId, 1_000, 2_000,
)

fun draft(categoryId: String = "work_tasks", targetTaskId: String? = null, goalId: String? = null) = DraftRecord(
    id = 1, targetTaskId = targetTaskId, newTaskId = "new-task", editorReturn = "week", detailReturn = null,
    listId = null, tab = "week", viewedWeek = "2026-12-07", title = "Draft ✏️", categoryId = categoryId, notes = "",
    contentMode = "checklist", weekStart = "2026-12-07", dueDate = null, repeatRule = null, weekdays = null,
    reminderAt = null, moreExpanded = true, initialCategoryId = "work_tasks", initialWeekStart = "2026-12-07",
    updatedAt = 3_000, checklistPending = false, priority = null, plannedTime = null, repeatEnd = null,
    repeatUntil = null, repeatCount = null, convertItemId = null, convertTaskId = null, goalId = goalId,
)

/** The six default categories (the seeded catalog's ids, names, icons, order and Plum). */
fun defaultCategoryRecords() = listOf(
    CategoryRecord("work_tasks", "Work Tasks", "work", 0, 1_000, 1_000),
    CategoryRecord("personal_development", "Personal Development", "eco", 1, 1_000, 1_000),
    CategoryRecord("fitness", "Fitness", "fitness_center", 2, 1_000, 1_000),
    CategoryRecord("events", "Events", "event", 3, 1_000, 1_000),
    CategoryRecord("shopping", "Shopping", "shopping_cart", 4, 1_000, 1_000),
    CategoryRecord("random", "Random", "auto_awesome", 5, 1_000, 1_000),
)

fun goal(id: String, kind: String = "linked_tasks", target: Long = 300, current: Long = 0, unit: String? = null) =
    GoalRecord(id, "Goal $id", kind, target, current, unit, 1_000, 2_000)

/** One row in every section, with non-ASCII and emoji text and every hard and soft link in place. */
fun populatedSnapshot() = BackupSnapshot(
    tasks = listOf(
        task("t1", title = "Café ☕ meeting — naïve façade", goalId = "g1"),
        task("t2", seriesId = "s1", occurrenceDate = "2026-12-08", reminderAt = "2026-12-08T09:30"),
        task("t3", completedAt = 5_000, title = "Done 🎉"),
    ),
    taskSeries = listOf(series("s1")),
    taskChecklistItems = listOf(subtask("c1", "t1")),
    seriesChecklistItems = listOf(seriesSubtask("sc1", "s1")),
    lists = listOf(list("l1"), list("l2", kind = "shopping")),
    listItems = listOf(listItem("li1", "l1", linkedTaskId = "t3"), listItem("li2", "l1", linkedTaskId = "gone")),
    legacyChecklistTrips = listOf(TripRecord("trip1", "l2", "preparing", 1_000, 2_000)),
    legacyChecklistTripItems = listOf(TripItemRecord("ti1", "trip-gone", null, "Milk 🥛", 0, false, null)),
    editorDraft = EditorDraftSection(
        draft = draft(),
        items = listOf(DraftItemRecord("di1", 0, "Draft item", null, null)),
        removedItems = listOf(DraftRemovedItemRecord("dr1", 0, 1, "Removed", null, null)),
    ),
    reminderDelivery = listOf(DeliveredMark("t2", "2026-12-08T09:30")),
    categories = defaultCategoryRecords() + CategoryRecord("user-1", "Работа", "label", 6, 1_500, 2_500, color = "teal"),
    collapsedCategories = listOf(CollapsedCategoryRecord("fitness")),
    appPreferences = listOf(AppPreferenceRecord("show_completed", "false")),
    goals = listOf(goal("g1"), goal("g2", kind = "numeric", target = 5_000, current = 450, unit = "km")),
)

/** No rows except the default catalog (a valid backup needs at least one category). */
val emptySnapshot = BackupSnapshot(
    emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(),
    EditorDraftSection(null, emptyList(), emptyList()), emptyList(),
    categories = defaultCategoryRecords(),
    collapsedCategories = emptyList(),
    appPreferences = emptyList(),
    goals = emptyList(),
)

private val testJson = Json { prettyPrint = false }

/** The encoded file's envelope as a JSON object. */
fun envelopeOf(bytes: ByteArray): JsonObject = testJson.parseToJsonElement(bytes.decodeToString()).jsonObject

/** The envelope's payload as a JSON object. */
fun payloadOf(envelope: JsonObject): JsonObject =
    testJson.parseToJsonElement(envelope.getValue("payload").jsonPrimitive.content).jsonObject

/** A file with [envelope] (re-serialized as is). */
fun fileOf(envelope: JsonObject): ByteArray = testJson.encodeToString(JsonElement.serializer(), envelope).encodeToByteArray()

/** [envelope] with its payload replaced by [payload] and a matching digest, so only the payload change is tested. */
fun withPayload(envelope: JsonObject, payload: JsonElement): JsonObject {
    val text = testJson.encodeToString(JsonElement.serializer(), payload)
    return JsonObject(
        envelope + mapOf(
            "payload" to JsonPrimitive(text),
            "payloadSha256" to JsonPrimitive(FakeDigest.sha256Hex(text.encodeToByteArray())),
        ),
    )
}

/** [obj] with [key] replaced by [value]. */
fun JsonObject.with(key: String, value: JsonElement): JsonObject = JsonObject(this + (key to value))

/** [obj] without [key]. */
fun JsonObject.without(key: String): JsonObject = JsonObject(this - key)
