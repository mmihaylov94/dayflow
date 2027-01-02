package app.dayflow.live

import app.dayflow.goals.Goal
import app.dayflow.goals.GoalDetail
import app.dayflow.goals.GoalDraft
import app.dayflow.goals.GoalId
import app.dayflow.goals.GoalKind
import app.dayflow.goals.GoalSaved
import app.dayflow.goals.GoalStatus
import app.dayflow.sync.conflict.ConflictEntry
import app.dayflow.sync.conflict.ConflictKind
import app.dayflow.task.TaskId
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.datetime.LocalDate

// Goals as the app's pages save them. Every change is one minute after the last, as in [LiveDevice].

/** An outcome with every field. */
internal fun outcome(name: String) = GoalDraft(
    name = name,
    kind = GoalKind.OUTCOME,
    description = "A smaller place near the park.\n\nWith a balcony \uD83C\uDF3F",
    plan = "List the must-haves.\n  - quiet\n  - light\nVisit two places a week.",
    startDate = LocalDate(2027, 1, 4),
    targetDate = LocalDate(2027, 3, 31),
)

/** As long as a plan may be, 10,000 code points, with line breaks and characters of two to four bytes. */
internal fun longPlan(mark: Char): String = "$mark\u00E9\u20AC \uD83C\uDFE1 and\n".repeat(1_000)

internal suspend fun LiveDevice.createGoal(draft: GoalDraft): GoalId {
    tick()
    return GoalId.random().also { assertIs<GoalSaved>(goals.createGoal(draft, it)) }
}

internal suspend fun LiveDevice.findGoal(id: GoalId): GoalDetail? = goals.observeGoal(id).first()

internal suspend fun LiveDevice.goalDraft(id: GoalId): GoalDraft = assertNotNull(findGoal(id), "$name has no such goal").summary.goal.let {
    GoalDraft(
        name = it.name,
        kind = it.kind,
        // An outcome has no amounts.
        targetText = if (it.kind == GoalKind.OUTCOME) "" else it.target.format(),
        unit = it.unit.orEmpty(),
        currentText = if (it.kind == GoalKind.OUTCOME) "" else it.current.format(),
        description = it.description.orEmpty(),
        plan = it.plan.orEmpty(),
        startDate = it.startDate,
        targetDate = it.targetDate,
        status = it.status,
    )
}

/** Saves the form of [id] after [change]. */
internal suspend fun LiveDevice.editGoal(id: GoalId, change: GoalDraft.() -> GoalDraft) {
    tick()
    assertIs<GoalSaved>(goals.editGoal(id, goalDraft(id).change()))
}

/** Pause, Mark as achieved, Resume or Reopen. */
internal suspend fun LiveDevice.setStatus(id: GoalId, status: GoalStatus) {
    tick()
    assertIs<GoalSaved>(goals.setGoalStatus(id, status))
}

internal suspend fun LiveDevice.deleteGoal(id: GoalId) {
    tick()
    assertTrue(goals.deleteGoal(id))
}

/** Both devices hold [expected], and the same row. */
internal suspend fun LiveScene.assertGoal(id: GoalId, expected: GoalDraft, what: String = "") {
    val (here, there) = listOf(a, b).map { device ->
        assertEquals(expected, device.goalDraft(id), "$what on ${device.name}")
        // When a row was last written is known to each device alone.
        checkNotNull(device.findGoal(id)).summary.goal.let<Goal, Goal> { it.copy(updatedAt = it.createdAt) }
    }
    assertEquals(here, there, what)
}

/** Both devices show [completed] of the goal's [linked] tasks as done, and [percent]. */
internal suspend fun LiveScene.assertProgress(id: GoalId, linked: Set<TaskId>, completed: Int, percent: Int) = listOf(a, b).forEach { device ->
    val detail = assertNotNull(device.findGoal(id), device.name)
    assertEquals(linked, detail.linkedTasks.map { it.id }.toSet(), device.name)
    val shown = detail.summary.let { Triple(it.linkedCount, it.completedCount, it.progress.percent) }
    assertEquals(Triple(linked.size, completed, percent), shown, device.name)
}

/** The one question of this device is about [unit] of [id]. */
internal suspend fun LiveDevice.assertAsked(id: String, unit: String): ConflictEntry = entries().single().also {
    assertEquals(Triple(ConflictKind.FIELD, id, unit), Triple(it.kind, it.key.id, it.unit), name)
}
