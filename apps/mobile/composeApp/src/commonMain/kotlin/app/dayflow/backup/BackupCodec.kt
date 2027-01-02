package app.dayflow.backup

import app.dayflow.backup.v1.BackupFileCountsV1
import app.dayflow.backup.v1.BackupSnapshotV1
import app.dayflow.backup.v2.BackupFileCountsV2
import app.dayflow.backup.v2.BackupSnapshotV2
import app.dayflow.backup.v3.BackupFileCountsV3
import app.dayflow.backup.v3.BackupSnapshotV3
import kotlin.time.Instant
import kotlinx.serialization.KSerializer
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The result of [BackupCodec.decode]. */
sealed interface BackupDecodeResult {
    data class Decoded(val metadata: BackupMetadata, val snapshot: BackupSnapshot) : BackupDecodeResult

    data class Failed(val problem: BackupProblem) : BackupDecodeResult
}

/**
 * Encodes and decodes backup files ([BackupFormat]). Decoding checks, in order: the text starts with `{`
 * ([BackupProblem.NotABackup]); it parses as JSON ([BackupProblem.Truncated] when empty or not ending with `}`,
 * otherwise [BackupProblem.Corrupt]); `format` ([BackupProblem.NotABackup]); `formatVersion`
 * ([BackupProblem.UnsupportedVersion]); the envelope's exact keys and types; the payload SHA-256
 * ([BackupProblem.IntegrityMismatch]); the payload's exact sections, keys and JSON types ([BackupProblem.InvalidContent]);
 * and the envelope counts ([BackupProblem.IntegrityMismatch]). Each version has its own strict classes: a version 1 file
 * is decoded with the frozen `backup/v1` classes and upgraded ([upgradeV1]); a version 2 file with the frozen
 * `backup/v2` classes and upgraded ([upgradeV2], every category Plum); a version 3 file with the frozen `backup/v3`
 * classes and upgraded ([upgradeV3], no outcome goals); a version 4 file with the current ones. The
 * digest and counts are always checked on the file's own sections, before any upgrade. It does not check
 * relationships: [validateBackup] does.
 */
object BackupCodec {
    /** Strict (M2): unknown keys, unquoted strings and special values are rejected; nulls and defaults are written. */
    private val json = Json {
        ignoreUnknownKeys = false
        encodeDefaults = true
        explicitNulls = true
        isLenient = false
        coerceInputValues = false
        allowSpecialFloatingPointValues = false
        allowStructuredMapKeys = false
    }

    /** The envelope is pretty-printed so its header is readable; the payload stays the exact embedded string. */
    @OptIn(ExperimentalSerializationApi::class)
    private val envelopeJson = Json(json) {
        prettyPrint = true
        prettyPrintIndent = "  "
    }

    /** The file bytes (UTF-8, no BOM) for [snapshot] with [metadata], whose version and flag are written as given. */
    fun encode(snapshot: BackupSnapshot, metadata: BackupMetadata, digest: BackupDigest): ByteArray {
        val payload = json.encodeToString(CURRENT_PAYLOAD, BackupPayload(snapshot))
        val envelope = BackupEnvelope(
            format = BackupFormat.ID,
            formatVersion = metadata.formatVersion,
            provisional = metadata.provisional,
            createdAt = metadata.createdAt.toString(),
            app = EnvelopeApp(metadata.appVersion.name, metadata.appVersion.code),
            roomSchemaVersion = metadata.roomSchemaVersion,
            counts = BackupFileCounts.of(snapshot),
            payloadSha256 = digest.sha256Hex(payload.encodeToByteArray()),
            payload = payload,
        )
        return envelopeJson.encodeToString(CURRENT_ENVELOPE, envelope).encodeToByteArray()
    }

