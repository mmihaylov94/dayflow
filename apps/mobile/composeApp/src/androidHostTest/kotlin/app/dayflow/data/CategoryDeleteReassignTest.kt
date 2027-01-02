package app.dayflow.data

import app.dayflow.testing.deleteCategoryAsShown
import app.dayflow.lists.ItemScheduled
import app.dayflow.lists.ListKind
import app.dayflow.task.CategoryId
import app.dayflow.task.CategoryUsage
import app.dayflow.task.ChecklistDraftItem
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.ConversionSource
import app.dayflow.task.DeleteCategoryResult
import app.dayflow.task.RemovedSubtask
import app.dayflow.task.RepeatEndKind
import app.dayflow.task.RepeatRule
import app.dayflow.task.Task
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskId
import app.dayflow.task.TaskInputError
import app.dayflow.task.TaskInputRejected
import app.dayflow.task.TaskPriority
import app.dayflow.task.TaskUpdated
import app.dayflow.task.paint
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Deleting a category on the real repositories (V2 section 3, AC-CS7, AC-CS8): refused for the last category and for a used
 * one without a replacement; otherwise one transaction reassigns every task, series and draft reference, removes the
 * collapse row and renumbers, leaving every other column and table untouched.
 */
@RunWith(RobolectricTestRunner::class)
class CategoryDeleteReassignTest {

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
        "tasks", "task_series", "lists", "list_items", "checklist_trips", "checklist_trip_items", "task_checklist_items",
        "series_checklist_items", "editor_draft", "editor_draft_items", "editor_draft_removed_items", "app_preferences",
    )

    /** Every row of [table] as column name to text, in storage order. */
    private suspend fun dump(table: String): List<Map<String, String?>> {
        val columns = database.rawRows("SELECT name FROM pragma_table_info('$table')").map { it.single()!! }
        return database.rawRows("SELECT * FROM $table ORDER BY rowid").map { row -> columns.zip(row).toMap() }
    }

    private suspend fun dumpAll(): Map<String, List<Map<String, String?>>> = tables.associateWith { dump(it) }

    /** The server refuses a category delete that names no live category (C6), so an unused one names a fallback the user did not choose. */
    @Test
    fun theCapturedDeleteNamesTheChosenReplacementOrAFallback() = runTest {
        database.enableCapture()
        suspend fun intentOf(id: String, replacement: String?): Map<String, String?> {
            val after = database.outbox().lastOrNull()?.seq ?: 0
            assertIs<DeleteCategoryResult.CategoryDeleted>(categories.deleteCategoryAsShown(CategoryId(id), replacement?.let(::CategoryId)))
            val intent = assertNotNull(database.outbox(after).map { it.intent }.distinct().single())
            return Json.parseToJsonElement(intent).jsonObject.mapValues { it.value.jsonPrimitive.contentOrNull } - "kind" - "type"
        }
        fun unused(id: String, fallback: String) = mapOf("categoryId" to id, "replacementId" to null, "fallbackId" to fallback)
        fun used(id: String, replacement: String) = mapOf("categoryId" to id, "replacementId" to replacement)

        // Work Tasks, Personal Development, Fitness, Events, Shopping, Random.
        assertEquals(unused("work_tasks", "personal_development"), intentOf("work_tasks", null), "the first category, unused")
        assertEquals(unused("events", "personal_development"), intentOf("events", null), "a later category, unused")
        harness.create(harness.draft(categoryId = "personal_development"))
        assertEquals(used("personal_development", "random"), intentOf("personal_development", "random"), "the first category, used")
        assertEquals(used("random", "shopping"), intentOf("random", "shopping"), "a later category, used")

        // Equal keys: the ID decides. Fitness and Shopping are left.
        database.writeAs(WriteOrigin.SEED, "UPDATE categories SET sort_key = 'V'")
        categories.createCategory(CategoryId("a_last"), "Garden")
        assertEquals(unused("a_last", "fitness"), intentOf("a_last", null))
    }

    private val categoryColumns = setOf("category_id", "initial_category_id")

    /** [before] with every category reference to [from] changed to [to] and nothing else. */
    private fun remapped(before: Map<String, List<Map<String, String?>>>, from: String, to: String) =
        before.mapValues { (_, rows) ->
            rows.map { row -> row.mapValues { (column, value) -> if (column in categoryColumns && value == from) to else value } }
        }

    private fun fitnessDraft(title: String, week: app.dayflow.task.WeekStart? = this.week) =
        harness.draft(title = title, categoryId = "fitness", week = week)

    /** The populated fixture: every kind of reference to [fitness]. */
    private suspend fun populate(): Map<String, Task> {
        val repository = harness.repository
        val tasks = mutableMapOf<String, Task>()
        tasks["weekly"] = harness.create(
            fitnessDraft("Weekly run").copy(
                dueDate = date("2026-12-09"),
                notes = "Easy pace",
                priority = TaskPriority.HIGH,
                plannedTime = LocalTime(7, 30),
                reminderAt = LocalDateTime.parse("2026-12-09T07:00"),
            ),
        )
        tasks["backlog"] = harness.create(fitnessDraft("Backlog stretch", week = null).copy(notes = "Someday"))
        tasks["history"] = harness.create(fitnessDraft("Finished swim").copy(dueDate = date("2026-12-08")))
        harness.clock.advanceBy(10.minutes)
        assertIs<TaskUpdated>(repository.completeTask(tasks.getValue("history").id))
        tasks["checklist"] = harness.create(fitnessDraft("Kit").withChecklist("Shoes", "Towel"))
        tasks["series"] = harness.create(
            harness.draft(title = "Daily push-ups", categoryId = "fitness", due = "2026-12-08", repeat = RepeatRule.DAILY),
            today = date("2026-12-07"),
        )
        tasks["other"] = harness.create(harness.draft(title = "Unrelated", categoryId = "events", notes = "keep"))
        // A list item linked to a scheduled task in the doomed category.
        val lists = ListRepository(database, harness.clock)
        val list = assertIs<app.dayflow.lists.ListCreated>(lists.createList("Ideas", ListKind.LIST)).list
        val item = assertIs<app.dayflow.lists.ItemAdded>(lists.addItem(list.id, "Yoga")).item
        assertIs<ItemScheduled>(lists.scheduleItem(item.id, fitness, week))
        return tasks
    }

    private fun editDraft(target: Task, category: CategoryId = fitness, initial: CategoryId = fitness) = EditorDraft(
        targetTaskId = target.id,
        newTaskId = null,
        editorReturn = EditorReturn.WEEK,
        detailReturn = null,
        listId = null,
        tab = EditorDraftTab.WEEK,
        viewedWeek = week,
        title = "Edited " + target.title,
        category = category,
        notes = "draft notes",
        contentMode = TaskContentMode.CHECKLIST,
        weekStart = week,
        dueDate = date("2026-12-10"),
        repeatRule = RepeatRule.WEEKLY,
        weekdays = emptySet(),
        reminderAt = LocalDateTime.parse("2026-12-10T08:15"),
        moreExpanded = true,
        initialCategory = initial,
        initialWeekStart = week,
        updatedAt = Instant.fromEpochMilliseconds(1_795_000_000_900),
        items = listOf(ChecklistDraftItem(ChecklistItemId("66666666-0000-4000-8000-000000000001"), "Draft item", null, null)),
        removedItems = listOf(
            RemovedSubtask(ChecklistDraftItem(ChecklistItemId("66666666-0000-4000-8000-000000000002"), "Removed item", null, null), 1),
        ),
        priority = TaskPriority.HIGH,
        plannedTime = LocalTime(9, 5),
        repeatEndKind = RepeatEndKind.COUNT,
        repeatUntil = date("2027-01-31"),
        repeatCount = 12,
    )

    @Test
    fun anUnusedCategoryIsDeletedWithoutAReplacementAndTheRestAreRenumbered() = runTest {
        val before = dumpAll()

        val result = categories.deleteCategoryAsShown(CategoryId("shopping"), null)

        assertEquals(DeleteCategoryResult.CategoryDeleted(CategoryUsage.NONE, null), result)
        assertEquals(listOf("work_tasks", "personal_development", "fitness", "events", "random"), categories.observeCategories().first().map { it.id.value })
        assertEquals((0..4).toList(), categories.observeCategories().first().map { it.position })
        assertEquals(before, dumpAll(), "no task, series, draft or list row was touched")
    }

    @Test
    fun anUnusedCategoryDeletedWithAReplacementReportsNoUsage() = runTest {
        val result = categories.deleteCategoryAsShown(CategoryId("shopping"), random)

        assertEquals(DeleteCategoryResult.CategoryDeleted(CategoryUsage.NONE, random), result)
    }

    @Test
    fun theLastCategoryIsRefusedWhateverTheReplacement() = runTest {
        listOf("work_tasks", "personal_development", "fitness", "events", "shopping").forEach {
            assertIs<DeleteCategoryResult.CategoryDeleted>(categories.deleteCategoryAsShown(CategoryId(it), null))
        }
        val before = database.rawRows("SELECT * FROM categories")

        assertEquals(DeleteCategoryResult.LastCategory, categories.deleteCategoryAsShown(random, null))
        assertEquals(DeleteCategoryResult.LastCategory, categories.deleteCategoryAsShown(random, CategoryId("anything")))

        assertEquals(before, database.rawRows("SELECT * FROM categories"))
    }

    @Test
    fun theLastCategoryIsRefusedEvenWhenTasksUseIt() = runTest {
        harness.create(harness.draft(title = "Only", categoryId = "random"))
        listOf("work_tasks", "personal_development", "fitness", "events", "shopping").forEach {
            categories.deleteCategoryAsShown(CategoryId(it), null)
        }

        assertEquals(DeleteCategoryResult.LastCategory, categories.deleteCategoryAsShown(random, null))
        assertEquals(1, database.count("categories"))
    }

    @Test
    fun aUsedCategoryWithoutAReplacementIsRefusedWithItsUsage() = runTest {
        val tasks = populate()
        RoomEditorDraftStore(database).save(editDraft(tasks.getValue("weekly")))
        val before = dumpAll()
        val categoriesBefore = database.rawRows("SELECT * FROM categories")
        val storedTasks = database.rawRows("SELECT COUNT(*) FROM tasks WHERE category_id = 'fitness'").single().single()!!.toInt()

        val result = assertIs<DeleteCategoryResult.ReplacementRequired>(categories.deleteCategoryAsShown(fitness, null))

        assertEquals(CategoryUsage(tasks = storedTasks, completedTasks = 1, series = 1, drafts = 1), result.usage)
        assertTrue(result.usage.isUsed)
        assertEquals(before, dumpAll())
        assertEquals(categoriesBefore, database.rawRows("SELECT * FROM categories"))
    }

    @Test
    fun usageCountsTasksCompletedSeriesAndDraftsAndIsNullForAnUnknownCategory() = runTest {
        val tasks = populate()
        RoomEditorDraftStore(database).save(editDraft(tasks.getValue("weekly")))
        val stored = database.rawRows("SELECT COUNT(*) FROM tasks WHERE category_id = 'fitness'").single().single()!!.toInt()

        val usage = assertNotNull(categories.categoryUsage(fitness))

        assertEquals(CategoryUsage(tasks = stored, completedTasks = 1, series = 1, drafts = 1), usage)
        assertTrue(stored >= 6, "weekly, backlog, history, checklist, series occurrences and the scheduled item")
        assertEquals(CategoryUsage.NONE, categories.categoryUsage(CategoryId("shopping")))
        assertEquals(null, categories.categoryUsage(CategoryId("missing")))
    }

    @Test
    fun anInvalidReplacementIsRefusedAndNothingIsWritten() = runTest {
        populate()
        val before = dumpAll()
        val categoriesBefore = database.rawRows("SELECT * FROM categories")

        assertEquals(DeleteCategoryResult.ReplacementInvalid, categories.deleteCategoryAsShown(fitness, fitness), "itself")
        assertEquals(DeleteCategoryResult.ReplacementInvalid, categories.deleteCategoryAsShown(fitness, CategoryId("missing")), "not in the catalog")

        assertEquals(before, dumpAll())
        assertEquals(categoriesBefore, database.rawRows("SELECT * FROM categories"))
    }

    @Test
    fun deletingAnUnknownCategoryIsNotFound() = runTest {
        assertEquals(DeleteCategoryResult.NotFound, categories.deleteCategoryAsShown(CategoryId("missing"), random))
        assertEquals(6, database.count("categories"))
    }

    @Test
    fun everyReferenceMovesToTheReplacementAndNothingElseChanges() = runTest {
        val tasks = populate()
        RoomEditorDraftStore(database).save(editDraft(tasks.getValue("weekly")))
        val before = dumpAll()
        val usage = assertNotNull(categories.categoryUsage(fitness))

        val result = categories.deleteCategoryAsShown(fitness, random)

        assertEquals(DeleteCategoryResult.CategoryDeleted(usage, random), result)
        assertEquals(remapped(before, "fitness", "random"), dumpAll(), "only category columns changed; ids, times, completion, rules and links stay")
        assertEquals(0, database.rawRows("SELECT 1 FROM tasks WHERE category_id = 'fitness'").size)
        assertEquals(0, database.rawRows("SELECT 1 FROM task_series WHERE category_id = 'fitness'").size)
        assertEquals(
            listOf("work_tasks", "personal_development", "events", "shopping", "random"),
            categories.observeCategories().first().map { it.id.value },
        )
        assertEquals((0..4).toList(), categories.observeCategories().first().map { it.position })
    }

    @Test
    fun theReassignedTasksReadBackWithTheirTimesCompletionAndPlanUnchanged() = runTest {
        val tasks = populate().filterKeys { it != "other" }.mapValues { (_, task) -> assertNotNull(harness.repository.getTask(task.id)) }
        harness.clock.advanceBy(60.minutes)

        categories.deleteCategoryAsShown(fitness, events)

        tasks.forEach { (key, task) ->
            val after = assertNotNull(harness.repository.getTask(task.id), key)
            assertEquals(task.copy(categoryId = events), after, key)
        }
    }

    @Test
    fun aDraftThatKeepsItsRulesAndSubtasksIsReassignedInBothCategoryColumns() = runTest {
        val tasks = populate()
        val store = RoomEditorDraftStore(database)
        val draft = editDraft(tasks.getValue("weekly"))
        store.save(draft)

        categories.deleteCategoryAsShown(fitness, random)

        assertEquals(draft.copy(category = random, initialCategory = random), store.load())
    }

    @Test
    fun aDraftWithTwoCategoriesOnlyChangesTheDeletedOne() = runTest {
        val tasks = populate()
        val store = RoomEditorDraftStore(database)
        val draft = editDraft(tasks.getValue("weekly"), category = events, initial = fitness)
        store.save(draft)
        val usage = assertNotNull(categories.categoryUsage(fitness))
        assertEquals(1, usage.drafts)

        categories.deleteCategoryAsShown(fitness, random)

        assertEquals(draft.copy(category = events, initialCategory = random), store.load())
    }

    @Test
    fun aNewTaskCloneDraftIsReassignedWithItsIdAndTimestamp() = runTest {
        val tasks = populate()
        val store = RoomEditorDraftStore(database)
        val clone = editDraft(tasks.getValue("weekly")).copy(
            targetTaskId = null,
            newTaskId = TaskId.random(),
            title = "Clone of Weekly run",
        )
        store.save(clone)

        categories.deleteCategoryAsShown(fitness, random)

        val loaded = assertNotNull(store.load())
        assertEquals(clone.copy(category = random, initialCategory = random), loaded)
        assertEquals(clone.newTaskId, loaded.newTaskId)
        assertEquals(clone.updatedAt, loaded.updatedAt)
    }

    @Test
    fun aSubtaskConversionDraftKeepsItsSourceWhenItsCategoryIsReassigned() = runTest {
        val tasks = populate()
        val parent = tasks.getValue("checklist")
        val item = harness.checklist(parent.id).first()
        val store = RoomEditorDraftStore(database)
        val conversion = editDraft(parent).copy(
            targetTaskId = null,
            newTaskId = TaskId.random(),
            contentMode = TaskContentMode.NOTES,
            repeatRule = null,
            reminderAt = null,
            repeatEndKind = null,
            repeatUntil = null,
            repeatCount = null,
            items = emptyList(),
            removedItems = emptyList(),
            conversion = ConversionSource(item.id, parent.id),
        )
        store.save(conversion)

        categories.deleteCategoryAsShown(fitness, events)

        assertEquals(conversion.copy(category = events, initialCategory = events), store.load())
    }

    @Test
    fun aDraftOfAnotherCategoryIsNotCountedOrChanged() = runTest {
        val tasks = populate()
        val store = RoomEditorDraftStore(database)
        val draft = editDraft(tasks.getValue("other"), category = events, initial = events)
        store.save(draft)
        val before = dump("editor_draft")

        val usage = assertNotNull(categories.categoryUsage(fitness))
        categories.deleteCategoryAsShown(fitness, random)

        assertEquals(0, usage.drafts)
        assertEquals(before, dump("editor_draft"))
    }

    @Test
    fun theCollapseRowOfTheDeletedCategoryIsRemovedAndTheReplacementKeepsItsOwn() = runTest {
        val preferences = RoomPlannerPreferences(database)
        preferences.setCategoryCollapsed(fitness, true)
        preferences.setCategoryCollapsed(random, true)
        preferences.setCategoryCollapsed(events, true)

        categories.deleteCategoryAsShown(fitness, random)

        assertEquals(setOf(random, events), preferences.observeCollapsedCategories().first())
        assertEquals(0, database.rawRows("SELECT 1 FROM collapsed_categories WHERE category_id = 'fitness'").size)
    }

    @Test
    fun deletingAnUnusedCategoryRemovesItsCollapseRow() = runTest {
        RoomPlannerPreferences(database).setCategoryCollapsed(CategoryId("shopping"), true)

        categories.deleteCategoryAsShown(CategoryId("shopping"), null)

        assertEquals(0, database.count("collapsed_categories"))
    }

    private suspend fun storeBaseline(fields: String) = database.rawExecute(
        "INSERT OR REPLACE INTO editor_draft_baseline (id, target_task_id, field_values, items) VALUES (1, 't', '$fields', '[\"fitness\"]')",
    )

    private suspend fun baseline() = database.rawRows("SELECT field_values, items FROM editor_draft_baseline").single()

    /** C-11: the values an open editor started from follow the task's own category, so the delete is no foreign edit. */
    @Test
    fun aDeleteMovesTheCategoryOfTheDraftBaseline() = runTest {
        storeBaseline("""{"title":"fitness","category_id":"fitness","notes":null,"due_date":"2026-12-08"}""")
        assertIs<DeleteCategoryResult.CategoryDeleted>(categories.deleteCategoryAsShown(events, random))
        assertEquals("""{"title":"fitness","category_id":"fitness","notes":null,"due_date":"2026-12-08"}""", baseline()[0], "another category")

        assertIs<DeleteCategoryResult.CategoryDeleted>(categories.deleteCategoryAsShown(fitness, random))
        assertEquals("""{"title":"fitness","category_id":"random","notes":null,"due_date":"2026-12-08"}""", baseline()[0])
        assertEquals("""["fitness"]""", baseline()[1], "only the category field moves")
    }

    @Test
    fun anUnreadableBaselineStaysAndNeverBlocksADelete() = runTest {
        listOf("not json", "[1]", """{"category_id":{"id":"fitness"}}""", """{"category_id":null}""", "{}").forEach { fields ->
            storeBaseline(fields)
            val name = CategoryId("c")
            categories.createCategory(name, "C", app.dayflow.task.CategoryIcon.LABEL, app.dayflow.task.CategoryColor.TEAL.paint)
            assertIs<DeleteCategoryResult.CategoryDeleted>(categories.deleteCategoryAsShown(name, random))
            assertEquals(fields, baseline()[0])
        }
        storeBaseline("not json")
        assertIs<DeleteCategoryResult.CategoryDeleted>(categories.deleteCategoryAsShown(fitness, random))
        assertEquals("not json", baseline()[0])
    }

    @Test
    fun aFailureInsideTheDeleteRollsEverythingBack() = runTest {
        val tasks = populate()
        RoomEditorDraftStore(database).save(editDraft(tasks.getValue("weekly")))
        // After the draft: its save replaces the baseline (V3-13).
        storeBaseline("""{"category_id":"fitness"}""")
        RoomPlannerPreferences(database).setCategoryCollapsed(fitness, true)
        val before = dumpAll()
        val categoriesBefore = database.rawRows("SELECT * FROM categories ORDER BY id")
        val collapsedBefore = database.rawRows("SELECT * FROM collapsed_categories")
        database.rawExecute(
            "CREATE TRIGGER fail_category_delete BEFORE DELETE ON categories BEGIN SELECT RAISE(ABORT, 'forced failure'); END",
        )

        assertFails { categories.deleteCategoryAsShown(fitness, random) }

        assertEquals(before, dumpAll(), "the reassignments before the failing delete were rolled back")
        assertEquals(categoriesBefore, database.rawRows("SELECT * FROM categories ORDER BY id"))
        assertEquals(collapsedBefore, database.rawRows("SELECT * FROM collapsed_categories"))
        assertEquals("""{"category_id":"fitness"}""", baseline()[0])
    }

    @Test
    fun aFailureAfterTheCategoryRowIsDeletedRollsEverythingBackToo() = runTest {
        populate()
        val before = dumpAll()
        val categoriesBefore = database.rawRows("SELECT * FROM categories ORDER BY id")
        database.rawExecute(
            "CREATE TRIGGER fail_after_delete AFTER DELETE ON categories BEGIN SELECT RAISE(ABORT, 'forced failure'); END",
        )

        assertFails { categories.deleteCategoryAsShown(fitness, random) }

        assertEquals(before, dumpAll())
        assertEquals(categoriesBefore, database.rawRows("SELECT * FROM categories ORDER BY id"))
    }

    /** Schema 15: a delete renumbers nothing, so an update of any other category would abort it here. */
    @Test
    fun aDeleteWritesNoOtherCategory() = runTest {
        val others = database.rawRows("SELECT * FROM categories WHERE id != 'shopping' ORDER BY id")
        database.rawExecute(
            "CREATE TRIGGER no_update BEFORE UPDATE ON categories BEGIN SELECT RAISE(ABORT, 'a category was updated'); END",
        )

        assertIs<DeleteCategoryResult.CategoryDeleted>(categories.deleteCategoryAsShown(CategoryId("shopping"), null))

        assertEquals(others, database.rawRows("SELECT * FROM categories ORDER BY id"))
    }

    @Test
    fun generationAfterTheDeleteCreatesOccurrencesInTheReplacementCategory() = runTest {
        val tasks = populate()
        val seriesId = assertNotNull(tasks.getValue("series").occurrence).seriesId.value
        val rowsBefore = database.rawRows("SELECT id FROM tasks WHERE series_id = '$seriesId'").size

        categories.deleteCategoryAsShown(fitness, events)
        harness.prepare("2026-12-07", "2026-12-27")

        val after = database.rawRows("SELECT category_id FROM tasks WHERE series_id = '$seriesId'").map { it.single() }
        assertTrue(after.size > rowsBefore, "later occurrences were generated: $rowsBefore -> ${after.size}")
        assertEquals(setOf("events"), after.toSet())
        assertEquals(listOf("events"), database.rawRows("SELECT category_id FROM task_series WHERE id = '$seriesId'").map { it.single() })
    }

    @Test
    fun afterTheDeleteTasksCannotBeCreatedEditedOrScheduledInTheDeletedCategory() = runTest {
        val tasks = populate()
        categories.deleteCategoryAsShown(fitness, random)
        val lists = ListRepository(database, harness.clock)
        val list = assertIs<app.dayflow.lists.ListCreated>(lists.createList("More", ListKind.LIST)).list
        val item = assertIs<app.dayflow.lists.ItemAdded>(lists.addItem(list.id, "Pilates")).item

        val created = harness.repository.createTask(fitnessDraft("New"), harness.clock.today(), TaskId.random())
        val edited = harness.repository.editTask(
            tasks.getValue("weekly").id,
            fitnessDraft("Weekly run"),
            today = harness.clock.today(),
        )
        val scheduled = lists.scheduleItem(item.id, fitness, week)

        assertEquals(listOf(TaskInputError.CategoryUnknown(fitness)), assertIs<TaskInputRejected>(created).errors)
        assertEquals(listOf(TaskInputError.CategoryUnknown(fitness)), assertIs<TaskInputRejected>(edited).errors)
        assertEquals(app.dayflow.lists.CategoryUnknown(item.id, fitness), scheduled)
    }

    // F001: the delete carries the usage the user confirmed and refuses a stale one.

    @Test
    fun aStaleConfirmationWithAReplacementWritesNothingAndReturnsTheCurrentUsage() = runTest {
        populate()
        val confirmed = assertNotNull(categories.categoryUsage(fitness))
        harness.create(fitnessDraft("Added after the dialog opened"))
        val before = dumpAll()
        val categoriesBefore = database.rawRows("SELECT * FROM categories ORDER BY id")

        val result = categories.deleteCategory(fitness, confirmed, random)

        val changed = assertIs<DeleteCategoryResult.ImpactChanged>(result)
        assertEquals(confirmed.copy(tasks = confirmed.tasks + 1), changed.usage)
        assertEquals(before, dumpAll(), "nothing was reassigned")
        assertEquals(categoriesBefore, database.rawRows("SELECT * FROM categories ORDER BY id"))

        assertIs<DeleteCategoryResult.CategoryDeleted>(categories.deleteCategory(fitness, changed.usage, random))
    }

    @Test
    fun aDraftOnlyChangeIsCaughtByTheDeleteAndSeenByTheObserver() = runTest {
        harness.create(harness.draft(title = "Unrelated", categoryId = "events"))
        val confirmed = assertNotNull(categories.categoryUsage(fitness))
        assertEquals(CategoryUsage.NONE, confirmed)
        val target = harness.create(harness.draft(title = "Other", categoryId = "events"))
        val usageBefore = categories.observeCategoryUsage(fitness).first()
        RoomEditorDraftStore(database).save(editDraft(target, category = fitness, initial = events))

        assertEquals(CategoryUsage.NONE.copy(drafts = 1), categories.observeCategoryUsage(fitness).first())
        assertEquals(CategoryUsage.NONE, usageBefore)
        assertEquals(
            DeleteCategoryResult.ImpactChanged(CategoryUsage.NONE.copy(drafts = 1)),
            categories.deleteCategory(fitness, confirmed, null),
        )
        assertEquals(1, database.rawRows("SELECT id FROM categories WHERE id = 'fitness'").size)
    }

    @Test
    fun theUsageObserverEmitsNullOnceTheCategoryIsGone() = runTest {
        categories.deleteCategoryAsShown(fitness, null)

        assertEquals(null, categories.observeCategoryUsage(fitness).first())
    }
}
