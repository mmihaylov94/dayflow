package app.dayflow.backup

import kotlinx.datetime.LocalDate

/**
 * The Dayflow backup file format (v2 section 5), described in `docs/BACKUP_FORMAT.md`.
 *
 * **Provisional.** Version 1 is not final: it may change before v2 sections 3 (categories) and 4 (goals) are
 * integrated. Files written now are intended, but not guaranteed, to stay restorable after finalization, which is
 * expected to bump [VERSION] to 2 with [MIN_READ_VERSION] 1 and an explicit upgrade step on the decoded model.
 *
 * The rules:
 * - one UTF-8 JSON envelope (`format`, `formatVersion`, `provisional`, `createdAt`, `app`, `roomSchemaVersion`,
 *   `counts`, `payloadSha256`, `payload`), where `payload` embeds the sections JSON as a string so the SHA-256 covers
 *   its exact bytes;
 * - decoding is strict: an unknown or missing key, an unknown or missing section, or a value of the wrong JSON type is
 *   rejected, so data is never dropped silently. Optional sections added by a later version would carry a documented
 *   absent default ([BackupSection]); version 1 has none;
 * - any change to sections or fields bumps [VERSION]. A reader accepts [MIN_READ_VERSION]..[VERSION]; a newer file is
 *   reported as made by a newer Dayflow, an older one as no longer supported;
 * - the digest detects corruption and accidental edits, not deliberate tampering (there is no key), and the file is
 *   not encrypted.
 */
object BackupFormat {
    /** The `format` value every Dayflow backup carries. */
    const val ID: String = "app.dayflow.backup"

    /** The version this build writes. */
    const val VERSION: Int = 1

    /** The oldest version this build reads. */
    const val MIN_READ_VERSION: Int = 1

    /** Written as `provisional`; the reader accepts either value. */
    const val PROVISIONAL: Boolean = true

    /** Files larger than this are refused before parsing (20 MiB). */
    const val MAX_FILE_BYTES: Long = 20L * 1024 * 1024

    /** The MIME type of a written backup. */
    const val MIME_TYPE: String = "application/json"

    /** MIME types the open picker accepts, because providers label `.json` files differently. */
    val OPEN_MIME_TYPES: List<String> = listOf("application/json", "application/octet-stream", "text/plain")
}

/** The suggested file name for a backup made on [date] (the local date): `dayflow-backup-YYYY-MM-DD.json`. */
fun backupFileName(date: LocalDate): String = "dayflow-backup-$date.json"

/**
 * The payload sections ([BackupSnapshot] property names) and the format version each became required in. Every
 * version 1 section is a core section: a file without it is invalid. A section added later is optional for files of
 * earlier versions and gets a documented absent default when it is missing (for example, after v2 section 3, a missing
 * `categories` section would mean the seeded catalog). None exists yet.
 */
enum class BackupSection(val key: String, val requiredSince: Int) {
    TASKS("tasks", 1),
    TASK_SERIES("taskSeries", 1),
    TASK_CHECKLIST_ITEMS("taskChecklistItems", 1),
    SERIES_CHECKLIST_ITEMS("seriesChecklistItems", 1),
    LISTS("lists", 1),
    LIST_ITEMS("listItems", 1),
    LEGACY_CHECKLIST_TRIPS("legacyChecklistTrips", 1),
    LEGACY_CHECKLIST_TRIP_ITEMS("legacyChecklistTripItems", 1),
    EDITOR_DRAFT("editorDraft", 1),
    REMINDER_DELIVERY("reminderDelivery", 1),
}
