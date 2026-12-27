package app.dayflow.goals

import app.dayflow.task.EditContext
import app.dayflow.task.EditUnit
import app.dayflow.task.MergeOutcome
import app.dayflow.task.UnitMerger
import app.dayflow.task.UnitRef

/**
 * Merges the valid [draft] of a goal form opened on [edit]'s goal with the goal as [stored] now: its name, its measure
 * (type, target and unit) and its current value, each whole. A linked-tasks form shows neither unit nor current value,
 * so it never changes them.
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
    return if (merger.conflicts.isEmpty()) {
        val unit = if (measure.kind == GoalKind.NUMERIC) measure.unit else stored.unit
        MergeOutcome.Merged(stored.copy(name = name, kind = measure.kind, target = measure.target, unit = unit, current = current))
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
    )
}
