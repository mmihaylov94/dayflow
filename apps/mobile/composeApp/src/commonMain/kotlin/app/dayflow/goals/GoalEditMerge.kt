package app.dayflow.goals

import app.dayflow.task.EditContext
import app.dayflow.task.EditUnit
import app.dayflow.task.MergeOutcome
import app.dayflow.task.UnitMerger
import app.dayflow.task.UnitRef

/**
 * Merges the valid [draft] of a goal form opened on [edit]'s goal with the goal as [stored] now: its name, its measure
 * (type, target and unit), its current value and, for an outcome, its status, description, plan and two dates, each
 * whole; the dates are one value, so a merge never pairs a start with a target it does not fit. A linked-tasks form shows
 * neither unit nor current value, so it never changes them.
 */
fun mergeGoalEdit(edit: EditContext<Goal>, draft: GoalValidation.Valid, stored: Goal): MergeOutcome<Goal> {
    val merger = UnitMerger(edit.resolutions)
    val base = edit.baseline
    val mine = goalFrom(base, draft)
    val name = merger.pick(UnitRef(EditUnit.NAME), base.name, mine.name, stored.name) { it }
    val measure = merger.pick(UnitRef(EditUnit.MEASURE), base, mine, stored) { goal ->
        "${goal.kind.id}|${goal.target.hundredths}|${goal.unit.takeIf { goal.kind == GoalKind.NUMERIC }.orEmpty()}"
    }
    val current = merger.pick(UnitRef(EditUnit.CURRENT), base.current, mine.current, stored.current) { it.hundredths.toString() }
    val status = merger.pick(UnitRef(EditUnit.STATUS), base.status, mine.status, stored.status) { it.id }
    val description = merger.pick(UnitRef(EditUnit.DESCRIPTION), base.description, mine.description, stored.description) { it }
    val dates = merger.pick(UnitRef(EditUnit.DATES), base, mine, stored) { "${it.startDate ?: ""}|${it.targetDate ?: ""}" }
    val plan = merger.pick(UnitRef(EditUnit.PLAN), base.plan, mine.plan, stored.plan) { it }
    return if (merger.conflicts.isEmpty()) {
        val unit = if (measure.kind == GoalKind.NUMERIC) measure.unit else stored.unit
        MergeOutcome.Merged(
            stored.copy(
                name = name, kind = measure.kind, target = measure.target, unit = unit, current = current, status = status,
                description = description, plan = plan, startDate = dates.startDate, targetDate = dates.targetDate,
            ),
        )
    } else {
        MergeOutcome.Conflicts(merger.conflicts)
    }
}

/** [base] with what the form holds. */
fun goalFrom(base: Goal, draft: GoalValidation.Valid): Goal {
    val numeric = draft.kind == GoalKind.NUMERIC
    return base.copy(
        name = draft.name,
        kind = draft.kind,
        target = draft.target,
        unit = if (numeric) draft.unit else base.unit,
        current = if (numeric) draft.current else base.current,
        status = draft.status,
        description = draft.description,
        plan = draft.plan,
        startDate = draft.startDate,
        targetDate = draft.targetDate,
    )
}
