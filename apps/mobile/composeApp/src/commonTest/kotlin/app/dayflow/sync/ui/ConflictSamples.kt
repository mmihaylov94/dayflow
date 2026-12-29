package app.dayflow.sync.ui

import app.dayflow.sync.conflict.ConflictAction
import app.dayflow.sync.conflict.ConflictAction.*
import app.dayflow.sync.conflict.ConflictChange
import app.dayflow.sync.conflict.ConflictDetails
import app.dayflow.sync.conflict.ConflictItem
import app.dayflow.sync.conflict.ConflictKind
import app.dayflow.sync.conflict.ConflictResolver
import app.dayflow.sync.conflict.ConflictRow
import app.dayflow.sync.conflict.ConflictValue
import app.dayflow.sync.conflict.ResolveOutcome
import app.dayflow.sync.conflict.RowChange
import app.dayflow.sync.conflict.ShownValue
import app.dayflow.sync.conflict.UNREADABLE_ENTRY
import app.dayflow.sync.push.UNSYNCABLE
import app.dayflow.task.ChangeScope
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.TaskDraft
import app.dayflow.task.WeekStart
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

internal const val ITEM_ID = "3f0c7a52-0000-4000-8000-000000000001"

internal fun text(value: String) = ShownValue.Text(value)
internal fun day(value: String) = ShownValue.Day(LocalDate.parse(value))
internal fun at(hour: Int, minute: Int = 0) = ShownValue.Time(LocalTime(hour, minute))
internal fun reference(item: ConflictItem, name: String?) = ShownValue.Reference(item, "3f0c7a52-0000-4000-8000-0000000000ff", name)

internal fun row(
    vararg values: Pair<String, ShownValue>,
    item: ConflictItem = ConflictItem.TASK,
    id: String = ITEM_ID,
    name: String? = "Water plants",
    change: RowChange = RowChange.NONE,
) = ConflictRow(item, id, name, change, values.map { (column, value) -> ConflictValue(column, value) })

internal fun conflict(
    kind: ConflictKind,
    code: String?,
    vararg actions: ConflictAction,
    id: String = "9b1d0000-entry",
    item: ConflictItem = ConflictItem.TASK,
    name: String? = "Water plants",
    unit: String? = null,
    mine: List<ConflictRow> = emptyList(),
    other: List<ConflictRow> = emptyList(),
    rule: String? = null,
    change: ConflictChange? = null,
    count: Int? = null,
    isRowMissing: Boolean = false,
    version: Int = 1,
) = ConflictDetails(
    id, kind, code, Instant.fromEpochMilliseconds(0), item, ITEM_ID, name, unit, mine, other, rule, change, count, isRowMissing, actions.toList(), version,
)

