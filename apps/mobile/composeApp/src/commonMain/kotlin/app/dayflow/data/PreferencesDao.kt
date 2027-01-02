package app.dayflow.data

import androidx.room.Dao
import androidx.room.Query

/**
 * Statements on `app_preferences` and `collapsed_categories` ([RoomPlannerPreferences], [RoomGoalFormDraftStore]). A collapse row is inserted only
 * for a category that exists, so an unknown id writes nothing.
 */
@Dao
interface PreferencesDao {

    @Query("SELECT value FROM app_preferences WHERE `key` = :key")
    suspend fun findValue(key: String): String?

    @Query("INSERT OR REPLACE INTO app_preferences (`key`, value) VALUES (:key, :value)")
    suspend fun putValue(key: String, value: String)

    @Query("DELETE FROM app_preferences WHERE `key` = :key")
    suspend fun deleteValue(key: String): Int

    @Query("SELECT category_id FROM collapsed_categories ORDER BY category_id")
    suspend fun findCollapsed(): List<String>

    /** Collapses [id] when it is an existing category; an unknown id or an already collapsed one writes nothing. */
    @Query("INSERT OR IGNORE INTO collapsed_categories (category_id) SELECT id FROM categories WHERE id = :id")
    suspend fun insertCollapsed(id: String)

    @Query("DELETE FROM collapsed_categories WHERE category_id = :id")
    suspend fun deleteCollapsed(id: String): Int
}
