package app.dayflow.backup

import app.dayflow.data.CategorySeed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/**
 * Format versions (D-146, AC-BR7, AC-BR9; post-v2 smoke fixes AC3.6, AC3.7): version 1, 2 and 3 files decode with their
 * own frozen classes, are checked for their own digest and counts, and upgrade explicitly (every category Plum in the first
 * two, no outcome goals in all three); version 4 files must carry every section and key; versions 0 and 5 are unsupported.
 */
class BackupVersionTest {
    private fun decode(bytes: ByteArray) = BackupCodec.decode(bytes, FakeDigest)

    private fun problemOf(bytes: ByteArray) = assertIs<BackupDecodeResult.Failed>(decode(bytes)).problem

    private val currentFile = BackupCodec.encode(populatedSnapshot(), testMetadata, FakeDigest)

    private val outcomeKeys = listOf("status", "description", "plan", "startDate", "targetDate")

    /** [sections] with the goals as versions 2 and 3 wrote them. */
    private fun withoutOutcomes(sections: JsonObject) =
        sections.with("goals", JsonArray(sections.getValue("goals").jsonArray.map { JsonObject(it.jsonObject - outcomeKeys.toSet()) }))

    /** A version 3 file with [snapshot]'s version 3 content: no goal has what an outcome has, schema 16. */
    private fun v3FileOf(snapshot: BackupSnapshot): ByteArray {
        val envelope = envelopeOf(BackupCodec.encode(snapshot, testMetadata, FakeDigest))
        val sections = withoutOutcomes(payloadOf(envelope).getValue("sections").jsonObject)
        return fileOf(
            withPayload(envelope, JsonObject(mapOf("sections" to sections)))
                .with("formatVersion", JsonPrimitive(3))
                .with("roomSchemaVersion", JsonPrimitive(16)),
        )
    }

    /** A version 2 file with [snapshot]'s version 2 content: every category without its color, schema 13. */
    private fun v2FileOf(snapshot: BackupSnapshot): ByteArray {
        val envelope = envelopeOf(BackupCodec.encode(snapshot, testMetadata, FakeDigest))
        val sections = withoutOutcomes(payloadOf(envelope).getValue("sections").jsonObject)
        val categories = JsonArray(sections.getValue("categories").jsonArray.map { JsonObject(it.jsonObject - "color") })
        return fileOf(
            withPayload(envelope, JsonObject(mapOf("sections" to sections.with("categories", categories))))
                .with("formatVersion", JsonPrimitive(2))
                .with("roomSchemaVersion", JsonPrimitive(13)),
        )
    }

    /** A version 1 file with [snapshot]'s version 1 content (no new sections, no goal ids). */
    private fun v1FileOf(snapshot: BackupSnapshot): ByteArray {
        val envelope = envelopeOf(BackupCodec.encode(snapshot, testMetadata, FakeDigest))
        val sections = payloadOf(envelope).getValue("sections").jsonObject
        val v2Sections = BackupSection.entries.filter { it.requiredSince == 2 }.map { it.key }.toSet()
        fun withoutGoal(row: JsonElement) = JsonObject(row.jsonObject - "goalId")
        val v1Sections = JsonObject(
            (sections - v2Sections).mapValues { (name, value) ->
                when (name) {
                    "tasks" -> JsonArray(value.jsonArray.map(::withoutGoal))
                    "editorDraft" -> {
                        val draft = value.jsonObject.getValue("draft")
                        JsonObject(value.jsonObject + ("draft" to if (draft is JsonNull) draft else withoutGoal(draft)))
                    }
                    else -> value
                }
            },
        )
        val counts = JsonObject(envelope.getValue("counts").jsonObject - v2Sections)
        return fileOf(
            withPayload(envelope, JsonObject(mapOf("sections" to v1Sections)))
                .with("formatVersion", JsonPrimitive(1))
                .with("provisional", JsonPrimitive(true))
                .with("roomSchemaVersion", JsonPrimitive(11))
                .with("counts", counts),
        )
    }