/** One entry of every kind and variant the pages know, as the resolver would describe it. */
internal object ConflictSamples {
    val schedule = conflict(
        ConflictKind.FIELD, "field_conflict", KEEP_MINE, KEEP_OTHER, id = "field", unit = "schedule",
        mine = listOf(row("week_start" to day("2027-01-04"), "due_date" to day("2027-01-07"), "planned_time" to at(10))),
        other = listOf(row("week_start" to day("2027-01-04"), "due_date" to day("2027-01-04"), "planned_time" to ShownValue.None)),
    )
    val goalValue = conflict(
        ConflictKind.FIELD, "field_conflict", KEEP_MINE, KEEP_OTHER, id = "goal", item = ConflictItem.GOAL, name = "Run", unit = "measure",
        mine = listOf(row("kind" to text("numeric"), "target_hundredths" to ShownValue.Number(4250), "unit" to text("km"), item = ConflictItem.GOAL)),
        other = listOf(row("kind" to text("numeric"), "target_hundredths" to ShownValue.Number(5000), "unit" to text("km"), item = ConflictItem.GOAL)),
    )
    val doesNotFit = conflict(
        ConflictKind.INVARIANT, "T1", KEEP_MINE, KEEP_OTHER, id = "invariant", rule = "T1", change = ConflictChange("task_save", null, null, null),
        mine = listOf(row("planned_time" to at(14), "priority" to text("high"), change = RowChange.UPDATED)),
        other = listOf(row("planned_time" to ShownValue.None, "priority" to text("medium"))),
    )
    private val whole = listOf(
        "title" to text("Water plants"), "category_id" to reference(ConflictItem.CATEGORY, "Home"), "week_start" to day("2027-01-04"),
        "due_date" to day("2027-01-07"), "planned_time" to at(9, 30), "priority" to text("high"), "reminder_at" to ShownValue.None,
        "completed_at" to ShownValue.None, "content_mode" to text("checklist"), "notes" to ShownValue.None, "goal_id" to ShownValue.None,
        "series_id" to ShownValue.None,
    ).toTypedArray()
    val deleted = conflict(
        ConflictKind.DELETED, "deleted", RESTORE, DISCARD, id = "deleted",
        mine = listOf(
            row(*whole), row("title" to text("Back garden"), item = ConflictItem.SUBTASK, id = "s1", name = "Back garden"),
            row("title" to text("Balcony"), item = ConflictItem.SUBTASK, id = "s2", name = "Balcony"),
        ),
    )
    val replacedOccurrence = deleted.copy(id = "replaced", code = "replaced", actions = listOf(RESTORE_ONE_OFF, DISCARD))
    val shortened = deleted.copy(id = "shortened", isShortened = true)
    val deletedSeries = conflict(
        ConflictKind.DELETED, "deleted", RESTORE_ONE_OFF, DISCARD, id = "series", item = ConflictItem.SERIES,
        mine = listOf(
            row("repeat_rule" to text("daily"), item = ConflictItem.SERIES), row("due_date" to day("2027-01-05"), id = "t1"),
            row("due_date" to day("2027-01-06"), id = "t2"),
        ),
    )
    val repeatChange = conflict(
        ConflictKind.SERIES, "chain_changed", APPLY_AGAIN, DISCARD, id = "chain",
        change = ConflictChange(
            "series_split", ChangeScope.THIS_AND_FOLLOWING, LocalDate(2027, 1, 7),
            TaskDraft(
                "Water plants", null, null, WeekStart.containing(LocalDate(2027, 1, 7)), LocalDate(2027, 1, 7),
                RepeatSchedule(RepeatRule.WEEKDAYS, setOf(DayOfWeek.MONDAY, DayOfWeek.THURSDAY)), plannedTime = LocalTime(18, 0),
            ),
        ),
        mine = listOf(row("series_id" to ShownValue.None, change = RowChange.UPDATED)),
        other = listOf(
            row("due_date" to day("2027-01-07"), "planned_time" to ShownValue.None),
            row("repeat_rule" to text("daily"), "weekdays" to ShownValue.None, "until_date" to ShownValue.None, "end_count" to ShownValue.None, item = ConflictItem.SERIES, id = "x"),
        ),
    )
    val completion = conflict(
        ConflictKind.SERIES, "group_conflict", APPLY_AGAIN, DISCARD, id = "complete", change = ConflictChange("complete", null, null, null),
        mine = listOf(
            row("completed_at" to ShownValue.Moment(Instant.fromEpochMilliseconds(5)), change = RowChange.UPDATED),
            row("checked_at" to ShownValue.Moment(Instant.fromEpochMilliseconds(5)), item = ConflictItem.SUBTASK, id = "s1", name = "A", change = RowChange.UPDATED),
            row("checked_at" to ShownValue.Moment(Instant.fromEpochMilliseconds(5)), item = ConflictItem.SUBTASK, id = "s2", name = "B", change = RowChange.UPDATED),
        ),
        other = listOf(
            row("completed_at" to ShownValue.None),
            row("checked_at" to ShownValue.None, item = ConflictItem.SUBTASK, id = "s1", name = "A"),
            row("checked_at" to ShownValue.Moment(Instant.fromEpochMilliseconds(5)), item = ConflictItem.SUBTASK, id = "s2", name = "B"),
        ),
    )
    val copy = conflict(ConflictKind.COPY, "duplicate_occurrence", DELETE_COPY, KEEP_COPY, id = "copy", mine = listOf(row(*whole)))
    val ended = conflict(ConflictKind.ENDED, "series_ended", DISCARD, KEEP_ONE_OFF, id = "ended", mine = listOf(row(*whole)))
    val invalid = conflict(
        ConflictKind.INVALID, "validation_failed", DISCARD, id = "invalid", mine = listOf(row("title" to text("New name"), change = RowChange.UPDATED)),
    )
    val tooLarge = conflict(
        ConflictKind.INVALID, UNSYNCABLE, DISCARD, id = "large", item = ConflictItem.CATEGORY, name = "Garden",
        mine = listOf(row(item = ConflictItem.CATEGORY, name = "Garden", change = RowChange.DELETED)) + (1..30).map {
            row("category_id" to reference(ConflictItem.CATEGORY, "Random"), id = "t$it", name = "Task", change = RowChange.UPDATED)
        },
    )
    val unreadable = conflict(ConflictKind.INVALID, UNREADABLE_ENTRY, DISCARD, id = "unreadable", name = null)
    val rowGone = doesNotFit.copy(id = "gone", actions = listOf(DISCARD), isRowMissing = true, other = emptyList())

