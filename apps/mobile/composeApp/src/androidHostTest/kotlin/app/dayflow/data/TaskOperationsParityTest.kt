package app.dayflow.data

import app.dayflow.task.ChangeScope
import app.dayflow.task.RepeatRule
import app.dayflow.task.Task
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.TaskUnchanged
import app.dayflow.task.TaskUpdated
import app.dayflow.task.WeekStart
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestClock
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Keeps [FakeTaskOperations] faithful to the repository contract for the Inbox, review, history and reminder
 * operations: the same scripted scenario runs against the fake and against the real [TaskRepository] and every
 * observable outcome (lists and their order, results, which preconditions throw) must be identical. The fake's
 * documented limits (row-level recurrence, no templates) are kept out of the script.
 */
@RunWith(RobolectricTestRunner::class)
class TaskOperationsParityTest {

    private val databases = TestDatabases()
    private val start = Instant.parse("2026-12-05T09:00:00Z")
    private val current = weekOf("2026-12-07")
    private val lastWeek = weekOf("2026-11-30")

    @AfterTest
    fun tearDown() {
        databases.closeAndDeleteAll()
    }

    private fun Task.line(): String =
        "$title week=$weekStart due=$dueDate reminder=$reminderAt done=${completedAt != null} series=${occurrence?.rule?.id} " +
            "touched=${updatedAt != createdAt}"

    private fun List<Task>.titles() = joinToString { it.title }

    private fun draft(title: String, week: WeekStart?, due: String? = null, reminder: String? = null, repeat: RepeatRule? = null) =
        TaskDraft(title, "random", null, week, due?.let(::date), repeat, reminder?.let(::at))

