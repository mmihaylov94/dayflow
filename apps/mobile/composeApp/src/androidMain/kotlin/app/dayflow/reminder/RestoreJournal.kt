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
 */
interface RestoreJournal {
    /** Records [marks] for restore [restoreId], replacing any earlier entry, durably before it returns. */
    fun write(restoreId: Long, marks: Map<TaskId, LocalDateTime>)

    /** The marks recorded for [restoreId], or null when the journal holds another id or nothing. */
    fun read(restoreId: Long): Map<TaskId, LocalDateTime>?

    /** Removes the entry when it is for [restoreId]. */
    fun clear(restoreId: Long)

    /** Removes any entry (a journal without a committed marker belongs to a restore that never committed). */
    fun clearIfPresent()
}

/** [RestoreJournal] in the SharedPreferences file `app.dayflow.backup.restore_journal`, written with `commit()`. */
class SharedPreferencesRestoreJournal(context: Context) : RestoreJournal {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    override fun write(restoreId: Long, marks: Map<TaskId, LocalDateTime>) {
        prefs.edit(commit = true) {
            clear()
            putLong(KEY_ID, restoreId)
            putStringSet(KEY_MARKS, marks.mapTo(HashSet()) { (id, value) -> "${id.value}$SEPARATOR$value" })
        }
    }

    override fun read(restoreId: Long): Map<TaskId, LocalDateTime>? {
        if (!prefs.contains(KEY_ID) || prefs.getLong(KEY_ID, 0) != restoreId) return null
        return prefs.getStringSet(KEY_MARKS, emptySet()).orEmpty().mapNotNull { entry ->
            val split = entry.lastIndexOf(SEPARATOR)
            if (split <= 0) return@mapNotNull null
            val value = try {
                LocalDateTime.parse(entry.substring(split + 1))
            } catch (e: IllegalArgumentException) {
                return@mapNotNull null
            }
            TaskId(entry.substring(0, split)) to value
        }.toMap()
    }

    override fun clear(restoreId: Long) {
        if (prefs.getLong(KEY_ID, 0) == restoreId) prefs.edit(commit = true) { clear() }
    }

    override fun clearIfPresent() {
        if (prefs.all.isNotEmpty()) prefs.edit(commit = true) { clear() }
    }

    private companion object {
        const val FILE = "app.dayflow.backup.restore_journal"
        const val KEY_ID = "restore_id"
        const val KEY_MARKS = "marks"
        const val SEPARATOR = '\t'
    }
}

/** A [RestoreJournal] kept in memory (tests, and hosts that never restore). */
class InMemoryRestoreJournal : RestoreJournal {
    private var entry: Pair<Long, Map<TaskId, LocalDateTime>>? = null

    override fun write(restoreId: Long, marks: Map<TaskId, LocalDateTime>) {
        entry = restoreId to marks
    }

    override fun read(restoreId: Long): Map<TaskId, LocalDateTime>? = entry?.takeIf { it.first == restoreId }?.second

    override fun clear(restoreId: Long) {
        if (entry?.first == restoreId) entry = null
    }

    override fun clearIfPresent() {
        entry = null
    }
}
