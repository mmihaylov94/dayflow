package app.dayflow.backup

import app.dayflow.backup.v1.BackupSnapshotV1
import app.dayflow.backup.v2.BackupSnapshotV2
import app.dayflow.backup.v3.BackupSnapshotV3
import app.dayflow.data.CategorySeed
import app.dayflow.task.CategoryColor
import app.dayflow.data.scheduleFromStorage
import app.dayflow.goals.GoalStatus
import app.dayflow.task.MAX_REPEAT_COUNT
import app.dayflow.task.MIN_REPEAT_COUNT
import app.dayflow.task.nthOccurrenceDate
import kotlin.time.Instant
import kotlinx.datetime.LocalDate

/**
 * Upgrades a decoded format version 1 snapshot ([BackupSnapshotV1]) to the current model (D-146). Version 1 was written
 * before the category catalog, preferences and goals were stored, so the upgrade supplies what a schema 11 database
 * gets from its 11 -> 12 and 12 -> 13 migrations:
 * - the six default categories ([CategorySeed.defaults]) with their stable ids, names, icon keys and order 0 to 5,
 *   timestamped with the backup's [createdAt] (deterministic, unlike the migration's clock);
 * - no collapsed categories (every category expanded) and no preferences (Show completed on);
 * - no goals, and no goal on any task or the draft;
 * - Plum ([CategorySeed.defaultColor]) on every default category, as the 13 -> 14 migration gives them.
 *
 * Every other row is copied column for column. Validation runs on the result, as for a version 4 file.
 */
