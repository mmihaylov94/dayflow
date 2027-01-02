package app.dayflow.data

import app.dayflow.goals.GoalDraft
import app.dayflow.goals.GoalEditConflicts
import app.dayflow.goals.GoalId
import app.dayflow.goals.GoalInputError
import app.dayflow.goals.GoalInputField
import app.dayflow.goals.GoalKind
import app.dayflow.goals.GoalLinkChanged
import app.dayflow.goals.GoalLinkChanges
import app.dayflow.goals.GoalLinkGoalMissing
import app.dayflow.goals.GoalLinkTaskMissing
import app.dayflow.goals.GoalLinkUnchanged
import app.dayflow.goals.GoalNotFound
import app.dayflow.goals.GoalRejected
import app.dayflow.goals.GoalSaved
import app.dayflow.goals.GoalStatus
import app.dayflow.goals.GoalSummary
import app.dayflow.goals.GoalUnchanged
import app.dayflow.task.ChangeScope
import app.dayflow.task.EditContext
import app.dayflow.task.EditUnit
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.Task
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.TaskUnchanged
import app.dayflow.task.TaskUpdated
import app.dayflow.testing.TestCategories
import app.dayflow.testing.today
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

/**
 * Goals on the real database (V2 section 4): linked-task counting (distinct completed linked tasks, also while Show
 * completed hides them), links through reopen, unlink, relink, task delete and restart, a completed parent with open subtasks, recurring occurrences linked
 * one by one, manual numeric goals, goal deletion, validation, the editor's goal choice saved with the task and the
 * editor draft's goal across a restart.
 */
@RunWith(RobolectricTestRunner::class)
class GoalRepositoryTest {

    private val harness = RepositoryHarness()
    private val tasks get() = harness.repository
    private var goals = GoalRepository(harness.database, harness.clock)

    @AfterTest
    fun tearDown() {
        harness.close()
    }

    private val tasksGoal = GoalId("goal-tasks")
    private val distanceGoal = GoalId("goal-distance")

    private fun reopen() {
        harness.reopen()
        goals = GoalRepository(harness.database, harness.clock)
    }

    private suspend fun createTasksGoal(target: String = "3", id: GoalId = tasksGoal) =
        assertIs<GoalSaved>(goals.createGoal(GoalDraft("Finish work tasks", GoalKind.LINKED_TASKS, target), id)).goal

    private suspend fun createDistanceGoal() = assertIs<GoalSaved>(
        goals.createGoal(GoalDraft("Run 50 km", GoalKind.NUMERIC, "50", unit = "km", currentText = "12.5"), distanceGoal),
    ).goal

    private suspend fun task(title: String): Task = harness.create(harness.draft(title = title))

    private suspend fun summary(id: GoalId = tasksGoal): GoalSummary = goals.observeGoals().first().single { it.goal.id == id }

    private suspend fun totals(id: GoalId = tasksGoal): String =
        summary(id).let { "${it.progress.current} / ${it.progress.target} (${it.linkedCount} linked)" }

    private suspend fun link(task: Task, goal: GoalId = tasksGoal) = assertIs<GoalLinkChanged>(goals.linkTask(goal, task.id))

    private fun Task.toDraft(goal: GoalId? = goalId) = TaskDraft(
        title = title,
        categoryId = categoryId,
        notes = notes,
        weekStart = weekStart,
        dueDate = dueDate,
        repeat = occurrence?.schedule,
        reminderAt = reminderAt,
        contentMode = contentMode,
        priority = priority,
        plannedTime = plannedTime,
        repeatEnd = occurrence?.end ?: app.dayflow.task.RepeatEnd.Never,
        goalId = goal,
    )

    @Test
    fun targetThreeWithTwoCompletedLinkedTasksReadsTwoOfThree() = runTest {
        createTasksGoal()
        val brief = task("Brief")
        val standup = task("Standup")
        val review = task("Review")
        listOf(brief, standup, review).forEach { link(it) }

        tasks.completeTask(brief.id)
        tasks.completeTask(standup.id)

        val summary = summary()
        assertEquals("2 / 3 (3 linked)", totals())
        assertEquals(2f / 3f, summary.progress.fraction)
        assertFalse(summary.progress.isReached)
        val detail = assertNotNull(goals.observeGoal(tasksGoal).first())
        assertEquals(listOf("Review", "Brief", "Standup").sorted(), detail.linkedTasks.map { it.title }.sorted())
        assertFalse(detail.linkedTasks.first().isCompleted, "unfinished linked tasks come first")
    }

