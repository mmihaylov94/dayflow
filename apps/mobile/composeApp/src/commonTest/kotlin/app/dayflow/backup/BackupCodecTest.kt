package app.dayflow.backup

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/** The backup file codec: round trip, strict decoding and every envelope failure (AC-BR2, AC-BR7). */
class BackupCodecTest {
    private val file = BackupCodec.encode(populatedSnapshot(), testMetadata, FakeDigest)

    private fun decode(bytes: ByteArray) = BackupCodec.decode(bytes, FakeDigest)

    private fun problemOf(bytes: ByteArray): BackupProblem = assertIs<BackupDecodeResult.Failed>(decode(bytes)).problem

    @Test
    fun aSnapshotRoundTripsExactlyIncludingNonAsciiAndEmoji() {
        val decoded = assertIs<BackupDecodeResult.Decoded>(decode(file))
        assertEquals(populatedSnapshot(), decoded.snapshot)
        assertEquals(testMetadata, decoded.metadata)
        assertEquals("Café ☕ meeting — naïve façade", decoded.snapshot.tasks.first().title)
    }

    @Test
    fun theEnvelopeCarriesFormatVersionCountsAndTheDigestOfThePayloadBytes() {
        val envelope = envelopeOf(file)
        assertEquals(
            listOf(
                "format", "formatVersion", "provisional", "createdAt", "app", "roomSchemaVersion", "counts",
                "payloadSha256", "payload",
            ),
            envelope.keys.toList(),
        )
        assertEquals(JsonPrimitive(BackupFormat.ID), envelope["format"])
        assertEquals(JsonPrimitive(4), envelope["formatVersion"])
        assertEquals(JsonPrimitive(false), envelope["provisional"])
        assertEquals(JsonPrimitive("2026-12-13T10:15:00Z"), envelope["createdAt"])
        val payload = (envelope.getValue("payload") as JsonPrimitive).content
        assertEquals(JsonPrimitive(FakeDigest.sha256Hex(payload.encodeToByteArray())), envelope["payloadSha256"])
        val counts = envelope.getValue("counts").jsonObject
        assertEquals(JsonPrimitive(3), counts["tasks"])
        assertEquals(JsonPrimitive(1), counts["editorDraft"])
        assertEquals(JsonPrimitive(1), counts["reminderDelivery"])
        assertEquals(BackupSection.entries.map { it.key }, payloadOf(envelope).getValue("sections").jsonObject.keys.toList())
    }

    @Test
    fun nullsAreWrittenExplicitly() {
        val firstTask = payloadOf(envelopeOf(file)).getValue("sections").jsonObject.getValue("tasks").jsonArray[0].jsonObject
        assertEquals(JsonNull, firstTask["notes"])
        assertEquals(JsonNull, firstTask["seriesId"])
    }

    @Test
    fun anEmptySnapshotRoundTrips() {
        val bytes = BackupCodec.encode(emptySnapshot, testMetadata, FakeDigest)
        assertEquals(emptySnapshot, assertIs<BackupDecodeResult.Decoded>(decode(bytes)).snapshot)
    }

    @Test
    fun aFileCutShortAnywhereIsTruncated() {
        listOf(1, 10, file.size / 3, file.size / 2, file.size - 2, file.size - 1).forEach { length ->
            assertEquals(BackupProblem.Truncated, problemOf(file.copyOf(length)), "cut at $length")
        }
        assertEquals(BackupProblem.Truncated, problemOf(ByteArray(0)))
        assertEquals(BackupProblem.Truncated, problemOf("  \n".encodeToByteArray()))
    }

    @Test
    fun brokenJsonThatLooksCompleteIsCorrupt() {
        val text = file.decodeToString()
        val broken = text.replaceFirst("\"formatVersion\": 4", "\"formatVersion\": 4,,")
        assertEquals(BackupProblem.Corrupt, problemOf(broken.encodeToByteArray()))
    }

