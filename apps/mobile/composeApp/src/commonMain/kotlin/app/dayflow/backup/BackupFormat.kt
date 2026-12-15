package app.dayflow.backup

import kotlinx.datetime.LocalDate

/**
 * The Dayflow backup file format (v2 section 5), described in `docs/BACKUP_FORMAT.md`.
 *
 * **Version 3** (post-v2 smoke fixes; amends D-146): every Room table of schema 14 is a section, including the
 * category catalog (with each category's `color` key), the collapsed categories, the backed-up preferences and the
 * goals. Older files are still read, each through its own frozen classes, and upgraded explicitly before validation:
 * - version 1 (the provisional format written before sections 3 and 4 were integrated): `backup/v1`, [upgradeV1];
 * - version 2 (the final format of v2 section 5, schema 13): `backup/v2`, [upgradeV2].
 * Both upgrades give every category Plum. Each version's digest and envelope counts are checked against its own
 * sections, with its own counts class (`BackupFileCountsV1`, `BackupFileCountsV2`, `BackupFileCounts`; none is shared),
 * before the upgrade. A version 3 `color` that is a string but not one of the eight keys is kept and renders as Plum; a
 * missing or non-string `color` is invalid content.
 *
 * The rules:
 * - one UTF-8 JSON envelope (`format`, `formatVersion`, `provisional`, `createdAt`, `app`, `roomSchemaVersion`,
 *   `counts`, `payloadSha256`, `payload`), where `payload` embeds the sections JSON as a string so the SHA-256 covers
 *   its exact bytes;
 * - decoding is strict and per version: an unknown or missing key, an unknown or missing section, or a value of the
 *   wrong JSON type is rejected, so data is never dropped silently. Nothing is defaulted;
 * - derived values (search keys, the category name key, goal progress) are not written and are rebuilt on restore;
 * - any change to sections or fields bumps [VERSION]. A reader accepts [MIN_READ_VERSION]..[VERSION]; a newer file is
 *   reported as made by a newer Dayflow, an older one as no longer supported;
 * - the digest detects corruption and accidental edits, not deliberate tampering (there is no key), and the file is
 *   not encrypted.
 */
object BackupFormat {
    /** The `format` value every Dayflow backup carries. */
    const val ID: String = "app.dayflow.backup"

    /** The version this build writes. */
    const val VERSION: Int = 3

    /** The oldest version this build reads. */
    const val MIN_READ_VERSION: Int = 1

    /** Written as `provisional`; the reader treats it as informational and accepts either value. */
    const val PROVISIONAL: Boolean = false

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
 * section is mandatory in the version that reads it: a version 2 or 3 file without any of them is invalid. A version 1
 * file has only the sections with [requiredSince] 1; [upgradeV1] supplies the rest. Version 3 added no section, only
 * the `categories[].color` field.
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
    CATEGORIES("categories", 2),
    COLLAPSED_CATEGORIES("collapsedCategories", 2),
    APP_PREFERENCES("appPreferences", 2),
    GOALS("goals", 2),
}
