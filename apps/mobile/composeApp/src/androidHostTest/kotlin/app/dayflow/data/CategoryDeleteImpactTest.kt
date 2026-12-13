package app.dayflow.data

import app.dayflow.task.CategoryId
import app.dayflow.task.CategoryUsage
import app.dayflow.task.ChecklistDraftItem
import app.dayflow.task.DeleteCategoryResult
import app.dayflow.task.RepeatRule
import app.dayflow.task.Task
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskUpdated
import app.dayflow.testing.today
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * F001, finding F1: the delete carries the usage the user confirmed and refuses a stale one, on the real repositories.
 * Order of the checks: NotFound, LastCategory, recount, ImpactChanged (no writes), ReplacementRequired, ReplacementInvalid,
 * then reassign, delete and renumber. The usage observer follows every table the counts read.
 */
@RunWith(RobolectricTestRunner::class)
class CategoryDeleteImpactTest {

    private val harness = RepositoryHarness()
    private val database get() = harness.database
    private val categories get() = CategoryRepository(database, harness.clock)
    private val fitness = CategoryId("fitness")
    private val random = CategoryId("random")
    private val events = CategoryId("events")
    private val week = weekOf("2026-12-07")

    @AfterTest
    fun tearDown() {
        harness.close()
    }

    private val tables = listOf(
        "tasks", "task_series", "lists", "list_items", "task_checklist_items", "series_checklist_items", "editor_draft",
        "editor_draft_items", "editor_draft_removed_items", "app_preferences", "categories", "collapsed_categories",
    )

    private suspend fun dump(table: String): List<Map<String, String?>> {
        val columns = database.rawRows("SELECT name FROM pragma_table_info('$table')").map { it.single()!! }
        return database.rawRows("SELECT * FROM $table ORDER BY rowid").map { row -> columns.zip(row).toMap() }
    }

    /** Every table the delete can touch, with categories' positions and timestamps and the collapse rows. */
    private suspend fun snapshot(): Map<String, List<Map<String, String?>>> = tables.associateWith { dump(it) }

    private suspend fun task(title: String, category: String = "fitness", weekStart: app.dayflow.task.WeekStart? = week): Task =
        harness.create(harness.draft(title = title, categoryId = category, week = weekStart))

    private suspend fun usage(id: CategoryId = fitness) = assertNotNull(categories.categoryUsage(id))

    private fun draftIn(category: CategoryId, initial: CategoryId = category, target: Task? = null) = EditorDraft(
        targetTaskId = target?.id,
        newTaskId = if (target == null) app.dayflow.task.TaskId("77777777-0000-4000-8000-000000000001") else null,
        editorReturn = EditorReturn.WEEK,
        detailReturn = null,
        listId = null,
        tab = EditorDraftTab.WEEK,
        viewedWeek = week,
        title = "Half typed",
        category = category,
        notes = "",
        contentMode = TaskContentMode.NOTES,
        weekStart = week,
        dueDate = null,
        repeatRule = null,
        weekdays = emptySet(),
        reminderAt = null,
        moreExpanded = false,
        initialCategory = initial,
        initialWeekStart = week,
        updatedAt = Instant.fromEpochMilliseconds(1_795_000_000_900),
        items = emptyList<ChecklistDraftItem>(),
    )

    // 1. Usage changes after a replacement was selected.

    @Test
    fun oneMoreTaskAfterTheReplacementWasChosenIsImpactChangedWithNoWrites() = runTest {
        task("a")
        task("b")
        val confirmed = usage()
        task("c")
        val before = snapshot()

        val result = categories.deleteCategory(fitness, confirmed, random)

        assertEquals(DeleteCategoryResult.ImpactChanged(CategoryUsage(tasks = 3, completedTasks = 0, series = 0, drafts = 0)), result)
        assertEquals(before, snapshot())
    }

    // 2. Unused becomes used.