    @Test
    fun reopenUnlinkRelinkAndDeleteChangeTheTotalsAndSurviveRestarts() = runTest {
        createTasksGoal()
        val a = task("A")
        val b = task("B")
        val c = task("C")
        listOf(a, b, c).forEach { link(it) }
        listOf(a, b, c).forEach { tasks.completeTask(it.id) }
        assertEquals("3 / 3 (3 linked)", totals())
        assertTrue(summary().progress.isReached)

        tasks.reopenTask(a.id)
        assertEquals("2 / 3 (3 linked)", totals(), "a reopened task stops counting")
        reopen()
        assertEquals("2 / 3 (3 linked)", totals(), "after reopening the database")

        assertIs<GoalLinkChanged>(goals.unlinkTask(b.id))
        assertEquals("1 / 3 (2 linked)", totals(), "an unlinked task stops counting")
        assertTrue(assertNotNull(tasks.getTask(b.id)).isCompleted, "unlinking leaves the task completed")
        reopen()
        assertEquals("1 / 3 (2 linked)", totals())

        link(b)
        assertEquals("2 / 3 (3 linked)", totals(), "a relinked completed task counts again")
        assertIs<GoalLinkUnchanged>(goals.linkTask(tasksGoal, b.id), "linking twice counts once")
        assertEquals("2 / 3 (3 linked)", totals())
        reopen()
        assertEquals("2 / 3 (3 linked)", totals())

        tasks.deleteTask(c.id)
        assertEquals("1 / 3 (2 linked)", totals(), "a deleted task stops counting")
        reopen()
        assertEquals("1 / 3 (2 linked)", totals())
        assertIs<GoalLinkTaskMissing>(goals.linkTask(tasksGoal, c.id))
    }

    @Test
    fun aCompletedParentWithOpenSubtasksCounts() = runTest {
        createTasksGoal()
        val packing = harness.create(harness.draft(title = "Packing").withChecklist("Passport", "Charger"))
        link(packing)

        assertIs<TaskUpdated>(tasks.completeTask(packing.id, OpenSubtaskChoice.KEEP_OPEN))

        assertEquals("1 / 3 (1 linked)", totals())
        assertEquals(TaskContentMode.CHECKLIST, assertNotNull(tasks.getTask(packing.id)).contentMode)
    }

    @Test
    fun aRecurringOccurrenceCountsAloneAndGenerationNeverLinksAnother() = runTest {
        createTasksGoal()
        val first = harness.createDaily(due = "2026-12-07", today = "2026-12-07")
        link(first)
        tasks.completeTask(first.id)

        harness.prepare(today = "2026-12-07", through = "2026-12-27")

        val occurrences = harness.tasks().filter { it.occurrence?.seriesId == first.occurrence?.seriesId }
        assertTrue(occurrences.size > 7, "later weeks were generated")
        assertEquals(listOf(first.id), occurrences.filter { it.goalId == tasksGoal }.map { it.id })
        assertEquals("1 / 3 (1 linked)", totals())

        // Completing an unlinked occurrence changes nothing.
        tasks.completeTask(occurrences.first { it.id != first.id }.id)
        assertEquals("1 / 3 (1 linked)", totals())
    }

    @Test
    fun aThisAndFollowingEditWithAGoalLinksOnlyTheEditedRow() = runTest {
        createTasksGoal()
        val first = harness.createDaily(due = "2026-12-07", today = "2026-12-07")
        val second = harness.taskOn("2026-12-08")

        val edited = tasks.editTask(
            second.id,
            second.toDraft(goal = tasksGoal).copy(title = "Run far"),
            ChangeScope.THIS_AND_FOLLOWING,
            date("2026-12-07"),
        )
        assertIs<TaskUpdated>(edited)
        harness.prepare(today = "2026-12-07", through = "2026-12-27")

        val linked = harness.tasks().filter { it.goalId == tasksGoal }
        assertEquals(listOf(second.id), linked.map { it.id }, "neither the split nor generation copies the goal")
        assertNull(assertNotNull(tasks.getTask(first.id)).goalId)
    }