internal fun upgradeV1(v1: BackupSnapshotV1, createdAt: Instant): BackupSnapshot {
    val stamp = createdAt.toEpochMilliseconds()
    return BackupSnapshot(
        tasks = v1.tasks.map {
            TaskRecord(
                id = it.id, title = it.title, categoryId = it.categoryId, notes = it.notes, weekStart = it.weekStart,
                createdAt = it.createdAt, updatedAt = it.updatedAt, completedAt = it.completedAt, dueDate = it.dueDate,
                seriesId = it.seriesId, occurrenceDate = it.occurrenceDate, reminderAt = it.reminderAt,
                reopenedAt = it.reopenedAt, contentMode = it.contentMode, priority = it.priority,
                plannedTime = it.plannedTime, goalId = null,
            )
        },
        taskSeries = v1.taskSeries.map {
            SeriesRecord(
                id = it.id, chainId = it.chainId, title = it.title, categoryId = it.categoryId, notes = it.notes,
                repeatRule = it.repeatRule, anchorDate = it.anchorDate, startDate = it.startDate,
                untilDate = it.untilDate, generatedThrough = it.generatedThrough, createdAt = it.createdAt,
                updatedAt = it.updatedAt, reminderOffsetDays = it.reminderOffsetDays, reminderTime = it.reminderTime,
                contentMode = it.contentMode, weekdays = it.weekdays, dueOffsetDays = it.dueOffsetDays,
                priority = it.priority, plannedTime = it.plannedTime, endCount = it.endCount,
            )
        },
        taskChecklistItems = v1.taskChecklistItems.map {
            TaskChecklistItemRecord(
                id = it.id, taskId = it.taskId, title = it.title, position = it.position, checkedAt = it.checkedAt,
                checkedByCompletion = it.checkedByCompletion, sourceListId = it.sourceListId,
                sourceItemId = it.sourceItemId, createdAt = it.createdAt, updatedAt = it.updatedAt,
            )
        },
        seriesChecklistItems = v1.seriesChecklistItems.map {
            SeriesChecklistItemRecord(
                id = it.id, seriesId = it.seriesId, title = it.title, position = it.position,
                sourceListId = it.sourceListId, sourceItemId = it.sourceItemId, createdAt = it.createdAt,
                updatedAt = it.updatedAt,
            )
        },
        lists = v1.lists.map { ListRecord(it.id, it.name, it.kind, it.createdAt, it.updatedAt) },
        listItems = v1.listItems.map {
            ListItemRecord(
                id = it.id, listId = it.listId, title = it.title, position = it.position, checkedAt = it.checkedAt,
                linkedTaskId = it.linkedTaskId, createdAt = it.createdAt, updatedAt = it.updatedAt,
            )
        },
        legacyChecklistTrips = v1.legacyChecklistTrips.map {
            TripRecord(it.id, it.listId, it.phase, it.startedAt, it.updatedAt)
        },
        legacyChecklistTripItems = v1.legacyChecklistTripItems.map {
            TripItemRecord(it.id, it.tripId, it.sourceItemId, it.title, it.position, it.skipped, it.boughtAt)
        },
        editorDraft = EditorDraftSection(
            draft = v1.editorDraft.draft?.let {
                DraftRecord(
                    id = it.id, targetTaskId = it.targetTaskId, newTaskId = it.newTaskId,
                    editorReturn = it.editorReturn, detailReturn = it.detailReturn, listId = it.listId, tab = it.tab,
                    viewedWeek = it.viewedWeek, title = it.title, categoryId = it.categoryId, notes = it.notes,
                    contentMode = it.contentMode, weekStart = it.weekStart, dueDate = it.dueDate,
                    repeatRule = it.repeatRule, weekdays = it.weekdays, reminderAt = it.reminderAt,
                    moreExpanded = it.moreExpanded, initialCategoryId = it.initialCategoryId,
                    initialWeekStart = it.initialWeekStart, updatedAt = it.updatedAt,
                    checklistPending = it.checklistPending, priority = it.priority, plannedTime = it.plannedTime,
                    repeatEnd = it.repeatEnd, repeatUntil = it.repeatUntil, repeatCount = it.repeatCount,
                    convertItemId = it.convertItemId, convertTaskId = it.convertTaskId, goalId = null,
                )
            },
            items = v1.editorDraft.items.map {
                DraftItemRecord(it.itemId, it.position, it.title, it.sourceListId, it.sourceItemId)
            },
            removedItems = v1.editorDraft.removedItems.map {
                DraftRemovedItemRecord(
                    it.itemId, it.stackPosition, it.originalIndex, it.title, it.sourceListId, it.sourceItemId,
                )
            },
        ),
        reminderDelivery = v1.reminderDelivery.map { DeliveredMark(it.taskId, it.reminderAt) },
        categories = CategorySeed.defaults.mapIndexed { position, (id, name, icon) ->
            CategoryRecord(id, name, icon.key, position, stamp, stamp, color = CategorySeed.defaultColor.key)
        },
        collapsedCategories = emptyList(),
        appPreferences = emptyList(),
        goals = emptyList(),
    )
}

/**
 * Upgrades a decoded format version 2 snapshot ([BackupSnapshotV2]) to the current model (format version 4). Version 2
 * was written on Room schema 13, before categories had a color, so every category gets Plum
 * ([CategoryColor.DEFAULT]), as the 13 -> 14 migration gives an upgraded install, and every goal the defaults of
 * [upgradeV3]. Every other row is copied column for
 * column; the digest and counts were already checked on the version 2 sections. Validation runs on the result.
 */
