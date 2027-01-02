package app.dayflow.goals.ui

import app.dayflow.goals.Goal
import app.dayflow.goals.GoalKind
import app.dayflow.goals.GoalStatus
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil

/** How long an outcome has, in days; [isOverdue] once its target date has passed. */
data class GoalTime(val text: String, val isOverdue: Boolean)

/**
 * The time text of [goal] on the local date [today]: "12 days left", "1 day left", "Due today" or "Overdue by 3 days". Null
 * without a target date, and for a paused or achieved goal, which is never overdue. Pure.
 */
fun goalTime(goal: Goal, today: LocalDate): GoalTime? {
    val target = goal.targetDate ?: return null
    if (goal.kind != GoalKind.OUTCOME || goal.status != GoalStatus.ACTIVE) return null
    val left = today.daysUntil(target)
    return when {
        left < 0 -> GoalTime("Overdue by ${days(-left)}", isOverdue = true)
        left == 0 -> GoalTime("Due today", isOverdue = false)
        else -> GoalTime("${days(left)} left", isOverdue = false)
    }
}

private fun days(count: Int) = if (count == 1) "1 day" else "$count days"

/** The name of [start] on the details page: "Starts" before the day, "Started" from that day on. */
fun startName(start: LocalDate, today: LocalDate): String = if (start > today) GoalsText.STARTS else GoalsText.STARTED