    @Test
    fun otherFilesAreNotABackup() {
        assertEquals(BackupProblem.NotABackup, problemOf("hello".encodeToByteArray()))
        assertEquals(BackupProblem.NotABackup, problemOf(byteArrayOf(0x25, 0x50, 0x44, 0x46, 0x2d)))
        assertEquals(BackupProblem.NotABackup, problemOf("[1, 2]".encodeToByteArray()))
        assertEquals(BackupProblem.NotABackup, problemOf("""{"name": "x"}""".encodeToByteArray()))
        assertEquals(BackupProblem.NotABackup, problemOf(fileOf(envelopeOf(file).with("format", JsonPrimitive("other")))))
        assertEquals(BackupProblem.NotABackup, problemOf(fileOf(envelopeOf(file).with("format", JsonPrimitive(1)))))
    }

    @Test
    fun aLeadingByteOrderMarkIsAccepted() {
        val withBom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + file
        assertIs<BackupDecodeResult.Decoded>(decode(withBom))
    }

    @Test
    fun aNewerVersionIsUnsupportedEvenWithUnknownKeys() {
        val newer = envelopeOf(file).with("formatVersion", JsonPrimitive(5)).with("tags", JsonArray(emptyList()))
        assertEquals(BackupProblem.UnsupportedVersion(5, newer = true), problemOf(fileOf(newer)))
    }

    @Test
    fun anOlderVersionIsUnsupported() {
        val older = envelopeOf(file).with("formatVersion", JsonPrimitive(0))
        assertEquals(BackupProblem.UnsupportedVersion(0, newer = false), problemOf(fileOf(older)))
    }

    @Test
    fun aMissingOrNonNumericVersionIsInvalid() {
        assertIs<BackupProblem.InvalidContent>(problemOf(fileOf(envelopeOf(file).without("formatVersion"))))
        assertIs<BackupProblem.InvalidContent>(problemOf(fileOf(envelopeOf(file).with("formatVersion", JsonPrimitive("1")))))
    }

    @Test
    fun theProvisionalFlagMayBeEitherValue() {
        assertIs<BackupDecodeResult.Decoded>(decode(fileOf(envelopeOf(file).with("provisional", JsonPrimitive(false)))))
    }

    @Test
    fun aChangedPayloadIsAnIntegrityMismatch() {
        val envelope = envelopeOf(file)
        val payload = (envelope.getValue("payload") as JsonPrimitive).content
        val tampered = envelope.with("payload", JsonPrimitive(payload.replace("Café", "Cafe")))
        assertEquals(BackupProblem.IntegrityMismatch, problemOf(fileOf(tampered)))
        assertEquals(
            BackupProblem.IntegrityMismatch,
            problemOf(fileOf(envelope.with("payloadSha256", JsonPrimitive("0".repeat(64))))),
        )
    }

    @Test
    fun countsThatDoNotMatchThePayloadAreAnIntegrityMismatch() {
        val envelope = envelopeOf(file)
        val counts = envelope.getValue("counts").jsonObject.with("tasks", JsonPrimitive(4))
        assertEquals(BackupProblem.IntegrityMismatch, problemOf(fileOf(envelope.with("counts", counts))))
    }

    @Test
    fun anUnknownEnvelopeKeyIsInvalidContent() {
        val problem = problemOf(fileOf(envelopeOf(file).with("extra", JsonPrimitive(1))))
        assertEquals(BackupProblem.InvalidContent("envelope", "extra: unknown key"), problem)
    }

    @Test
    fun anUnreadableCreationTimeIsInvalidContent() {
        val problem = problemOf(fileOf(envelopeOf(file).with("createdAt", JsonPrimitive("yesterday"))))
        assertIs<BackupProblem.InvalidContent>(problem)
    }

    @Test
    fun anUnknownSectionIsRejectedWithItsName() {
        val envelope = envelopeOf(file)
        val payload = payloadOf(envelope)
        val sections = payload.getValue("sections").jsonObject.with("tags", JsonArray(emptyList()))
        val problem = problemOf(fileOf(withPayload(envelope, payload.with("sections", sections))))
        assertEquals(BackupProblem.InvalidContent("tags", "sections.tags: unknown key"), problem)
    }