    /**
     * D-114 (P-43): "This and following" on an earlier occurrence regenerates the later unfinished occurrences as new
     * rows, and a regenerated occurrence on the same date of the same chain keeps the deleted row's goal link; completed
     * linked occurrences are adopted with their row ids and links and keep counting. The carry-over cases themselves are
     * pinned in GoalSeriesLinkTest.
     */
    @Test
    fun thisAndFollowingCarriesOpenLaterLinksAndKeepsCompletedOnes() = runTest {
        createTasksGoal()
        harness.createDaily(due = "2026-12-07", today = "2026-12-07")
        val earlierDone = harness.taskOn("2026-12-07")
        val edited = harness.taskOn("2026-12-08")
        val laterOpen = harness.taskOn("2026-12-10")
        val laterDone = harness.taskOn("2026-12-11")
        listOf(earlierDone, laterOpen, laterDone).forEach { link(it) }
        tasks.completeTask(earlierDone.id)
        tasks.completeTask(laterDone.id)
        assertEquals("2 / 3 (3 linked)", totals())

        assertIs<TaskUpdated>(
            tasks.editTask(edited.id, edited.toDraft().copy(title = "Run far"), ChangeScope.THIS_AND_FOLLOWING, date("2026-12-07")),
        )

        val regenerated = harness.taskOn("2026-12-10")
        assertNull(tasks.getTask(laterOpen.id), "the unfinished later row was deleted and regenerated")
        assertEquals(tasksGoal, regenerated.goalId, "the regenerated occurrence on the same date keeps the link (D-114)")
        assertEquals("Run far", regenerated.title)
        assertEquals(tasksGoal, assertNotNull(tasks.getTask(laterDone.id)).goalId, "the completed later occurrence keeps its link")
        assertEquals(tasksGoal, assertNotNull(tasks.getTask(earlierDone.id)).goalId)
        assertEquals("2 / 3 (3 linked)", totals(), "both completed linked occurrences still count")
        reopen()
        assertEquals("2 / 3 (3 linked)", totals())
    }

    @Test
    fun aManualDistanceGoalIsUnchangedByLinkedCompletions() = runTest {
        createDistanceGoal()
        val run = task("Long run")
        link(run, distanceGoal)

        tasks.completeTask(run.id)

        val summary = summary(distanceGoal)
        assertEquals("12.5 / 50 (1 linked)", totals(distanceGoal))
        assertEquals(1, summary.completedCount, "the linked task shows as completed")
        assertEquals("km", summary.goal.unit)
        assertEquals(0.25f, summary.progress.fraction)
    }

    /** Show completed only decides which rows Weekly, the Backlog and the default search status draw (AC-CS35). */
    @Test
    fun completedLinkedTasksHiddenByShowCompletedStillCount() = runTest {
        createTasksGoal()
        val done = task("Done task")
        val open = task("Open task")
        link(done)
        link(open)
        tasks.completeTask(done.id)
        val preferences = RoomPlannerPreferences(harness.database)

        preferences.setShowCompleted(false)

        assertFalse(preferences.observeShowCompleted().first())
        assertEquals("1 / 3 (2 linked)", totals(), "the hidden completed task still counts")
        val detail = assertNotNull(goals.observeGoal(tasksGoal).first())
        assertEquals(setOf(done.id, open.id), detail.linkedTasks.map { it.id }.toSet(), "goal details still list it")
        val hiddenFromSearch = tasks.observeSearch(
            app.dayflow.task.TaskSearchQuery(
                text = "task",
                categories = emptySet(),
                priorities = emptySet(),
                status = app.dayflow.task.CompletionFilter.INCOMPLETE,
                scheduling = app.dayflow.task.SchedulingFilter.All,
                plannedDay = app.dayflow.task.PlannedDayFilter.ANY,
            ),
        ).first()
        assertEquals(listOf(open.id), hiddenFromSearch.tasks.map { it.id }, "the default search status hides it")
        reopen()
        assertEquals("1 / 3 (2 linked)", totals())
    }

    @Test
    fun progressIsCappedWhileTheTextShowsActualTotals() = runTest {
        createTasksGoal(target = "3")
        val all = (1..4).map { task("Task $it") }
        all.forEach { link(it); tasks.completeTask(it.id) }

        val summary = summary()
        assertEquals("4 / 3 (4 linked)", totals())
        assertEquals(1f, summary.progress.fraction)
        assertEquals(100, summary.progress.percent)
    }

