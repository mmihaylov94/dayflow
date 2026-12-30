package app.dayflow.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

/**
 * Statements on `editor_draft`, `editor_draft_items`, `editor_draft_removed_items` (schema v10) and `editor_draft_baseline`
 * (schema v16). [RoomEditorDraftStore] runs them in transactions.
 */
@Dao
interface EditorDraftDao {
    @Query("SELECT * FROM editor_draft WHERE id = $EDITOR_DRAFT_ID")
    suspend fun findDraft(): EditorDraftEntity?

    @Query("SELECT * FROM editor_draft_items ORDER BY position")
    suspend fun findItems(): List<EditorDraftItemEntity>

    /** Replaces the one draft row. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun replaceDraft(draft: EditorDraftEntity)

    /** Never replaces: a repeated item id throws. */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertItems(items: List<EditorDraftItemEntity>)

    @Query("SELECT * FROM editor_draft_removed_items ORDER BY stack_position")
    suspend fun findRemovedItems(): List<EditorDraftRemovedItemEntity>

    /** Never replaces: a repeated item id throws. */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertRemovedItems(items: List<EditorDraftRemovedItemEntity>)

    @Query("DELETE FROM editor_draft")
    suspend fun deleteDraft(): Int

    @Query("DELETE FROM editor_draft_items")
    suspend fun deleteItems(): Int

    @Query("DELETE FROM editor_draft_removed_items")
    suspend fun deleteRemovedItems(): Int

    /** The task the stored draft edits; null for a new task's draft and without a draft. */
    @Query("SELECT target_task_id FROM editor_draft WHERE id = $EDITOR_DRAFT_ID")
    suspend fun findDraftTarget(): String?

    @Query("SELECT * FROM editor_draft_baseline WHERE id = $SYNC_SINGLE_ROW_ID")
    suspend fun findBaseline(): EditorDraftBaselineEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertBaseline(baseline: EditorDraftBaselineEntity)

    @Query("DELETE FROM editor_draft_baseline")
    suspend fun deleteBaseline(): Int

    @Query("DELETE FROM editor_draft_items WHERE item_id = :newId AND EXISTS (SELECT 1 FROM editor_draft_items WHERE item_id = :id)")
    suspend fun makeRoomForItem(id: String, newId: String): Int

    @Query("UPDATE editor_draft_items SET item_id = :newId WHERE item_id = :id")
    suspend fun moveItem(id: String, newId: String): Int

    @Query(
        "DELETE FROM editor_draft_removed_items WHERE item_id = :newId AND EXISTS (SELECT 1 FROM editor_draft_removed_items WHERE item_id = :id)",
    )
    suspend fun makeRoomForRemovedItem(id: String, newId: String): Int

    @Query("UPDATE editor_draft_removed_items SET item_id = :newId WHERE item_id = :id")
    suspend fun moveRemovedItem(id: String, newId: String): Int

    @Query("UPDATE editor_draft SET convert_item_id = :newId WHERE convert_item_id = :id")
    suspend fun moveConversion(id: String, newId: String): Int

    /** A subtask's random ID stands for nothing else in the stored text. */
    @Query("UPDATE editor_draft_baseline SET field_values = REPLACE(field_values, :id, :newId), items = REPLACE(items, :id, :newId)")
    suspend fun moveBaselineItem(id: String, newId: String): Int

    /** Subtask [id] is [newId] now, in every part of the draft, which names each once; inside the caller's transaction. */
    suspend fun moveSubtask(id: String, newId: String) {
        makeRoomForItem(id, newId)
        moveItem(id, newId)
        makeRoomForRemovedItem(id, newId)
        moveRemovedItem(id, newId)
        moveConversion(id, newId)
        moveBaselineItem(id, newId)
    }

    /** Removes the draft, its subtasks and its baseline; inside the caller's transaction. */
    suspend fun clearAll() {
        deleteItems()
        deleteRemovedItems()
        deleteBaseline()
        deleteDraft()
    }
}
