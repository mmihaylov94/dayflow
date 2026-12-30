package app.dayflow.data

import app.dayflow.testing.TestCategories
import app.dayflow.lists.ListId
import app.dayflow.task.Category
import app.dayflow.task.ChecklistDraftItem
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.RemovedSubtask
import app.dayflow.task.RepeatEndKind
import app.dayflow.task.RepeatRule
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskId
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDateTime
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The Room-backed editor draft store (plan revision 003 sections C and D; AC-TF23a storage part). */
@RunWith(RobolectricTestRunner::class)
class RoomEditorDraftStoreTest {

    private val databases = TestDatabases()
    private val name = databases.newName()
    private var database = databases.open(name)
    private var store = RoomEditorDraftStore(database)

    @AfterTest
    fun tearDown() {
        databases.closeAndDeleteAll()
    }

    private fun item(n: Int, title: String, source: String? = null) =
        ChecklistDraftItem(ChecklistItemId("66666666-0000-4000-8000-" + n.toString().padStart(12, '0')), title, source, source?.let { "$it-item" })

    private val full = EditorDraft(
        targetTaskId = null,
        newTaskId = TaskId("77777777-0000-4000-8000-000000000001"),
        editorReturn = EditorReturn.DETAIL,
        detailReturn = EditorReturn.LIST_DETAIL,
        listId = ListId("11111111-0000-4000-8000-000000000001"),
        tab = EditorDraftTab.INBOX,
        viewedWeek = weekOf("2026-12-14"),
        title = "  Gym, half typed",
        category = TestCategories.FITNESS.id,
        notes = "",
        contentMode = TaskContentMode.CHECKLIST,
        weekStart = weekOf("2026-12-07"),
        dueDate = date("2026-12-11"),
        repeatRule = RepeatRule.WEEKDAYS,
        weekdays = setOf(DayOfWeek.FRIDAY, DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY),
        reminderAt = LocalDateTime.parse("2026-12-10T18:00"),
        moreExpanded = true,
        initialCategory = TestCategories.RANDOM.id,
        initialWeekStart = weekOf("2026-12-14"),
        updatedAt = Instant.parse("2026-12-07T09:00:01.234Z"),
        items = listOf(item(3, "Warm up"), item(1, "Squats", source = "list-1"), item(2, "")),
    )

    private val edit = full.copy(
        targetTaskId = TaskId("77777777-0000-4000-8000-000000000002"),
        newTaskId = null,
        editorReturn = EditorReturn.WEEK,
        detailReturn = null,
        listId = null,
        contentMode = TaskContentMode.NOTES,
        notes = "Bring a towel",
        weekStart = null,
        dueDate = null,
        repeatRule = null,
        weekdays = emptySet(),
        reminderAt = null,
        moreExpanded = false,
        initialWeekStart = null,
        items = emptyList(),
    )

    @Test
    fun aSavedDraftLoadsBackIdenticallyWithItemsInOrder() = runTest {
        assertNull(store.load())

        store.save(full)

        assertEquals(full, store.load())
        assertEquals(listOf(listOf<String?>("1")), database.rawRows("SELECT id FROM editor_draft"))
        assertEquals("1,3,5", database.rawRows("SELECT weekdays FROM editor_draft").single()[0])
    }

    @Test
    fun aDraftWithAPendingChecklistLoadsBackPendingWithNoItems() = runTest {
        val pending = edit.copy(contentMode = TaskContentMode.CHECKLIST, notes = "", checklistPending = true)
        store.save(full)

        store.save(pending)

        assertEquals(pending, store.load())
        assertEquals(listOf(listOf<String?>("1")), database.rawRows("SELECT checklist_pending FROM editor_draft"))
        assertEquals(listOf(listOf<String?>("0")), database.rawRows("SELECT COUNT(*) FROM editor_draft_items"))

        store.save(edit)
        assertEquals(edit, store.load(), "a complete draft replaces the pending one")
        assertEquals(listOf(listOf<String?>("0")), database.rawRows("SELECT checklist_pending FROM editor_draft"))
    }

    @Test
    fun aPendingRowWithItemsWrittenOutOfBandLoadsAsNoDraft() = runTest {
        store.save(full.copy(targetTaskId = edit.targetTaskId, newTaskId = null))
        database.rawExecute("UPDATE editor_draft SET checklist_pending = 1")

        assertNull(store.load(), "an unknown checklist never comes with items")
    }

    @Test
    fun aDraftSurvivesReopeningTheDatabase() = runTest {
        store.save(full)
        databases.close(database)

        database = databases.open(name)
        store = RoomEditorDraftStore(database)

        assertEquals(full, store.load())
    }