    private fun notice(code: String, vararg actions: ConflictAction, item: ConflictItem = ConflictItem.TASK, name: String = "Water plants", mine: List<ConflictRow> = emptyList(), other: List<ConflictRow> = emptyList(), count: Int? = null) =
        conflict(ConflictKind.NOTICE, code, *actions, id = "notice-$code", item = item, name = name, mine = mine, other = other, count = count)

    val changed = notice("changed", DELETE_AGAIN, DISMISS)
    val movedTask = notice("category_replaced", DISMISS, other = listOf(row("category_id" to reference(ConflictItem.CATEGORY, "Work"))))
    val notices = listOf(
        changed,
        notice("completion_changed", COMPLETE_AGAIN, DISMISS, mine = listOf(row("completed_at" to ShownValue.Moment(Instant.fromEpochMilliseconds(5))))),
        movedTask,
        notice("category_deleted", RECREATE, DISMISS, item = ConflictItem.CATEGORY, name = "Garden"),
        notice("goal_deleted", DISMISS),
        notice("link_taken", DELETE_DUPLICATE, DISMISS, item = ConflictItem.LIST_ITEM, name = "Olive oil"),
        notice(
            "name_taken", DISMISS, item = ConflictItem.CATEGORY, name = "Garden (2)",
            mine = listOf(row("name" to text("Garden"))), other = listOf(row("name" to text("Garden (2)"))),
        ),
        notice("something_new", DISMISS),
    )
    val conflicts = listOf(
        schedule, goalValue, doesNotFit, deleted, shortened, replacedOccurrence, deletedSeries, repeatChange, completion, copy, ended, invalid, tooLarge, unreadable, rowGone,
    )
}

/** A resolver whose answers the test sets. It closes an entry only for [ResolveOutcome.Done]. */
internal class FakeConflictResolver(vararg entries: ConflictDetails) : ConflictResolver {
    val entries = MutableStateFlow(entries.toList())
    val asked = mutableListOf<Triple<ConflictAction, Int?, OpenSubtaskChoice?>>()
    val closed = mutableListOf<String>()
    var also = 0
    var observeFailure: Exception? = null

    /** Runs for every choice; the fake then checks the version like the real one. */
    var answer: suspend (ConflictAction, OpenSubtaskChoice?) -> ResolveOutcome = { _, _ -> ResolveOutcome.Done }

    override fun observe(): Flow<List<ConflictDetails>> = entries.map { all -> observeFailure?.let { throw it } ?: all }

    override suspend fun resolve(id: String, action: ConflictAction, seen: Int?, choice: OpenSubtaskChoice?): ResolveOutcome {
        asked += Triple(action, seen, choice)
        val entry = entries.value.firstOrNull { it.id == id } ?: return ResolveOutcome.Gone
        if (seen != entry.version) return ResolveOutcome.ChangedMeanwhile
        return answer(action, choice).also { if (it == ResolveOutcome.Done) close(id) }
    }

    override suspend fun alsoDiscarded(id: String): Int = also

    override suspend fun <R> closeWith(id: String, isSaved: (R) -> Boolean, save: suspend () -> R): R =
        save().also { if (isSaved(it)) close(id) }

    fun close(id: String) {
        closed += id
        entries.value = entries.value.filterNot { it.id == id }
    }

    fun change(id: String) {
        entries.value = entries.value.map { if (it.id == id) it.copy(version = it.version + 1) else it }
    }
}
