package app.dayflow.task

import app.dayflow.goals.GoalId
import app.dayflow.testing.testChecklistItem
import app.dayflow.testing.testTask
import app.dayflow.planner.week
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime

/** The merge itself (P-95): each unit whole, answers only for the values they were given for, subtasks one by one. */
class EditorMergeTest {
    private val task = testTask("t", title = "Shop", weekStart = week("2026-12-07"), notes = "Old", dueDate = LocalDate(2026, 12, 9))
    private val base = taskBaseline(task, emptyList())

    private fun draftOf(task: Task, items: List<ChecklistItem> = emptyList()) = TaskDraft(
        task.title, task.categoryId, task.notes, task.weekStart, task.dueDate, reminderAt = task.reminderAt,
        contentMode = task.contentMode, checklist = items.map { ChecklistDraftItem(it.id, it.title) },
        priority = task.priority, plannedTime = task.plannedTime, goalId = task.goalId,
    )

    private fun merge(draft: TaskDraft, stored: Task, vararg answers: Resolution) =
        mergeTaskEdit(EditContext(base, answers.toList()), draft, stored, emptyList())

    private fun <T> MergeOutcome<T>.value(): T = assertIs<MergeOutcome.Merged<T>>(this).value
    private fun MergeOutcome<*>.units() = assertIs<MergeOutcome.Conflicts>(this).units

    // Subtasks: x1 Bread, x2 Eggs, x3 Milk

    private val list = task.copy(notes = null, contentMode = TaskContentMode.CHECKLIST)
    private fun items(vararg rows: Pair<String, String>) = rows.mapIndexed { index, (id, title) -> testChecklistItem(id, title, index) }
    private val three = items("x1" to "Bread", "x2" to "Eggs", "x3" to "Milk")

    private fun mergeLists(mine: List<ChecklistItem>, stored: List<ChecklistItem>, answers: List<Resolution> = emptyList(), known: List<ChecklistItem>? = three) =
        mergeTaskEdit(EditContext(taskBaseline(list, known), answers), draftOf(list, mine), list, stored)

    private fun MergeOutcome<TaskDraft>.rows() = value().checklist.map { it.id.value to it.title }

    @Test
    fun anUntouchedSaveIsTheDraftItself() {
        val draft = draftOf(task).copy(title = "  Shop ")
        assertEquals(draft, merge(draft, task).value())
    }

    @Test
    fun anAnswerCountsOnlyForTheValuesItWasGivenFor() {
        val mine = draftOf(task).copy(title = "Mine")
        val asked = merge(mine, task.copy(title = "Theirs")).units().single()
        assertEquals(UnitConflict(UnitRef(EditUnit.TITLE), "Mine", "Theirs"), asked)
        fun answer(keep: Keep) = Resolution(asked.ref, asked.mine, asked.stored, keep)

        assertEquals("Mine", merge(mine, task.copy(title = "Theirs"), answer(Keep.MINE)).value().title)
        assertEquals("Theirs", merge(mine, task.copy(title = "Theirs"), answer(Keep.STORED)).value().title)
        // Either side moved on: asked again, also when the stored value went back to what the editor opened with.
        assertEquals("Newer", merge(mine, task.copy(title = "Newer"), answer(Keep.STORED)).units().single().stored)
        assertEquals("Mine 2", merge(mine.copy(title = "Mine 2"), task.copy(title = "Theirs"), answer(Keep.MINE)).units().single().mine)
        assertEquals(1, merge(mine, task, answer(Keep.STORED)).units().size)
    }

    @Test
    fun thePlannedDayAndTimeNeverCombine() {
        val timed = task.copy(plannedTime = LocalTime(9, 0))
        val baseline = EditContext(taskBaseline(timed, emptyList()))
        val mine = draftOf(timed).copy(dueDate = LocalDate(2026, 12, 10))
        val stored = timed.copy(plannedTime = LocalTime(18, 0))
        assertEquals(listOf(EditUnit.SCHEDULE), mergeTaskEdit(baseline, mine, stored, emptyList()).units().map { it.ref.unit })
        // Taken from the other side, the unit comes whole.
        val moved = timed.copy(weekStart = week("2026-12-14"), dueDate = LocalDate(2026, 12, 15), plannedTime = null)
        val merged = mergeTaskEdit(baseline, draftOf(timed), moved, emptyList()).value()
        assertEquals(listOf<Any?>(week("2026-12-14"), LocalDate(2026, 12, 15), null), listOf(merged.weekStart, merged.dueDate, merged.plannedTime))
    }