    @Test
    fun theSyncConflictOfADraftSurvivesReopeningTheDatabase() = runTest {
        val conflict = DraftConflict("entry-1", "Choose a planned day, then set the time to 14:00.")
        val drafts = listOf(full.copy(conflict = conflict), edit.copy(conflict = conflict)) // a new task, and an edit without a baseline
        drafts.forEach { draft ->
            store.save(draft)
            databases.close(database)
            database = databases.open(name)
            store = RoomEditorDraftStore(database)
            assertEquals(draft, store.load())
        }
        store.save(full)
        assertEquals(full, store.load(), "the next draft does not take it over")
        assertEquals(listOf(listOf<String?>("0")), database.rawRows("SELECT COUNT(*) FROM editor_draft_baseline"))

        store.save(drafts.first())
        database.rawExecute("UPDATE editor_draft_baseline SET target_task_id = 'x'")
        assertEquals(full, store.load(), "of another task")
        store.save(drafts.first())
        store.clear()
        assertEquals(listOf(listOf<String?>("0")), database.rawRows("SELECT COUNT(*) FROM editor_draft_baseline"))
    }

    @Test
    fun saveReplacesTheRowAndAllItemsAndClearDeletesBoth() = runTest {
        store.save(full)
        store.save(edit)

        assertEquals(edit, store.load())
        assertEquals(listOf(listOf<String?>("0")), database.rawRows("SELECT COUNT(*) FROM editor_draft_items"))

        store.save(full)
        store.clear()
        assertNull(store.load())
        assertEquals(listOf(listOf<String?>("0")), database.rawRows("SELECT COUNT(*) FROM editor_draft"))
        assertEquals(listOf(listOf<String?>("0")), database.rawRows("SELECT COUNT(*) FROM editor_draft_items"))
        store.clear() // nothing stored: still fine
        assertNull(store.load())
    }

    @Test
    fun concurrentSavesAndClearsNeverLeaveAHalfWrittenDraft() = runTest {
        coroutineScope {
            (1..40).map { n ->
                async(Dispatchers.Default) {
                    when (n % 3) {
                        0 -> store.clear()
                        1 -> store.save(full)
                        else -> store.save(edit)
                    }
                }
            }.awaitAll()
        }

        val loaded = store.load()
        val itemCount = database.rawRows("SELECT COUNT(*) FROM editor_draft_items").single()[0]!!.toInt()
        when (loaded) {
            null -> assertEquals(0, itemCount)
            full -> assertEquals(3, itemCount)
            edit -> assertEquals(0, itemCount)
            else -> error("a mixed draft was stored: $loaded")
        }
    }

    @Test
    fun aFailedSaveKeepsThePreviousDraft() = runTest {
        store.save(full)
        val duplicate = edit.copy(items = listOf(item(9, "One"), item(9, "Same id")))

        assertFailsWith<Exception> { store.save(duplicate) }

        assertEquals(full, store.load())
    }

    @Test
    fun unknownReturnAndTabIdsRestoreAsTheWeek() = runTest {
        store.save(full)
        database.rawExecute("UPDATE editor_draft SET editor_return = 'calendar', detail_return = 'nowhere', tab = 'today'")

        val loaded = store.load()

        assertEquals(full.copy(editorReturn = EditorReturn.WEEK, detailReturn = EditorReturn.WEEK, tab = EditorDraftTab.WEEK), loaded)
    }

    @Test
    fun anUnreadableRowLoadsAsNoDraftUntilReplaced() = runTest {
        // V2 section 3: an unknown category id is no longer unreadable; the draft restores with it (Slice B shows it).
        listOf(
            "UPDATE editor_draft SET content_mode = 'sketch'",
            "UPDATE editor_draft SET repeat_rule = 'monthly'",
            "UPDATE editor_draft SET weekdays = '5,1'",
            "UPDATE editor_draft SET due_date = '2026-13-01'",
        ).forEach { corruption ->
            store.save(full)
            database.rawExecute(corruption)
            assertNull(store.load(), corruption)
        }

        store.save(edit)
        assertEquals(edit, store.load())
        assertTrue(database.rawRows("SELECT COUNT(*) FROM editor_draft").single()[0] == "1")
    }

    // Removed subtasks (schema v9, AC-TF59)

    private fun removal(n: Int, title: String, index: Int, source: String? = null) = RemovedSubtask(item(n, title, source), index)

    private val withRemovals = full.copy(
        targetTaskId = edit.targetTaskId,
        newTaskId = null,
        removedItems = listOf(removal(7, "Stretch", 2), removal(8, "Cool down", 0, source = "list-9"), removal(6, "", 4)),
    )

