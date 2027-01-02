package app.dayflow.data

import app.dayflow.goals.Goal
import app.dayflow.goals.GoalDraft
import app.dayflow.goals.GoalEditConflicts
import app.dayflow.goals.GoalId
import app.dayflow.goals.GoalKind
import app.dayflow.goals.GoalSaved
import app.dayflow.lists.ItemAdded
import app.dayflow.lists.ItemUpdated
import app.dayflow.lists.ListCreated
import app.dayflow.lists.ListEditConflicts
import app.dayflow.lists.ListKind
import app.dayflow.lists.ListUnchanged
import app.dayflow.lists.ListUpdated
import app.dayflow.task.CategoryColor
import app.dayflow.task.CategoryIcon
import app.dayflow.task.CategoryWriteResult
import app.dayflow.task.ChangeScope
import app.dayflow.task.ChecklistDraftItem
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.EditContext
import app.dayflow.task.EditTaskResult
import app.dayflow.task.EditUnit
import app.dayflow.task.Keep
import app.dayflow.task.MergeRule
import app.dayflow.task.RepeatEnd
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.Resolution
import app.dayflow.task.Task
import app.dayflow.task.TaskBaseline
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskDeleted
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskEditConflicts
import app.dayflow.task.TaskInputError
import app.dayflow.task.TaskInputRejected
import app.dayflow.task.TaskNotFound
import app.dayflow.task.TaskPriority
import app.dayflow.task.TaskUnchanged
import app.dayflow.task.TaskUpdated
import app.dayflow.task.UnitRef
import app.dayflow.task.canonicalUnit
import app.dayflow.task.paint
import app.dayflow.task.taskBaseline
import app.dayflow.testing.TestCategories
import app.dayflow.testing.today
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Saving an editor over another writer's changes (V3-13): a second repository on the same database writes between the
 * editor's opening and its save. Runs again with change capture on ([CaptureOnSuite]).
 */
@RunWith(RobolectricTestRunner::class)
class EditorMergeRepositoryTest {
    private val harness = RepositoryHarness()
    private val tasks get() = harness.repository
    private val other get() = TaskRepository(harness.database, harness.clock)
    private val goals get() = GoalRepository(harness.database, harness.clock)
    private val today get() = harness.clock.today()

    @AfterTest
    fun tearDown() = harness.close()

    /** An open editor: what it opened with and its draft. */
    private class Editor(val id: app.dayflow.task.TaskId, val baseline: TaskBaseline, val draft: TaskDraft)

    private suspend fun items(task: Task) = awaitMatching(tasks.observeTaskChecklist(task.id)) { true }?.items.orEmpty()

    private suspend fun open(task: Task): Editor {
        val stored = assertNotNull(tasks.getTask(task.id))
        val items = items(stored)
        val baseline = taskBaseline(stored, items)
        val f = baseline.fields
        val draft = TaskDraft(
            f.title, f.categoryId, f.notes, f.weekStart, f.dueDate, f.repeat, f.reminderAt, f.contentMode,
            items.map { ChecklistDraftItem(it.id, it.title, it.sourceListId, it.sourceItemId) },
            f.priority, f.plannedTime, f.repeatEnd, f.goalId,
        )
        return Editor(stored.id, baseline, draft)
    }

    private suspend fun Editor.save(answers: List<Resolution> = emptyList(), scope: ChangeScope = ChangeScope.THIS_OCCURRENCE, change: (TaskDraft) -> TaskDraft): EditTaskResult =
        tasks.editTask(id, change(draft), scope, today, EditContext(baseline, answers))

    /** The other writer's whole-task save, as a synchronized change would leave the row. */
    private suspend fun writeElsewhere(task: Task, scope: ChangeScope = ChangeScope.THIS_OCCURRENCE, change: (TaskDraft) -> TaskDraft) {
        assertIs<TaskUpdated>(other.editTask(task.id, change(open(task).draft), scope, today))
    }

    private fun item(id: String, title: String) = ChecklistDraftItem(ChecklistItemId(id), title)

    private suspend fun goal(id: String) = assertIs<GoalSaved>(goals.createGoal(GoalDraft("Goal $id", GoalKind.LINKED_TASKS, "2"), GoalId(id))).goal