internal fun upgradeV2(v2: BackupSnapshotV2): BackupSnapshot = BackupSnapshot(
    tasks = v2.tasks.map {
        TaskRecord(
            id = it.id, title = it.title, categoryId = it.categoryId, notes = it.notes, weekStart = it.weekStart,
            createdAt = it.createdAt, updatedAt = it.updatedAt, completedAt = it.completedAt, dueDate = it.dueDate,
            seriesId = it.seriesId, occurrenceDate = it.occurrenceDate, reminderAt = it.reminderAt,
            reopenedAt = it.reopenedAt, contentMode = it.contentMode, priority = it.priority,
            plannedTime = it.plannedTime, goalId = it.goalId,
        )
    },
    taskSeries = v2.taskSeries.map {
        SeriesRecord(
            id = it.id, chainId = it.chainId, title = it.title, categoryId = it.categoryId, notes = it.notes,
            repeatRule = it.repeatRule, anchorDate = it.anchorDate, startDate = it.startDate,
            untilDate = it.untilDate, generatedThrough = it.generatedThrough, createdAt = it.createdAt,
            updatedAt = it.updatedAt, reminderOffsetDays = it.reminderOffsetDays, reminderTime = it.reminderTime,
            contentMode = it.contentMode, weekdays = it.weekdays, dueOffsetDays = it.dueOffsetDays,
            priority = it.priority, plannedTime = it.plannedTime, endCount = it.endCount,
        )
    },
    taskChecklistItems = v2.taskChecklistItems.map {
        TaskChecklistItemRecord(
            id = it.id, taskId = it.taskId, title = it.title, position = it.position, checkedAt = it.checkedAt,
            checkedByCompletion = it.checkedByCompletion, sourceListId = it.sourceListId,
            sourceItemId = it.sourceItemId, createdAt = it.createdAt, updatedAt = it.updatedAt,
        )
    },
    seriesChecklistItems = v2.seriesChecklistItems.map {
        SeriesChecklistItemRecord(
            id = it.id, seriesId = it.seriesId, title = it.title, position = it.position,
            sourceListId = it.sourceListId, sourceItemId = it.sourceItemId, createdAt = it.createdAt,
            updatedAt = it.updatedAt,
        )
    },
    lists = v2.lists.map { ListRecord(it.id, it.name, it.kind, it.createdAt, it.updatedAt) },
    listItems = v2.listItems.map {
        ListItemRecord(
            id = it.id, listId = it.listId, title = it.title, position = it.position, checkedAt = it.checkedAt,
            linkedTaskId = it.linkedTaskId, createdAt = it.createdAt, updatedAt = it.updatedAt,
        )
    },
    legacyChecklistTrips = v2.legacyChecklistTrips.map {
        TripRecord(it.id, it.listId, it.phase, it.startedAt, it.updatedAt)
    },
    legacyChecklistTripItems = v2.legacyChecklistTripItems.map {
        TripItemRecord(it.id, it.tripId, it.sourceItemId, it.title, it.position, it.skipped, it.boughtAt)
    },
    editorDraft = EditorDraftSection(
        draft = v2.editorDraft.draft?.let {
            DraftRecord(
                id = it.id, targetTaskId = it.targetTaskId, newTaskId = it.newTaskId,
                editorReturn = it.editorReturn, detailReturn = it.detailReturn, listId = it.listId, tab = it.tab,
                viewedWeek = it.viewedWeek, title = it.title, categoryId = it.categoryId, notes = it.notes,
                contentMode = it.contentMode, weekStart = it.weekStart, dueDate = it.dueDate,
                repeatRule = it.repeatRule, weekdays = it.weekdays, reminderAt = it.reminderAt,
                moreExpanded = it.moreExpanded, initialCategoryId = it.initialCategoryId,
                initialWeekStart = it.initialWeekStart, updatedAt = it.updatedAt,
                checklistPending = it.checklistPending, priority = it.priority, plannedTime = it.plannedTime,
                repeatEnd = it.repeatEnd, repeatUntil = it.repeatUntil, repeatCount = it.repeatCount,
                convertItemId = it.convertItemId, convertTaskId = it.convertTaskId, goalId = it.goalId,
            )
        },
        items = v2.editorDraft.items.map {
            DraftItemRecord(it.itemId, it.position, it.title, it.sourceListId, it.sourceItemId)
        },
        removedItems = v2.editorDraft.removedItems.map {
            DraftRemovedItemRecord(it.itemId, it.stackPosition, it.originalIndex, it.title, it.sourceListId, it.sourceItemId)
        },
    ),
    reminderDelivery = v2.reminderDelivery.map { DeliveredMark(it.taskId, it.reminderAt) },
    categories = v2.categories.map {
        CategoryRecord(
            id = it.id, name = it.name, icon = it.icon, position = it.position, createdAt = it.createdAt,
            updatedAt = it.updatedAt, color = CategoryColor.DEFAULT.key,
        )
    },
    collapsedCategories = v2.collapsedCategories.map { CollapsedCategoryRecord(it.categoryId) },
    appPreferences = v2.appPreferences.map { AppPreferenceRecord(it.key, it.value) },
    goals = v2.goals.map {
        GoalRecord(
            id = it.id, name = it.name, kind = it.kind, targetHundredths = it.targetHundredths,
            currentHundredths = it.currentHundredths, unit = it.unit, createdAt = it.createdAt,
            updatedAt = it.updatedAt, status = GoalStatus.ACTIVE.id, description = null, plan = null, startDate = null,
            targetDate = null,
        )
    },
)

