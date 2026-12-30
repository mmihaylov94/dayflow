package app.dayflow.data

import androidx.room.deferredTransaction
import androidx.room.useReaderConnection
import app.dayflow.goals.GoalId
import app.dayflow.lists.ListId
import app.dayflow.task.CategoryId
import app.dayflow.task.ChecklistDraftItem
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.ConversionSource
import app.dayflow.task.RemovedSubtask
import app.dayflow.task.RepeatEndKind
import app.dayflow.task.RepeatRule
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskId
import app.dayflow.task.TaskPriority
import app.dayflow.task.WeekStart
import app.dayflow.task.withItemIds
import kotlin.time.Instant
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/**
 * The production [EditorDraftStore] on the `editor_draft`, `editor_draft_items` and `editor_draft_removed_items` tables
 * (plan revision 003 sections C and D; removed subtasks since schema v9). Every [save] and [clear] holds one [Mutex] and
 * runs as one immediate write transaction that writes the row, all its items and all its removed subtasks, so calls are
 * applied in the order they acquire the lock and a draft is never half written.
 *
 * [load] reads the row and its items in one read transaction. Stored [EditorReturn] and [EditorDraftTab] ids that are
 * unknown restore as [EditorReturn.WEEK] and [EditorDraftTab.WEEK] (plan section D fallback). Category ids load as stored,
 * even when no longer in the catalog (V2 section 3, AC-CS14): the draft is kept and the editor restores it with no
 * category chosen. A row whose other values cannot be read (an unknown content mode, repeat rule, priority or repeat
 * end kind, or a malformed date, time, week or weekday list, which only an out-of-band edit can cause) loads as no
 * draft; it stays stored until the next [save] or [clear] replaces it.
 *
 * Schema v10 fields round-trip as given, nulls included: a row written before v10 loads with a null priority, planned
 * time and repeat end kind (a legacy draft the editor restores by inheriting from the stored task). The editor writes a non-null
 * priority and repeat end kind on every save.
 *
 * Schema v11: a draft's [EditorDraft.conversion] is stored as `convert_item_id` and `convert_task_id`; a row written
 * before v11 (both null) loads with no conversion, and so does a row with only one of them.
 *
 * Schema v13: [EditorDraft.goalId] is stored as `goal_id`; a row written before v13 loads with no
 * goal. A goal deleted since the draft was written still loads; the editor shows no goal for it and Save stores none.
 *
 * Schema v16: [EditorDraft.baseline] is written and deleted with the draft in `editor_draft_baseline`. One that cannot be
 * read, or that belongs to another task, loads as none. Its JSON also holds [EditorDraft.movedItems] and
 * [EditorDraft.repeatAnswer]; a row without them loads with none. [EditorDraft.conflict] is in the same row, which a new
 * task's draft has only for it.
 */
class RoomEditorDraftStore internal constructor(
    private val database: DayflowDatabase,
    epoch: DataEpochCounter = DataEpochCounter(),
) : EditorDraftStore {
    private val dao = database.editorDraftDao()
    private val writer = PlannerWriter(database, epoch)
    private val mutex = Mutex()

    override suspend fun load(): EditorDraft? = database.useReaderConnection { connection ->
        connection.deferredTransaction {
            val row = dao.findDraft() ?: return@deferredTransaction null
            row.toDraftOrNull(dao.findItems(), dao.findRemovedItems())?.withBaseline(dao.findBaseline())
        }
    }

    /** An editor that opened before a subtask got its first ID back can still save the other one. The draft is stored with the first. */
    override suspend fun save(draft: EditorDraft) = mutex.withLock {
        writer.write {
            val current = draft.withItemIds(database.movedSubtasks.of(draft.itemIds, database.taskChecklistDao()))
            dao.deleteItems()
            dao.deleteRemovedItems()
            dao.deleteBaseline()
            dao.replaceDraft(current.toEntity())
            current.toBaselineEntity()?.let { dao.insertBaseline(it) }
            val items = current.items.mapIndexed { position, item ->
                EditorDraftItemEntity(item.id.value, position, item.title, item.sourceListId, item.sourceItemId)
            }
            if (items.isNotEmpty()) dao.insertItems(items)
            val removed = current.removedItems.mapIndexed { stackPosition, removal ->
                val item = removal.item
                EditorDraftRemovedItemEntity(
                    item.id.value,
                    stackPosition,
                    removal.index,
                    item.title,
                    item.sourceListId,
                    item.sourceItemId,
                )
            }
            if (removed.isNotEmpty()) dao.insertRemovedItems(removed)
        }
    }

    override suspend fun clear() = mutex.withLock {
        writer.write {
            dao.clearAll()
        }
        Unit
    }
}

/** Every subtask this draft names. */
private val EditorDraft.itemIds: Set<ChecklistItemId>
    get() = (items.map { it.id } + removedItems.map { it.item.id } + movedItems + baseline?.items.orEmpty().map { it.id } + listOfNotNull(conversion?.itemId)).toSet()

