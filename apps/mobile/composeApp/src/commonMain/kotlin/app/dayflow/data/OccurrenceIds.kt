package app.dayflow.data

import kotlin.uuid.Uuid
import kotlinx.datetime.LocalDate

/** SHA-1 as the platform provides it; used only to derive ids, never for security. */
fun interface Sha1Digest {
    /** The 20 bytes of the SHA-1 digest of [bytes]. */
    fun digest(bytes: ByteArray): ByteArray
}

/**
 * The deterministic ids of generated occurrences (P-77, `docs/SYNC_PROTOCOL.md` section 3): every device that generates
 * the same date of the same series writes the same row. Name-based UUIDs (version 5, RFC 9562) in [NAMESPACE]; the
 * namespace, the name formats and their vectors are fixed in `packages/contracts/conformance/identifiers.json` and never
 * change, because synchronized rows depend on them. Every other id stays random.
 */
class OccurrenceIds(private val sha1: Sha1Digest) {
    /** The task id of series [seriesId]'s occurrence on [date]. */
    fun occurrence(seriesId: String, date: LocalDate): String = uuidV5(NAMESPACE, "$OCCURRENCE$seriesId:$date")

    /** The id of the copy that generated occurrence [occurrenceId] gets of template item [seriesItemId]. */
    fun item(occurrenceId: String, seriesItemId: String): String = uuidV5(NAMESPACE, "$ITEM$occurrenceId:$seriesItemId")

    /** The name-based UUID of [name] (UTF-8) in [namespace]: SHA-1, cut to 16 bytes, with version 5 and the RFC variant. */
    internal fun uuidV5(namespace: Uuid, name: String): String {
        val bytes = sha1.digest(namespace.toByteArray() + name.encodeToByteArray()).copyOf(16)
        bytes[6] = ((bytes[6].toInt() and 0x0f) or 0x50).toByte()
        bytes[8] = ((bytes[8].toInt() and 0x3f) or 0x80).toByte()
        return Uuid.fromByteArray(bytes).toString()
    }

    internal companion object {
        /** Drawn at random once (V3-12) for Dayflow. */
        val NAMESPACE: Uuid = Uuid.parse("65772bad-bd17-4298-b030-f311372a6353")
        const val OCCURRENCE = "dayflow:occurrence:"
        const val ITEM = "dayflow:occurrence-item:"
    }
}