    @Test
    fun onlySubtasksTheUserRemovedGoAndOnesAddedElsewhereKeepTheirPlace() {
        val mine = items("x1" to "Bread", "x3" to "Milk", "m" to "Mine")
        val stored = items("x1" to "Bread", "n" to "New", "x2" to "Eggs", "x3" to "Oat milk")
        assertEquals(listOf("x1" to "Bread", "n" to "New", "x3" to "Oat milk", "m" to "Mine"), mergeLists(mine, stored).rows())
    }

    @Test
    fun aMoveOnOneSideWinsAndTheOtherSidesSubtaskFollowsItsNeighbor() {
        val moved = items("x3" to "Milk", "x1" to "Bread", "x2" to "Eggs")
        val added = items("x1" to "Bread", "x2" to "Eggs", "n" to "New", "x3" to "Milk")
        assertEquals(listOf("x3", "x1", "x2", "n"), mergeLists(moved, added).rows().map { it.first })
        assertEquals(listOf("x3", "x1", "x2", "n"), mergeLists(added, moved).rows().map { it.first })
        assertEquals(listOf("n", "x1", "x2", "x3"), mergeLists(three, items("n" to "New", "x1" to "Bread", "x2" to "Eggs", "x3" to "Milk")).rows().map { it.first })
    }

    /** F001-1: which row was moved goes with the editor's order, through a question and its answer, and only with it. */
    @Test
    fun theMovedRowsStayWithTheEditorsOwnOrder() {
        val x3 = ChecklistItemId("x3")
        val mine = draftOf(list, items("x3" to "Milk", "x1" to "Bread", "x2" to "Eggs")).copy(movedItems = listOf(x3))
        fun save(stored: List<ChecklistItem>, vararg answers: Resolution, known: List<ChecklistItem>? = three) =
            mergeTaskEdit(EditContext(taskBaseline(list, known), answers.toList()), mine, list, stored)

        assertEquals(mine, save(three).value())
        val renamed = save(items("x1" to "Rye", "x2" to "Eggs", "x3" to "Milk")).value()
        assertEquals(listOf("x3" to "Milk", "x1" to "Rye", "x2" to "Eggs"), renamed.checklist.map { it.id.value to it.title })
        assertEquals(listOf(x3), renamed.movedItems)

        val reordered = items("x2" to "Eggs", "x1" to "Bread", "x3" to "Milk")
        val asked = save(reordered).units().single()
        val kept = save(reordered, Resolution(asked.ref, asked.mine, asked.stored, Keep.MINE)).value()
        assertEquals(listOf("x3", "x1", "x2") to listOf(x3), kept.checklist.map { it.id.value } to kept.movedItems)
        val theirs = save(reordered, Resolution(asked.ref, asked.mine, asked.stored, Keep.STORED)).value()
        assertEquals(listOf("x2", "x1", "x3") to emptyList<ChecklistItemId>(), theirs.checklist.map { it.id.value } to theirs.movedItems)
        assertEquals(emptyList(), save(three, known = null).value().movedItems, "the stored content stayed")
    }

    /** A subtask added elsewhere follows a neighbor the user left alone, so the moved row is the only one written. */
    @Test
    fun aSubtaskAddedElsewhereDoesNotFollowAMovedRow() {
        val added = items("x1" to "Bread", "x2" to "Eggs", "n" to "New", "x3" to "Milk")
        val mine = draftOf(list, items("x2" to "Eggs", "x1" to "Bread", "x3" to "Milk")).copy(movedItems = listOf(ChecklistItemId("x2")))
        val merged = mergeTaskEdit(EditContext(taskBaseline(list, three)), mine, list, added).value()
        assertEquals(listOf("x2", "x1", "n", "x3"), merged.checklist.map { it.id.value })
        val keys = added.zip(SortKeys.initial(4)) { item, key -> item.id.value to key }.toMap()
        assertEquals(setOf("x2"), SortKeys.assign(merged.checklist.map { Keyed(it.id.value, keys[it.id.value]) }, setOf("x2")).keys)
    }

