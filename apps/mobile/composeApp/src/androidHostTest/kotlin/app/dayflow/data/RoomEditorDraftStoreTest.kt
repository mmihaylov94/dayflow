package app.dayflow.data

import app.dayflow.lists.ListId
import app.dayflow.task.Category
import app.dayflow.task.ChecklistDraftItem
import app.dayflow.task.ChecklistItemId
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
        category = Category.FITNESS,
        notes = "",
        contentMode = TaskContentMode.CHECKLIST,
        weekStart = weekOf("2026-12-07"),
        dueDate = date("2026-12-11"),
        repeatRule = RepeatRule.WEEKDAYS,
        weekdays = setOf(DayOfWeek.FRIDAY, DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY),
        reminderAt = LocalDateTime.parse("2026-12-10T18:00"),
        moreExpanded = true,
        initialCategory = Category.RANDOM,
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
        listOf(
            "UPDATE editor_draft SET category_id = 'groceries'",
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
}