/**
 * Upgrades a decoded format version 3 snapshot ([BackupSnapshotV3]) to the current model (format version 4). Version 3 was
 * written up to Room schema 16, before outcome goals, so every goal gets what the 16 -> 17 migration gives it: active, no
 * description, no plan and no dates. Every other row is copied column for column; the digest and counts were already checked
 * on the version 3 sections. Validation runs on the result.
 */
internal fun upgradeV3(v3: BackupSnapshotV3): BackupSnapshot = BackupSnapshot(
    tasks = v3.tasks.map {
        TaskRecord(
            id = it.id, title = it.title, categoryId = it.categoryId, notes = it.notes, weekStart = it.weekStart,
            createdAt = it.createdAt, updatedAt = it.updatedAt, completedAt = it.completedAt, dueDate = it.dueDate,
            seriesId = it.seriesId, occurrenceDate = it.occurrenceDate, reminderAt = it.reminderAt,
            reopenedAt = it.reopenedAt, contentMode = it.contentMode, priority = it.priority,
            plannedTime = it.plannedTime, goalId = it.goalId,
        )
    },
    taskSeries = v3.taskSeries.map {
        SeriesRecord(
            id = it.id, chainId = it.chainId, title = it.title, categoryId = it.categoryId, notes = it.notes,
            repeatRule = it.repeatRule, anchorDate = it.anchorDate, startDate = it.startDate,
            untilDate = it.untilDate, generatedThrough = it.generatedThrough, createdAt = it.createdAt,
            updatedAt = it.updatedAt, reminderOffsetDays = it.reminderOffsetDays, reminderTime = it.reminderTime,
            contentMode = it.contentMode, weekdays = it.weekdays, dueOffsetDays = it.dueOffsetDays,
            priority = it.priority, plannedTime = it.plannedTime, endCount = it.endCount,
        )
    },
    taskChecklistItems = v3.taskChecklistItems.map {
        TaskChecklistItemRecord(
            id = it.id, taskId = it.taskId, title = it.title, position = it.position, checkedAt = it.checkedAt,
            checkedByCompletion = it.checkedByCompletion, sourceListId = it.sourceListId,
            sourceItemId = it.sourceItemId, createdAt = it.createdAt, updatedAt = it.updatedAt,
        )
    },
    seriesChecklistItems = v3.seriesChecklistItems.map {
        SeriesChecklistItemRecord(
            id = it.id, seriesId = it.seriesId, title = it.title, position = it.position,
            sourceListId = it.sourceListId, sourceItemId = it.sourceItemId, createdAt = it.createdAt,
            updatedAt = it.updatedAt,
        )
    },
    lists = v3.lists.map { ListRecord(it.id, it.name, it.kind, it.createdAt, it.updatedAt) },
    listItems = v3.listItems.map {
        ListItemRecord(
            id = it.id, listId = it.listId, title = it.title, position = it.position, checkedAt = it.checkedAt,
            linkedTaskId = it.linkedTaskId, createdAt = it.createdAt, updatedAt = it.updatedAt,
        )
    },
    legacyChecklistTrips = v3.legacyChecklistTrips.map {
        TripRecord(it.id, it.listId, it.phase, it.startedAt, it.updatedAt)
    },
    legacyChecklistTripItems = v3.legacyChecklistTripItems.map {
        TripItemRecord(it.id, it.tripId, it.sourceItemId, it.title, it.position, it.skipped, it.boughtAt)
    },
    editorDraft = EditorDraftSection(
        draft = v3.editorDraft.draft?.let {
            DraftRecord(
                id = it.id, targetTaskId = it.targetTaskId, newTaskId = it.newTaskId,
                editorReturn = it.editorReturn, detailReturn = it.detailReturn, listId = it.listId, tab = it.tab,
                viewedWeek = it.viewedWeek, title = it.title, categoryId = it.categoryId, notes = it.notes,
                contentMode = it.contentMode, weekStart = it.weekStart, dueDate = it.dueDate,
                repeatRule = it.repeatRule, weekdays = it.weekdays, reminderAt = it.reminderAt,
                moreExpanded = it.moreExpanded, initialCategoryId = it.initialCategoryId,
                initialWeekStart = it.initialWeekStart, updatedAt = it.updatedAt,
                checklistPending = it.checklistPending, priority = it.priority, plannedTime = it.plannedTime,
                repeatEnd = it.repeatEnd, repeatUntil = it.repeatUntil, repeatCount = it.repeatCount,
                convertItemId = it.convertItemId, convertTaskId = it.convertTaskId, goalId = it.goalId,
            )
        },
        items = v3.editorDraft.items.map {
            DraftItemRecord(it.itemId, it.position, it.title, it.sourceListId, it.sourceItemId)
        },
        removedItems = v3.editorDraft.removedItems.map {
            DraftRemovedItemRecord(it.itemId, it.stackPosition, it.originalIndex, it.title, it.sourceListId, it.sourceItemId)
        },
    ),
    reminderDelivery = v3.reminderDelivery.map { DeliveredMark(it.taskId, it.reminderAt) },
    categories = v3.categories.map {
        CategoryRecord(
            id = it.id, name = it.name, icon = it.icon, position = it.position, createdAt = it.createdAt,
            updatedAt = it.updatedAt, color = it.color,
        )
    },
    collapsedCategories = v3.collapsedCategories.map { CollapsedCategoryRecord(it.categoryId) },
    appPreferences = v3.appPreferences.map { AppPreferenceRecord(it.key, it.value) },
    goals = v3.goals.map {
        GoalRecord(
            id = it.id, name = it.name, kind = it.kind, targetHundredths = it.targetHundredths,
            currentHundredths = it.currentHundredths, unit = it.unit, createdAt = it.createdAt,
            updatedAt = it.updatedAt, status = GoalStatus.ACTIVE.id, description = null, plan = null, startDate = null,
            targetDate = null,
        )
    },
)