    @Test
    fun everyMissingCoreSectionIsRejectedWithItsName() {
        val envelope = envelopeOf(file)
        val payload = payloadOf(envelope)
        val sections = payload.getValue("sections").jsonObject
        BackupSection.entries.forEach { section ->
            val problem = problemOf(fileOf(withPayload(envelope, payload.with("sections", sections.without(section.key)))))
            assertEquals(BackupProblem.InvalidContent(section.key, "sections.${section.key}: missing key"), problem)
        }
    }

    /** M2: every core key of every row type, the draft section and the envelope is required. */
    @Test
    fun removingAnyCoreKeyFailsDecoding() {
        val envelope = envelopeOf(file)
        val payload = payloadOf(envelope)
        val sections = payload.getValue("sections").jsonObject
        var checked = 0
        fun check(section: String, edited: JsonObject) {
            val problem = problemOf(fileOf(withPayload(envelope, payload.with("sections", edited))))
            assertIs<BackupProblem.InvalidContent>(problem, "$section: $problem")
            assertEquals(section, problem.section)
            assertTrue(problem.detail.endsWith("missing key"), problem.detail)
            checked++
        }
        sections.forEach { (name, value) ->
            when (value) {
                is JsonArray -> {
                    val row = value[0].jsonObject
                    row.keys.forEach { key ->
                        check(name, sections.with(name, JsonArray(listOf(row.without(key)) + value.drop(1))))
                    }
                }
                is JsonObject -> {
                    value.keys.forEach { key -> check(name, sections.with(name, value.without(key))) }
                    val draftRow = value.getValue("draft").jsonObject
                    draftRow.keys.forEach { key ->
                        check(name, sections.with(name, value.with("draft", draftRow.without(key))))
                    }
                }
                else -> error("unexpected section $name")
            }
        }
        assertEquals(expectedCoreKeys(), checked)

        envelope.keys.filter { it != "format" && it != "formatVersion" }.forEach { key ->
            val problem = problemOf(fileOf(envelope.without(key)))
            assertEquals(BackupProblem.InvalidContent("envelope", "$key: missing key"), problem)
        }
        listOf("app", "counts").forEach { nested ->
            val inner = envelope.getValue(nested).jsonObject
            inner.keys.forEach { key ->
                val problem = problemOf(fileOf(envelope.with(nested, inner.without(key))))
                assertEquals(BackupProblem.InvalidContent("envelope", "$nested.$key: missing key"), problem)
            }
        }
    }

    /** Every property of every row class plus the draft section's own keys, from the serial descriptors. */
    @OptIn(ExperimentalSerializationApi::class)
    private fun expectedCoreKeys(): Int {
        val sections = BackupSnapshot.serializer().descriptor
        var total = 0
        for (i in 0 until sections.elementsCount) {
            val section = sections.getElementDescriptor(i)
            total += if (section.kind == StructureKind.LIST) {
                section.getElementDescriptor(0).elementsCount
            } else {
                section.elementsCount + section.getElementDescriptor(0).elementsCount
            }
        }
        return total
    }

    @Test
    fun valuesOfTheWrongJsonTypeAreRejected() {
        val envelope = envelopeOf(file)
        val payload = payloadOf(envelope)
        val sections = payload.getValue("sections").jsonObject
        val tasks = sections.getValue("tasks").jsonArray
        val row = tasks[0].jsonObject
        listOf(
            "createdAt" to JsonPrimitive("1000"), // a quoted number
            "createdAt" to JsonPrimitive(1.5),
            "title" to JsonPrimitive(5), // a number for a string
            "title" to JsonNull, // null for a non-null string
            "notes" to JsonArray(emptyList()),
            "id" to JsonObject(emptyMap()),
        ).forEach { (key, value) ->
            val edited = sections.with("tasks", JsonArray(listOf(row.with(key, value)) + tasks.drop(1)))
            val problem = problemOf(fileOf(withPayload(envelope, payload.with("sections", edited))))
            assertIs<BackupProblem.InvalidContent>(problem, "$key = $value")
            assertEquals("tasks", problem.section)
        }
        val subtasks = sections.getValue("taskChecklistItems").jsonArray
        val quotedBoolean = subtasks[0].jsonObject.with("checkedByCompletion", JsonPrimitive("false"))
        val edited = sections.with("taskChecklistItems", JsonArray(listOf(quotedBoolean)))
        assertIs<BackupProblem.InvalidContent>(problemOf(fileOf(withPayload(envelope, payload.with("sections", edited)))))
        val notAList = sections.with("lists", JsonObject(emptyMap()))
        assertIs<BackupProblem.InvalidContent>(problemOf(fileOf(withPayload(envelope, payload.with("sections", notAList)))))
    }

