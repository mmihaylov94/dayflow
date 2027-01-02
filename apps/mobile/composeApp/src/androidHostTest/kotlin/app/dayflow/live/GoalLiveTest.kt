package app.dayflow.live

import app.dayflow.goals.GoalDraft
import app.dayflow.goals.GoalId
import app.dayflow.goals.GoalKind
import app.dayflow.goals.GoalLinkChanged
import app.dayflow.goals.GoalStatus
import app.dayflow.sync.RowKey
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.conflict.ConflictAction
import app.dayflow.sync.conflict.ConflictKind
import app.dayflow.sync.rules.text
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.TaskId
import app.dayflow.task.TaskUpdated
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.uuid.Uuid
import kotlinx.coroutines.flow.first
import kotlinx.datetime.LocalDate
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Outcome goals (3.1.0) and their tasks on two devices, beside the two older kinds of goal. */
@RunWith(RobolectricTestRunner::class)
class GoalLiveTest : LiveTest() {
    // Its own name, because the account keeps what an earlier test left.
    private val flat = "Quieter flat ${Uuid.random()}"

    private suspend fun LiveDevice.complete(id: TaskId) {
        tick()
        assertIs<TaskUpdated>(tasks.completeTask(id, OpenSubtaskChoice.COMPLETE_ALL))
    }

    private suspend fun LiveDevice.reopen(id: TaskId) {
        tick()
        assertIs<TaskUpdated>(tasks.reopenTask(id))
    }

    private suspend fun LiveDevice.link(goal: GoalId, task: TaskId) {
        tick()
        assertIs<GoalLinkChanged>(goals.linkTask(goal, task))
    }

    private suspend fun LiveDevice.unlink(task: TaskId) {
        tick()
        assertIs<GoalLinkChanged>(goals.unlinkTask(task))
    }

    private suspend fun LiveDevice.named(name: String): List<GoalId> = goals.observeGoals().first().filter { it.goal.name == name }.map { it.goal.id }

    private fun LiveScene.offline(isOffline: Boolean) = listOf(a, b).forEach { it.network.isOnline = !isOffline }

    @Test
    fun everyFieldArrivesAndEveryChangeOfIt() = live("user8") {
        val id = a.createGoal(outcome(flat))
        converge()
        var expected = outcome(flat)
        assertGoal(id, expected)
        assertProgress(id, emptySet(), completed = 0, percent = 0)

        val changes = listOf<Pair<String, GoalDraft.() -> GoalDraft>>(
            "no start" to { copy(startDate = null) },
            "no dates" to { copy(targetDate = null) },
            "only a start" to { copy(startDate = LocalDate(2027, 2, 1)) },
            "one day" to { copy(targetDate = LocalDate(2027, 2, 1)) },
            "no dates again" to { copy(startDate = null, targetDate = null) },
            "no texts" to { copy(description = "", plan = "") },
            "long texts" to { copy(description = longPlan('D'), plan = longPlan('P')) },
        )
        changes.forEachIndexed { index, (what, change) ->
            (if (index % 2 == 0) b else a).editGoal(id, change)
            expected = expected.change()
            converge()
            assertGoal(id, expected, what)
        }
        listOf(GoalStatus.PAUSED, GoalStatus.ACTIVE, GoalStatus.ACHIEVED, GoalStatus.ACTIVE).forEachIndexed { index, status ->
            (if (index % 2 == 0) b else a).setStatus(id, status)
            converge()
            assertGoal(id, expected.copy(status = status), "$status")
        }
        assertNoEntries()
    }