    @Test
    fun aVoidedAnswerAsksAgainInsteadOfTakingTheStoredValue() {
        val stored = task.copy(title = "Theirs")
        val answer = Resolution(UnitRef(EditUnit.TITLE), "Shop", "Theirs", Keep.MINE)
        assertEquals("Theirs", merge(draftOf(task), stored).value().title, "without an answer the untouched title follows storage")
        assertEquals("Shop", merge(draftOf(task), stored, answer).value().title)
        assertEquals(listOf(answer.ref), merge(draftOf(task), stored, answer.voided()).units().map { it.ref })
        assertEquals("Shop", merge(draftOf(task), task, answer.voided()).value().title, "equal values never ask")
    }

    @Test
    fun theSameSubtaskRenamedRemovedOrMovedOnBothSidesAsks() {
        val renamed = items("x1" to "Rye", "x2" to "Eggs", "x3" to "Milk")
        val renamedElse = items("x1" to "Rolls", "x2" to "Eggs", "x3" to "Milk")
        val removed = items("x2" to "Eggs", "x3" to "Milk")
        assertEquals(UnitConflict(UnitRef(EditUnit.SUBTASK, "x1"), "Rye", "Rolls"), mergeLists(renamed, renamedElse).units().single())
        assertEquals(UnitConflict(UnitRef(EditUnit.SUBTASK, "x1"), "Rye", null), mergeLists(renamed, removed).units().single())
        assertEquals(UnitConflict(UnitRef(EditUnit.SUBTASK, "x1"), null, "Rolls"), mergeLists(removed, renamedElse).units().single())
        assertEquals(listOf("x2", "x3"), mergeLists(removed, removed).rows().map { it.first })
        val first = items("x3" to "Milk", "x1" to "Bread", "x2" to "Eggs")
        val second = items("x2" to "Eggs", "x1" to "Bread", "x3" to "Milk")
        val order = mergeLists(first, second).units().single()
        assertEquals(EditUnit.SUBTASK_ORDER, order.ref.unit)
        val answer = Resolution(order.ref, order.mine, order.stored, Keep.MINE)
        assertEquals(listOf("x3", "x1", "x2"), mergeLists(first, second, listOf(answer)).rows().map { it.first })
        // Keeping the removal answers a rename elsewhere; keeping the other's brings the subtask back.
        val gone = mergeLists(removed, renamedElse).units().single()
        assertEquals(listOf("x2", "x3"), mergeLists(removed, renamedElse, listOf(Resolution(gone.ref, null, "Rolls", Keep.MINE))).rows().map { it.first })
        assertEquals(listOf("x1", "x2", "x3"), mergeLists(removed, renamedElse, listOf(Resolution(gone.ref, null, "Rolls", Keep.STORED))).rows().map { it.first })
    }

    @Test
    fun anUnknownChecklistIsNeverTreatedAsEmpty() {
        assertNull(taskBaseline(list, null).items)
        assertEquals(emptyList(), taskBaseline(task, null).items, "a notes task is known to have none")
        assertEquals(three.map { it.id.value }, mergeLists(emptyList(), three, known = null).rows().map { it.first })
    }

    @Test
    fun notesAndSubtasksAreOneUnitWhenTheModeDiffers() {
        val asList = task.copy(notes = null, contentMode = TaskContentMode.CHECKLIST)
        val taken = mergeTaskEdit(EditContext(base), draftOf(task).copy(title = "Mine"), asList, three).value()
        assertEquals(TaskContentMode.CHECKLIST, taken.contentMode)
        assertEquals(three.map { it.id }, taken.checklist.map { it.id })
        val both = mergeTaskEdit(EditContext(base), draftOf(task).copy(notes = "Mine"), asList, three)
        assertEquals(listOf(EditUnit.CONTENT), both.units().map { it.ref.unit })
    }