    /** Decodes [bytes]; see the class for the checks and their order. */
    fun decode(bytes: ByteArray, digest: BackupDigest): BackupDecodeResult {
        val text = bytes.decodeToString().removePrefix(BOM)
        if (text.isBlank()) return failed(BackupProblem.Truncated)
        // Anything that does not even start like the envelope object (a photo, a PDF, plain text) is another file.
        if (!text.trimStart().startsWith('{')) return failed(BackupProblem.NotABackup)
        val root = try {
            json.parseToJsonElement(text)
        } catch (e: SerializationException) {
            // Minor 7: a file cut short no longer ends with the envelope's closing brace.
            return failed(if (text.trimEnd().endsWith('}')) BackupProblem.Corrupt else BackupProblem.Truncated)
        }
        val format = ((root as? JsonObject)?.get("format") as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (format != BackupFormat.ID) return failed(BackupProblem.NotABackup)
        root as JsonObject

        val version = (root["formatVersion"] as? JsonPrimitive)?.takeIf { !it.isString && it !is JsonNull }
            ?.content?.toIntOrNull()
            ?: return failed(BackupProblem.InvalidContent(ENVELOPE, "formatVersion: a whole number is required"))
        if (version > BackupFormat.VERSION) return failed(BackupProblem.UnsupportedVersion(version, newer = true))
        if (version < BackupFormat.MIN_READ_VERSION) {
            return failed(BackupProblem.UnsupportedVersion(version, newer = false))
        }

        // Each older version is decoded, digest- and count-checked with its own frozen classes, then upgraded.
        return when (version) {
            1 -> decodeVersion(root, digest, V1_ENVELOPE, V1_PAYLOAD, BackupFileCountsV1::of) { snapshot, createdAt ->
                upgradeV1(snapshot, createdAt)
            }
            2 -> decodeVersion(root, digest, V2_ENVELOPE, V2_PAYLOAD, BackupFileCountsV2::of) { snapshot, _ ->
                upgradeV2(snapshot)
            }
            3 -> decodeVersion(root, digest, V3_ENVELOPE, V3_PAYLOAD, BackupFileCountsV3::of) { snapshot, _ ->
                upgradeV3(snapshot)
            }
            else -> decodeVersion(root, digest, CURRENT_ENVELOPE, CURRENT_PAYLOAD, BackupFileCounts::of) { snapshot, _ ->
                snapshot
            }
        }
    }

    /**
     * Decodes [root] strictly with one version's envelope and payload classes, checks the digest and the counts, then
     * converts the sections to the current model with [toCurrent].
     */
    private fun <C, S> decodeVersion(
        root: JsonObject,
        digest: BackupDigest,
        envelopeSerializer: KSerializer<BackupEnvelope<C>>,
        payloadSerializer: KSerializer<BackupPayload<S>>,
        countsOf: (S) -> C,
        toCurrent: (S, Instant) -> BackupSnapshot,
    ): BackupDecodeResult {
        shapeError(root, envelopeSerializer.descriptor)?.let {
            return failed(BackupProblem.InvalidContent(ENVELOPE, it.describe()))
        }
        val envelope = try {
            json.decodeFromJsonElement(envelopeSerializer, root)
        } catch (e: SerializationException) {
            return failed(BackupProblem.InvalidContent(ENVELOPE, e.message.orEmpty()))
        }
        val createdAt = try {
            Instant.parse(envelope.createdAt)
        } catch (e: IllegalArgumentException) {
            return failed(BackupProblem.InvalidContent(ENVELOPE, "createdAt: not an ISO-8601 instant"))
        }

        if (digest.sha256Hex(envelope.payload.encodeToByteArray()) != envelope.payloadSha256) {
            return failed(BackupProblem.IntegrityMismatch)
        }

        val payload = try {
            json.parseToJsonElement(envelope.payload)
        } catch (e: SerializationException) {
            return failed(BackupProblem.Corrupt)
        }
        shapeError(payload, payloadSerializer.descriptor)?.let { error ->
            val section = if (error.path.size >= 2 && error.path[0] == SECTIONS) error.path[1] else PAYLOAD
            return failed(BackupProblem.InvalidContent(section, error.describe()))
        }
        val sections = try {
            json.decodeFromJsonElement(payloadSerializer, payload).sections
        } catch (e: SerializationException) {
            return failed(BackupProblem.InvalidContent(PAYLOAD, e.message.orEmpty()))
        } catch (e: IllegalArgumentException) {
            return failed(BackupProblem.InvalidContent(PAYLOAD, e.message.orEmpty()))
        }

        if (countsOf(sections) != envelope.counts) return failed(BackupProblem.IntegrityMismatch)

        val metadata = BackupMetadata(
            formatVersion = envelope.formatVersion,
            provisional = envelope.provisional,
            createdAt = createdAt,
            appVersion = BackupAppVersion(envelope.app.versionName, envelope.app.versionCode),
            roomSchemaVersion = envelope.roomSchemaVersion,
        )
        // The count-end compatibility rule runs on every version before validation and the preview (F001-3).
        return BackupDecodeResult.Decoded(metadata, toCurrent(sections, createdAt).withRecoveredCountEnds())
    }

    private fun failed(problem: BackupProblem) = BackupDecodeResult.Failed(problem)

    private const val BOM = "﻿"
    private const val ENVELOPE = "envelope"
    private const val PAYLOAD = "payload"
    private const val SECTIONS = "sections"

    /** The format [BackupFormat.VERSION] (4) classes: the only ones [encode] writes. */
    private val CURRENT_ENVELOPE = BackupEnvelope.serializer(BackupFileCounts.serializer())
    private val CURRENT_PAYLOAD = BackupPayload.serializer(BackupSnapshot.serializer())
    private val V3_ENVELOPE = BackupEnvelope.serializer(BackupFileCountsV3.serializer())
    private val V3_PAYLOAD = BackupPayload.serializer(BackupSnapshotV3.serializer())
    private val V2_ENVELOPE = BackupEnvelope.serializer(BackupFileCountsV2.serializer())
    private val V2_PAYLOAD = BackupPayload.serializer(BackupSnapshotV2.serializer())
    private val V1_ENVELOPE = BackupEnvelope.serializer(BackupFileCountsV1.serializer())
    private val V1_PAYLOAD = BackupPayload.serializer(BackupSnapshotV1.serializer())
}

/**
 * The file's top-level object, the same keys in every version; [counts] is the version's counts class. Property order
 * is the written key order; [payload] is last.
 */
@Serializable
internal data class BackupEnvelope<C>(
    val format: String,
    val formatVersion: Int,
    val provisional: Boolean,
    val createdAt: String,
    val app: EnvelopeApp,
    val roomSchemaVersion: Int,
    val counts: C,
    val payloadSha256: String,
    val payload: String,
)

@Serializable
internal data class EnvelopeApp(val versionName: String, val versionCode: Long)

/**
 * Row counts per section (format version 4), cross-checked against the decoded payload. The same shape as the frozen
 * `BackupFileCountsV3`, deliberately not shared, so a later change here never alters how a version 3 file is checked.
 */
@Serializable
internal data class BackupFileCounts(
    val tasks: Int,
    val taskSeries: Int,
    val taskChecklistItems: Int,
    val seriesChecklistItems: Int,
    val lists: Int,
    val listItems: Int,
    val legacyChecklistTrips: Int,
    val legacyChecklistTripItems: Int,
    val editorDraft: Int,
    val editorDraftItems: Int,
    val editorDraftRemovedItems: Int,
    val reminderDelivery: Int,
    val categories: Int,
    val collapsedCategories: Int,
    val appPreferences: Int,
    val goals: Int,
) {
    companion object {
        fun of(snapshot: BackupSnapshot) = BackupFileCounts(
            tasks = snapshot.tasks.size,
            taskSeries = snapshot.taskSeries.size,
            taskChecklistItems = snapshot.taskChecklistItems.size,
            seriesChecklistItems = snapshot.seriesChecklistItems.size,
            lists = snapshot.lists.size,
            listItems = snapshot.listItems.size,
            legacyChecklistTrips = snapshot.legacyChecklistTrips.size,
            legacyChecklistTripItems = snapshot.legacyChecklistTripItems.size,
            editorDraft = if (snapshot.editorDraft.draft == null) 0 else 1,
            editorDraftItems = snapshot.editorDraft.items.size,
            editorDraftRemovedItems = snapshot.editorDraft.removedItems.size,
            reminderDelivery = snapshot.reminderDelivery.size,
            categories = snapshot.categories.size,
            collapsedCategories = snapshot.collapsedCategories.size,
            appPreferences = snapshot.appPreferences.size,
            goals = snapshot.goals.size,
        )
    }
}

/** The payload JSON: `{"sections": {...}}`, with the version's sections class. */
@Serializable
internal data class BackupPayload<S>(val sections: S)

/** A strictness failure at [path] (object keys and `[index]` steps). */
internal data class ShapeError(val path: List<String>, val problem: String) {
    fun describe(): String = if (path.isEmpty()) problem else "${path.joinToString(".")}: $problem"
}

/**
 * The first place where [element] does not have exactly the keys and JSON types [descriptor] declares, or null. This
 * makes "every core key present with the right JSON type" independent of the library's leniencies (it accepts quoted
 * numbers, for example) and names the failing key without parsing library messages.
 */
@OptIn(ExperimentalSerializationApi::class)
internal fun shapeError(element: JsonElement, descriptor: SerialDescriptor, path: List<String> = emptyList()): ShapeError? {
    fun expected(what: String) = ShapeError(path, "$what is required")
    if (element is JsonNull) return if (descriptor.isNullable) null else expected("a value other than null")
    return when (descriptor.kind) {
        PrimitiveKind.STRING ->
            if (element is JsonPrimitive && element.isString) null else expected("a string")
        PrimitiveKind.INT ->
            if (element is JsonPrimitive && !element.isString && element.content.toIntOrNull() != null) {
                null
            } else {
                expected("a whole number")
            }
        PrimitiveKind.LONG ->
            if (element is JsonPrimitive && !element.isString && element.content.toLongOrNull() != null) {
                null
            } else {
                expected("a whole number")
            }
        PrimitiveKind.BOOLEAN ->
            if (element is JsonPrimitive && !element.isString && element.content in setOf("true", "false")) {
                null
            } else {
                expected("true or false")
            }
        StructureKind.LIST -> {
            if (element !is JsonArray) return expected("a list")
            val itemDescriptor = descriptor.getElementDescriptor(0)
            element.forEachIndexed { index, item ->
                shapeError(item, itemDescriptor, path + "[$index]")?.let { return it }
            }
            null
        }
        StructureKind.CLASS -> {
            if (element !is JsonObject) return expected("an object")
            val names = (0 until descriptor.elementsCount).map(descriptor::getElementName)
            names.firstOrNull { it !in element }?.let { return ShapeError(path + it, "missing key") }
            element.keys.firstOrNull { it !in names }?.let { return ShapeError(path + it, "unknown key") }
            names.forEachIndexed { index, name ->
                shapeError(element.getValue(name), descriptor.getElementDescriptor(index), path + name)
                    ?.let { return it }
            }
            null
        }
        else -> ShapeError(path, "unsupported value")
    }
}
