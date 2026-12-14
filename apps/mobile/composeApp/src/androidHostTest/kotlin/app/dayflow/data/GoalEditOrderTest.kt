package app.dayflow.data

import app.dayflow.goals.GoalDraft
import app.dayflow.goals.GoalId
import app.dayflow.goals.GoalKind
import app.dayflow.goals.GoalSaved
import app.dayflow.task.CategoryId
import app.dayflow.task.RepeatEnd
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.Task
import app.dayflow.task.TaskInputError
import app.dayflow.task.TaskInputRejected
import app.dayflow.task.TaskUnchanged
import app.dayflow.task.TaskUpdated
import app.dayflow.testing.today
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The editor's goal choice is written only after the edit is accepted (V2 section 4, plan revision 2 R2): a save that
 * returns a rejection inside the write transaction (which then commits, since nothing throws) leaves `goal_id` and
 * `updated_at` exactly as stored, whether the rejection comes from [TaskRepository]'s draft validation or from the
 * unknown-category check; a goal-only change still reports Updated.
 */
@RunWith(RobolectricTestRunner::class)
class GoalEditOrderTest {

    private val harness = RepositoryHarness()
    private val tasks get() = harness.repository
    private val goals get() = GoalRepository(harness.database, harness.clock)
    private val goal = GoalId("goal-order")

    @AfterTest
    fun tearDown() {
        harness.close()
    }

    private suspend fun createGoal() {
        assertIs<GoalSaved>(goals.createGoal(GoalDraft("Ship it", GoalKind.LINKED_TASKS, "2"), goal))
    }

    /** The stored `goal_id` and `updated_at` of [task], read past the domain mapping. */
    private suspend fun stored(task: Task): List<String?> =
        harness.database.rawRows("SELECT goal_id, updated_at FROM tasks WHERE id = '${task.id.value}'").single()

    @Test
    fun draftRejectNoGoal() = runTest {
        createGoal()
        val task = harness.create(harness.draft(title = "Plan", due = "2026-12-09"))
        val before = stored(task)
        harness.clock.advanceBy(5.minutes)

        // Adding a Daily repeat that ends before its first slot (Wednesday) is refused inside the transaction.
        val result = tasks.editTask(
            task.id,
            harness.draft(title = "Plan", due = "2026-12-09").copy(
                repeat = RepeatSchedule(RepeatRule.DAILY),
                repeatEnd = RepeatEnd.OnDate(date("2026-12-08")),
                goalId = goal,
            ),
            today = date("2026-12-07"),
        )

        assertEquals(TaskInputRejected(listOf(TaskInputError.RepeatEndBeforeFirst(date("2026-12-09")))), result)
        assertEquals(before, stored(task), "no goal and no updated_at change")
        assertEquals(listOf<String?>(null), before.take(1))
    }

    @Test
    fun unknownCategoryNoGoal() = runTest {
        createGoal()
        val task = harness.create(harness.draft(title = "Plan"))
        val before = stored(task)
        harness.clock.advanceBy(5.minutes)
        val missing = CategoryId("no-such-category")

        val result = tasks.editTask(
            task.id,
            harness.draft(title = "Plan", categoryId = missing.value).copy(goalId = goal),
            today = harness.clock.today(),
        )

        assertEquals(TaskInputRejected(listOf(TaskInputError.CategoryUnknown(missing))), result)
        assertEquals(before, stored(task), "no goal and no updated_at change")
    }

    @Test
    fun goalOnlyIsUpdated() = runTest {
        createGoal()
        val task = harness.create(harness.draft(title = "Plan"))
        harness.clock.advanceBy(5.minutes)

        val linked = assertIs<TaskUpdated>(
            tasks.editTask(task.id, harness.draft(title = "Plan").copy(goalId = goal), today = harness.clock.today()),
        ).task

        assertEquals(goal, linked.goalId, "the result is read back with the goal")
        assertEquals(listOf<String?>(goal.value, harness.clock.now.toEpochMilliseconds().toString()), stored(task))
        assertIs<TaskUnchanged>(
            tasks.editTask(task.id, harness.draft(title = "Plan").copy(goalId = goal), today = harness.clock.today()),
        )
    }
}