    @Test
    fun anUnusedCategoryThatBecomesUsedKeepsItselfAndItsNewTask() = runTest {
        val confirmed = usage()
        assertEquals(CategoryUsage.NONE, confirmed)
        val added = task("late")
        val before = snapshot()

        val result = categories.deleteCategory(fitness, confirmed, null)

        assertEquals(DeleteCategoryResult.ImpactChanged(CategoryUsage(1, 0, 0, 0)), result)
        assertEquals(before, snapshot())
        assertEquals(1, database.rawRows("SELECT 1 FROM categories WHERE id = 'fitness'").size)
        assertEquals("fitness", database.rawRows("SELECT category_id FROM tasks WHERE id = '${added.id.value}'").single().single())
    }

    // 3. Used becomes unused.

    @Test
    fun aCategoryThatBecomesUnusedAsksAgainAndThenDeletesWithNoReplacement() = runTest {
        val a = task("a")
        val b = task("b")
        val confirmed = usage()
        assertEquals(2, confirmed.tasks)
        harness.repository.deleteTask(a.id)
        harness.repository.deleteTask(b.id)

        val stale = categories.deleteCategory(fitness, confirmed, random)

        assertEquals(DeleteCategoryResult.ImpactChanged(CategoryUsage.NONE), stale)
        assertEquals(1, database.rawRows("SELECT 1 FROM categories WHERE id = 'fitness'").size)
        val done = categories.deleteCategory(fitness, CategoryUsage.NONE, null)
        assertEquals(DeleteCategoryResult.CategoryDeleted(CategoryUsage.NONE, null), done)
        assertEquals(0, database.rawRows("SELECT 1 FROM categories WHERE id = 'fitness'").size)
    }

    // 4. More than 300 tasks: the count is exact, never capped like Search.

    @Test
    fun beyondThreeHundredTasksEveryChangeIsStillSeenByTheDeleteAndTheObserver() = runTest {
        val created = (1..301).map { task("t$it") }
        val confirmed = usage()
        assertEquals(CategoryUsage(301, 0, 0, 0), confirmed)
        val recorder = FlowRecorder(this, categories.observeCategoryUsage(fitness))
        try {
            assertEquals(confirmed, recorder.awaitMatching { true })

            // An added task past row 300.
            val extra = task("t302")
            assertEquals(DeleteCategoryResult.ImpactChanged(CategoryUsage(302, 0, 0, 0)), categories.deleteCategory(fitness, confirmed, random))
            assertEquals(CategoryUsage(302, 0, 0, 0), recorder.awaitMatching { it?.tasks == 302 })

            // A completion alone: the task count stays 302.
            harness.clock.advanceBy(10.minutes)
            assertIs<TaskUpdated>(harness.repository.completeTask(extra.id))
            val completed = CategoryUsage(302, 1, 0, 0)
            assertEquals(DeleteCategoryResult.ImpactChanged(completed), categories.deleteCategory(fitness, CategoryUsage(302, 0, 0, 0), random))
            assertEquals(completed, recorder.awaitMatching { it?.completedTasks == 1 })

            // A reassignment out of the category.
            val moved = created.last()
            assertIs<TaskUpdated>(
                harness.repository.editTask(moved.id, harness.draft(title = moved.title, categoryId = "events", week = week), today = harness.clock.today()),
            )
            val after = CategoryUsage(301, 1, 0, 0)
            assertEquals(DeleteCategoryResult.ImpactChanged(after), categories.deleteCategory(fitness, completed, random))
            assertEquals(after, recorder.awaitMatching { it?.tasks == 301 })
            assertEquals(after, categories.observeCategoryUsage(fitness).let { awaitMatching(it) { true } })
        } finally {
            recorder.cancel()
        }
    }

    // 5. Series-only and draft-only changes.