    @Test
    fun offlineEditsMergeByFieldAndAskAboutTheSameOne() = live("user8") {
        val id = a.createGoal(outcome(flat))
        converge()
        offline(true)
        a.editGoal(id) { copy(description = "Said by A", startDate = LocalDate(2027, 1, 11), status = GoalStatus.PAUSED) }
        b.editGoal(id) { copy(name = "$flat, says B", plan = longPlan('B')) }
        offline(false)
        converge()
        assertNoEntries()
        var expected = outcome("$flat, says B").copy(
            description = "Said by A", startDate = LocalDate(2027, 1, 11), status = GoalStatus.PAUSED, plan = longPlan('B'),
        )
        assertGoal(id, expected)

        class Case(val unit: String, val keepsB: Boolean, val inA: GoalDraft.() -> GoalDraft, val inB: GoalDraft.() -> GoalDraft)
        listOf(
            Case("name", true, { copy(name = "$flat of A") }, { copy(name = "$flat of B") }),
            Case("plan", true, { copy(plan = longPlan('1')) }, { copy(plan = longPlan('2')) }),
            Case("plan", false, { copy(plan = longPlan('3')) }, { copy(plan = longPlan('4')) }),
            // The two dates are one value: each device changes the other end.
            Case("dates", true, { copy(targetDate = LocalDate(2027, 1, 20)) }, { copy(startDate = LocalDate(2027, 2, 15)) }),
            Case("dates", false, { copy(startDate = null) }, { copy(targetDate = null) }),
            Case("status", true, { copy(status = GoalStatus.ACHIEVED) }, { copy(status = GoalStatus.ACTIVE) }),
        ).forEachIndexed { index, case ->
            val what = "${case.unit} $index"
            val before = expected
            offline(true)
            a.editGoal(id) { case.inA(this) }
            b.editGoal(id) { case.inB(this).copy(description = what) }
            offline(false)
            converge()
            assertNoEntries(a)
            b.assertAsked(id.value, case.unit)
            // Until the answer both show the account's value. The other field of the same save is merged.
            assertGoal(id, case.inA(before).copy(description = what), what)
            b.choose(if (case.keepsB) ConflictAction.KEEP_MINE else ConflictAction.KEEP_OTHER)
            expected = (if (case.keepsB) case.inB(before) else case.inA(before)).copy(description = what)
            converge()
            assertGoal(id, expected, what)
            assertNoEntries()
        }
    }

    @Test
    fun itsTasksAndTheirProgressAreTheSame() = live("user8") {
        val id = a.createGoal(outcome(flat))
        // One task is made for the goal, the other one was there and is linked on the other device.
        val made = a.create(draft("Visit two flats").copy(goalId = id))
        val linked = b.create(draft("Call the agent", items = arrayOf("Find the number", "Call")))
        converge()
        b.link(id, linked)
        converge()
        assertProgress(id, setOf(made, linked), completed = 0, percent = 0)

        a.complete(linked)
        converge()
        assertProgress(id, setOf(made, linked), completed = 1, percent = 50)
        offline(true)
        b.complete(made)
        a.reopen(linked)
        offline(false)
        converge()
        assertProgress(id, setOf(made, linked), completed = 1, percent = 50)
        listOf(a, b).forEach { assertEquals(listOf(true, false), listOf(made, linked).map { task -> it.task(task).isCompleted }, it.name) }

        // The link and the completion of one task are changed on different devices.
        offline(true)
        a.unlink(linked)
        b.complete(linked)
        offline(false)
        converge()
        assertProgress(id, setOf(made), completed = 1, percent = 100)
        listOf(a, b).forEach { assertEquals(true to null, it.task(linked).let { task -> task.isCompleted to task.goalId }, it.name) }
        b.reopen(made)
        converge()
        assertProgress(id, setOf(made), completed = 0, percent = 0)
        b.unlink(made)
        converge()
        assertProgress(id, emptySet(), completed = 0, percent = 0)

        // Deleting the goal keeps what was linked, and what was done stays done.
        a.link(id, made)
        a.link(id, linked)
        converge()
        val done = checkNotNull(a.task(linked).completedAt)
        b.deleteGoal(id)
        converge()
        listOf(a, b).forEach { device ->
            assertNull(device.findGoal(id), device.name)
            assertEquals("deleted", device.tombstones()[RowKey(SyncEntity.GOAL, id.value)], device.name)
            assertEquals(Triple("Visit two flats", null, null), device.task(made).let { Triple(it.title, it.completedAt, it.goalId) }, device.name)
            assertEquals(Triple("Call the agent", done, null), device.task(linked).let { Triple(it.title, it.completedAt, it.goalId) }, device.name)
            assertEquals(listOf("Find the number", "Call"), device.titles(linked), device.name)
        }
        assertNoEntries()
    }