private fun EditorDraft.withItemIds(ids: Map<ChecklistItemId, ChecklistItemId>): EditorDraft = if (ids.isEmpty()) this else copy(
    items = items.map { it.copy(id = ids[it.id] ?: it.id) }.distinctBy { it.id },
    removedItems = removedItems.map { it.copy(item = it.item.copy(id = ids[it.item.id] ?: it.item.id)) }.distinctBy { it.item.id },
    movedItems = movedItems.map { ids[it] ?: it }.distinct(),
    baseline = baseline?.withItemIds(ids),
    conversion = conversion?.let { it.copy(itemId = ids[it.itemId] ?: it.itemId) },
)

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
    categoryId = category.value,
    notes = notes,
    contentMode = contentMode.id,
    weekStart = weekStart.toStorage(),
    dueDate = dueDate?.toStorage(),
    repeatRule = repeatRule?.id,
    weekdays = weekdays.toWeekdaysStorage(),
    reminderAt = reminderAt?.toReminderStorage(),
    moreExpanded = moreExpanded,
    initialCategoryId = initialCategory.value,
    initialWeekStart = initialWeekStart.toStorage(),
    updatedAt = updatedAt.toStorage(),
    checklistPending = checklistPending,
    priority = priority?.id,
    plannedTime = plannedTime?.toStorage(),
    repeatEnd = repeatEndKind?.id,
    repeatUntil = repeatUntil?.toStorage(),
    repeatCount = repeatCount,
    convertItemId = conversion?.itemId?.value,
    convertTaskId = conversion?.parentTaskId?.value,
    goalId = goalId?.value,
)

/**
 * The draft this row, its [items] (in position order) and its [removed] subtasks (in stack order) hold, or null when a
 * value cannot be read. A pending row reads with no removed subtasks (a pending draft never stores any).
 */
internal fun EditorDraftEntity.toDraftOrNull(
    items: List<EditorDraftItemEntity>,
    removed: List<EditorDraftRemovedItemEntity> = emptyList(),
): EditorDraft? = try {
    EditorDraft(
        targetTaskId = targetTaskId?.let(::TaskId),
        newTaskId = newTaskId?.let(::TaskId),
        editorReturn = EditorReturn.fromId(editorReturn) ?: EditorReturn.WEEK,
        detailReturn = detailReturn?.let { EditorReturn.fromId(it) ?: EditorReturn.WEEK },
        listId = listId?.let(::ListId),
        tab = EditorDraftTab.fromId(tab) ?: EditorDraftTab.WEEK,
        viewedWeek = weekOf(viewedWeek),
        title = title,
        category = CategoryId(categoryId),
        notes = notes,
        contentMode = TaskContentMode.fromId(contentMode) ?: return null,
        weekStart = weekStart?.let(::weekOf),
        dueDate = dueDate?.let(LocalDate::parse),
        repeatRule = repeatRule?.let { RepeatRule.fromId(it) ?: return null },
        weekdays = weekdaysFromStorage(weekdays, "Editor draft"),
        reminderAt = reminderAt?.let(::reminderFromStorage),
        moreExpanded = moreExpanded,
        initialCategory = CategoryId(initialCategoryId),
        initialWeekStart = initialWeekStart?.let(::weekOf),
        updatedAt = Instant.fromEpochMilliseconds(updatedAt),
        items = items.sortedBy { it.position }.map {
            ChecklistDraftItem(ChecklistItemId(it.itemId), it.title, it.sourceListId, it.sourceItemId)
        },
        checklistPending = checklistPending,
        removedItems = if (checklistPending) {
            emptyList()
        } else {
            removed.sortedBy { it.stackPosition }.map {
                RemovedSubtask(
                    ChecklistDraftItem(ChecklistItemId(it.itemId), it.title, it.sourceListId, it.sourceItemId),
                    it.originalIndex,
                )
            }
        },
        priority = priority?.let { TaskPriority.fromId(it) ?: return null },
        plannedTime = plannedTime?.let(LocalTime::parse),
        repeatEndKind = repeatEnd?.let { RepeatEndKind.fromId(it) ?: return null },
        repeatUntil = repeatUntil?.let(LocalDate::parse),
        repeatCount = repeatCount,
        conversion = if (convertItemId != null && convertTaskId != null) {
            ConversionSource(ChecklistItemId(convertItemId), TaskId(convertTaskId))
        } else {
            null
        },
        goalId = goalId?.let(::GoalId),
    )
} catch (e: IllegalArgumentException) {
    null // a malformed date or reminder (kotlinx-datetime parse failures are IllegalArgumentException)
} catch (e: IllegalStateException) {
    null // malformed weekdays
}

/** A stored Monday; a stored non-Monday date is normalised to its week, as `tasks.week_start` is. */
private fun weekOf(value: String): WeekStart = WeekStart.containing(LocalDate.parse(value))
