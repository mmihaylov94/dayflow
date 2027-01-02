package app.dayflow.data

import app.dayflow.goals.GoalDraft
import app.dayflow.goals.GoalId
import app.dayflow.goals.GoalKind
import app.dayflow.lists.ItemAdded
import app.dayflow.lists.ItemScheduled
import app.dayflow.lists.ListCreated
import app.dayflow.lists.ListKind
import app.dayflow.task.CategoryColor
import app.dayflow.task.CategoryIcon
import app.dayflow.task.CategoryId
import app.dayflow.task.ChangeScope
import app.dayflow.task.ChecklistDraftItem
import app.dayflow.task.ChecklistItemDeleted
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.ConversionSource
import app.dayflow.task.DeadlineChoice
import app.dayflow.task.DeleteCategoryResult
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.RepeatEnd
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.SubtaskConverted
import app.dayflow.task.TaskChangeResult
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskDeleted
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.TaskPriority
import app.dayflow.task.TaskUpdated
import app.dayflow.task.WeekStart
import app.dayflow.task.paint
import app.dayflow.testing.TestClock
import app.dayflow.testing.deleteCategoryAsShown
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlinx.datetime.LocalTime

/**
 * One run through every kind of planner write, in a fixed order with fixed ids where the caller gives them: what the
 * tests of schema 16 compare with phase 1 (capture off) and with the group table (capture on). [step] wraps each write.
 */
