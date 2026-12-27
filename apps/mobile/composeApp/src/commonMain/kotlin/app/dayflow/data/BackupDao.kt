package app.dayflow.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

/**
 * Whole-table statements for backup and restore (v2 section 5) over the 15 backed-up tables: read every row, delete
 * every row, insert rows without replacing, write and clear the pending-restore marker, and count. [RoomBackupStore] runs them in one transaction. A DAO is not part of the exported schema, so
 * adding it changes neither the schema file nor the identity hash. Every other table is in [BACKUP_EXCLUDED_TABLES]; both are checked by [RoomBackupStore]'s inventory.
 */
@Dao
interface BackupDao {
    @Query("SELECT * FROM tasks ORDER BY id")
    suspend fun tasks(): List<TaskEntity>

    @Query("SELECT * FROM task_series ORDER BY id")
    suspend fun series(): List<TaskSeriesEntity>

    @Query("SELECT * FROM task_checklist_items ORDER BY id")
    suspend fun taskChecklistItems(): List<TaskChecklistItemEntity>

    @Query("SELECT * FROM series_checklist_items ORDER BY id")
    suspend fun seriesChecklistItems(): List<SeriesChecklistItemEntity>

    @Query("SELECT * FROM lists ORDER BY id")
    suspend fun lists(): List<ListEntity>

    @Query("SELECT * FROM list_items ORDER BY id")
    suspend fun listItems(): List<ListItemEntity>

    @Query("SELECT * FROM checklist_trips ORDER BY id")
    suspend fun trips(): List<ChecklistTripEntity>

    @Query("SELECT * FROM checklist_trip_items ORDER BY id")
    suspend fun tripItems(): List<ChecklistTripItemEntity>

    @Query("SELECT * FROM editor_draft ORDER BY id")
    suspend fun drafts(): List<EditorDraftEntity>

    @Query("SELECT * FROM editor_draft_items ORDER BY item_id")
    suspend fun draftItems(): List<EditorDraftItemEntity>

    @Query("SELECT * FROM editor_draft_removed_items ORDER BY item_id")
    suspend fun draftRemovedItems(): List<EditorDraftRemovedItemEntity>

    @Query("SELECT * FROM categories ORDER BY sort_key, id")
    suspend fun categories(): List<CategoryEntity>

    @Query("SELECT * FROM collapsed_categories ORDER BY category_id")
    suspend fun collapsedCategories(): List<CollapsedCategoryEntity>

    @Query("SELECT * FROM app_preferences ORDER BY `key`")
    suspend fun appPreferences(): List<AppPreferenceEntity>

    @Query("SELECT * FROM goals ORDER BY id")
    suspend fun goals(): List<GoalEntity>

    @Query("SELECT value FROM app_preferences WHERE `key` = :key")
    suspend fun preference(key: String): String?

    @Query("INSERT OR REPLACE INTO app_preferences (`key`, value) VALUES (:key, :value)")
    suspend fun putPreference(key: String, value: String)

    @Query("DELETE FROM app_preferences WHERE `key` = :key AND value = :value")
    suspend fun deletePreference(key: String, value: String): Int

    @Query("DELETE FROM categories")
    suspend fun deleteCategories(): Int

    @Query("DELETE FROM collapsed_categories")
    suspend fun deleteCollapsedCategories(): Int

    @Query("DELETE FROM app_preferences")
    suspend fun deleteAppPreferences(): Int

    @Query("DELETE FROM goals")
    suspend fun deleteGoals(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertCategories(rows: List<CategoryEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertCollapsedCategories(rows: List<CollapsedCategoryEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAppPreferences(rows: List<AppPreferenceEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertGoals(rows: List<GoalEntity>)

    @Query("DELETE FROM tasks")
    suspend fun deleteTasks(): Int

    @Query("DELETE FROM task_series")
    suspend fun deleteSeries(): Int

    @Query("DELETE FROM task_checklist_items")
    suspend fun deleteTaskChecklistItems(): Int

    @Query("DELETE FROM series_checklist_items")
    suspend fun deleteSeriesChecklistItems(): Int

    @Query("DELETE FROM lists")
    suspend fun deleteLists(): Int

    @Query("DELETE FROM list_items")
    suspend fun deleteListItems(): Int

    @Query("DELETE FROM checklist_trips")
    suspend fun deleteTrips(): Int

    @Query("DELETE FROM checklist_trip_items")
    suspend fun deleteTripItems(): Int

    @Query("DELETE FROM editor_draft")
    suspend fun deleteDrafts(): Int

    @Query("DELETE FROM editor_draft_items")
    suspend fun deleteDraftItems(): Int

    @Query("DELETE FROM editor_draft_removed_items")
    suspend fun deleteDraftRemovedItems(): Int

    /** Not a backup table: the baseline belongs to the draft a restore replaces. */
    @Query("DELETE FROM editor_draft_baseline")
    suspend fun deleteDraftBaseline(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertTasks(rows: List<TaskEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertSeries(rows: List<TaskSeriesEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertTaskChecklistItems(rows: List<TaskChecklistItemEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertSeriesChecklistItems(rows: List<SeriesChecklistItemEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertLists(rows: List<ListEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertListItems(rows: List<ListItemEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertTrips(rows: List<ChecklistTripEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertTripItems(rows: List<ChecklistTripItemEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertDrafts(rows: List<EditorDraftEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertDraftItems(rows: List<EditorDraftItemEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertDraftRemovedItems(rows: List<EditorDraftRemovedItemEntity>)

    @Query(
        """
        SELECT (SELECT COUNT(*) FROM tasks) AS tasks, (SELECT COUNT(*) FROM task_series) AS series,
            (SELECT COUNT(*) FROM task_checklist_items) AS taskChecklistItems,
            (SELECT COUNT(*) FROM series_checklist_items) AS seriesChecklistItems,
            (SELECT COUNT(*) FROM lists) AS lists, (SELECT COUNT(*) FROM list_items) AS listItems,
            (SELECT COUNT(*) FROM checklist_trips) AS trips, (SELECT COUNT(*) FROM checklist_trip_items) AS tripItems,
            (SELECT COUNT(*) FROM editor_draft) AS drafts, (SELECT COUNT(*) FROM editor_draft_items) AS draftItems,
            (SELECT COUNT(*) FROM editor_draft_removed_items) AS draftRemovedItems,
            (SELECT COUNT(*) FROM categories) AS categories,
            (SELECT COUNT(*) FROM collapsed_categories) AS collapsedCategories,
            (SELECT COUNT(*) FROM app_preferences) AS appPreferences, (SELECT COUNT(*) FROM goals) AS goals
        """,
    )
    suspend fun countRows(): BackupTableCounts

}

/** Row counts of every table, as [BackupDao.countRows] reads them in one statement. */
data class BackupTableCounts(
    val tasks: Int,
    val series: Int,
    val taskChecklistItems: Int,
    val seriesChecklistItems: Int,
    val lists: Int,
    val listItems: Int,
    val trips: Int,
    val tripItems: Int,
    val drafts: Int,
    val draftItems: Int,
    val draftRemovedItems: Int,
    val categories: Int,
    val collapsedCategories: Int,
    val appPreferences: Int,
    val goals: Int,
)