    @Test
    fun deletingAGoalKeepsItsTasksAndHistory() = runTest {
        createTasksGoal()
        val done = task("Done task")
        val open = task("Open task")
        link(done)
        link(open)
        tasks.completeTask(done.id)
        val before = listOf(done.id, open.id).map { assertNotNull(tasks.getTask(it)) }
        harness.clock.advanceBy(5.minutes)

        assertTrue(goals.deleteGoal(tasksGoal))

        assertEquals(emptyList(), goals.observeGoals().first())
        assertNull(goals.observeGoal(tasksGoal).first())
        val after = listOf(done.id, open.id).map { assertNotNull(tasks.getTask(it)) }
        assertEquals(before.map { it.copy(goalId = null) }, after, "only the link is removed; updated_at stays")
        assertEquals(listOf(done.id), harness.completedTasks().map { it.id }, "History keeps the completion")
        assertFalse(goals.deleteGoal(tasksGoal), "a second delete finds nothing")
        reopen()
        assertTrue(listOf(done.id, open.id).all { runCatchingGoal(it) == null })
    }

    private suspend fun runCatchingGoal(id: TaskId): GoalId? = assertNotNull(tasks.getTask(id)).goalId

    @Test
    fun linkingATaskLinkedElsewhereMovesItAndAMissingGoalLinksNothing() = runTest {
        createTasksGoal()
        val other = GoalId("goal-other")
        createTasksGoal(id = other)
        val brief = task("Brief")
        link(brief)

        link(brief, other)

        assertEquals(0, summary().linkedCount)
        assertEquals(1, summary(other).linkedCount)
        assertIs<GoalLinkGoalMissing>(goals.linkTask(GoalId("missing"), brief.id))
        assertEquals(other, assertNotNull(tasks.getTask(brief.id)).goalId)
    }

    @Test
    fun aGoalIsSavedWithItsTasksOrNotAtAll() = runTest {
        val (a, b, c) = listOf("A", "B", "C").map { task(it) }
        createTasksGoal()
        link(c)
        val outcome = GoalId("outcome")
        val draft = GoalDraft("Find a job", GoalKind.OUTCOME)
        goals.createGoal(draft, outcome, GoalLinkChanges(setOf(a.id, TaskId("gone")), emptySet()))
        assertEquals(outcome, runCatchingGoal(a.id))

        // C is on another goal and stays there; B is not linked at all.
        goals.editGoal(outcome, draft, links = GoalLinkChanges(setOf(b.id), setOf(a.id, c.id)))
        assertEquals(listOf(null, outcome, tasksGoal), listOf(a, b, c).map { runCatchingGoal(it.id) })

        val links = GoalLinkChanges(setOf(a.id), setOf(b.id))
        assertIs<GoalRejected>(goals.editGoal(outcome, draft.copy(name = " "), links = links))
        assertIs<app.dayflow.goals.GoalNotFound>(goals.editGoal(GoalId("none"), draft, links = links))
        assertEquals(listOf(null, outcome), listOf(a, b).map { runCatchingGoal(it.id) })
    }

    @Test
    fun validationRejectsBlankNamesNonPositiveTargetsAndNegativeCurrentValues() = runTest {
        val rejected = assertIs<GoalRejected>(
            goals.createGoal(GoalDraft("  ", GoalKind.NUMERIC, "0", currentText = "-1"), GoalId("bad")),
        )
        assertEquals(
            listOf(GoalInputError.NameBlank, GoalInputError.TargetNotPositive, GoalInputError.CurrentNegative),
            rejected.errors,
        )
        assertIs<GoalRejected>(goals.createGoal(GoalDraft("Run", GoalKind.NUMERIC, "-5"), GoalId("bad")))
        assertEquals(
            listOf<GoalInputError>(GoalInputError.TargetNotWhole),
            assertIs<GoalRejected>(goals.createGoal(GoalDraft("Tasks", GoalKind.LINKED_TASKS, "2.5"), GoalId("bad"))).errors,
        )
        assertEquals(emptyList(), goals.observeGoals().first(), "nothing is stored")
        assertEquals(0, harness.database.count("goals"))

        createDistanceGoal()
        assertEquals(
            GoalInputField.CURRENT,
            assertIs<GoalRejected>(goals.editGoal(distanceGoal, GoalDraft("Run", GoalKind.NUMERIC, "50", currentText = "-0.5")))
                .errors.single().field,
        )
        assertIs<GoalNotFound>(goals.editGoal(GoalId("missing"), GoalDraft("Run", GoalKind.NUMERIC, "50")))
    }