    private suspend fun notesTask() = harness.create(harness.draft(title = "Shop", notes = "Old", due = "2026-12-09"))

    private suspend fun listTask() = harness.create(
        harness.draft(title = "Shop", due = "2026-12-09")
            .copy(contentMode = TaskContentMode.CHECKLIST, checklist = listOf(item("x1", "Bread"), item("x2", "Eggs"), item("x3", "Milk"))),
    )

    /** One change per unit: the first is the editor's, the second the other writer's. */
    private val units: Map<EditUnit, Pair<(TaskDraft) -> TaskDraft, (TaskDraft) -> TaskDraft>> = mapOf(
        EditUnit.TITLE to ({ d: TaskDraft -> d.copy(title = "Mine") } to { d: TaskDraft -> d.copy(title = "Theirs") }),
        EditUnit.CATEGORY to ({ d: TaskDraft -> d.copy(categoryId = TestCategories.FITNESS.id) } to { d: TaskDraft -> d.copy(categoryId = TestCategories.EVENTS.id) }),
        EditUnit.PRIORITY to ({ d: TaskDraft -> d.copy(priority = TaskPriority.HIGH) } to { d: TaskDraft -> d.copy(priority = TaskPriority.LOW) }),
        EditUnit.GOAL to ({ d: TaskDraft -> d.copy(goalId = GoalId("g1")) } to { d: TaskDraft -> d.copy(goalId = GoalId("g2")) }),
        EditUnit.SCHEDULE to ({ d: TaskDraft -> d.copy(dueDate = date("2026-12-10")) } to { d: TaskDraft -> d.copy(plannedTime = LocalTime(18, 0)) }),
        EditUnit.REMINDER to
            ({ d: TaskDraft -> d.copy(reminderAt = LocalDateTime.parse("2026-12-09T08:00")) } to { d: TaskDraft -> d.copy(reminderAt = LocalDateTime.parse("2026-12-09T07:00")) }),
        EditUnit.CONTENT to ({ d: TaskDraft -> d.copy(notes = "Mine") } to { d: TaskDraft -> d.copy(notes = "Theirs") }),
        EditUnit.REPEAT to
            ({ d: TaskDraft -> d.copy(repeat = RepeatSchedule(RepeatRule.WEEKLY)) } to { d: TaskDraft -> d.copy(repeat = RepeatSchedule(RepeatRule.WEEKLY), repeatEnd = RepeatEnd.AfterCount(3)) }),
    )

    private suspend fun values(task: Task): Map<EditUnit, String?> {
        val now = open(task).baseline
        return units.keys.associateWith { canonicalUnit(UnitRef(it), now) }
    }

    @Test
    fun everyUnitChangedElsewhereSurvivesASaveOfAnyOther() = runTest {
        goal("g1")
        goal("g2")
        for ((mine, myChange) in units) for ((theirs, theirChange) in units) {
            if (mine == theirs) continue
            val task = notesTask()
            val editor = open(task)
            writeElsewhere(task, change = theirChange.second)
            val before = values(task)
            assertIs<TaskUpdated>(editor.save(change = myChange.first), "$mine over $theirs")
            val expected = canonicalUnit(UnitRef(mine), taskBaseline(myChange.first(editor.draft)))
            assertEquals(before + (mine to expected), values(task), "$mine over $theirs")
        }
    }

    @Test
    fun everyUnitChangedOnBothSidesAsksAndTakesTheAnswerWhole() = runTest {
        goal("g1")
        goal("g2")
        for ((unit, changes) in units) for (keep in Keep.entries) {
            val task = notesTask()
            val editor = open(task)
            writeElsewhere(task, change = changes.second)
            val before = values(task)
            val asked = assertIs<TaskEditConflicts>(editor.save(change = changes.first), "$unit")
            assertEquals(listOf(unit), asked.units.map { it.ref.unit })
            assertEquals(before, values(task), "$unit: asking writes nothing")
            val scope = if (unit == EditUnit.REPEAT && keep == Keep.MINE) ChangeScope.THIS_AND_FOLLOWING else ChangeScope.THIS_OCCURRENCE
            val answers = asked.units.map { Resolution(it.ref, it.mine, it.stored, keep) }
            val result = editor.save(answers, scope, changes.first)
            assertTrue(result is TaskUpdated || result is TaskUnchanged, "$unit $keep: $result")
            val side = if (keep == Keep.MINE) taskBaseline(changes.first(editor.draft)) else asked.stored
            assertEquals(canonicalUnit(UnitRef(unit), side), values(task)[unit], "$unit $keep")
        }
    }