    @Test
    fun aGoalDeletedHereWhileItIsEditedThere() = live("user8") {
        val first = a.createGoal(outcome(flat))
        val task = a.create(draft("Visit").copy(goalId = first))
        converge()
        offline(true)
        a.deleteGoal(first)
        b.editGoal(first) { copy(plan = longPlan('B'), status = GoalStatus.PAUSED) }
        offline(false)
        converge()
        assertNoEntries(a)
        val entry = b.entries().single()
        assertEquals(ConflictKind.DELETED to RowKey(SyncEntity.GOAL, first.value), entry.kind to entry.key)
        assertEquals(longPlan('B'), entry.snapshot?.rows?.get(entry.key)?.text("plan"), "the whole plan is kept")
        listOf(a, b).forEach { assertNull(it.findGoal(first), it.name) }
        b.choose(ConflictAction.RESTORE)
        converge()
        val restored = a.named(flat).single()
        assertGoal(restored, outcome(flat).copy(plan = longPlan('B'), status = GoalStatus.PAUSED))
        listOf(a, b).forEach { assertNull(it.task(task).goalId, "the task is kept, without the link that the deletion removed") }
        assertNoEntries()

        // The other way around the edit is there first, and the delete with the links it cleared is taken back.
        a.link(restored, task)
        converge()
        offline(true)
        b.editGoal(restored) { copy(description = "Still needed") }
        a.deleteGoal(restored)
        offline(false)
        b.sync()
        converge()
        assertGoal(restored, outcome(flat).copy(plan = longPlan('B'), status = GoalStatus.PAUSED, description = "Still needed"))
        assertProgress(restored, setOf(task), completed = 0, percent = 0)
        assertEquals(ConflictKind.NOTICE to "changed", a.entries().single().let { it.kind to it.code })
        a.choose(ConflictAction.DELETE_AGAIN)
        converge()
        listOf(a, b).forEach {
            assertNull(it.findGoal(restored), it.name)
            assertNull(it.task(task).goalId, it.name)
        }
        assertNoEntries()
    }

    @Test
    fun theOlderGoalsWorkBesideOutcomes() = live("user8") {
        val move = a.createGoal(outcome(flat))
        val run = a.createGoal(GoalDraft("Run", GoalKind.NUMERIC, targetText = "120.5", unit = "km", currentText = "10"))
        val read = b.createGoal(GoalDraft("Read", GoalKind.LINKED_TASKS, targetText = "2"))
        converge()

        // One device logs progress while the other one changes the target.
        offline(true)
        a.editGoal(run) { copy(targetText = "200") }
        b.editGoal(run) { copy(currentText = "50.25") }
        offline(false)
        converge()
        assertGoal(run, GoalDraft("Run", GoalKind.NUMERIC, targetText = "200", unit = "km", currentText = "50.25"))
        listOf(a, b).forEach { assertEquals(25, assertNotNull(it.findGoal(run)).summary.progress.percent, it.name) }

        val books = (1..3).map { b.create(draft("Book $it").copy(goalId = read)) }
        converge()
        assertProgress(read, books.toSet(), completed = 0, percent = 0)
        a.complete(books[0])
        converge()
        assertProgress(read, books.toSet(), completed = 1, percent = 50)
        b.complete(books[1])
        b.complete(books[2])
        converge()
        assertProgress(read, books.toSet(), completed = 3, percent = 100)

        // A task moves from the older goal to the outcome, and the older one changes its kind.
        a.link(move, books[2])
        b.editGoal(read) { copy(kind = GoalKind.NUMERIC, targetText = "4", unit = "books", currentText = "1") }
        converge()
        assertProgress(move, setOf(books[2]), completed = 1, percent = 100)
        assertGoal(read, GoalDraft("Read", GoalKind.NUMERIC, targetText = "4", unit = "books", currentText = "1"))
        assertGoal(move, outcome(flat))
        assertNoEntries()
    }
}