    private suspend fun script(ops: TaskOperations, clock: TestClock): List<String> {
        val log = mutableListOf<String>()
        // One minute between creations: ties on the creation time would fall to ids, which differ between the two.
        suspend fun create(draft: TaskDraft): Task = assertIs<TaskCreated>(ops.createTask(draft)).task.also { clock.advanceBy(1.minutes) }
        suspend fun refused(label: String, block: suspend () -> Unit) {
            log += try {
                block()
                "$label: no exception"
            } catch (_: IllegalArgumentException) {
                "$label: IllegalArgumentException"
            }
        }

        val a = create(draft("A inbox", null, due = "2026-12-05", reminder = "2026-12-04T09:30:45"))
        val b = create(draft("B missed", lastWeek))
        val c = create(draft("C missed done", lastWeek, reminder = "2026-12-01T08:00"))
        val d = create(draft("D this week", current, due = "2026-12-09"))
        val undated = create(draft("E inbox undated", null))
        log += listOf(a, b, c, d, undated).map { it.line() }
        clock.advanceBy(1.minutes)
        ops.completeTask(c.id)
        clock.advanceBy(1.minutes)
        ops.completeTask(d.id)

        log += "inbox: " + awaitMatching(ops.observeInbox()) { true }.titles()
        log += "before: " + awaitMatching(ops.observeUnfinishedBefore(current)) { true }.titles()
        log += "completed: " + awaitMatching(ops.observeCompleted()) { true }.titles()
        log += "due: " + awaitMatching(ops.observeUnfinishedDueThrough(date("2026-12-09"))) { true }.titles()

        clock.advanceBy(5.minutes)
        val missing = TaskId("00000000-0000-4000-8000-0000000000ff")
        val moved = ops.moveTasks(setOf(a.id, b.id, c.id, missing), current)
        log += "moved: " + moved.moved.map { it.line() }.sorted().joinToString() + " missing=${moved.missing.size}"
        log += "inbox after: " + awaitMatching(ops.observeInbox()) { true }.titles()
        log += "before after: " + awaitMatching(ops.observeUnfinishedBefore(current)) { true }.titles()
        log += "week: " + awaitMatching(ops.observeWeek(current)) { true }.titles()

        clock.advanceBy(1.minutes)
        val again = ops.moveTasks(setOf(a.id), current)
        log += "same week: ${again.moved.single().updatedAt == moved.moved.single { it.id == a.id }.updatedAt} ${again.missing.size}"
        log += "empty move: " + ops.moveTasks(emptySet(), current).let { "${it.moved.size} ${it.missing.size}" }

        clock.advanceBy(1.minutes)
        log += "to inbox: " + ops.moveTasks(setOf(b.id), null).moved.joinToString { it.line() }
        log += "inbox order: " + awaitMatching(ops.observeInbox()) { true }.titles()

        // Series and reminder preconditions.
        val e = create(draft("F weekly", current, due = "2026-12-11", reminder = "2026-12-10T08:00", repeat = RepeatRule.WEEKLY))
        log += e.line()
        refused("move series to inbox") { ops.moveTasks(setOf(b.id, e.id), null) }
        log += "b stays: " + checkNotNull(ops.getTask(b.id)).weekStart
        refused("edit series to no week") { ops.editTask(e.id, draft("F weekly", null, due = "2026-12-11", repeat = RepeatRule.WEEKLY)) }
        refused("create repeat without week") { ops.createTask(draft("G", null, due = "2026-12-11", repeat = RepeatRule.DAILY)) }
        refused("create repeat reminder -7") {
            ops.createTask(draft("G", current, due = "2026-12-20", reminder = "2026-12-13T08:00", repeat = RepeatRule.DAILY))
        }
        refused("create repeat reminder +6 is accepted") {
            ops.createTask(draft("H", current, due = "2026-12-20", reminder = "2026-12-26T08:00", repeat = RepeatRule.DAILY))
        }
        refused("this and following reminder out of window") {
            ops.editTask(e.id, draft("F weekly", current, due = "2026-12-11", reminder = "2026-12-01T08:00", repeat = RepeatRule.WEEKLY), ChangeScope.THIS_AND_FOLLOWING)
        }
        refused("add repeat to one-off, reminder out of window") {
            ops.editTask(d.id, draft("D this week", current, due = "2026-12-09", reminder = "2026-11-01T08:00", repeat = RepeatRule.WEEKLY))
        }
        val farOccurrence = ops.editTask(
            e.id,
            draft("F weekly", current, due = "2026-12-11", reminder = "2027-02-01T08:00", repeat = RepeatRule.WEEKLY),
            ChangeScope.THIS_OCCURRENCE,
        )
        log += "this occurrence far reminder: ${farOccurrence::class.simpleName} " + ((farOccurrence as? TaskUpdated)?.task?.reminderAt)
        log += "same again: " + ops.editTask(
            e.id,
            draft("F weekly", current, due = "2026-12-11", reminder = "2027-02-01T08:00:30", repeat = RepeatRule.WEEKLY),
            ChangeScope.THIS_OCCURRENCE,
        )::class.simpleName
        log += "clear reminder: " + (ops.editTask(a.id, draft("A inbox", current, due = "2026-12-05")) as? TaskUpdated)?.task?.line()
        log += "one-off far reminder: " +
            (ops.editTask(undated.id, draft("E inbox undated", null, reminder = "2027-06-01T08:00")) as? TaskUpdated)?.task?.line()

        // History: reopen and complete again.
        clock.advanceBy(1.minutes)
        ops.reopenTask(c.id)
        log += "completed after reopen: " + awaitMatching(ops.observeCompleted()) { true }.titles()
        clock.advanceBy(1.minutes)
        val completedAgain = assertIs<TaskUpdated>(ops.completeTask(c.id)).task
        log += "completed again: " + awaitMatching(ops.observeCompleted()) { true }.titles() +
            " at=${completedAgain.completedAt == clock.now}"
        log += "complete twice: " + ops.completeTask(c.id)::class.simpleName
        ops.deleteTask(d.id)
        log += "completed after delete: " + awaitMatching(ops.observeCompleted()) { true }.titles()
        log += "unchanged edit: " + (ops.editTask(b.id, draft("B missed", null)) is TaskUnchanged)
        return log
    }

    @Test
    fun theFakeBehavesLikeTheRepository() = runTest {
        val repositoryClock = TestClock(start)
        val repositoryLog = script(TaskRepository(databases.open(databases.newName()), repositoryClock), repositoryClock)

        val fakeClock = TestClock(start)
        val fakeLog = script(FakeTaskOperations(fakeClock), fakeClock)

        assertEquals(repositoryLog.size, fakeLog.size)
        repositoryLog.zip(fakeLog).forEachIndexed { index, (expected, actual) ->
            assertEquals(expected, actual, "step $index of the script (repository is the reference)")
        }
    }
}
