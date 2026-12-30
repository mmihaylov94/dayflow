package app.dayflow.sync.migration

import app.dayflow.data.SyncedRows
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.rows.wireOf
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The largest document that the server takes. */
internal const val MAX_UPLOAD_BYTES = 32 * 1024 * 1024

private const val FORMAT = "app.dayflow.upload"
private const val VERSION = 1

/**
 * The upload document of [rows] (SYNC_PROTOCOL section 14): every synchronized entity, also an empty one, and nothing that
 * belongs only to this device. No row says that it is untouched or where it comes from, so the server treats each of them as
 * something the user made.
 */
internal fun uploadDocument(rows: SyncedRows): ByteArray = buildString {
    append("{\"format\":\"").append(FORMAT).append("\",\"version\":").append(VERSION).append(",\"sections\":{")
    SyncEntity.entries.forEachIndexed { index, entity ->
        if (index > 0) append(',')
        append('"').append(entity.wire).append("\":[")
        rows[entity].orEmpty().entries.forEachIndexed { position, (id, row) ->
            if (position > 0) append(',')
            append(JsonObject(mapOf("id" to JsonPrimitive(id), "values" to JsonObject(wireOf(entity, row.values)))))
        }
        append(']')
    }
    append("}}")
}.encodeToByteArray()