    @Test
    fun aFurtherChangeAfterTheAnswerAsksAgain() = runTest {
        val task = notesTask()
        val editor = open(task)
        writeElsewhere(task) { it.copy(title = "Theirs") }
        val asked = assertIs<TaskEditConflicts>(editor.save { it.copy(title = "Mine") }).units.single()
        writeElsewhere(task) { it.copy(title = "Newer") }
        val answers = listOf(Resolution(asked.ref, asked.mine, asked.stored, Keep.STORED))
        assertEquals("Newer", assertIs<TaskEditConflicts>(editor.save(answers) { it.copy(title = "Mine") }).units.single().stored)
        assertEquals("Newer", tasks.getTask(task.id)?.title)
    }

    @Test
    fun aSubtaskAddedElsewhereAndATickMadeElsewhereSurvive() = runTest {
        val task = listTask()
        val editor = open(task)
        writeElsewhere(task) { it.copy(checklist = listOf(it.checklist[0], item("n", "New"), it.checklist[1], it.checklist[2])) }
        other.setChecklistItemChecked(ChecklistItemId("x1"), true)

        assertIs<TaskUpdated>(editor.save { it.copy(checklist = listOf(it.checklist[0].copy(title = "Rye"), it.checklist[2])) })

        assertEquals(listOf("x1" to "Rye", "n" to "New", "x3" to "Milk"), items(task).map { it.id.value to it.title })
        assertEquals(listOf(true, false, false), items(task).map { it.isChecked })
    }

    @Test
    fun aChecklistThatNeverLoadedIsKept() = runTest {
        val task = listTask()
        val editor = open(task)
        val unknown = editor.baseline.copy(items = null)
        val result = tasks.editTask(task.id, editor.draft.copy(title = "Mine", checklist = emptyList()), ChangeScope.THIS_OCCURRENCE, today, EditContext(unknown))
        assertEquals("Mine", assertIs<TaskUpdated>(result).task.title)
        assertEquals(3, items(task).size)
    }

    @Test
    fun aRepeatWithoutAWeekAsksInsteadOfFailing() = runTest {
        val task = notesTask()
        val editor = open(task)
        writeElsewhere(task) { it.copy(weekStart = null, dueDate = null) }
        val asked = assertIs<TaskEditConflicts>(editor.save { it.copy(repeat = RepeatSchedule(RepeatRule.DAILY)) })
        assertEquals(MergeRule.RepeatNeedsWeek, asked.rule)
        assertEquals(listOf(EditUnit.SCHEDULE, EditUnit.REPEAT), asked.units.map { it.ref.unit })
        val answers = asked.units.map { Resolution(it.ref, it.mine, it.stored, Keep.MINE) }
        assertEquals(RepeatRule.DAILY, assertIs<TaskUpdated>(editor.save(answers) { it.copy(repeat = RepeatSchedule(RepeatRule.DAILY)) }).task.occurrence?.rule)

        // The other way round: the task became a series elsewhere, still running or stopped there, while this editor moves
        // it to the Backlog.
        for (stopped in listOf(false, true)) {
            val second = notesTask()
            val moving = open(second)
            writeElsewhere(second) { it.copy(repeat = RepeatSchedule(RepeatRule.WEEKLY)) }
            if (stopped) writeElsewhere(second, ChangeScope.THIS_AND_FOLLOWING) { it.copy(repeat = null) }
            val before = assertNotNull(tasks.getTask(second.id))
            assertNotNull(before.occurrence, "stopped=$stopped")
            assertEquals(!stopped, before.isRecurring)
            val toBacklog = { d: TaskDraft -> d.copy(title = "Mine", weekStart = null, dueDate = null) }

            val question = assertIs<TaskEditConflicts>(moving.save(change = toBacklog), "stopped=$stopped")
            assertEquals(MergeRule.RepeatNeedsWeek, question.rule)
            assertEquals(if (stopped) listOf(EditUnit.SCHEDULE) else listOf(EditUnit.SCHEDULE, EditUnit.REPEAT), question.units.map { it.ref.unit })

            val keepMine = question.units.map { Resolution(it.ref, it.mine, it.stored, Keep.MINE) }
            val rejected = assertIs<TaskInputRejected>(moving.save(keepMine, change = toBacklog), "stopped=$stopped")
            assertEquals(listOf<TaskInputError>(TaskInputError.RepeatNeedsWeek), rejected.errors)
            assertEquals(before, tasks.getTask(second.id), "stopped=$stopped: nothing written")

            val theirDay = keepMine.map { if (it.ref.unit == EditUnit.SCHEDULE) it.copy(keep = Keep.STORED) else it }
            val saved = assertIs<TaskUpdated>(moving.save(theirDay, change = toBacklog), "stopped=$stopped").task
            assertEquals(Triple("Mine", before.weekStart, before.dueDate), Triple(saved.title, saved.weekStart, saved.dueDate))
            assertEquals(false, saved.isRecurring, "the user's own repeat, none, stays")
        }
    }