    @Test
    fun aCategoryThatNoLongerExistsLeavesTheChoiceToTheUser() {
        val baseline = base.copy(fields = base.fields.copy(categoryId = null))
        val mine = draftOf(task).copy(categoryId = CategoryId("fitness"))
        assertEquals(CategoryId("fitness"), mergeTaskEdit(EditContext(baseline), mine, task.copy(categoryId = CategoryId("random")), emptyList()).value().categoryId)
    }

    @Test
    fun aBrokenRuleAsksAboutTheUnitsThatDiffer() {
        val stored = task.copy(weekStart = null, dueDate = null)
        val mine = draftOf(task).copy(repeat = RepeatSchedule(RepeatRule.DAILY))
        val merged = merge(mine, stored).value()
        val conflict = ruleConflicts(MergeRule.RepeatNeedsWeek, mine, merged, stored, emptyList())
        assertEquals(listOf(EditUnit.SCHEDULE, EditUnit.REPEAT), conflict?.units?.map { it.ref.unit })
        val far = LocalDateTime(2026, 12, 1, 9, 0)
        val reminder = ruleConflicts(MergeRule.ReminderOutsideWindow, mine.copy(reminderAt = far), mine.copy(reminderAt = far), task, emptyList())
        assertEquals(listOf(EditUnit.REMINDER), reminder?.units?.map { it.ref.unit })
        // The user's own values break the end date: validation says so instead.
        assertNull(ruleConflicts(MergeRule.EndBeforeFirst(LocalDate(2026, 12, 9)), mine, mine, stored, emptyList()))
    }

    @Test
    fun aQuestionKeepsAnswersForTheSameValuesOnly() {
        val title = UnitConflict(UnitRef(EditUnit.TITLE), "Mine", "Theirs")
        val goal = UnitConflict(UnitRef(EditUnit.GOAL), null, GoalId("g").value)
        val first = nextConflict(null, listOf(title, goal))
        assertFalse(first.isComplete)
        assertNull(first.keepOf(title.ref), "nothing is preselected")
        val answered = first.answer(title.ref, Keep.MINE).answer(goal.ref, Keep.STORED)
        assertTrue(answered.isComplete)
        assertEquals(emptyList(), answered.resolutions, "answers count only once confirmed")
        assertEquals(2, answered.copy(isConfirmed = true).resolutions.size)

        val changed = nextConflict(answered, listOf(title.copy(stored = "Newer"), goal))
        assertEquals(setOf(title.ref), changed.changedAgain)
        assertNull(changed.keepOf(title.ref))
        assertEquals(Keep.STORED, changed.keepOf(goal.ref))
        // The user's own later edit clears the answer without blaming the other device.
        val edited = nextConflict(answered, listOf(title.copy(mine = "Mine 2"), goal))
        assertNull(edited.keepOf(title.ref))
        assertEquals(emptySet(), edited.changedAgain)
        assertNull(nextConflict(answered, listOf(title), MergeRule.RepeatNeedsWeek).keepOf(title.ref), "those answers led to the rule")
    }

    @Test
    fun anAnswerToAUnitNoLongerAskedStaysOnlyAfterAConfirmedQuestion() {
        val title = UnitConflict(UnitRef(EditUnit.TITLE), "Mine", "Theirs")
        val notes = UnitConflict(UnitRef(EditUnit.CONTENT), "notes|Mine", "notes|Theirs")
        val answered = nextConflict(null, listOf(title)).answer(title.ref, Keep.MINE)

        // Confirmed, then the notes are asked too: the save needs both answers.
        val chained = nextConflict(answered.copy(isConfirmed = true), listOf(notes)).answer(notes.ref, Keep.STORED)
        assertEquals(setOf(title.ref, notes.ref), chained.copy(isConfirmed = true).resolutions.map { it.ref }.toSet())

        // Closed, then a plain save: the title comes back answered if it is asked again, else that save settled it.
        val closed = answered.copy(isOpen = false)
        assertEquals(Keep.MINE, nextConflict(closed, listOf(title, notes)).keepOf(title.ref))
        assertEquals(emptyMap(), nextConflict(closed, listOf(notes)).answers)
    }
}