    @Test
    fun editingAGoalStoresTheNewValuesAndAnIdenticalEditWritesNothing() = runTest {
        createDistanceGoal()
        harness.clock.advanceBy(1.minutes)

        val saved = assertIs<GoalSaved>(
            goals.editGoal(distanceGoal, GoalDraft(" Run 60 km ", GoalKind.NUMERIC, "60", unit = "km", currentText = "20,25")),
        ).goal
        assertEquals("Run 60 km" to "20.25 / 60", saved.name to "${saved.current} / ${saved.target}")
        assertIs<GoalUnchanged>(
            goals.editGoal(distanceGoal, GoalDraft("Run 60 km", GoalKind.NUMERIC, "60", unit = "km", currentText = "20.25")),
        )
        // A create retried with the same id stores one goal.
        assertIs<GoalSaved>(goals.createGoal(GoalDraft("Other", GoalKind.NUMERIC, "1"), distanceGoal))
        assertEquals(1, harness.database.count("goals"))
        reopen()
        assertEquals("20.25 / 60", totals(distanceGoal).substringBefore(" ("))
    }

    @Test
    fun theEditorGoalIsSavedWithTheTaskAndAMissingGoalIsStoredAsNone() = runTest {
        createTasksGoal()
        val created = harness.create(harness.draft(title = "Brief").copy(goalId = tasksGoal))
        assertEquals(tasksGoal, created.goalId)
        assertEquals("0 / 3 (1 linked)", totals())

        // A goal-only change is an update, not "unchanged".
        val cleared = tasks.editTask(created.id, created.toDraft(goal = null), today = harness.clock.today())
        assertNull(assertIs<TaskUpdated>(cleared).task.goalId)
        assertIs<TaskUnchanged>(tasks.editTask(created.id, created.toDraft(goal = null), today = harness.clock.today()))

        val missing = tasks.editTask(created.id, created.toDraft(goal = GoalId("deleted")), today = harness.clock.today())
        assertNull(assertIs<TaskUnchanged>(missing).task.goalId, "a goal deleted meanwhile is stored as none")
        val createdMissing = harness.create(harness.draft(title = "Other").copy(goalId = GoalId("deleted")))
        assertNull(createdMissing.goalId)
    }

    @Test
    fun theEditorDraftKeepsTheGoalChoiceAcrossARestart() = runTest {
        val draft = EditorDraft(
            targetTaskId = null,
            newTaskId = TaskId("77777777-0000-4000-8000-000000000001"),
            editorReturn = EditorReturn.GOALS,
            detailReturn = null,
            listId = null,
            tab = EditorDraftTab.PROFILE,
            viewedWeek = weekOf("2026-12-07"),
            title = "Brief",
            category = TestCategories.WORK_TASKS.id,
            notes = "",
            contentMode = TaskContentMode.NOTES,
            weekStart = weekOf("2026-12-07"),
            dueDate = null,
            repeatRule = null,
            weekdays = emptySet(),
            reminderAt = null,
            moreExpanded = true,
            initialCategory = TestCategories.WORK_TASKS.id,
            initialWeekStart = weekOf("2026-12-07"),
            updatedAt = Instant.parse("2026-12-07T09:00:01.234Z"),
            items = emptyList(),
            goalId = tasksGoal,
        )
        RoomEditorDraftStore(harness.database).save(draft)

        reopen()

        val loaded = assertNotNull(RoomEditorDraftStore(harness.database).load())
        assertEquals(draft, loaded)
        assertEquals(tasksGoal, loaded.goalId)
        assertEquals(EditorReturn.GOALS, loaded.editorReturn)
    }

    // Outcomes (3.1.0)

    private val outcome = GoalId("goal-outcome")
    private val outcomeDraft = GoalDraft(
        "Find a job", GoalKind.OUTCOME, description = "Line 1\nLine 2", plan = "Apply", startDate = date("2027-01-04"), targetDate = date("2027-03-01"),
    )

    private suspend fun createOutcome() = assertIs<GoalSaved>(goals.createGoal(outcomeDraft, outcome)).goal

    @Test
    fun anOutcomeIsStoredWithEverythingItHas() = runTest {
        val goal = createOutcome()
        assertEquals(GoalKind.OUTCOME to GoalStatus.ACTIVE, goal.kind to goal.status)
        assertEquals("Line 1\nLine 2" to "Apply", goal.description to goal.plan)
        assertEquals(date("2027-01-04") to date("2027-03-01"), goal.startDate to goal.targetDate)
        assertEquals(
            listOf("outcome", "0", "0", null, "active", "2027-01-04", "2027-03-01"),
            harness.database.rawRows("SELECT kind, target_hundredths, current_hundredths, unit, status, start_date, target_date FROM goals").single(),
        )
        reopen()
        assertEquals(goal, summary(outcome).goal)
        assertIs<GoalUnchanged>(goals.editGoal(outcome, outcomeDraft))
    }

