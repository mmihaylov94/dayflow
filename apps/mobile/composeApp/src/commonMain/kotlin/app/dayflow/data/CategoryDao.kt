package app.dayflow.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

/**
 * Focused statements on `categories` and the category references in `tasks`, `task_series` and `editor_draft`. Updates
 * write only when something changes and return the rows changed. [CategoryRepository] runs every write in one
 * immediate transaction.
 */
@Dao
interface CategoryDao {

    /** The catalog in display order. */
    @Query("SELECT * FROM categories ORDER BY sort_key, id")
    suspend fun findAll(): List<CategoryEntity>

    @Query("SELECT * FROM categories WHERE id = :id")
    suspend fun find(id: String): CategoryEntity?

    @Query("SELECT * FROM categories WHERE name_key = :nameKey")
    suspend fun findByNameKey(nameKey: String): CategoryEntity?

    @Query("SELECT EXISTS (SELECT 1 FROM categories WHERE id = :id)")
    suspend fun exists(id: String): Boolean

    /** Never replaces: a duplicate id or name key throws. */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(category: CategoryEntity)

    @Query(
        """
        UPDATE categories SET name = :name, name_key = :nameKey, updated_at = :updatedAt
        WHERE id = :id AND (name IS NOT :name OR name_key IS NOT :nameKey)
        """,
    )
    suspend fun updateName(id: String, name: String, nameKey: String, updatedAt: Long): Int

    /** Name, icon and color in one statement; writes only when one of them differs. */
    @Query(
        """
        UPDATE categories SET name = :name, name_key = :nameKey, icon = :icon, color = :color, updated_at = :updatedAt
        WHERE id = :id AND (name IS NOT :name OR name_key IS NOT :nameKey OR icon IS NOT :icon OR color IS NOT :color)
        """,
    )
    suspend fun updateCategory(id: String, name: String, nameKey: String, icon: String, color: String, updatedAt: Long): Int

    /** The visible position of [id]: how many categories sort before it. */
    @Query(
        """
        SELECT COUNT(*) FROM categories AS own JOIN categories AS other
            ON other.sort_key < own.sort_key OR (other.sort_key = own.sort_key AND other.id < own.id)
        WHERE own.id = :id
        """,
    )
    suspend fun rank(id: String): Int

    @Query("UPDATE categories SET sort_key = :sortKey, updated_at = :updatedAt WHERE id = :id AND sort_key IS NOT :sortKey")
    suspend fun updateSortKey(id: String, sortKey: String, updatedAt: Long): Int

    @Query("DELETE FROM categories WHERE id = :id")
    suspend fun delete(id: String): Int

    @Query("SELECT COUNT(*) FROM tasks WHERE category_id = :id")
    suspend fun countTasks(id: String): Int

    @Query("SELECT COUNT(*) FROM tasks WHERE category_id = :id AND completed_at IS NOT NULL")
    suspend fun countCompletedTasks(id: String): Int

    @Query("SELECT COUNT(*) FROM task_series WHERE category_id = :id")
    suspend fun countSeries(id: String): Int

    @Query("SELECT COUNT(*) FROM editor_draft WHERE category_id = :id OR initial_category_id = :id")
    suspend fun countDrafts(id: String): Int

    /** Moves every task of [from] to [to]; `updated_at` and every other column stay (agent default). */
    @Query("UPDATE tasks SET category_id = :to WHERE category_id = :from")
    suspend fun reassignTasks(from: String, to: String): Int

    @Query("UPDATE task_series SET category_id = :to WHERE category_id = :from")
    suspend fun reassignSeries(from: String, to: String): Int

    @Query("UPDATE editor_draft SET category_id = :to WHERE category_id = :from")
    suspend fun reassignDraftCategory(from: String, to: String): Int

    @Query("UPDATE editor_draft SET initial_category_id = :to WHERE initial_category_id = :from")
    suspend fun reassignDraftInitialCategory(from: String, to: String): Int

    @Query("DELETE FROM collapsed_categories WHERE category_id = :id")
    suspend fun deleteCollapsed(id: String): Int
}