    @Test
    fun aVersion1FileUpgradesWithTheDefaultCatalogAndNoGoalsOrPreferences() {
        val decoded = assertIs<BackupDecodeResult.Decoded>(decode(v1FileOf(populatedSnapshot())))
        assertEquals(1, decoded.metadata.formatVersion)
        val stamp = testMetadata.createdAt.toEpochMilliseconds()
        assertEquals(
            CategorySeed.defaults.mapIndexed { i, (id, name, icon) -> CategoryRecord(id, name, icon.key, i, stamp, stamp) },
            decoded.snapshot.categories,
        )
        assertTrue(decoded.snapshot.collapsedCategories.isEmpty())
        assertTrue(decoded.snapshot.appPreferences.isEmpty())
        assertTrue(decoded.snapshot.goals.isEmpty())
        assertTrue(decoded.snapshot.tasks.all { it.goalId == null })
        assertEquals(null, decoded.snapshot.editorDraft.draft?.goalId)
        val expected = populatedSnapshot()
        assertEquals(expected.tasks.map { it.copy(goalId = null) }, decoded.snapshot.tasks)
        assertEquals(expected.taskSeries, decoded.snapshot.taskSeries)
        assertEquals(expected.listItems, decoded.snapshot.listItems)
        assertEquals(expected.reminderDelivery, decoded.snapshot.reminderDelivery)
        assertIs<BackupValidation.Valid>(validateBackup(decoded.snapshot))
    }

    @Test
    fun aVersion1FileWithAVersion2KeyIsRejected() {
        val envelope = envelopeOf(v1FileOf(populatedSnapshot()))
        val payload = payloadOf(envelope)
        val sections = payload.getValue("sections").jsonObject.with("goals", JsonArray(emptyList()))
        val problem = problemOf(fileOf(withPayload(envelope, payload.with("sections", sections))))
        assertEquals(BackupProblem.InvalidContent("goals", "sections.goals: unknown key"), problem)
    }

    /** AC3.6: a version 2 file decodes with its frozen classes and every category gets Plum; nothing else changes. */
    @Test
    fun aVersion2FileUpgradesWithPlumOnEveryCategory() {
        val decoded = assertIs<BackupDecodeResult.Decoded>(decode(v2FileOf(populatedSnapshot())))
        assertEquals(2, decoded.metadata.formatVersion)
        assertEquals(13, decoded.metadata.roomSchemaVersion)
        val expected = populatedSnapshot()
        assertEquals(expected.copy(categories = expected.categories.map { it.copy(color = "plum") }), decoded.snapshot)
        assertTrue(decoded.snapshot.categories.all { it.color == "plum" }, "the teal of the source is not in a version 2 file")
        assertIs<BackupValidation.Valid>(validateBackup(decoded.snapshot))
    }

    /** AC3.7: version 2 is strict: a version 3 key (a category color) in it is an unknown key. */
    @Test
    fun aVersion2FileWithAColorKeyIsRejected() {
        val envelope = envelopeOf(v2FileOf(populatedSnapshot()))
        val payload = payloadOf(envelope)
        val sections = payload.getValue("sections").jsonObject
        val categories = sections.getValue("categories").jsonArray
        val colored = JsonArray(listOf(categories[0].jsonObject.with("color", JsonPrimitive("plum"))) + categories.drop(1))
        val problem = problemOf(fileOf(withPayload(envelope, payload.with("sections", sections.with("categories", colored)))))
        assertEquals(BackupProblem.InvalidContent("categories", "sections.categories.[0].color: unknown key"), problem)
    }

    /** AC3.7: a version 3 file without colors (a version 2 payload relabelled) is refused, not upgraded. */
    @Test
    fun aVersion3FileWithoutColorsIsRejected() {
        val relabelled = envelopeOf(v2FileOf(populatedSnapshot())).with("formatVersion", JsonPrimitive(3))
        assertEquals(
            BackupProblem.InvalidContent("categories", "sections.categories.[0].color: missing key"),
            problemOf(fileOf(relabelled)),
        )
    }

