package app.dayflow.data

import androidx.room.deferredTransaction
import androidx.room.immediateTransaction
import androidx.room.useReaderConnection
import androidx.room.useWriterConnection
import app.dayflow.lists.ListId
import app.dayflow.task.Category
import app.dayflow.task.ChecklistDraftItem
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.RepeatRule
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskId
import app.dayflow.task.WeekStart
import kotlin.time.Instant
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.LocalDate

/**
 * The production [EditorDraftStore] on the `editor_draft` and `editor_draft_items` tables (plan revision 003 sections C
 * and D). Every [save] and [clear] holds one [Mutex] and runs as one immediate write transaction that writes the row and
 * all its items, so calls are applied in the order they acquire the lock and a draft is never half written.
 *
 * [load] reads the row and its items in one read transaction. Stored [EditorReturn] and [EditorDraftTab] ids that are
 * unknown restore as [EditorReturn.WEEK] and [EditorDraftTab.WEEK] (plan section D fallback). A row whose other values
 * cannot be read (an unknown category, content mode or repeat rule, or a malformed date, week or weekday list, which only
 * an out-of-band edit can cause) loads as no draft; it stays stored until the next [save] or [clear] replaces it.
 */
class RoomEditorDraftStore internal constructor(private val database: DayflowDatabase) : EditorDraftStore {
    private val dao = database.editorDraftDao()
    private val mutex = Mutex()

    override suspend fun load(): EditorDraft? = database.useReaderConnection { connection ->
        connection.deferredTransaction {
            val row = dao.findDraft() ?: return@deferredTransaction null
            row.toDraftOrNull(dao.findItems())
        }
    }

    override suspend fun save(draft: EditorDraft) = mutex.withLock {
        database.useWriterConnection { connection ->
            connection.immediateTransaction {
                dao.deleteItems()
                dao.replaceDraft(draft.toEntity())
                val items = draft.items.mapIndexed { position, item ->
                    EditorDraftItemEntity(item.id.value, position, item.title, item.sourceListId, item.sourceItemId)
                }
                if (items.isNotEmpty()) dao.insertItems(items)
            }
        }
    }

    override suspend fun clear() = mutex.withLock {
        database.useWriterConnection { connection ->
            connection.immediateTransaction {
                dao.deleteItems()
                dao.deleteDraft()
            }
        }
        Unit
    }
}

/** The row [EditorDraftStore.save] writes for this draft (its items go to `editor_draft_items`). */
internal fun EditorDraft.toEntity(): EditorDraftEntity = EditorDraftEntity(
    targetTaskId = targetTaskId?.value,
    newTaskId = newTaskId?.value,
    editorReturn = editorReturn.id,
    detailReturn = detailReturn?.id,
    listId = listId?.value,
    tab = tab.id,
    viewedWeek = viewedWeek.toStorage(),
    title = title,
    categoryId = category.id,
    notes = notes,
    contentMode = contentMode.id,
    weekStart = weekStart.toStorage(),
    dueDate = dueDate?.toStorage(),
    repeatRule = repeatRule?.id,
    weekdays = weekdays.toWeekdaysStorage(),
    reminderAt = reminderAt?.toReminderStorage(),
    moreExpanded = moreExpanded,
    initialCategoryId = initialCategory.id,
    initialWeekStart = initialWeekStart.toStorage(),
    updatedAt = updatedAt.toStorage(),
    checklistPending = checklistPending,
)

/** The draft this row and its [items] (in position order) hold, or null when a value cannot be read. */
internal fun EditorDraftEntity.toDraftOrNull(items: List<EditorDraftItemEntity>): EditorDraft? = try {
    EditorDraft(
        targetTaskId = targetTaskId?.let(::TaskId),
        newTaskId = newTaskId?.let(::TaskId),
        editorReturn = EditorReturn.fromId(editorReturn) ?: EditorReturn.WEEK,
        detailReturn = detailReturn?.let { EditorReturn.fromId(it) ?: EditorReturn.WEEK },
        listId = listId?.let(::ListId),
        tab = EditorDraftTab.fromId(tab) ?: EditorDraftTab.WEEK,
        viewedWeek = weekOf(viewedWeek),
        title = title,
        category = Category.fromId(categoryId) ?: return null,
        notes = notes,
        contentMode = TaskContentMode.fromId(contentMode) ?: return null,
        weekStart = weekStart?.let(::weekOf),
        dueDate = dueDate?.let(LocalDate::parse),
        repeatRule = repeatRule?.let { RepeatRule.fromId(it) ?: return null },
        weekdays = weekdaysFromStorage(weekdays, "Editor draft"),
        reminderAt = reminderAt?.let(::reminderFromStorage),
        moreExpanded = moreExpanded,
        initialCategory = Category.fromId(initialCategoryId) ?: return null,
        initialWeekStart = initialWeekStart?.let(::weekOf),
        updatedAt = Instant.fromEpochMilliseconds(updatedAt),
        items = items.sortedBy { it.position }.map {
            ChecklistDraftItem(ChecklistItemId(it.itemId), it.title, it.sourceListId, it.sourceItemId)
        },
        checklistPending = checklistPending,
    )
} catch (e: IllegalArgumentException) {
    null // a malformed date or reminder (kotlinx-datetime parse failures are IllegalArgumentException)
} catch (e: IllegalStateException) {
    null // malformed weekdays
}

/** A stored Monday; a stored non-Monday date is normalised to its week, as `tasks.week_start` is. */
private fun weekOf(value: String): WeekStart = WeekStart.containing(LocalDate.parse(value))
