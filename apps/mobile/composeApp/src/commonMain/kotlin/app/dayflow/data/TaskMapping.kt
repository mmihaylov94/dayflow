package app.dayflow.data

import app.dayflow.task.Category
import app.dayflow.task.ChecklistItem
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.ChecklistProgress
import app.dayflow.task.Occurrence
import app.dayflow.task.RepeatRule
import app.dayflow.task.SeriesId
import app.dayflow.task.Task
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskId
import app.dayflow.task.WeekStart
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime

/**
 * Maps a stored row to the domain model. A category ID outside the catalog can only come from an out-of-band
 * database edit; it fails loudly instead of silently re-categorizing or dropping the task.
 *
 * [repeatRule], [seriesUntil], [chainContinues] and [chainActiveAfter] are the joined series columns
 * ([TaskWithSeries]); a row with a series link needs them, and a broken link (missing series, unknown rule or missing
 * occurrence date) fails loudly too. An unknown `content_mode` fails loudly as well. [checklistDone] and
 * [checklistTotal] are the row's item counts; they become [Task.checklistProgress] for a checklist task only.
 */
internal fun TaskEntity.toTask(
    repeatRule: String? = null,
    seriesUntil: String? = null,
    chainContinues: Boolean = false,
    chainActiveAfter: Boolean = false,
    checklistDone: Int = 0,
    checklistTotal: Int = 0,
): Task = Task(
    id = TaskId(id),
    title = title,
    category = Category.fromId(categoryId)
        ?: throw IllegalStateException("Task $id has unknown category id '$categoryId'"),
    notes = notes,
    weekStart = weekStart?.let { WeekStart.containing(LocalDate.parse(it)) },
    createdAt = Instant.fromEpochMilliseconds(createdAt),
    updatedAt = Instant.fromEpochMilliseconds(updatedAt),
    completedAt = completedAt?.let(Instant::fromEpochMilliseconds),
    dueDate = dueDate?.let(LocalDate::parse),
    occurrence = seriesId?.let { series ->
        Occurrence(
            seriesId = SeriesId(series),
            occurrenceDate = LocalDate.parse(
                occurrenceDate ?: throw IllegalStateException("Task $id in series $series has no occurrence date"),
            ),
            rule = repeatRule?.let(RepeatRule::fromId)
                ?: throw IllegalStateException("Task $id has missing series $series or unknown rule '$repeatRule'"),
            seriesUntil = seriesUntil?.let(LocalDate::parse),
            chainContinues = chainContinues,
            chainActiveAfter = chainActiveAfter,
        )
    },
    reminderAt = reminderAt?.let(::reminderFromStorage),
    reopenedAt = reopenedAt?.let(Instant::fromEpochMilliseconds),
    contentMode = contentMode(),
    checklistProgress = ChecklistProgress(checklistDone, checklistTotal).takeIf {
        contentMode() == TaskContentMode.CHECKLIST
    },
)

internal fun TaskWithSeries.toTask(): Task =
    task.toTask(repeatRule, untilDate, chainContinues, chainActiveAfter, checklistDone, checklistTotal)

/** The stored content mode; an unknown id can only come from an out-of-band edit and fails loudly. */
internal fun TaskEntity.contentMode(): TaskContentMode = TaskContentMode.fromId(contentMode)
    ?: throw IllegalStateException("Task $id has unknown content mode '$contentMode'")

internal fun TaskChecklistItemEntity.toChecklistItem(): ChecklistItem = ChecklistItem(
    id = ChecklistItemId(id),
    title = title,
    position = position,
    checkedAt = checkedAt?.let(Instant::fromEpochMilliseconds),
    checkedByCompletion = checkedByCompletion,
    sourceListId = sourceListId,
    sourceItemId = sourceItemId,
)

/** ISO-8601 `yyyy-MM-dd`, as stored in the date columns. */
internal fun LocalDate.toStorage(): String = toString()

/** ISO-8601 Monday, as stored in `week_start`. */
internal fun WeekStart.toStorage(): String = toString()

/** ISO-8601 Monday, as stored in `week_start`; null (the Inbox) stays null. */
internal fun WeekStart?.toStorage(): String? = this?.toString()

/** `yyyy-MM-ddTHH:mm`, as stored in `reminder_at`: minute precision, so text order is time order. */
internal fun LocalDateTime.toReminderStorage(): String = "${date}T${time.toStorage()}"

/** Reads a stored `reminder_at`; a malformed value can only come from an out-of-band edit and fails loudly. */
internal fun reminderFromStorage(value: String): LocalDateTime = LocalDateTime.parse(value)

/** `HH:mm`, as stored in `task_series.reminder_time`. */
internal fun LocalTime.toStorage(): String =
    "${hour.toString().padStart(2, '0')}:${minute.toString().padStart(2, '0')}"

/** Epoch milliseconds UTC, as stored in the instant columns. */
internal fun Instant.toStorage(): Long = toEpochMilliseconds()

/**
 * The current instant truncated to whole milliseconds, the precision that is stored. Using it for every write
 * means a returned [Task] equals the same task read back later.
 */
internal fun Clock.nowForStorage(): Instant = Instant.fromEpochMilliseconds(now().toEpochMilliseconds())