    /**
     * F001-3: after a refusal for the week, the save with a valid week sends only the confirmed answer about the repeat.
     * It counts until a value it was given for changes, and nothing that ends in a question or a refusal writes anything.
     */
    @Test
    fun theKeptRepeatAnswerCountsUntilAValueChanges() = runTest {
        val task = notesTask()
        val editor = open(task)
        writeElsewhere(task) { it.copy(repeat = RepeatSchedule(RepeatRule.WEEKLY)) }
        harness.database.enableCapture()
        suspend fun <T : EditTaskResult> unwritten(save: suspend () -> T): T {
            val before = harness.database.liveRows() to harness.database.outbox()
            return save().also { assertEquals(before, harness.database.liveRows() to harness.database.outbox(), "nothing written") }
        }
        val toBacklog = { d: TaskDraft -> d.copy(title = "Mine", weekStart = null, dueDate = null) }
        val nextWeek = { d: TaskDraft -> d.copy(title = "Mine", weekStart = app.dayflow.planner.week("2026-12-14"), dueDate = date("2026-12-15")) }

        val asked = assertIs<TaskEditConflicts>(unwritten { editor.save(change = toBacklog) })
        val answers = asked.units.map { Resolution(it.ref, it.mine, it.stored, Keep.MINE) }
        val refused = assertIs<TaskInputRejected>(unwritten { editor.save(answers, ChangeScope.THIS_AND_FOLLOWING, toBacklog) })
        assertEquals(listOf<TaskInputError>(TaskInputError.RepeatNeedsWeek), refused.errors)
        val kept = answers.filter { it.ref.unit == EditUnit.REPEAT }

        // The stored repeat changed before the retry: asked again. A voided answer asks too, so it is never taken unseen.
        writeElsewhere(task, ChangeScope.THIS_AND_FOLLOWING) { it.copy(repeat = RepeatSchedule(RepeatRule.DAILY)) }
        for (stale in listOf(kept, kept.map { it.voided() })) {
            val again = assertIs<TaskEditConflicts>(unwritten { editor.save(stale, change = nextWeek) })
            assertEquals(listOf(EditUnit.REPEAT), again.units.map { it.ref.unit })
        }

        // The stored day changed instead: only the schedule is asked, and the repeat answer still applies beside it.
        writeElsewhere(task, ChangeScope.THIS_AND_FOLLOWING) { it.copy(repeat = RepeatSchedule(RepeatRule.WEEKLY)) }
        writeElsewhere(task) { it.copy(plannedTime = LocalTime(18, 0)) }
        val schedule = assertIs<TaskEditConflicts>(unwritten { editor.save(kept, change = nextWeek) }).units.single()
        assertEquals(EditUnit.SCHEDULE, schedule.ref.unit)
        val mine = Resolution(schedule.ref, schedule.mine, schedule.stored, Keep.MINE)
        val saved = assertIs<TaskUpdated>(editor.save(kept + mine, change = nextWeek)).task
        assertEquals(listOf("Mine", app.dayflow.planner.week("2026-12-14"), date("2026-12-15")), listOf<Any?>(saved.title, saved.weekStart, saved.dueDate))
        assertEquals(false, saved.isRecurring, "the confirmed repeat, none")
    }

