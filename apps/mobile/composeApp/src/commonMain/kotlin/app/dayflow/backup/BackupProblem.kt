package app.dayflow.backup

/**
 * Why a file cannot be restored. Every problem is found before anything is written, so the data on the device is
 * unchanged. The UI maps each to its message; [InvalidContent.detail] and the [DanglingReference] fields are for the
 * detail line and logs only.
 */
sealed interface BackupProblem {
    /** The file could not be opened or read (not found, no permission, an I/O error). */
    data object ReadFailed : BackupProblem

    /** The file is larger than [BackupFormat.MAX_FILE_BYTES]. */
    data object TooLarge : BackupProblem

    /** The file is JSON (or not) but not a Dayflow backup: no `format` of [BackupFormat.ID]. */
    data object NotABackup : BackupProblem

    /** The file is empty or ends early (it does not parse and does not end with `}`). */
    data object Truncated : BackupProblem

    /** The file is not valid JSON or not valid UTF-8, although it looks complete. */
    data object Corrupt : BackupProblem

    /** The payload's SHA-256 or the envelope counts do not match the content: the file was damaged or edited. */
    data object IntegrityMismatch : BackupProblem

    /** The file's [found] version is outside [BackupFormat.MIN_READ_VERSION]..[BackupFormat.VERSION]. */
    data class UnsupportedVersion(val found: Int, val newer: Boolean) : BackupProblem

    /**
     * A key, section or value Dayflow cannot use: an unknown or missing key or section, a wrong JSON type, a blank or
     * repeated id, a uniqueness rule of the database, or a catalog id the app could not read. [section] is the payload
     * section, or `envelope`.
     */
    data class InvalidContent(val section: String, val detail: String) : BackupProblem

    /** A row in [section] with id [rowId] refers to [target], which is not in the file (a hard link). */
    data class DanglingReference(val section: String, val rowId: String, val target: String) : BackupProblem
}
