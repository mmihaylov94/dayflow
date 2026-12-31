package app.dayflow.sync.restore

import app.dayflow.backup.BackupDigest
import app.dayflow.backup.BackupSnapshot
import app.dayflow.backup.EditorDraftSection
import app.dayflow.data.AppPreferenceEntity
import app.dayflow.data.BACKED_UP_PREFERENCE_KEYS
import app.dayflow.data.CollapsedCategoryEntity
import app.dayflow.data.DayflowDatabase
import app.dayflow.data.toEntity
import app.dayflow.data.toRecord
import app.dayflow.data.userPartsOfBaseline
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** A part of a backup that belongs to one device and that the user can change while a restore waits. */
internal enum class DeviceSection {
    DRAFT, COLLAPSED, PREFERENCES;

    /** Its bit in the count of the notice that names the parts that stayed. */
    val flag: Int get() = 1 shl ordinal
}

/**
 * What the device's own parts of a backup are now, as digests. A part whose digest changed after the confirmation has
 * something newer than the backup, so it stays. When a draft was saved is no change of it: the same text is saved again
 * whenever the app goes to the background.
 */
internal suspend fun DayflowDatabase.sectionFingerprints(digest: BackupDigest): Map<DeviceSection, String> {
    val dao = backupDao()
    val draft = EditorDraftSection(
        draft = dao.drafts().singleOrNull()?.toRecord()?.copy(updatedAt = 0),
        items = dao.draftItems().map { it.toRecord() },
        removedItems = dao.draftRemovedItems().map { it.toRecord() },
    )
    val answers = editorDraftDao().findBaseline()?.let { userPartsOfBaseline(it.fieldValues) }.orEmpty()
    return mapOf(
        DeviceSection.DRAFT to Json.encodeToString(draft) + JsonObject(answers.toList().sortedBy { it.first }.toMap()),
        DeviceSection.COLLAPSED to Json.encodeToString(dao.collapsedCategories().map { it.categoryId }),
        DeviceSection.PREFERENCES to Json.encodeToString(dao.appPreferences().filter { it.key in BACKED_UP_PREFERENCE_KEYS }.map { it.key to it.value }),
    ).mapValues { (_, text) -> digest.sha256Hex(text.encodeToByteArray()) }
}

/**
 * Writes the device's own parts of [backup] except those in [kept], inside the transaction that replaces the rows. The
 * shopping trips of before version 6 are never changed by the app, so they always come from the backup.
 */
internal suspend fun DayflowDatabase.writeSections(backup: BackupSnapshot, kept: Set<DeviceSection>) {
    val dao = backupDao()
    dao.deleteTrips()
    dao.deleteTripItems()
    backup.legacyChecklistTrips.map { it.toEntity() }.ifNotEmpty { dao.insertTrips(it) }
    backup.legacyChecklistTripItems.map { it.toEntity() }.ifNotEmpty { dao.insertTripItems(it) }
    if (DeviceSection.DRAFT !in kept) {
        // With its baseline, which belongs to the draft that goes.
        editorDraftDao().clearAll()
        backup.editorDraft.draft?.let { dao.insertDrafts(listOf(it.toEntity())) }
        backup.editorDraft.items.map { it.toEntity() }.ifNotEmpty { dao.insertDraftItems(it) }
        backup.editorDraft.removedItems.map { it.toEntity() }.ifNotEmpty { dao.insertDraftRemovedItems(it) }
    }
    if (DeviceSection.COLLAPSED !in kept) {
        dao.deleteCollapsedCategories()
        backup.collapsedCategories.map { CollapsedCategoryEntity(it.categoryId) }.ifNotEmpty { dao.insertCollapsedCategories(it) }
    }
    if (DeviceSection.PREFERENCES !in kept) {
        replaceJournalDao().deletePreferences(BACKED_UP_PREFERENCE_KEYS)
        backup.appPreferences.filter { it.key in BACKED_UP_PREFERENCE_KEYS }.map { AppPreferenceEntity(it.key, it.value) }
            .ifNotEmpty { dao.insertAppPreferences(it) }
    }
}

private inline fun <T> List<T>.ifNotEmpty(write: (List<T>) -> Unit) {
    if (isNotEmpty()) write(this)
}