    @Test
    fun aSeriesOnlyChangeIsSeenByTheDeleteAndTheObserverInBothDirections() = runTest {
        harness.create(harness.draft(title = "Push-ups", categoryId = "events", due = "2026-12-08", repeat = RepeatRule.DAILY), date("2026-12-07"))
        val tasksBefore = database.rawRows("SELECT COUNT(*) FROM tasks WHERE category_id = 'fitness'").single().single()
        assertEquals("0", tasksBefore)
        val none = usage()
        val recorder = FlowRecorder(this, categories.observeCategoryUsage(fitness))
        try {
            assertEquals(none, recorder.awaitMatching { true })

            database.rawExecute("UPDATE task_series SET category_id = 'fitness'")
            val withSeries = CategoryUsage(0, 0, 1, 0)
            assertEquals(withSeries, recorder.awaitMatching { it?.series == 1 })
            assertEquals(DeleteCategoryResult.ImpactChanged(withSeries), categories.deleteCategory(fitness, none, null))
            assertEquals(1, database.rawRows("SELECT 1 FROM categories WHERE id = 'fitness'").size)

            database.rawExecute("UPDATE task_series SET category_id = 'events'")
            assertEquals(none, recorder.awaitMatching { it?.series == 0 })
            assertEquals(DeleteCategoryResult.ImpactChanged(none), categories.deleteCategory(fitness, withSeries, random))
        } finally {
            recorder.cancel()
        }
    }

    @Test
    fun aDraftOnlyChangeIsSeenInBothDirectionsByTheObserverAndTheDelete() = runTest {
        val store = RoomEditorDraftStore(database)
        val none = usage()
        val recorder = FlowRecorder(this, categories.observeCategoryUsage(fitness))
        try {
            assertEquals(none, recorder.awaitMatching { true })

            store.save(draftIn(fitness))
            val withDraft = CategoryUsage(0, 0, 0, 1)
            assertEquals(withDraft, recorder.awaitMatching { it?.drafts == 1 })
            assertEquals(DeleteCategoryResult.ImpactChanged(withDraft), categories.deleteCategory(fitness, none, null))

            store.clear()
            assertEquals(none, recorder.awaitMatching { it?.drafts == 0 })
            assertEquals(DeleteCategoryResult.ImpactChanged(none), categories.deleteCategory(fitness, withDraft, random))

            // The initial category counts too.
            store.save(draftIn(events, initial = fitness))
            assertEquals(withDraft, recorder.awaitMatching { it?.drafts == 1 })
            assertEquals(DeleteCategoryResult.ImpactChanged(withDraft), categories.deleteCategory(fitness, none, null))
        } finally {
            recorder.cancel()
        }
    }

    // 6. A stale confirmation writes nothing anywhere.

    @Test
    fun aStaleConfirmationLeavesEveryTableIdentical() = runTest {
        task("a")
        harness.create(harness.draft(title = "Daily", categoryId = "fitness", due = "2026-12-08", repeat = RepeatRule.DAILY), date("2026-12-07"))
        RoomEditorDraftStore(database).save(draftIn(fitness))
        RoomPlannerPreferences(database).setCategoryCollapsed(fitness, true)
        RoomPlannerPreferences(database).setCategoryCollapsed(random, true)
        harness.clock.advanceBy(30.minutes)
        val confirmed = usage()
        task("b")
        val before = snapshot()

        val result = categories.deleteCategory(fitness, confirmed, random)

        assertIs<DeleteCategoryResult.ImpactChanged>(result)
        assertEquals(before, snapshot(), "tasks, series, draft, categories (positions, updated_at) and collapse rows are identical")
        assertTrue(before.getValue("collapsed_categories").size == 2)
    }

    // 7. Success after a renewed confirmation.