    /** A version 3 file decodes with its frozen classes; its goals are no outcomes and everything else stays. */
    @Test
    fun aVersion3FileUpgradesWithoutOutcomes() {
        val decoded = assertIs<BackupDecodeResult.Decoded>(decode(v3FileOf(populatedSnapshot())))
        assertEquals(3 to 16, decoded.metadata.formatVersion to decoded.metadata.roomSchemaVersion)
        assertEquals(populatedSnapshot(), decoded.snapshot)
        assertTrue(decoded.snapshot.goals.all { it.status == "active" && it.description == null && it.plan == null && it.startDate == null && it.targetDate == null })
        assertIs<BackupValidation.Valid>(validateBackup(decoded.snapshot))
    }

    /** D-220: version 3 had no custom colors, so a text that looks like one is only an unknown key and is kept. */
    @Test
    fun aVersion3FileKeepsAnyColorText() {
        listOf("#3ab", "#3A7BD5", "ultraviolet").forEach { color ->
            val source = populatedSnapshot().let { s -> s.copy(categories = s.categories.map { it.copy(color = color) }) }
            val decoded = assertIs<BackupDecodeResult.Decoded>(decode(v3FileOf(source)))
            assertEquals(source, decoded.snapshot)
            assertIs<BackupValidation.Valid>(validateBackup(decoded.snapshot, decoded.metadata.formatVersion))
        }
    }

    /** Version 3 is strict: a version 4 key is unknown in it. An outcome cannot hide in it either. */
    @Test
    fun aVersion3FileWithAVersion4KeyOrAnOutcomeIsRejected() {
        val envelope = envelopeOf(v3FileOf(populatedSnapshot()))
        val payload = payloadOf(envelope)
        val sections = payload.getValue("sections").jsonObject
        val goals = sections.getValue("goals").jsonArray
        outcomeKeys.forEach { key ->
            val edited = sections.with("goals", JsonArray(listOf(goals[0].jsonObject.with(key, JsonPrimitive("active"))) + goals.drop(1)))
            assertEquals(
                BackupProblem.InvalidContent("goals", "sections.goals.[0].$key: unknown key"),
                problemOf(fileOf(withPayload(envelope, payload.with("sections", edited)))),
            )
        }
    }

    /** A version 4 file without the goal keys (a version 3 payload relabelled) is refused, not upgraded; no key has a default. */
    @Test
    fun aVersion4FileMissingAGoalKeyIsRejected() {
        val relabelled = envelopeOf(v3FileOf(populatedSnapshot())).with("formatVersion", JsonPrimitive(4))
        assertEquals(BackupProblem.InvalidContent("goals", "sections.goals.[0].status: missing key"), problemOf(fileOf(relabelled)))

        val envelope = envelopeOf(currentFile)
        val payload = payloadOf(envelope)
        val sections = payload.getValue("sections").jsonObject
        val goals = sections.getValue("goals").jsonArray
        fun withGoal(goal: JsonObject) = fileOf(withPayload(envelope, payload.with("sections", sections.with("goals", JsonArray(listOf(goal) + goals.drop(1))))))
        outcomeKeys.forEach { key ->
            assertEquals(BackupProblem.InvalidContent("goals", "sections.goals.[0].$key: missing key"), problemOf(withGoal(goals[0].jsonObject.without(key))))
        }
        assertEquals(
            BackupProblem.InvalidContent("goals", "sections.goals.[0].status: a value other than null is required"),
            problemOf(withGoal(goals[0].jsonObject.with("status", JsonNull))),
        )
        listOf("startDate", "targetDate").forEach { assertEquals(JsonNull, goals[0].jsonObject[it], "null is written") }
    }

