package app.dayflow.data

import app.dayflow.task.CategoryId
import app.dayflow.task.ChangeScope
import app.dayflow.task.ChecklistDraftItem
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.TaskNeedsSubtaskChoice
import app.dayflow.task.DeadlineChoice
import app.dayflow.task.DeadlineConflicts
import app.dayflow.task.RepeatEnd
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.Task
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.TaskInputError
import app.dayflow.task.TaskInputRejected
import app.dayflow.task.TaskUnchanged
import app.dayflow.task.TaskUpdated
import app.dayflow.task.TasksMoved
import app.dayflow.task.WeekStart
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestClock
import app.dayflow.testing.today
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
            "touched=${updatedAt != createdAt} mode=${contentMode.id}"

    private fun List<Task>.titles() = joinToString { it.title }

    /** Titles in a fixed order: the two implementations generate different ids, which order conflicts and moved lists. */
    private fun List<Task>.sortedTitles() = map { it.title }.sorted().joinToString()

    private fun draft(title: String, week: WeekStart?, due: String? = null, reminder: String? = null, repeat: RepeatRule? = null) =
        TaskDraft(title, CategoryId("random"), null, week, due?.let(::date), repeat?.let(::RepeatSchedule), reminder?.let(::at))

    private suspend fun script(ops: TaskOperations, clock: TestClock): List<String> {
        val log = mutableListOf<String>()
        // The same ids in both runs: since v2 (U1) ties in the plan order fall to the id, not the creation time.
        var created = 0
        fun nextId() = TaskId("00000000-0000-4000-8000-" + (++created).toString().padStart(12, '0'))
        suspend fun create(draft: TaskDraft): Task = assertIs<TaskCreated>(ops.createTask(draft, clock.today(), nextId())).task.also { clock.advanceBy(1.minutes) }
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
        // A's deadline (Sat 5 Dec) is outside the destination week, so the move needs a choice; its reminder shifts +3 days.
        val unresolved = ops.moveTasks(setOf(a.id, b.id, c.id, missing), current)
        log += "unresolved move: " + (unresolved as? DeadlineConflicts)?.let { r -> r.conflicts.titles() + " missing=${r.missing.size}" }
        log += "nothing written: " + checkNotNull(ops.getTask(a.id)).line() + " " + checkNotNull(ops.getTask(b.id)).line()
        val moved = assertIs<TasksMoved>(
            ops.moveTasks(setOf(a.id, b.id, c.id, missing), current, mapOf(a.id to DeadlineChoice.SetTo(date("2026-12-08")))),
        )
        log += "moved: " + moved.moved.map { it.line() }.sorted().joinToString() + " missing=${moved.missing.size}"
        log += "inbox after: " + awaitMatching(ops.observeInbox()) { true }.titles()
        log += "before after: " + awaitMatching(ops.observeUnfinishedBefore(current)) { true }.titles()
        log += "week: " + awaitMatching(ops.observeWeek(current)) { true }.titles()

        clock.advanceBy(1.minutes)
        val again = assertIs<TasksMoved>(ops.moveTasks(setOf(a.id), current))
        log += "same week: ${again.moved.single().updatedAt == moved.moved.single { it.id == a.id }.updatedAt} ${again.missing.size}"
        log += "empty move: " + assertIs<TasksMoved>(ops.moveTasks(emptySet(), current)).let { "${it.moved.size} ${it.missing.size}" }

        clock.advanceBy(1.minutes)
        log += "to inbox: " + assertIs<TasksMoved>(ops.moveTasks(setOf(b.id), null)).moved.joinToString { it.line() }
        log += "inbox order: " + awaitMatching(ops.observeInbox()) { true }.titles()

        // Series and reminder preconditions.
        val e = create(draft("F weekly", current, due = "2026-12-11", reminder = "2026-12-10T08:00", repeat = RepeatRule.WEEKLY))
        log += e.line()
        refused("move series to inbox") { ops.moveTasks(setOf(b.id, e.id), null) }
        log += "b stays: " + checkNotNull(ops.getTask(b.id)).weekStart
        refused("edit series to no week") { ops.editTask(e.id, draft("F weekly", null, due = "2026-12-11", repeat = RepeatRule.WEEKLY), today = clock.today()) }
        refused("create repeat without week") { ops.createTask(draft("G", null, due = "2026-12-11", repeat = RepeatRule.DAILY), clock.today(), nextId()) }
        val nextWeek = weekOf("2026-12-14")
        refused("create repeat reminder -7") {
            ops.createTask(draft("G", nextWeek, due = "2026-12-20", reminder = "2026-12-13T08:00", repeat = RepeatRule.DAILY), clock.today(), nextId())
        }
        // Once per week: a Daily series would generate the rest of its first week (plan revision 003 section A), which
        // the fake's row-level recurrence does not model; the window rule is the same for every rule.
        refused("create repeat reminder +6 is accepted") {
            ops.createTask(draft("H", nextWeek, due = "2026-12-20", reminder = "2026-12-26T08:00", repeat = RepeatRule.WEEKLY), clock.today(), nextId())
        }
        // Code review D017 n2: the reminder-window precondition comes before the count rejection (C-8).
        refused("create undated repeat, count 1000, reminder out of window") {
            ops.createTask(
                draft("C1", nextWeek, reminder = "2026-12-28T08:00", repeat = RepeatRule.DAILY).copy(repeatEnd = RepeatEnd.AfterCount(1000)),
                clock.today(),
                nextId(),
            )
        }
        // Code review D017 n2: a draft whose only problem is an out-of-range count is rejected once, by both.
        val countOnly = ops.createTask(
            draft("C2", nextWeek, repeat = RepeatRule.DAILY).copy(repeatEnd = RepeatEnd.AfterCount(1000)),
            clock.today(),
            nextId(),
        )
        val countErrors = (countOnly as? TaskInputRejected)?.errors
        assertEquals(listOf<TaskInputError>(TaskInputError.RepeatCountOutOfRange(1000)), countErrors)
        log += "create undated repeat, count 1000, no reminder: $countErrors"
        refused("this and following reminder out of window") {
            ops.editTask(e.id, draft("F weekly", current, due = "2026-12-11", reminder = "2026-12-01T08:00", repeat = RepeatRule.WEEKLY), ChangeScope.THIS_AND_FOLLOWING, clock.today())
        }
        refused("add repeat to one-off, reminder out of window") {
            ops.editTask(d.id, draft("D this week", current, due = "2026-12-09", reminder = "2026-11-01T08:00", repeat = RepeatRule.WEEKLY), today = clock.today())
        }
        val farOccurrence = ops.editTask(
            e.id,
            draft("F weekly", current, due = "2026-12-11", reminder = "2027-02-01T08:00", repeat = RepeatRule.WEEKLY),
            ChangeScope.THIS_OCCURRENCE,
            clock.today(),
        )
        log += "this occurrence far reminder: ${farOccurrence::class.simpleName} " + ((farOccurrence as? TaskUpdated)?.task?.reminderAt)
        log += "same again: " + ops.editTask(
            e.id,
            draft("F weekly", current, due = "2026-12-11", reminder = "2027-02-01T08:00:30", repeat = RepeatRule.WEEKLY),
            ChangeScope.THIS_OCCURRENCE,
            clock.today(),
        )::class.simpleName
        log += "clear reminder: " + (ops.editTask(a.id, draft("A inbox", current, due = "2026-12-09"), today = clock.today()) as? TaskUpdated)?.task?.line()
        log += "one-off far reminder: " +
            (ops.editTask(undated.id, draft("E inbox undated", null, reminder = "2027-06-01T08:00"), today = clock.today()) as? TaskUpdated)?.task?.line()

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
        log += "unchanged edit: " + (ops.editTask(b.id, draft("B missed", null), today = clock.today()) is TaskUnchanged)

        weekRule(ops, clock, log, ::nextId) { create(it) }
        checklistScenario(ops, clock, log, ::nextId) { create(it) }
        return log
    }

    /** Plan 003 section 9 on both implementations: the write boundary, conflicts, choices and the reminder shift. */
    private suspend fun weekRule(
        ops: TaskOperations,
        clock: TestClock,
        log: MutableList<String>,
        nextId: () -> TaskId,
        create: suspend (TaskDraft) -> Task,
    ) {
        val w1 = weekOf("2026-11-30")
        val w2 = weekOf("2026-12-07")
        val w3 = weekOf("2026-12-21")
        log += "create outside week: " + ops.createTask(draft("R1", w1, due = "2026-12-07"), clock.today(), nextId())
        log += "create Sunday ok: " + (ops.createTask(draft("R2", w1, due = "2026-12-06"), clock.today(), nextId()) as? TaskCreated)?.task?.line()
        clock.advanceBy(1.minutes)
        log += "create Monday ok: " + (ops.createTask(draft("R3", w2, due = "2026-12-07"), clock.today(), nextId()) as? TaskCreated)?.task?.line()
        clock.advanceBy(1.minutes)
        val inbox = create(draft("R4 inbox", null, due = "2026-12-22", reminder = "2026-12-21T18:00"))
        val inboxPlain = create(draft("R5 inbox", null, due = "2026-12-23"))
        val fits = create(draft("R6 fits", null, due = "2026-12-24"))

        log += "edit to outside: " + ops.editTask(inbox.id, draft("R4 inbox", w2, due = "2026-12-22"), today = clock.today())
        log += "edit week away from due: " + ops.editTask(fits.id, draft("R6 fits", w2, due = "2026-12-24"), today = clock.today())
        log += "stored after refused edits: " + checkNotNull(ops.getTask(inbox.id)).line() + " | " + checkNotNull(ops.getTask(fits.id)).line()

        val none = ops.moveTasks(setOf(inbox.id, inboxPlain.id, fits.id), w2)
        log += "conflicts: " + (none as? DeadlineConflicts)?.conflicts?.sortedTitles()
        val badChoice = ops.moveTasks(setOf(inbox.id), w2, mapOf(inbox.id to DeadlineChoice.SetTo(date("2026-12-22"))))
        log += "date outside destination: " + (badChoice as? DeadlineConflicts)?.conflicts?.sortedTitles()
        val partial = ops.moveTasks(
            setOf(inbox.id, inboxPlain.id),
            w3,
            mapOf(inbox.id to DeadlineChoice.SetTo(date("2026-12-22"))),
        )
        log += "a choice for a task that already fits: " + (partial as? TasksMoved)?.moved?.map { it.line() }?.sorted()?.joinToString()
        val cleared = ops.moveTasks(setOf(fits.id), w2, mapOf(fits.id to DeadlineChoice.Clear))
        log += "cleared: " + (cleared as? TasksMoved)?.moved?.joinToString { it.line() }
        val toInbox = ops.moveTasks(setOf(inbox.id), null)
        log += "to inbox never conflicts: " + (toInbox as? TasksMoved)?.moved?.joinToString { it.line() }

        // A series row: Clear is not a valid choice; a date in the week is, and the reminder shifts with it.
        val series = create(draft("R7 weekly", w3, due = "2026-12-22", reminder = "2026-12-21T09:00", repeat = RepeatRule.WEEKLY))
        val seriesClear = ops.moveTasks(setOf(series.id), w2, mapOf(series.id to DeadlineChoice.Clear))
        log += "series clear: " + (seriesClear as? DeadlineConflicts)?.conflicts?.sortedTitles()
        val seriesSet = ops.moveTasks(setOf(series.id), w2, mapOf(series.id to DeadlineChoice.SetTo(date("2026-12-09"))))
        log += "series set: " + (seriesSet as? TasksMoved)?.moved?.joinToString { it.line() }
        log += "series after: " + checkNotNull(ops.getTask(series.id)).line()

        // Review finding 2: a choice applies to every moving row, even one whose deadline already fits the week.
        val w4 = weekOf("2026-12-14")
        val setFit = create(draft("R8 set on fitting", null, due = "2026-12-15", reminder = "2026-12-14T10:00"))
        val clearFit = create(draft("R9 clear on fitting", null, due = "2026-12-15", reminder = "2026-12-14T11:00"))
        val badFit = create(draft("R10 bad date on fitting", null, due = "2026-12-15"))
        val setFitMoved = ops.moveTasks(setOf(setFit.id), w4, mapOf(setFit.id to DeadlineChoice.SetTo(date("2026-12-17"))))
        log += "set on a fitting row: " + (setFitMoved as? TasksMoved)?.moved?.joinToString { it.line() }
        val clearFitMoved = ops.moveTasks(setOf(clearFit.id), w4, mapOf(clearFit.id to DeadlineChoice.Clear))
        log += "clear on a fitting row: " + (clearFitMoved as? TasksMoved)?.moved?.joinToString { it.line() }
        val badFitMoved = ops.moveTasks(setOf(badFit.id), w4, mapOf(badFit.id to DeadlineChoice.SetTo(date("2026-12-22"))))
        log += "date outside on a fitting row: " + (badFitMoved as? DeadlineConflicts)?.conflicts?.sortedTitles()
        log += "after the refused move: " + checkNotNull(ops.getTask(badFit.id)).line()

        // Review finding 1: a task deleted while its editor was open is not found; invalid input is still rejected.
        val gone = create(draft("R11 deleted", null, due = "2026-12-22"))
        ops.deleteTask(gone.id)
        log += "edit deleted, week mismatch: " + ops.editTask(gone.id, draft("R11 deleted", w2, due = "2026-12-22"), today = clock.today()).let { it::class.simpleName }
        val deletedInvalid = ops.editTask(gone.id, draft(" ", w2, due = "2026-12-22"), today = clock.today())
        log += "edit deleted, blank title: " + (deletedInvalid as? TaskInputRejected)?.errors?.map { it::class.simpleName }
    }

    private fun checklistDraft(title: String, week: WeekStart?, vararg items: Pair<String, String>) = TaskDraft(
        title, CategoryId("random"), null, week, contentMode = TaskContentMode.CHECKLIST,
        checklist = items.map { (id, itemTitle) -> ChecklistDraftItem(ChecklistItemId(id), itemTitle) },
    )

    /**
     * Plan 003 section 8 on both implementations: U-1, I1 to I4, the D-91 completion choice (I5 withdrawn) and the Save
     * diff that never writes a tick.
     */
    private suspend fun checklistScenario(
        ops: TaskOperations,
        clock: TestClock,
        log: MutableList<String>,
        nextId: () -> TaskId,
        create: suspend (TaskDraft) -> Task,
    ) {
        val bread = "c0000000-0000-4000-8000-000000000001"
        val eggs = "c0000000-0000-4000-8000-000000000002"
        val milk = "c0000000-0000-4000-8000-000000000003"
        val coffee = "c0000000-0000-4000-8000-000000000004"
        val week = weekOf("2026-12-14")
        val rejected = ops.createTask(checklistDraft("Bad", week, bread to "  "), clock.today(), nextId())
        log += "blank item: $rejected"
        val task = create(checklistDraft("Shopping", week, bread to " Bread ", eggs to "Eggs", milk to "Milk"))
        suspend fun state(): String {
            val stored = checkNotNull(ops.getTask(task.id))
            val progress = awaitMatching(ops.observeWeek(week)) { true }.single { it.id == task.id }.checklistProgress
            val items = checkNotNull(awaitMatching(ops.observeTaskChecklist(task.id)) { true }).items
                .joinToString { "${it.position}:${it.title}:${it.isChecked}:${it.checkedByCompletion}" }
            return "done=${stored.isCompleted} mode=${stored.contentMode.id} notes=${stored.notes} progress=$progress items=[$items]"
        }
        log += "created: " + state()

        suspend fun tick(id: String, checked: Boolean) {
            clock.advanceBy(1.minutes)
            val result = ops.setChecklistItemChecked(ChecklistItemId(id), checked)
            log += "tick $id=$checked -> ${result::class.simpleName}; " + state()
        }
        tick(bread, true)
        tick(bread, true) // already ticked: unchanged
        tick(eggs, true)
        tick(milk, true) // the last item completes the task, flagged (I1)
        tick(eggs, false) // an untick reopens (I2) and clears every flag
        log += "unknown item: " + ops.setChecklistItemChecked(ChecklistItemId("c0000000-0000-4000-8000-0000000000ff"), true)::class.simpleName

        // D-91: a manual completion with an open item and no choice asks and writes nothing; "Keep open" completes and
        // changes no item. U-1: "Complete all" ticks the outstanding item; a reopen unticks only the flagged one.
        clock.advanceBy(1.minutes)
        val asked = ops.completeTask(task.id)
        log += "complete, no choice: ${asked::class.simpleName} " +
            "${(asked as? TaskNeedsSubtaskChoice)?.let { "${it.open} of ${it.total}" }}; " + state()
        log += "keep open: " + ops.completeTask(task.id, OpenSubtaskChoice.KEEP_OPEN)::class.simpleName + "; " + state()
        clock.advanceBy(1.minutes)
        log += "reopen kept: " + ops.reopenTask(task.id)::class.simpleName + "; " + state()
        clock.advanceBy(1.minutes)
        log += "complete: " + ops.completeTask(task.id, OpenSubtaskChoice.COMPLETE_ALL)::class.simpleName + "; " + state()
        clock.advanceBy(1.minutes)
        log += "reopen: " + ops.reopenTask(task.id)::class.simpleName + "; " + state()

        // Save never writes a tick: rename the ticked item and reorder; the ticks are kept.
        clock.advanceBy(1.minutes)
        val draft = checklistDraft(
            "Shopping", week, milk to "Milk", bread to "Sourdough", eggs to "Eggs",
        )
        log += "save keeps ticks: " + ops.editTask(task.id, draft, today = clock.today())::class.simpleName + "; " + state()

        // I3: removing the one unticked item leaves every remaining item ticked and does not complete the task.
        val removed = checklistDraft("Shopping", week, milk to "Milk", bread to "Sourdough")
        log += "remove unticked: " + ops.editTask(task.id, removed, today = clock.today())::class.simpleName + "; " + state()

        // I4, then D-91: a save that adds an item to the completed task keeps it completed, the new item open.
        clock.advanceBy(1.minutes)
        ops.completeTask(task.id, OpenSubtaskChoice.COMPLETE_ALL)
        log += "completed: " + state()
        clock.advanceBy(1.minutes)
        val added = checklistDraft("Shopping", week, milk to "Milk", bread to "Sourdough", coffee to "Coffee")
        log += "add to completed: " + ops.editTask(task.id, added, today = clock.today())::class.simpleName + "; " + state()

        // Atomic create: a reused item id fails and no task is left behind.
        log += "reused item id: " + runCatching { ops.createTask(checklistDraft("Dup", week, milk to "Milk again"), clock.today(), nextId()) }.exceptionOrNull()?.let { "threw" }
        log += "week after reused id: " + awaitMatching(ops.observeWeek(week)) { true }.titles()

        // U-2: switching to notes stores the notes only and drops the items.
        clock.advanceBy(1.minutes)
        val notes = TaskDraft("Shopping", CategoryId("random"), "Just buy it", week)
        log += "to notes: " + ops.editTask(task.id, notes, today = clock.today())::class.simpleName + "; " + state()

        // Delete leaves no items behind.
        ops.deleteTask(task.id)
        log += "after delete: " + awaitMatching(ops.observeTaskChecklist(task.id)) { true }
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