internal suspend fun runPlannerScenario(
    database: DayflowDatabase,
    clock: TestClock,
    step: suspend (name: String, write: suspend () -> Unit) -> Unit,
) {
    val tasks = TaskRepository(database, clock)
    var listIds = 0
    val lists = ListRepository(database, clock) { "l-${++listIds}" }
    val categories = CategoryRepository(database, clock)
    val goals = GoalRepository(database, clock)
    val preferences = RoomPlannerPreferences(database)
    val today = date("2026-12-07")
    val week = weekOf("2026-12-07")

    suspend fun write(name: String, block: suspend () -> Unit) {
        clock.advanceBy(1.minutes)
        step(name, block)
    }

    fun items(prefix: String, vararg titles: String) = titles.map { ChecklistDraftItem(ChecklistItemId("$prefix-$it"), it) }
    fun draft(title: String, due: String? = null, category: String = "garden", inWeek: WeekStart? = week) =
        TaskDraft(title, CategoryId(category), null, inWeek, due?.let(::date))
    fun TaskDraft.checklist(items: List<ChecklistDraftItem>) = copy(contentMode = TaskContentMode.CHECKLIST, notes = null, checklist = items)
    fun updated(result: Any) = assertIs<TaskUpdated>(result).task
    suspend fun on(day: String) = checkNotNull(
        tasks.getTask(TaskId(database.rawRows("SELECT id FROM tasks WHERE occurrence_date = '$day' AND title LIKE 'Vitamins%'").single()[0]!!)),
    )

    write("create category") { categories.createCategory(CategoryId("garden"), "Garden", CategoryIcon.LABEL, CategoryColor.TEAL.paint) }
    write("edit category") { categories.updateCategory(CategoryId("garden"), "Yard", CategoryIcon.WORK, CategoryColor.CORAL.paint) }
    write("move category") { categories.moveCategory(CategoryId("garden"), 1) }
    write("create goal") { goals.createGoal(GoalDraft("Run", GoalKind.NUMERIC, "50", "km", "5"), GoalId("g-run")) }
    write("create second goal") { goals.createGoal(GoalDraft("Read", GoalKind.LINKED_TASKS, "3"), GoalId("g-read")) }
    write("edit goal") { goals.editGoal(GoalId("g-run"), GoalDraft("Run", GoalKind.NUMERIC, "60", "km", "7.5")) }

    write("create task") { assertIs<TaskCreated>(tasks.createTask(draft("Pay rent", "2026-12-08").copy(notes = "Bank", goalId = GoalId("g-read")), today, TaskId("t-rent"))) }
    write("create checklist task") { assertIs<TaskCreated>(tasks.createTask(draft("Pack").checklist(items("p", "Passport", "Charger", "Tickets")), today, TaskId("t-pack"))) }
    write("create backlog task") { assertIs<TaskCreated>(tasks.createTask(draft("Someday", inWeek = null), today, TaskId("t-some"))) }
    write("edit title") { updated(tasks.editTask(TaskId("t-some"), draft("Some day", inWeek = null), ChangeScope.THIS_OCCURRENCE, today)) }
    write("edit nothing") { tasks.editTask(TaskId("t-some"), draft("Some day", inWeek = null), ChangeScope.THIS_OCCURRENCE, today) }
    write("edit planned time") {
        updated(tasks.editTask(TaskId("t-rent"), draft("Pay rent", "2026-12-08").copy(notes = "Bank", goalId = GoalId("g-read"), plannedTime = LocalTime(9, 0)), ChangeScope.THIS_OCCURRENCE, today))
    }
    write("switch to checklist") { updated(tasks.editTask(TaskId("t-some"), draft("Some day", inWeek = null).checklist(items("s", "One", "Two")), ChangeScope.THIS_OCCURRENCE, today)) }
    write("edit checklist") { updated(tasks.editTask(TaskId("t-pack"), draft("Pack").checklist(items("p", "Tickets", "Passport", "Snacks")), ChangeScope.THIS_OCCURRENCE, today)) }
    write("move week") { tasks.moveTasks(setOf(TaskId("t-some"), TaskId("t-pack")), week.next(), emptyMap()) }
    write("move with day") { tasks.moveTasks(setOf(TaskId("t-rent")), week.next(), mapOf(TaskId("t-rent") to DeadlineChoice.SetTo(date("2026-12-15")))) }

    write("tick") { tasks.setChecklistItemChecked(ChecklistItemId("p-Passport"), true) }
    write("clone subtask") { tasks.cloneChecklistItem(ChecklistItemId("p-Snacks"), ChecklistItemId("p-copy")) }
    var deleted: ChecklistItemDeleted? = null
    write("delete subtask") { deleted = assertIs(tasks.deleteChecklistItem(ChecklistItemId("p-Snacks"))) }
    write("restore subtask") { tasks.restoreChecklistItem(checkNotNull(deleted).deleted) }
    write("complete all") { updated(tasks.completeTask(TaskId("t-pack"), OpenSubtaskChoice.COMPLETE_ALL)) }
    write("untick reopens") { tasks.setChecklistItemChecked(ChecklistItemId("p-Passport"), false) }
    write("complete keeping open") { updated(tasks.completeTask(TaskId("t-pack"), OpenSubtaskChoice.KEEP_OPEN)) }
    write("reopen task only") { updated(tasks.reopenTask(TaskId("t-pack"))) }
    write("complete all again") { updated(tasks.completeTask(TaskId("t-pack"), OpenSubtaskChoice.COMPLETE_ALL)) }
    write("reopen with subtasks") { updated(tasks.reopenTask(TaskId("t-pack"))) }
    write("tick first of two") { tasks.setChecklistItemChecked(ChecklistItemId("s-One"), true) }
    write("last tick completes") { tasks.setChecklistItemChecked(ChecklistItemId("s-Two"), true) }
    write("convert subtask") {
        assertTrue(assertIs<SubtaskConverted>(tasks.convertSubtaskToTask(ConversionSource(ChecklistItemId("p-copy"), TaskId("t-pack")), draft("Snacks"), today, TaskId("t-snacks"))).sourceRemoved)
    }
    write("convert a vanished subtask") {
        tasks.convertSubtaskToTask(ConversionSource(ChecklistItemId("p-copy"), TaskId("t-pack")), draft("Snacks again"), today, TaskId("t-again"))
    }

    val vitamins = draft("Vitamins", "2026-12-07").checklist(items("v", "D3", "Zinc"))
        .copy(repeat = RepeatSchedule(RepeatRule.DAILY), reminderAt = at("2026-12-07T08:00"), priority = TaskPriority.HIGH)
    write("create series") { assertIs<TaskCreated>(tasks.createTask(vitamins, today, TaskId("t-vit"))) }
    write("generate") { tasks.prepareOccurrences(today, date("2026-12-20")) }
    write("generate again") { tasks.prepareOccurrences(today, date("2026-12-20")) }
    var occurrence = on("2026-12-18")
    write("link goal") { goals.linkTask(GoalId("g-read"), occurrence.id) }
    write("unlink goal") { goals.unlinkTask(TaskId("t-rent")) }
    write("complete occurrence") { updated(tasks.completeTask(on("2026-12-09").id, OpenSubtaskChoice.COMPLETE_ALL)) }
    write("delete occurrence") { assertIs<TaskDeleted>(tasks.deleteTask(on("2026-12-10").id)) }
    occurrence = on("2026-12-14")
    write("split series") {
        val edit = TaskDraft("Vitamins and tea", CategoryId("garden"), null, occurrence.weekStart, occurrence.dueDate, RepeatSchedule(RepeatRule.DAILY), occurrence.reminderAt)
            .checklist(items("w", "D3", "Tea")).copy(priority = TaskPriority.LOW)
        updated(tasks.editTask(occurrence.id, edit, ChangeScope.THIS_AND_FOLLOWING, today))
    }
    occurrence = on("2026-12-19")
    fun plain() = TaskDraft("Vitamins and tea", CategoryId("garden"), "Now notes", occurrence.weekStart, occurrence.dueDate, null, occurrence.reminderAt)
    write("stop series") { updated(tasks.editTask(occurrence.id, plain(), ChangeScope.THIS_AND_FOLLOWING, today)) }
    write("restart series") {
        updated(tasks.editTask(occurrence.id, plain().copy(repeat = RepeatSchedule(RepeatRule.DAILY), repeatEnd = RepeatEnd.AfterCount(9)), ChangeScope.THIS_AND_FOLLOWING, today))
    }
    write("generate the restarted series") { tasks.prepareOccurrences(today, date("2027-01-03")) }
    write("delete following") { assertIs<TaskDeleted>(tasks.deleteTask(on("2026-12-23").id, ChangeScope.THIS_AND_FOLLOWING)) }
    write("add a repeat") {
        updated(tasks.editTask(TaskId("t-snacks"), draft("Snacks", "2026-12-08").copy(repeat = RepeatSchedule(RepeatRule.WEEKLY)), ChangeScope.THIS_OCCURRENCE, today))
    }

    var list = ""
    write("create list") { list = assertIs<ListCreated>(lists.createList("Errands", ListKind.LIST)).list.id.value }
    val ids = mutableListOf<app.dayflow.lists.ListItemId>()
    write("add item") { ids += assertIs<ItemAdded>(lists.addItem(app.dayflow.lists.ListId(list), "Post office")).item.id }
    write("add second item") { ids += assertIs<ItemAdded>(lists.addItem(app.dayflow.lists.ListId(list), "Pharmacy")).item.id }
    write("rename list") { lists.renameList(app.dayflow.lists.ListId(list), "Town") }
    write("edit item") { lists.editItem(ids[0], "Post") }
    write("move item") { lists.moveItem(ids[1], 0) }
    write("check item") { lists.setItemChecked(ids[1], true) }
    var scheduled = TaskId("")
    write("schedule item") { scheduled = assertIs<ItemScheduled>(lists.scheduleItem(ids[0], CategoryId("garden"), week)).task.id }
    write("check linked item") { lists.setItemChecked(ids[0], true) }
    write("import titles") { lists.addFromTasks(app.dayflow.lists.ListId(list), setOf(TaskId("t-rent"), TaskId("t-pack"))) }
    write("delete linked task") { assertIs<TaskDeleted>(tasks.deleteTask(scheduled)) }
    write("delete item") { lists.deleteItem(ids[1]) }
    write("delete task with subtasks") { assertIs<TaskDeleted>(tasks.deleteTask(TaskId("t-pack"))) }
    write("delete list") { lists.deleteList(app.dayflow.lists.ListId(list)) }

    write("hide completed") { preferences.setShowCompleted(false) }
    write("collapse category") { preferences.setCategoryCollapsed(CategoryId("garden"), true) }
    write("delete goal") { assertTrue(goals.deleteGoal(GoalId("g-read"))) }
    write("delete unused category") { assertIs<DeleteCategoryResult.CategoryDeleted>(categories.deleteCategoryAsShown(CategoryId("events"), null)) }
    write("delete category") { assertIs<DeleteCategoryResult.CategoryDeleted>(categories.deleteCategoryAsShown(CategoryId("garden"), CategoryId("random"))) }
}