    @Test
    fun afterRenewedConfirmationEveryReferenceMovesAndIdsAndTimesStay() = runTest {
        val a = task("a")
        harness.create(harness.draft(title = "Daily", categoryId = "fitness", due = "2026-12-08", repeat = RepeatRule.DAILY), date("2026-12-07"))
        RoomEditorDraftStore(database).save(draftIn(fitness, target = a))
        harness.clock.advanceBy(30.minutes)
        val first = usage()
        task("b")
        val stale = assertIs<DeleteCategoryResult.ImpactChanged>(categories.deleteCategory(fitness, first, random))
        val before = snapshot()

        val result = categories.deleteCategory(fitness, stale.usage, random)

        assertEquals(DeleteCategoryResult.CategoryDeleted(stale.usage, random), result)
        val after = snapshot()
        for (table in listOf("tasks", "task_series", "editor_draft")) {
            val expected = before.getValue(table).map { row ->
                row.mapValues { (column, value) ->
                    if (column in setOf("category_id", "initial_category_id") && value == "fitness") "random" else value
                }
            }
            assertEquals(expected, after.getValue(table), "$table: only category columns changed; ids and timestamps stay")
        }
        assertEquals(0, database.rawRows("SELECT 1 FROM tasks WHERE category_id = 'fitness'").size)
        assertEquals((0..4).toList(), categories.observeCategories().let { awaitMatching(it) { true } }.map { it.position })
        assertEquals(
            listOf("work_tasks", "personal_development", "events", "shopping", "random"),
            categories.observeCategories().let { awaitMatching(it) { true } }.map { it.id.value },
        )
    }

    // 8. Rollback with a matching confirmation.

    @Test
    fun aFailureMidReassignmentRollsBackEvenWithAMatchingConfirmation() = runTest {
        task("a")
        harness.create(harness.draft(title = "Daily", categoryId = "fitness", due = "2026-12-08", repeat = RepeatRule.DAILY), date("2026-12-07"))
        RoomEditorDraftStore(database).save(draftIn(fitness))
        RoomPlannerPreferences(database).setCategoryCollapsed(fitness, true)
        val confirmed = usage()
        val before = snapshot()
        database.rawExecute(
            "CREATE TRIGGER fail_draft_reassign BEFORE UPDATE OF category_id ON editor_draft BEGIN SELECT RAISE(ABORT, 'forced failure'); END",
        )

        assertFails { categories.deleteCategory(fitness, confirmed, random) }

        assertEquals(before, snapshot(), "the task and series reassignments before the failing step were rolled back")
    }

    // 9. A write committed between the usage read and the delete (sequential: it commits before the delete starts).

    @Test
    fun aWriteCommittedAfterTheDialogReadIsImpactChanged() = runTest {
        task("a")
        val confirmed = usage()
        val before = snapshot()

        val concurrent = async(Dispatchers.Default) { task("raced") }
        concurrent.await()
        val result = categories.deleteCategory(fitness, confirmed, random)

        val changed = assertIs<DeleteCategoryResult.ImpactChanged>(result)
        assertEquals(2, changed.usage.tasks)
        assertEquals(before.getValue("categories"), snapshot().getValue("categories"))
        assertEquals(1, database.rawRows("SELECT 1 FROM categories WHERE id = 'fitness'").size)
    }

    @Test
    fun theNotFoundAndLastCategoryChecksComeBeforeTheStaleCheck() = runTest {
        assertEquals(DeleteCategoryResult.NotFound, categories.deleteCategory(CategoryId("missing"), CategoryUsage(9, 9, 9, 9), random))
        listOf("work_tasks", "personal_development", "fitness", "events", "shopping").forEach {
            categories.deleteCategory(CategoryId(it), CategoryUsage.NONE, null)
        }
        task("only", category = "random")

        assertEquals(DeleteCategoryResult.LastCategory, categories.deleteCategory(random, CategoryUsage(9, 9, 9, 9), null))
    }

    @Test
    fun aMatchingConfirmationStillNeedsAReplacementForAUsedCategory() = runTest {
        task("a")
        val confirmed = usage()

        assertEquals(DeleteCategoryResult.ReplacementRequired(confirmed), categories.deleteCategory(fitness, confirmed, null))
        assertEquals(DeleteCategoryResult.ReplacementInvalid, categories.deleteCategory(fitness, confirmed, fitness))
    }

    // 10. Writes racing the delete transaction itself (F001 repair 1, Minor 2). Room serialises them on its one writer
    // connection in either order, so every interleaving must keep the invariant: nothing refers to a deleted category.

