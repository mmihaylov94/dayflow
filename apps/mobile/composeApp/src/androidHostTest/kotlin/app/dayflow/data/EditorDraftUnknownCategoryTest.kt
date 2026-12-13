package app.dayflow.data

import app.dayflow.task.CategoryId
import app.dayflow.task.ChecklistDraftItem
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.RemovedSubtask
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskId
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A stored editor draft whose category id is not in the catalog is restored as stored, never dropped (V2 section 3,
 * AC-CS14): the editor then shows no category chosen. There is no foreign key, so such a draft can exist after the
 * category was deleted by another build or out of band.
 */
@RunWith(RobolectricTestRunner::class)
class EditorDraftUnknownCategoryTest {

    private val harness = RepositoryHarness()
    private val database get() = harness.database
    private val gone = CategoryId("deleted-category")

    @AfterTest
    fun tearDown() {
        harness.close()
    }

    private fun draft(category: CategoryId, initial: CategoryId = category) = EditorDraft(
        targetTaskId = null,
        newTaskId = TaskId.random(),
        editorReturn = EditorReturn.INBOX,
        detailReturn = null,
        listId = null,
        tab = EditorDraftTab.INBOX,
        viewedWeek = weekOf("2026-12-07"),
        title = "Half typed",
        category = category,
        notes = "some notes",
        contentMode = TaskContentMode.CHECKLIST,
        weekStart = null,
        dueDate = null,
        repeatRule = null,
        weekdays = emptySet(),
        reminderAt = null,
        moreExpanded = false,
        initialCategory = initial,
        initialWeekStart = null,
        updatedAt = Instant.fromEpochMilliseconds(1_795_000_000_900),
        items = listOf(ChecklistDraftItem(ChecklistItemId("66666666-0000-4000-8000-000000000001"), "Item", null, null)),
        removedItems = listOf(
            RemovedSubtask(ChecklistDraftItem(ChecklistItemId("66666666-0000-4000-8000-000000000002"), "Gone item", null, null), 0),
        ),
    )

    @Test
    fun aDraftWithAnUnknownCategoryIsSavedAndRestoredWithEveryFieldAndItem() = runTest {
        val store = RoomEditorDraftStore(database)
        val saved = draft(gone)

        store.save(saved)

        assertEquals(saved, assertNotNull(store.load()))
    }

    @Test
    fun theUnknownCategorySurvivesReopeningTheFile() = runTest {
        val saved = draft(gone, initial = CategoryId("another-gone"))
        RoomEditorDraftStore(database).save(saved)

        harness.reopen()

        assertEquals(saved, RoomEditorDraftStore(harness.database).load())
    }

    @Test
    fun aDraftOfACategoryDeletedAfterwardsIsKeptWithoutAReplacement() = runTest {
        val store = RoomEditorDraftStore(database)
        val saved = draft(CategoryId("shopping"))
        // A draft refers to the category, so a delete needs a replacement; deleting it out of band leaves a dangling id.
        store.save(saved)
        database.rawExecute("DELETE FROM categories WHERE id = 'shopping'")

        assertEquals(saved, store.load())
        assertEquals(1, database.count("editor_draft"))
    }

    @Test
    fun savingAgainWithAnotherUnknownIdReplacesTheDraftNotTheCatalog() = runTest {
        val store = RoomEditorDraftStore(database)
        store.save(draft(gone))
        val second = draft(CategoryId("second-gone")).copy(title = "Second")

        store.save(second)

        assertEquals(second, store.load())
        assertEquals(6, database.count("categories"), "an unknown id never creates a category")
    }

    @Test
    fun aDraftForAnExistingTaskWithAnUnknownCategoryIsRestored() = runTest {
        val task = harness.create(harness.draft(title = "Existing", categoryId = "random"))
        val store = RoomEditorDraftStore(database)
        val saved = draft(gone).copy(targetTaskId = task.id, newTaskId = null)

        store.save(saved)

        assertEquals(saved, store.load())
    }
}