    @Test
    fun anUnknownRowKeyIsRejected() {
        val envelope = envelopeOf(file)
        val payload = payloadOf(envelope)
        val sections = payload.getValue("sections").jsonObject
        val lists = sections.getValue("lists").jsonArray
        val edited = sections.with("lists", JsonArray(listOf(lists[0].jsonObject.with("color", JsonPrimitive("red")))))
        val problem = problemOf(fileOf(withPayload(envelope, payload.with("sections", edited))))
        assertEquals(BackupProblem.InvalidContent("lists", "sections.lists.[0].color: unknown key"), problem)
    }

    /** AC3.6: versions 3 and 4 write `color` on every category and reads it back exactly. */
    @Test
    fun everyCategoryCarriesItsColorKey() {
        val categories = payloadOf(envelopeOf(file)).getValue("sections").jsonObject.getValue("categories").jsonArray
        assertEquals(
            populatedSnapshot().categories.map { JsonPrimitive(it.color) },
            categories.map { it.jsonObject.getValue("color") },
        )
        assertEquals(JsonPrimitive("teal"), categories.last().jsonObject["color"])
        val decoded = assertIs<BackupDecodeResult.Decoded>(decode(file)).snapshot
        assertEquals(listOf("plum", "plum", "plum", "plum", "plum", "plum", "teal"), decoded.categories.map { it.color })
    }

    /** AC3.7: a missing, null or non-string `color` is invalid content in the categories section. */
    @Test
    fun aMissingOrNonStringColorIsInvalidContent() {
        val envelope = envelopeOf(file)
        val payload = payloadOf(envelope)
        val sections = payload.getValue("sections").jsonObject
        val categories = sections.getValue("categories").jsonArray
        val row = categories[0].jsonObject
        listOf(
            row.without("color") to "sections.categories.[0].color: missing key",
            row.with("color", JsonNull) to "sections.categories.[0].color: a value other than null is required",
            row.with("color", JsonPrimitive(3)) to "sections.categories.[0].color: a string is required",
            row.with("color", JsonArray(emptyList())) to "sections.categories.[0].color: a string is required",
        ).forEach { (edited, detail) ->
            val withRow = sections.with("categories", JsonArray(listOf(edited) + categories.drop(1)))
            val problem = problemOf(fileOf(withPayload(envelope, payload.with("sections", withRow))))
            assertEquals(BackupProblem.InvalidContent("categories", detail), problem)
        }
    }

    /** Q1, AC3.7, AC3.10: a well-typed color key that is not one of the eight decodes, validates and is kept as is. */
    @Test
    fun aWellTypedUnknownColorKeyIsKept() {
        val snapshot = populatedSnapshot().let { s ->
            s.copy(categories = s.categories.map { if (it.id == "user-1") it.copy(color = "Magenta ✨") else it })
        }
        val decoded = assertIs<BackupDecodeResult.Decoded>(decode(BackupCodec.encode(snapshot, testMetadata, FakeDigest)))
        assertEquals(snapshot, decoded.snapshot)
        assertEquals("Magenta ✨", decoded.snapshot.categories.single { it.id == "user-1" }.color)
        assertIs<BackupValidation.Valid>(validateBackup(decoded.snapshot))
    }