    @Test
    fun aReminderFarFromTheDayAsksInsteadOfFailing() = runTest {
        val task = harness.create(harness.draft(due = "2026-12-20", week = app.dayflow.planner.week("2026-12-14")))
        val editor = open(task)
        writeElsewhere(task) { it.copy(reminderAt = LocalDateTime.parse("2026-12-08T09:00")) }
        val asked = assertIs<TaskEditConflicts>(editor.save { it.copy(repeat = RepeatSchedule(RepeatRule.WEEKLY)) })
        assertEquals(MergeRule.ReminderOutsideWindow, asked.rule)
        assertEquals(listOf(EditUnit.REMINDER), asked.units.map { it.ref.unit })

        // Dated: the other writer moved the day away from the reminder set here.
        val daily = harness.createWeekly("2026-12-09")
        val split = open(daily)
        writeElsewhere(daily) { it.copy(weekStart = app.dayflow.planner.week("2026-12-21"), dueDate = date("2026-12-23")) }
        val result = split.save(scope = ChangeScope.THIS_AND_FOLLOWING) { it.copy(reminderAt = LocalDateTime.parse("2026-12-09T08:00")) }
        assertEquals(MergeRule.ReminderOutsideWindow, assertIs<TaskEditConflicts>(result).rule)
        assertEquals(listOf(EditUnit.SCHEDULE, EditUnit.REMINDER), result.units.map { it.ref.unit })
    }

    @Test
    fun anEndBeforeTheFirstDayAsksOnlyWhenTheMergeCausedIt() = runTest {
        val task = notesTask()
        val editor = open(task)
        writeElsewhere(task) { it.copy(weekStart = app.dayflow.planner.week("2026-12-14"), dueDate = date("2026-12-16")) }
        val repeat = { d: TaskDraft -> d.copy(repeat = RepeatSchedule(RepeatRule.DAILY), repeatEnd = RepeatEnd.OnDate(date("2026-12-12"))) }
        assertIs<MergeRule.EndBeforeFirst>(assertIs<TaskEditConflicts>(editor.save(change = repeat)).rule)
    }

    @Test
    fun keepingOnesOwnRepeatOverANewSeriesNeverThrows() = runTest {
        val task = notesTask()
        val editor = open(task)
        writeElsewhere(task) { it.copy(repeat = RepeatSchedule(RepeatRule.WEEKLY)) }
        val mine = { d: TaskDraft -> d.copy(repeat = RepeatSchedule(RepeatRule.DAILY)) }
        val asked = assertIs<TaskEditConflicts>(editor.save(change = mine))
        assertTrue(asked.storedRepeats)
        val answers = asked.units.map { Resolution(it.ref, it.mine, it.stored, Keep.MINE) }
        assertEquals(RepeatRule.DAILY, assertIs<TaskUpdated>(editor.save(answers, change = mine)).task.occurrence?.rule)
    }

    @Test
    fun aGoalDeletedElsewhereIsNoConflict() = runTest {
        goal("g1")
        val task = harness.create(harness.draft(due = "2026-12-09").copy(goalId = GoalId("g1")))
        val editor = open(task)
        goals.deleteGoal(GoalId("g1"))
        val saved = assertIs<TaskUpdated>(editor.save { it.copy(title = "Mine") }).task
        assertEquals("Mine" to null, saved.title to saved.goalId)
    }

    @Test
    fun aDeletedTaskIsNotFound() = runTest {
        val task = notesTask()
        val editor = open(task)
        other.deleteTask(task.id)
        assertIs<TaskNotFound>(editor.save { it.copy(title = "Mine") })
    }

    /** AC-SY33: one transaction holding exactly the changed units, each whole; a save of nothing records nothing. */
    @Test
    fun aSaveRecordsExactlyTheChangedUnits() = runTest {
        val task = listTask()
        val editor = open(task)
        writeElsewhere(task) { it.copy(categoryId = TestCategories.FITNESS.id) }
        harness.database.enableCapture()
        suspend fun last() = harness.database.outbox().lastOrNull()?.seq ?: 0
        val start = last()
        assertIs<TaskUnchanged>(editor.save { it })
        assertEquals(start, last(), "nothing changed here")

        assertIs<TaskUpdated>(
            editor.save { it.copy(title = "Mine", dueDate = date("2026-12-10"), plannedTime = LocalTime(9, 0), checklist = listOf(it.checklist[0], it.checklist[2])) },
        )
        val entries = harness.database.outbox(start)
        assertEquals(1, entries.map { it.tx }.distinct().size)
        assertEquals(setOf("title", "due_date", "planned_time"), entries.filter { it.entity == "task" }.map { it.column }.toSet() - setOf("title_key", "week_start"))
        assertEquals(listOf("delete" to "x2"), entries.filter { it.entity == "task_checklist_item" }.map { it.kind to it.id })
    }