    @Test
    fun taskAndSeriesWritesRacingTheDeleteNeverLandInTheDeletedCategory() = runTest {
        repeat(RACE_ITERATIONS) { iteration ->
            val doomed = CategoryId("race-$iteration")
            assertIs<app.dayflow.task.CategoryWriteResult.Saved>(categories.createCategory(doomed, "Race $iteration"))
            task("first $iteration", category = doomed.value)
            val confirmed = usage(doomed)

            val writes = (0 until RACE_WRITERS).map { writer ->
                async(Dispatchers.Default) {
                    val draft = if (writer == 0) {
                        harness.draft(title = "Series $iteration", categoryId = doomed.value, due = "2026-12-08", repeat = RepeatRule.DAILY)
                    } else {
                        harness.draft(title = "Raced $iteration.$writer", categoryId = doomed.value, week = week)
                    }
                    harness.repository.createTask(draft, date("2026-12-07"), app.dayflow.task.TaskId.random())
                }
            }
            val delete = async(Dispatchers.Default) { categories.deleteCategory(doomed, confirmed, random) }
            val results = writes.map { it.await() }
            val answer = delete.await()

            val tasksInDoomed = database.rawRows("SELECT id FROM tasks WHERE category_id = '${doomed.value}'").size
            val seriesInDoomed = database.rawRows("SELECT id FROM task_series WHERE category_id = '${doomed.value}'").size
            val exists = database.rawRows("SELECT id FROM categories WHERE id = '${doomed.value}'").isNotEmpty()
            val created = results.count { it is app.dayflow.task.TaskCreated }
            val refused = results.filterIsInstance<app.dayflow.task.TaskInputRejected>()
            assertEquals(RACE_WRITERS, created + refused.size, "iteration $iteration: every write was created or refused: $results")
            assertTrue(
                refused.all { it.errors == listOf(app.dayflow.task.TaskInputError.CategoryUnknown(doomed)) },
                "iteration $iteration: a refusal is only CategoryUnknown: $refused",
            )
            when (answer) {
                is DeleteCategoryResult.CategoryDeleted -> {
                    assertTrue(!exists, "iteration $iteration: deleted")
                    assertEquals(0, tasksInDoomed, "iteration $iteration: no task refers to the deleted category")
                    assertEquals(0, seriesInDoomed, "iteration $iteration: no series refers to the deleted category")
                    assertEquals(0, created, "iteration $iteration: any write before the delete would have changed the usage")
                }
                is DeleteCategoryResult.ImpactChanged -> {
                    assertTrue(exists, "iteration $iteration: a refused delete keeps the category")
                    assertTrue(refused.isEmpty(), "iteration $iteration: with the category kept, no write is refused")
                    // Writer 0 starts a Daily series, which can place several occurrence rows; the others add one row each.
                    val seriesCreated = results[0] is app.dayflow.task.TaskCreated
                    val plainInDoomed = database.rawRows(
                        "SELECT id FROM tasks WHERE category_id = '${doomed.value}' AND series_id IS NULL",
                    ).size
                    assertEquals(1 + created - (if (seriesCreated) 1 else 0), plainInDoomed, "iteration $iteration: every plain task is in the kept category")
                    assertEquals(if (seriesCreated) 1 else 0, seriesInDoomed, "iteration $iteration: the series is in the kept category")
                    assertTrue(tasksInDoomed >= plainInDoomed + (if (seriesCreated) 1 else 0), "iteration $iteration: its occurrences too")
                    assertTrue(answer.usage.tasks in 2..tasksInDoomed, "iteration $iteration: the recount saw a raced write: $answer")
                }
                else -> error("iteration $iteration: unexpected answer $answer")
            }
            val drafts = database.rawRows(
                "SELECT 1 FROM editor_draft WHERE category_id = '${doomed.value}' OR initial_category_id = '${doomed.value}'",
            )
            if (!exists) assertEquals(0, drafts.size, "iteration $iteration: no draft refers to the deleted category")
        }
    }

    private companion object {
        const val RACE_ITERATIONS = 25
        const val RACE_WRITERS = 4
    }
}