    @Test
    fun removedSubtasksLoadBackInStackOrderWithTheirIndexAndSource() = runTest {
        store.save(withRemovals)

        val loaded = store.load()

        assertEquals(withRemovals, loaded)
        assertEquals(
            listOf("7", "8", "6"),
            loaded?.removedItems?.map { it.item.id.value.takeLast(1) },
            "the stack order is the stored order, last = latest",
        )
        assertEquals(listOf(2, 0, 4), loaded?.removedItems?.map { it.index })
        assertEquals("list-9", loaded?.removedItems?.get(1)?.item?.sourceListId)
        assertEquals("list-9-item", loaded?.removedItems?.get(1)?.item?.sourceItemId)
        assertEquals(
            listOf(listOf<String?>("0"), listOf<String?>("1"), listOf<String?>("2")),
            database.rawRows("SELECT stack_position FROM editor_draft_removed_items ORDER BY stack_position").map { it.take(1) },
        )
        assertEquals(
            listOf("2", "0", "4"),
            database.rawRows("SELECT original_index FROM editor_draft_removed_items ORDER BY stack_position").map { it[0] },
        )
    }

    @Test
    fun aDraftWithoutRemovalsLoadsWithAnEmptyListAndStoresNoRows() = runTest {
        store.save(full)

        assertEquals(emptyList(), store.load()?.removedItems)
        assertEquals(listOf(listOf<String?>("0")), database.rawRows("SELECT COUNT(*) FROM editor_draft_removed_items"))
    }

    @Test
    fun savingReplacesTheRemovedRowsAndClearDeletesThem() = runTest {
        store.save(withRemovals)
        val oneLess = withRemovals.copy(removedItems = withRemovals.removedItems.take(1))

        store.save(oneLess)

        assertEquals(oneLess, store.load())
        assertEquals(listOf(listOf<String?>("1")), database.rawRows("SELECT COUNT(*) FROM editor_draft_removed_items"))

        store.save(withRemovals.copy(removedItems = emptyList()))
        assertEquals(listOf(listOf<String?>("0")), database.rawRows("SELECT COUNT(*) FROM editor_draft_removed_items"), "Undo of all")

        store.save(withRemovals)
        store.clear()
        assertNull(store.load())
        assertEquals(listOf(listOf<String?>("0")), database.rawRows("SELECT COUNT(*) FROM editor_draft_removed_items"))
        assertEquals(listOf(listOf<String?>("0")), database.rawRows("SELECT COUNT(*) FROM editor_draft_items"))
    }

    @Test
    fun theItemsAndTheRemovedRowsAreSeparateAndBothSurviveReopening() = runTest {
        store.save(withRemovals)
        databases.close(database)

        database = databases.open(name)
        store = RoomEditorDraftStore(database)

        assertEquals(withRemovals, store.load())
        assertEquals(listOf(listOf<String?>("3")), database.rawRows("SELECT COUNT(*) FROM editor_draft_items"))
        assertEquals(listOf(listOf<String?>("3")), database.rawRows("SELECT COUNT(*) FROM editor_draft_removed_items"))
    }

    @Test
    fun aFailedSaveWithARepeatedRemovedIdKeepsThePreviousDraftAndItsRemovals() = runTest {
        store.save(withRemovals)
        val duplicate = withRemovals.copy(removedItems = listOf(removal(5, "One", 0), removal(5, "Same id", 1)))

        assertFailsWith<Exception> { store.save(duplicate) }

        assertEquals(withRemovals, store.load(), "the save is one transaction")
    }

    @Test
    fun aPendingDraftNeverStoresRemovals() = runTest {
        store.save(withRemovals)
        val pending = edit.copy(contentMode = TaskContentMode.CHECKLIST, notes = "", checklistPending = true)

        store.save(pending)

        assertEquals(pending, store.load())
        assertEquals(emptyList(), store.load()?.removedItems)
        assertEquals(listOf(listOf<String?>("0")), database.rawRows("SELECT COUNT(*) FROM editor_draft_removed_items"))
        assertFailsWith<IllegalArgumentException> { pending.copy(removedItems = listOf(removal(1, "x", 0))) }
    }

    // F001 F1: the "After N" count is a Long on the same INTEGER column, so long counts survive verbatim.
    @Test
    fun longRepeatCountsSurviveReopening() = runTest {
        listOf(1000L, 3650L, 999_999_999_999_999_999L, Long.MAX_VALUE / 10).forEach { count ->
            val draft = full.copy(repeatRule = RepeatRule.DAILY, weekdays = emptySet(), repeatEndKind = RepeatEndKind.COUNT, repeatCount = count)
            store.save(draft)
            databases.close(database)
            database = databases.open(name)
            store = RoomEditorDraftStore(database)

            assertEquals(count, store.load()?.repeatCount, "count $count")
            assertEquals(listOf(listOf<String?>(count.toString())), database.rawRows("SELECT repeat_count FROM editor_draft"))
        }
    }
}
