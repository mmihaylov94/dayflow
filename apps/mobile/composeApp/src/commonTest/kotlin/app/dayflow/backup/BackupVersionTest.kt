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
 * Format versions (D-146, AC-BR7, AC-BR9): version 1 files decode with their frozen classes and upgrade explicitly;
 * version 2 files must carry every section and key; versions 0 and 3 are unsupported.
 */
class BackupVersionTest {
    private fun decode(bytes: ByteArray) = BackupCodec.decode(bytes, FakeDigest)

    private fun problemOf(bytes: ByteArray) = assertIs<BackupDecodeResult.Failed>(decode(bytes)).problem

    private val v2File = BackupCodec.encode(populatedSnapshot(), testMetadata, FakeDigest)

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

    @Test
    fun aVersion2FileMissingANewSectionOrKeyIsRejected() {
        val envelope = envelopeOf(v2File)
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
        val sections = payloadOf(envelopeOf(v2File)).getValue("sections").jsonObject
        assertTrue(sections.getValue("tasks").jsonArray.none { "titleKey" in it.jsonObject || "notesKey" in it.jsonObject })
        assertTrue(sections.getValue("categories").jsonArray.none { "nameKey" in it.jsonObject })
        assertTrue(sections.getValue("taskChecklistItems").jsonArray.none { "titleKey" in it.jsonObject })
    }

    @Test
    fun versions0And3AreUnsupported() {
        val envelope = envelopeOf(v2File)
        assertEquals(
            BackupProblem.UnsupportedVersion(0, newer = false),
            problemOf(fileOf(envelope.with("formatVersion", JsonPrimitive(0)))),
        )
        assertEquals(
            BackupProblem.UnsupportedVersion(3, newer = true),
            problemOf(fileOf(envelope.with("formatVersion", JsonPrimitive(3)))),
        )
    }

    @Test
    fun goalAmountsAreWholeHundredthsInTheFile() {
        val goals = payloadOf(envelopeOf(v2File)).getValue("sections").jsonObject.getValue("goals").jsonArray
        val numeric = goals.first { it.jsonObject["kind"] == JsonPrimitive("numeric") }.jsonObject
        assertEquals(JsonPrimitive(450), numeric["currentHundredths"])
        assertEquals(JsonPrimitive(5_000), numeric["targetHundredths"])
    }
}