    /** AC-SY33: changing one column of the planned day and time records all three. */
    @Test
    fun aChangeOfOnlyThePlannedTimeRecordsTheWholeSchedule() = runTest {
        val editor = open(notesTask())
        harness.database.enableCapture()
        val start = harness.database.outbox().lastOrNull()?.seq ?: 0

        assertIs<TaskUpdated>(editor.save { it.copy(plannedTime = LocalTime(9, 0)) })

        val entries = harness.database.outbox(start)
        assertEquals(1, entries.map { it.tx }.distinct().size)
        assertEquals(setOf("task" to editor.id.value), entries.map { it.entity to it.id }.toSet())
        assertEquals(listOf("due_date", "planned_time", "week_start"), entries.map { it.column.orEmpty() }.sorted())
    }

    /** C-10: the app's own delete takes the draft with it; another writer's leaves it to be offered. */
    @Test
    fun deletingATaskClearsItsOwnDraftOnly() = runTest {
        val task = listTask()
        val drafts = RoomEditorDraftStore(harness.database)
        val editor = open(task)
        val draft = editorDraft(task, editor.baseline)
        drafts.save(draft)
        assertEquals(draft, drafts.load())
        assertIs<TaskDeleted>(tasks.deleteTask(notesTask().id))
        assertNotNull(drafts.load(), "another task's delete keeps it")
        assertIs<TaskDeleted>(tasks.deleteTask(task.id))
        assertNull(drafts.load())
        listOf("editor_draft", "editor_draft_items", "editor_draft_removed_items", "editor_draft_baseline").forEach {
            assertEquals("0", harness.database.rawRows("SELECT COUNT(*) FROM $it").single().single(), it)
        }
    }

    @Test
    fun theBaselineIsStoredAndClearedWithTheDraft() = runTest {
        val task = harness.create(
            harness.draft(notes = "Say \"hi\"", due = "2026-12-09", repeat = RepeatRule.DAILY)
                .copy(reminderAt = LocalDateTime.parse("2026-12-08T09:00"), plannedTime = LocalTime(9, 5), repeatEnd = RepeatEnd.AfterCount(4)),
        )
        val drafts = RoomEditorDraftStore(harness.database)
        val draft = editorDraft(task, open(task).baseline)
        drafts.save(draft)
        assertEquals(draft.baseline, assertNotNull(drafts.load()).baseline)
        val unknown = draft.copy(baseline = draft.baseline?.copy(items = null))
        drafts.save(unknown)
        assertNull(assertNotNull(drafts.load()?.baseline).items, "not loaded stays unknown")

        // One that cannot be read, or belongs to another task, is none: the draft itself still loads.
        harness.database.rawExecute("UPDATE editor_draft_baseline SET field_values = '{'")
        assertEquals(draft.copy(baseline = null), drafts.load())
        drafts.save(draft)
        harness.database.rawExecute("UPDATE editor_draft_baseline SET target_task_id = 'x'")
        assertEquals(draft.copy(baseline = null), drafts.load())
        drafts.save(draft.copy(baseline = null))
        assertEquals("0", harness.database.rawRows("SELECT COUNT(*) FROM editor_draft_baseline").single().single())
        drafts.save(draft)
        drafts.clear()
        assertEquals("0", harness.database.rawRows("SELECT COUNT(*) FROM editor_draft_baseline").single().single())
    }