    private fun colored(color: String) = populatedSnapshot().let { s ->
        s.copy(categories = s.categories.map { if (it.id == "user-1") it.copy(color = color) else it })
    }

    /** D-220: a custom color round-trips exactly, and version 4 refuses a text that only looks like one. */
    @Test
    fun aCustomColorRoundTripsAndAMalformedOneIsRefused() {
        val decoded = assertIs<BackupDecodeResult.Decoded>(decode(BackupCodec.encode(colored("#3A7BD5"), testMetadata, FakeDigest)))
        assertEquals(colored("#3A7BD5"), decoded.snapshot)
        assertIs<BackupValidation.Valid>(validateBackup(decoded.snapshot, decoded.metadata.formatVersion))
        listOf("#3a7bd5", "#3AB", "#3A7BD5FF", "#").forEach { color ->
            val broken = assertIs<BackupDecodeResult.Decoded>(decode(BackupCodec.encode(colored(color), testMetadata, FakeDigest)))
            assertEquals(
                BackupProblem.InvalidContent("categories", "category user-1 has a malformed custom color"),
                assertIs<BackupValidation.Invalid>(validateBackup(broken.snapshot, broken.metadata.formatVersion), color).problem,
            )
        }
    }

    /** An older file or an upload can have brought such a text. It shows as Plum and is backed up as Plum, and the rest stays. */
    @Test
    fun aMalformedCustomColorNeverStopsABackup() {
        val ready = assertIs<ComposedBackup.Ready>(composeBackup(colored("#3ab"), testMetadata, FakeDigest))
        assertEquals(colored("plum"), assertIs<BackupDecodeResult.Decoded>(decode(ready.bytes)).snapshot)
        val kept = assertIs<ComposedBackup.Ready>(composeBackup(colored("ultraviolet"), testMetadata, FakeDigest))
        assertEquals(colored("ultraviolet"), assertIs<BackupDecodeResult.Decoded>(decode(kept.bytes)).snapshot)
    }

    /** V2.1 (D-188, D-189): icon and color keys added in V2.1 are plain strings that round-trip and validate as is. */
    @Test
    fun iconAndColorKeysAddedInV21RoundTripAndValidate() {
        val snapshot = populatedSnapshot().let { s ->
            s.copy(categories = s.categories.map { if (it.id == "user-1") it.copy(icon = "soup_kitchen", color = "mocha") else it })
        }
        val decoded = assertIs<BackupDecodeResult.Decoded>(decode(BackupCodec.encode(snapshot, testMetadata, FakeDigest)))
        assertEquals(snapshot, decoded.snapshot)
        val row = decoded.snapshot.categories.single { it.id == "user-1" }
        assertEquals("soup_kitchen" to "mocha", row.icon to row.color)
        assertIs<BackupValidation.Valid>(validateBackup(decoded.snapshot))
    }

    @Test
    fun aPayloadThatIsNotJsonIsCorrupt() {
        val envelope = envelopeOf(file)
        val text = "{not json"
        val edited = envelope.with("payload", JsonPrimitive(text))
            .with("payloadSha256", JsonPrimitive(FakeDigest.sha256Hex(text.encodeToByteArray())))
        assertEquals(BackupProblem.Corrupt, problemOf(fileOf(edited)))
    }

    @Test
    fun sectionKeysMatchTheSnapshotProperties() {
        val descriptor: SerialDescriptor = BackupSnapshot.serializer().descriptor
        assertEquals(BackupSection.entries.map { it.key }, (0 until descriptor.elementsCount).map(descriptor::getElementName))
        assertEquals(
            listOf("categories", "collapsedCategories", "appPreferences", "goals"),
            BackupSection.entries.filter { it.requiredSince == 2 }.map { it.key },
        )
        assertTrue(BackupSection.entries.all { it.requiredSince in 1..BackupFormat.VERSION })
    }

    @Test
    fun theSuggestedFileNameUsesTheLocalDate() {
        assertEquals("dayflow-backup-2026-12-13.json", backupFileName(kotlinx.datetime.LocalDate(2026, 12, 13)))
    }
}
