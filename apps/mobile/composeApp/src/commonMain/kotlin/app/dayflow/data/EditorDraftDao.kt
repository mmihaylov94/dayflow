package app.dayflow.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

/**
 * Statements on `editor_draft`, `editor_draft_items` and `editor_draft_removed_items` (schema v10). [RoomEditorDraftStore]
 * runs them in transactions.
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
}