    @Test
    fun eachDateIsSetAndClearedOnItsOwn() = runTest {
        createOutcome()
        for ((start, target) in listOf(null to "2027-03-01", null to null, "2027-02-01" to null, "2027-02-01" to "2027-02-01", "2027-01-04" to "2027-03-01")) {
            val draft = outcomeDraft.copy(startDate = start?.let(::date), targetDate = target?.let(::date))
            val saved = assertIs<GoalSaved>(goals.editGoal(outcome, draft)).goal
            assertEquals(draft.startDate to draft.targetDate, saved.startDate to saved.targetDate)
            assertEquals("Line 1\nLine 2" to "Apply", saved.description to saved.plan)
        }
        val before = summary(outcome).goal
        val wrong = outcomeDraft.copy(startDate = date("2027-03-02"))
        assertEquals(listOf<GoalInputError>(GoalInputError.StartAfterTarget), assertIs<GoalRejected>(goals.editGoal(outcome, wrong)).errors)
        assertEquals(before, summary(outcome).goal)
    }

    @Test
    fun theStatusChangesAloneAndAtOnce() = runTest {
        val goal = createOutcome()
        harness.clock.advanceBy(5.minutes)
        for (status in listOf(GoalStatus.PAUSED, GoalStatus.ACTIVE, GoalStatus.ACHIEVED)) {
            val saved = assertIs<GoalSaved>(goals.setGoalStatus(outcome, status)).goal
            assertEquals(goal.copy(status = status, updatedAt = saved.updatedAt), saved)
        }
        assertIs<GoalUnchanged>(goals.setGoalStatus(outcome, GoalStatus.ACHIEVED))
        assertIs<GoalNotFound>(goals.setGoalStatus(GoalId("gone"), GoalStatus.PAUSED))
        createTasksGoal()
        assertEquals(listOf<GoalInputError>(GoalInputError.NotAnOutcome), assertIs<GoalRejected>(goals.setGoalStatus(tasksGoal, GoalStatus.PAUSED)).errors)
        assertEquals(GoalStatus.ACTIVE, summary().goal.status)
    }

    @Test
    fun noGoalBecomesAnOutcomeOrStopsBeingOne() = runTest {
        val goal = createOutcome()
        val other = createTasksGoal()
        val toNumeric = goals.editGoal(outcome, GoalDraft("Find a job", GoalKind.NUMERIC, "5"))
        val toOutcome = goals.editGoal(tasksGoal, outcomeDraft)
        for (result in listOf(toNumeric, toOutcome)) assertEquals(listOf<GoalInputError>(GoalInputError.KindFixed), assertIs<GoalRejected>(result).errors)
        assertEquals(goal to other, summary(outcome).goal to summary().goal)
    }

    @Test
    fun anOutcomeCountsItsTasksAndLeavesThemWhenItIsDeleted() = runTest {
        createOutcome()
        val done = task("Write CV")
        val open = task("Apply")
        listOf(done, open).forEach { link(it, outcome) }
        tasks.completeTask(done.id)
        assertEquals("1 / 2 (2 linked)", totals(outcome))
        assertEquals(GoalStatus.ACTIVE, summary(outcome).goal.status, "completing tasks never changes the status")

        assertTrue(goals.deleteGoal(outcome))
        assertEquals(listOf<GoalId?>(null, null), listOf(done, open).map { assertNotNull(tasks.getTask(it.id)).goalId })
        assertEquals(listOf(done.id), harness.completedTasks().map { it.id })
    }

    @Test
    fun anEditKeepsWhatAnotherWriterChangedMeanwhile() = runTest {
        val opened = createOutcome()
        goals.setGoalStatus(outcome, GoalStatus.PAUSED)
        goals.editGoal(outcome, outcomeDraft.copy(status = GoalStatus.PAUSED, targetDate = null))

        val plan = assertIs<GoalSaved>(goals.editGoal(outcome, outcomeDraft.copy(plan = "Apply twice"), EditContext(opened))).goal
        assertEquals(listOf(GoalStatus.PAUSED, "Apply twice", date("2027-01-04"), null), listOf(plan.status, plan.plan, plan.startDate, plan.targetDate))
        val dates = goals.editGoal(outcome, outcomeDraft.copy(startDate = null), EditContext(opened))
        assertEquals(EditUnit.DATES, assertIs<GoalEditConflicts>(dates).units.single().ref.unit)
    }
}