    /** F001: optional keys of the baseline JSON. A row written before them reads as none, and a category delete keeps them. */
    @Test
    fun theMovedRowsAndTheRepeatAnswerAreStoredWithTheBaseline() = runTest {
        val task = listTask()
        val drafts = RoomEditorDraftStore(harness.database)
        suspend fun json() = harness.database.rawRows("SELECT field_values FROM editor_draft_baseline").single().single()!!
        val plain = editorDraft(task, open(task).baseline)
        drafts.save(plain)
        val older = json()
        assertTrue("moved_items" !in older && "repeat_answer" !in older, older)
        assertEquals(plain, drafts.load())

        for ((mine, stored) in listOf(null to "weekly|[]|Never", "daily|[]|Never" to null, "" to "")) for (keep in Keep.entries) {
            val draft = plain.copy(
                movedItems = listOf(ChecklistItemId("x3"), ChecklistItemId("x1")),
                repeatAnswer = Resolution(UnitRef(EditUnit.REPEAT), mine, stored, keep),
            )
            drafts.save(draft)
            assertEquals(draft, drafts.load())
        }
        val categories = CategoryRepository(harness.database, harness.clock)
        val before = assertNotNull(drafts.load())
        categories.deleteCategory(task.categoryId, assertNotNull(categories.categoryUsage(task.categoryId)), TestCategories.EVENTS.id)
        val after = assertNotNull(drafts.load())
        assertEquals(before.movedItems to before.repeatAnswer, after.movedItems to after.repeatAnswer)

        // The conflict the editor was opened for is in the same row, next to the baseline, and outlives an unreadable one.
        val opened = after.copy(conflict = DraftConflict("entry-1", "Set the time."))
        drafts.save(opened)
        assertEquals(opened, drafts.load())
        harness.database.rawExecute("UPDATE editor_draft_baseline SET field_values = replace(field_values, '\"title\"', '\"other\"')")
        assertEquals(opened.copy(baseline = null, movedItems = emptyList(), repeatAnswer = null), drafts.load())
        drafts.save(after)
        // They refer to the baseline: without one, or with one that cannot be read, there is neither.
        harness.database.rawExecute("UPDATE editor_draft_baseline SET field_values = replace(field_values, '\"moved_items\":[', '\"moved_items\":[{},')")
        assertEquals(after.copy(baseline = null, movedItems = emptyList(), repeatAnswer = null), drafts.load())
    }

    @Test
    fun theAppsOwnCategoryDeleteMovesTheBaselineToo() = runTest {
        val task = notesTask()
        val drafts = RoomEditorDraftStore(harness.database)
        drafts.save(editorDraft(task, open(task).baseline))
        val categories = CategoryRepository(harness.database, harness.clock)
        val usage = assertNotNull(categories.categoryUsage(task.categoryId))
        categories.deleteCategory(task.categoryId, usage, TestCategories.EVENTS.id)
        assertEquals(TestCategories.EVENTS.id, drafts.load()?.baseline?.fields?.categoryId)
    }

    private fun editorDraft(task: Task, baseline: TaskBaseline) = EditorDraft(
        targetTaskId = task.id, newTaskId = null, editorReturn = EditorReturn.WEEK, detailReturn = null, listId = null,
        tab = EditorDraftTab.WEEK, viewedWeek = assertNotNull(task.weekStart), title = "Typed", category = task.categoryId, notes = "",
        contentMode = task.contentMode, weekStart = task.weekStart, dueDate = null, repeatRule = null, weekdays = emptySet(),
        reminderAt = null, moreExpanded = false, initialCategory = task.categoryId, initialWeekStart = task.weekStart,
        updatedAt = harness.clock.now(), items = emptyList(), baseline = baseline,
    )

    // Goals, categories, lists and list items