    /** AC3.6: a version 2 file's digest and counts are checked on its own sections, before the upgrade. */
    @Test
    fun aVersion2FilesDigestAndCountsAreCheckedBeforeTheUpgrade() {
        val envelope = envelopeOf(v2FileOf(populatedSnapshot()))
        val counts = envelope.getValue("counts").jsonObject
        assertEquals(BackupFileCountsKeys, counts.keys.toList(), "the version 2 counts are the frozen ones")
        assertEquals(
            BackupProblem.IntegrityMismatch,
            problemOf(fileOf(envelope.with("counts", counts.with("categories", JsonPrimitive(6))))),
        )
        val payload = (envelope.getValue("payload") as JsonPrimitive).content
        assertEquals(
            BackupProblem.IntegrityMismatch,
            problemOf(fileOf(envelope.with("payload", JsonPrimitive(payload.replace("Работа", "Работи"))))),
        )
        assertEquals(
            BackupProblem.InvalidContent("envelope", "counts.extra: unknown key"),
            problemOf(fileOf(envelope.with("counts", counts.with("extra", JsonPrimitive(0))))),
        )
    }

    @Test
    fun aVersion2FileMissingANewSectionOrKeyIsRejected() {
        val envelope = envelopeOf(v2FileOf(populatedSnapshot()))
        val payload = payloadOf(envelope)
        val sections = payload.getValue("sections").jsonObject
        listOf("categories", "collapsedCategories", "appPreferences", "goals").forEach { section ->
            val problem = problemOf(fileOf(withPayload(envelope, payload.with("sections", sections.without(section)))))
            assertEquals(BackupProblem.InvalidContent(section, "sections.$section: missing key"), problem)
        }
        val tasks = sections.getValue("tasks").jsonArray
        val noGoal = JsonArray(listOf(JsonObject(tasks[0].jsonObject - "goalId")) + tasks.drop(1))
        val problem = problemOf(fileOf(withPayload(envelope, payload.with("sections", sections.with("tasks", noGoal)))))
        assertEquals(BackupProblem.InvalidContent("tasks", "sections.tasks.[0].goalId: missing key"), problem)
    }

    @Test
    fun derivedKeysAreNotWritten() {
        val sections = payloadOf(envelopeOf(currentFile)).getValue("sections").jsonObject
        assertTrue(sections.getValue("tasks").jsonArray.none { "titleKey" in it.jsonObject || "notesKey" in it.jsonObject })
        assertTrue(sections.getValue("categories").jsonArray.none { "nameKey" in it.jsonObject })
        assertTrue(sections.getValue("taskChecklistItems").jsonArray.none { "titleKey" in it.jsonObject })
    }

    @Test
    fun versions0And5AreUnsupported() {
        val envelope = envelopeOf(currentFile)
        assertEquals(4, BackupFormat.VERSION)
        assertEquals(1, BackupFormat.MIN_READ_VERSION)
        assertEquals(
            BackupProblem.UnsupportedVersion(0, newer = false),
            problemOf(fileOf(envelope.with("formatVersion", JsonPrimitive(0)))),
        )
        assertEquals(
            BackupProblem.UnsupportedVersion(5, newer = true),
            problemOf(fileOf(envelope.with("formatVersion", JsonPrimitive(5)))),
        )
    }

    private companion object {
        /** The version 2 envelope count keys, in order (as written on schema 13). */
        val BackupFileCountsKeys = listOf(
            "tasks", "taskSeries", "taskChecklistItems", "seriesChecklistItems", "lists", "listItems",
            "legacyChecklistTrips", "legacyChecklistTripItems", "editorDraft", "editorDraftItems",
            "editorDraftRemovedItems", "reminderDelivery", "categories", "collapsedCategories", "appPreferences", "goals",
        )
    }

    @Test
    fun goalAmountsAreWholeHundredthsInTheFile() {
        val goals = payloadOf(envelopeOf(currentFile)).getValue("sections").jsonObject.getValue("goals").jsonArray
        val numeric = goals.first { it.jsonObject["kind"] == JsonPrimitive("numeric") }.jsonObject
        assertEquals(JsonPrimitive(450), numeric["currentHundredths"])
        assertEquals(JsonPrimitive(5_000), numeric["targetHundredths"])
    }
}
