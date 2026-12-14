package app.dayflow.reminder

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import app.dayflow.task.TaskId
import kotlinx.datetime.LocalDateTime

/**
 * The backup's delivered reminder marks for a restore whose post-commit work may not have run (D-148), written before
 * the restore's transaction and cleared when the work is done or the transaction rolled back. Device-local, never
 * exported. Production: [SharedPreferencesRestoreJournal].
 *
 * It holds one entry per restore id (F001-2b): a later restore that rolls back clears only its own entry, so an
 * earlier committed restore whose recovery is still pending keeps its marks together with its marker.
 */
interface RestoreJournal {
    /** Records [marks] for restore [restoreId], replacing that id's earlier entry, durably before it returns. */
    fun write(restoreId: Long, marks: Map<TaskId, LocalDateTime>)

    /** The marks recorded for [restoreId], or null when the journal has no entry for it. */
    fun read(restoreId: Long): Map<TaskId, LocalDateTime>?

    /** The marks of every entry (any restore id); empty when the journal is empty. */
    fun allMarks(): List<Map<TaskId, LocalDateTime>>

    /** Removes the entry for [restoreId] only; other ids' entries stay. */
    fun clear(restoreId: Long)

    /**
     * Removes every entry (a journal without a committed marker belongs to restores that never committed, and once a
     * restore's recovery finished every older entry is superseded).
     */
    fun clearIfPresent()
}

/**
 * [RestoreJournal] in the SharedPreferences file `app.dayflow.backup.restore_journal`, written with `commit()`. Each
 * entry is a string set under `marks.<restoreId>` of `taskId<TAB>reminderAt` values. The single-entry layout written
 * before F001 (`restore_id` plus `marks`) is still read, cleared and listed as the entry for its id.
 */
class SharedPreferencesRestoreJournal(context: Context) : RestoreJournal {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    override fun write(restoreId: Long, marks: Map<TaskId, LocalDateTime>) {
        prefs.edit(commit = true) {
            if (legacyId() == restoreId) removeLegacy()
            putStringSet(entryKey(restoreId), marks.mapTo(HashSet()) { (id, value) -> "${id.value}$SEPARATOR$value" })
        }
    }

    override fun read(restoreId: Long): Map<TaskId, LocalDateTime>? {
        val key = entryKey(restoreId)
        if (prefs.contains(key)) return parse(prefs.getStringSet(key, emptySet()).orEmpty())
        if (legacyId() == restoreId) return parse(prefs.getStringSet(KEY_LEGACY_MARKS, emptySet()).orEmpty())
        return null
    }

    override fun allMarks(): List<Map<TaskId, LocalDateTime>> {
        val entries = prefs.all.keys.filter { it.startsWith(ENTRY_PREFIX) && it.removePrefix(ENTRY_PREFIX).toLongOrNull() != null }
            .map { parse(prefs.getStringSet(it, emptySet()).orEmpty()) }
        val legacy = legacyId()?.let { parse(prefs.getStringSet(KEY_LEGACY_MARKS, emptySet()).orEmpty()) }
        return entries + listOfNotNull(legacy)
    }

    override fun clear(restoreId: Long) {
        val key = entryKey(restoreId)
        val legacy = legacyId() == restoreId
        if (!prefs.contains(key) && !legacy) return
        prefs.edit(commit = true) {
            remove(key)
            if (legacy) removeLegacy()
        }
    }

    override fun clearIfPresent() {
        if (prefs.all.isNotEmpty()) prefs.edit(commit = true) { clear() }
    }

    /** The id of an entry in the pre-F001 single-entry layout, or null. */
    private fun legacyId(): Long? = if (prefs.contains(KEY_LEGACY_ID)) prefs.getLong(KEY_LEGACY_ID, 0) else null

    private fun SharedPreferences.Editor.removeLegacy() {
        remove(KEY_LEGACY_ID)
        remove(KEY_LEGACY_MARKS)
    }

    private fun parse(entries: Set<String>): Map<TaskId, LocalDateTime> = entries.mapNotNull { entry ->
        val split = entry.lastIndexOf(SEPARATOR)
        if (split <= 0) return@mapNotNull null
        val value = try {
            LocalDateTime.parse(entry.substring(split + 1))
        } catch (e: IllegalArgumentException) {
            return@mapNotNull null
        }
        TaskId(entry.substring(0, split)) to value
    }.toMap()

    private companion object {
        const val FILE = "app.dayflow.backup.restore_journal"
        const val ENTRY_PREFIX = "marks."
        const val KEY_LEGACY_ID = "restore_id"
        const val KEY_LEGACY_MARKS = "marks"
        const val SEPARATOR = '\t'

        fun entryKey(restoreId: Long) = "$ENTRY_PREFIX$restoreId"
    }
}

/** A [RestoreJournal] kept in memory (tests, and hosts that never restore). */
class InMemoryRestoreJournal : RestoreJournal {
    private val entries = linkedMapOf<Long, Map<TaskId, LocalDateTime>>()

    override fun write(restoreId: Long, marks: Map<TaskId, LocalDateTime>) {
        entries[restoreId] = marks
    }

    override fun read(restoreId: Long): Map<TaskId, LocalDateTime>? = entries[restoreId]

    override fun allMarks(): List<Map<TaskId, LocalDateTime>> = entries.values.toList()

    override fun clear(restoreId: Long) {
        entries.remove(restoreId)
    }

    override fun clearIfPresent() {
        entries.clear()
    }
}