/**
 * The count-end compatibility rule (F001-3), applied to every decoded file (versions 1 to 4) before validation and the
 * preview: a series with an "After N" count ([SeriesRecord.endCount]) but no [SeriesRecord.untilDate] gets the until
 * the app stores with every count, the Nth grid date from its anchor ([nthOccurrenceDate], `TaskSeriesEntity`).
 * Generation stops only at the until, so without it the series would never end. Every app write stores the count with
 * its until, and every cut-back clears the count; such a row only comes from an older or hand-built file.
 */
internal fun BackupSnapshot.withRecoveredCountEnds(): BackupSnapshot =
    if (taskSeries.none { it.endCount != null && it.untilDate == null }) this
    else copy(taskSeries = taskSeries.map { it.withRecoveredCountEnd() })

/**
 * [this] with the until its count stands for, when it has a count in [MIN_REPEAT_COUNT]..[MAX_REPEAT_COUNT] and no
 * until; otherwise unchanged (a count out of range or off the schedule's grid is left for validation to reject).
 */
internal fun SeriesRecord.withRecoveredCountEnd(): SeriesRecord {
    val count = endCount ?: return this
    if (untilDate != null || count !in MIN_REPEAT_COUNT..MAX_REPEAT_COUNT) return this
    val until = countEndDate(this, count) ?: return this
    return copy(untilDate = until.toString())
}

/** The Nth grid date of [series]' schedule from its anchor for [count], or null when it cannot be placed or read. */
internal fun countEndDate(series: SeriesRecord, count: Int): LocalDate? = try {
    nthOccurrenceDate(
        scheduleFromStorage(series.repeatRule, series.weekdays, "Series ${series.id}"),
        LocalDate.parse(series.anchorDate),
        count,
    )
} catch (e: Exception) {
    null
}
