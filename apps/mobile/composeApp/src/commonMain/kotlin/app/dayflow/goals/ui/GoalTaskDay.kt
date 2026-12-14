package app.dayflow.goals.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import app.dayflow.planner.PlannerText
import app.dayflow.planner.RowDateStyle
import app.dayflow.planner.TaskDateFormat
import app.dayflow.planner.WeekdayNames
import app.dayflow.planner.compactDetail
import app.dayflow.planner.compactDueLabel
import app.dayflow.task.Task
import kotlinx.datetime.LocalDate

/** One part of a Goals row's meta line: [text] as shown, [spoken] as read, [isError] for "Past planned day". */
data class GoalRowPart(val text: String, val spoken: String = text, val isError: Boolean = false)

/**
 * The day parts of a task row in Goals (the link sheet's results and a goal's linked tasks), so occurrences of one week
 * can be told apart: the planner's compact-row labels exactly as Search shows them, in [RowDateStyle.DATE]. A dated task
 * shows its planned day ([compactDueLabel]: "Mon 14 Dec", spoken "Planned Monday 14 December", with the time when set)
 * followed, for an unfinished task planned before [today], by "Past planned day"; an undated Daily or Choose-days
 * occurrence shows "Scheduled Mon", spoken "Scheduled Monday" ([compactDetail]). Empty when none applies. Weekdays come
 * from [names] and dates from [dates], both in the device locale. Pure.
 */
fun goalRowDayParts(
    task: Task,
    today: LocalDate,
    names: WeekdayNames,
    dates: TaskDateFormat,
    is24Hour: Boolean = true,
): List<GoalRowPart> {
    val due = compactDueLabel(task, RowDateStyle.DATE, today, names, dates, is24Hour)
    val detail = compactDetail(task, today, names)
    return listOfNotNull(
        due?.let { GoalRowPart(it.text, it.spoken) },
        GoalRowPart(PlannerText.OVERDUE, isError = true).takeIf { detail?.isOverdue == true },
        detail?.scheduled?.let { GoalRowPart(it, detail.scheduledSpoken ?: it) },
    )
}

/**
 * A link sheet row's meta parts, in order: the category name, the week (or "Backlog"), the [day] parts, "Completed"
 * when [completed], and the link [status] ("Linked to {goal}" or "Linked to this goal"). The row shows them " · "-joined
 * and speaks them after "Link {title}" and the priority. Pure.
 */
fun linkRowParts(category: String, where: String, day: List<GoalRowPart>, completed: Boolean, status: String?): List<GoalRowPart> =
    listOf(GoalRowPart(category), GoalRowPart(where)) + day +
        listOfNotNull(GoalRowPart(GoalsText.COMPLETED).takeIf { completed }, status?.let(::GoalRowPart))

/**
 * A goal's linked-task row meta parts, in order: the week ([weekShown] as shown, [weekSpoken] as read) or "Backlog",
 * the [day] parts and "Completed" when [completed]. Pure.
 */
fun linkedTaskParts(weekShown: String?, weekSpoken: String?, day: List<GoalRowPart>, completed: Boolean): List<GoalRowPart> =
    listOf(if (weekShown == null) GoalRowPart(GoalsText.BACKLOG) else GoalRowPart(weekShown, weekSpoken ?: weekShown)) + day +
        listOfNotNull(GoalRowPart(GoalsText.COMPLETED).takeIf { completed })

/**
 * A Goals row's meta line: [parts] " · "-joined in secondary text, "Past planned day" in the error colour (its wording
 * carries the meaning, so colour is not the only signal). Spoken as the parts' spoken forms, comma-separated.
 */
@Composable
internal fun GoalRowMeta(parts: List<GoalRowPart>, style: TextStyle, modifier: Modifier = Modifier) {
    val error = MaterialTheme.colorScheme.error
    val text = buildAnnotatedString {
        parts.forEachIndexed { index, part ->
            if (index > 0) append(" · ")
            if (part.isError) withStyle(SpanStyle(color = error)) { append(part.text) } else append(part.text)
        }
    }
    val spoken = parts.joinToString(", ") { it.spoken }
    Text(
        text = text,
        style = style,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.semantics { contentDescription = spoken },
    )
}