    @Test
    fun aGoalSavesOnlyItsChangedUnits() = runTest {
        val opened = assertIs<GoalSaved>(goals.createGoal(GoalDraft("Run", GoalKind.NUMERIC, "50", "km", "5"), GoalId("g"))).goal
        fun form(goal: Goal) = GoalDraft(goal.name, goal.kind, goal.target.format(), goal.unit.orEmpty(), goal.current.format())
        val changes: Map<EditUnit, Pair<(GoalDraft) -> GoalDraft, (GoalDraft) -> GoalDraft>> = mapOf(
            EditUnit.NAME to ({ d: GoalDraft -> d.copy(name = "Mine") } to { d: GoalDraft -> d.copy(name = "Theirs") }),
            EditUnit.MEASURE to ({ d: GoalDraft -> d.copy(targetText = "60") } to { d: GoalDraft -> d.copy(unit = "miles") }),
            EditUnit.CURRENT to ({ d: GoalDraft -> d.copy(currentText = "6") } to { d: GoalDraft -> d.copy(currentText = "7") }),
        )
        for ((mine, my) in changes) for ((theirs, their) in changes) {
            goals.editGoal(opened.id, form(opened))
            assertIs<GoalSaved>(goals.editGoal(opened.id, their.second(form(opened))))
            val result = goals.editGoal(opened.id, my.first(form(opened)), EditContext(opened))
            if (mine != theirs) {
                val saved = assertIs<GoalSaved>(result, "$mine over $theirs").goal
                assertEquals(my.first(their.second(form(opened))), form(saved), "$mine over $theirs")
            } else {
                val asked = assertIs<GoalEditConflicts>(result, "$mine")
                assertEquals(listOf(mine), asked.units.map { it.ref.unit })
                val keep = asked.units.map { Resolution(it.ref, it.mine, it.stored, Keep.MINE) }
                val saved = assertIs<GoalSaved>(goals.editGoal(opened.id, my.first(form(opened)), EditContext(opened, keep))).goal
                assertEquals(my.first(form(opened)), form(saved), "$mine: whole, never combined")
            }
        }
    }

    @Test
    fun aCategorySavesOnlyItsChangedUnits() = runTest {
        val categories = CategoryRepository(harness.database, harness.clock)
        val opened = TestCategories.EVENTS.let { c -> awaitMatching(categories.observeCategories()) { it.isNotEmpty() }.first { it.id == c.id } }
        val icon = CategoryIcon.entries.first { it != opened.icon }
        val color = CategoryColor.entries.map { it.paint }.first { it != opened.paint }
        categories.updateCategory(opened.id, "Theirs", null, null)
        val saved = assertIs<CategoryWriteResult.Saved>(categories.updateCategory(opened.id, opened.name, icon, null, EditContext(opened))).category
        assertEquals(listOf<Any>("Theirs", icon, opened.colorKey), listOf<Any>(saved.name, saved.icon, saved.colorKey))
        categories.updateCategory(opened.id, "Theirs", null, color)
        val asked = assertIs<CategoryWriteResult.Conflicts>(
            categories.updateCategory(opened.id, "Mine", CategoryIcon.entries.last { it != icon && it != opened.icon }, CategoryColor.entries.map { it.paint }.last { it != color && it != opened.paint }, EditContext(opened)),
        )
        assertEquals(listOf(EditUnit.NAME, EditUnit.ICON, EditUnit.COLOR), asked.units.map { it.ref.unit })
    }

    @Test
    fun aListAndItsItemAskWhenBothSidesChangedTheText() = runTest {
        val lists = ListRepository(harness.database, harness.clock)
        val list = assertIs<ListCreated>(lists.createList("Groceries", ListKind.LIST)).list
        val entry = assertIs<ItemAdded>(lists.addItem(list.id, "Milk")).item
        lists.renameList(list.id, "Theirs")
        assertIs<ListUnchanged>(lists.renameList(list.id, "Groceries", EditContext("Groceries")), "an untouched name keeps the other's")
        val asked = assertIs<ListEditConflicts>(lists.renameList(list.id, "Mine", EditContext("Groceries"))).units.single()
        val mine = EditContext("Groceries", listOf(Resolution(asked.ref, asked.mine, asked.stored, Keep.MINE)))
        assertEquals("Mine", assertIs<ListUpdated>(lists.renameList(list.id, "Mine", mine)).list.name)

        lists.editItem(entry.id, "Oat milk")
        val item = assertIs<ListEditConflicts>(lists.editItem(entry.id, "Soy milk", EditContext("Milk"))).units.single()
        assertEquals(EditUnit.TITLE, item.ref.unit)
        val stored = EditContext("Milk", listOf(Resolution(item.ref, item.mine, item.stored, Keep.STORED)))
        lists.editItem(entry.id, "Soy milk", stored)
        val answer = EditContext("Milk", listOf(Resolution(item.ref, item.mine, item.stored, Keep.MINE)))
        assertEquals("Soy milk", assertIs<ItemUpdated>(lists.editItem(entry.id, "Soy milk", answer)).item.title)
    }
}
