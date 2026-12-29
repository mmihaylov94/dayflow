package app.dayflow.sync.conflict

import app.dayflow.data.TestDatabases
import app.dayflow.lists.ItemScheduled
import app.dayflow.lists.ItemsImported
import app.dayflow.lists.ListId
import app.dayflow.lists.ListItemId
import app.dayflow.sync.RowKey
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.SyncEntity.LIST_ITEM
import app.dayflow.sync.SyncEntity.TASK
import app.dayflow.sync.SyncEntity.TASK_ITEM
import app.dayflow.sync.push.UnitChange
import app.dayflow.sync.rows.BUY
import app.dayflow.sync.rows.CHECKLIST_TASK
import app.dayflow.sync.rows.CREATE
import app.dayflow.sync.rows.ERRANDS
import app.dayflow.sync.rows.NOTES_TASK
import app.dayflow.sync.rows.SEND
import app.dayflow.sync.rows.SERIES
import app.dayflow.sync.rows.SUBTASK
import app.dayflow.sync.rows.UPDATE
import app.dayflow.sync.rows.category
import app.dayflow.sync.rows.gone
import app.dayflow.sync.rows.json
import app.dayflow.sync.rows.key
import app.dayflow.sync.rows.live
import app.dayflow.sync.rules.isSet
import app.dayflow.task.CategoryId
import app.dayflow.task.ChangeScope
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.ConversionSource
import app.dayflow.task.EditTaskResult
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskDeleted
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.TaskUpdated
import app.dayflow.task.SubtaskConverted
import app.dayflow.task.WeekStart
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Every kind of change that can be refused as a whole is made again by the operation it came from. */
@RunWith(RobolectricTestRunner::class)
class ApplyAgainTest {
    private val databases = TestDatabases()
    private val week = WeekStart.containing(TODAY)
    private val daily = RepeatSchedule(RepeatRule.DAILY)

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private fun draft(title: String) = TaskDraft(title, CategoryId("work_tasks"), null, week, TODAY)

    /** The server refuses the one group that waits; the device then shows the account's rows and an entry of [type]. */
    private suspend fun ResolverScene.refused(type: String, code: String = "group_conflict") {
        refuseGroups(code)
        assertEquals(ConflictKind.SERIES to type, details().let { it.kind to it.change?.type })
        assertEquals(emptyList(), scene.differences())
    }

    private suspend fun ResolverScene.appliesAgain(choice: OpenSubtaskChoice? = null) {
        done(ConflictAction.APPLY_AGAIN, choice)
        assertSettles()
    }

    @Test
    fun seriesCreate() = databases.resolving {
        assertIs<TaskCreated>(tasks.createTask(draft("Water").copy(repeat = daily).withItems("Cans"), TODAY, TaskId(key(TASK, 101).id)))
        refused("series_create")
        assertNull(planner.row(key(TASK, 101)))
        appliesAgain()
        assertEquals(1, onServer(SyncEntity.TASK_SERIES, "Water").size)
        assertTrue(onServer(TASK_ITEM, "Cans").isNotEmpty())
    }

    @Test
    fun seriesEnable() = databases.resolving {
        assertIs<TaskUpdated>(tasks.editTask(TaskId(NOTES_TASK.id), draft(task(NOTES_TASK)).copy(repeat = daily), ChangeScope.THIS_OCCURRENCE, TODAY))
        refused("series_enable")
        account.edit(NOTES_TASK, "title" to "Theirs")
        scene.pull()
        appliesAgain()
        assertEquals(json("Theirs"), scene.onServer(NOTES_TASK, "title"), "what the user did not change stays the other device's")
        assertNotEquals(NONE, scene.onServer(NOTES_TASK, "series_id"))
    }

    private suspend fun ResolverScene.editFollowing(key: RowKey, change: (TaskDraft) -> TaskDraft) =
        assertIs<TaskUpdated>(tasks.editTask(TaskId(key.id), change(draft(task(key))), ChangeScope.THIS_AND_FOLLOWING, TODAY))

    @Test
    fun seriesSplit() = databases.resolving {
        val occurrence = occurrence("2027-01-06")
        editFollowing(occurrence) { it.copy(title = "Mine") }
        refused("series_split")
        assertEquals(ChangeScope.THIS_AND_FOLLOWING, details().change?.scope)
        appliesAgain()
        assertEquals(json("2027-01-05"), scene.onServer(SERIES, "until_date"))
        assertEquals(1, onServer(SyncEntity.TASK_SERIES, "Mine").size)
    }

    @Test
    fun seriesStop() = databases.resolving {
        val occurrence = occurrence("2027-01-06")
        editFollowing(occurrence) { it.copy(repeat = null) }
        refused("series_stop")
        appliesAgain()
        assertEquals(json("2027-01-06"), scene.onServer(SERIES, "until_date"))
    }

    @Test
    fun seriesDeleteFollowing() = databases.resolving {
        val occurrence = occurrence("2027-01-06")
        assertIs<TaskDeleted>(tasks.deleteTask(TaskId(occurrence.id), ChangeScope.THIS_AND_FOLLOWING))
        refused("series_delete_following")
        appliesAgain()
        assertTrue(scene.isDeletedOnServer(occurrence))
        assertEquals(json("2027-01-05"), scene.onServer(SERIES, "until_date"))
    }

    /** M13: only the user can say what the change means for the other device's repeat. */
    @Test
    fun aChangedChainOpensTheEditorWithTheChange() = databases.resolving {
        val occurrence = occurrence("2027-01-06")
        editFollowing(occurrence) { it.copy(title = "Mine", repeat = RepeatSchedule(RepeatRule.WEEKLY)) }
        refused("series_split", "chain_changed")
        val editor = assertIs<ResolveOutcome.OpenEditor>(choose(ConflictAction.APPLY_AGAIN))
        assertEquals(listOf(occurrence.id, "Mine", RepeatRule.WEEKLY), listOf(editor.taskId, editor.draft.title, editor.draft.repeat?.rule))
        assertEquals(ChangeScope.THIS_AND_FOLLOWING, editor.scope)
        assertEquals(emptyList(), waiting())
        resolver.closeWith<EditTaskResult>(editor.conflictId, { it is TaskUpdated }) {
            tasks.editTask(TaskId(occurrence.id), editor.draft, checkNotNull(editor.scope), TODAY)
        }
        assertSettles()
        assertEquals(1, onServer(SyncEntity.TASK_SERIES, "Mine").size)
    }

    @Test
    fun contentSwitch() = databases.resolving {
        assertIs<TaskUpdated>(tasks.editTask(TaskId(NOTES_TASK.id), draft(task(NOTES_TASK)).withItems("One", "Two"), ChangeScope.THIS_OCCURRENCE, TODAY))
        refused("content_switch")
        appliesAgain()
        assertEquals(json("checklist"), scene.onServer(NOTES_TASK, "content_mode"))
        assertEquals(1, onServer(TASK_ITEM, "Two").size)
    }

    private suspend fun ResolverScene.convert() {
        val source = ConversionSource(ChecklistItemId(SUBTASK.id), TaskId(CHECKLIST_TASK.id))
        assertIs<SubtaskConverted>(tasks.convertSubtaskToTask(source, draft("Step alone"), TODAY, TaskId(key(TASK, 101).id)))
        refused("subtask_convert")
    }

    @Test
    fun subtaskConvert() = databases.resolving {
        convert()
        appliesAgain()
        assertTrue(scene.isDeletedOnServer(SUBTASK))
        assertEquals(1, onServer(TASK, "Step alone").size)
    }

    @Test
    fun aConversionWithoutItsSubtaskStillMakesTheTask() = databases.resolving {
        convert()
        account.commit(gone(SUBTASK, 0))
        scene.pull()
        appliesAgain()
        assertEquals(1, onServer(TASK, "Step alone").size)
    }

    @Test
    fun itemSchedule() = databases.resolving {
        assertIs<ItemScheduled>(lists.scheduleItem(ListItemId(BUY.id), CategoryId("work_tasks"), week))
        refused("item_schedule")
        assertNull(planner.value(BUY, "linked_task_id"))
        appliesAgain()
        assertEquals(json(onServer(TASK, "Buy").single().key.id), scene.onServer(BUY, "linked_task_id"))
    }

    /** The question about open subtasks comes again. */
    @Test
    fun completeAsksAgain() = databases.resolving {
        assertIs<TaskUpdated>(tasks.completeTask(TaskId(CHECKLIST_TASK.id), OpenSubtaskChoice.COMPLETE_ALL))
        refused("complete")
        assertEquals(ResolveOutcome.NeedsSubtaskChoice(1, 1), choose(ConflictAction.APPLY_AGAIN))
        appliesAgain(OpenSubtaskChoice.COMPLETE_ALL)
        assertNotEquals(NONE, scene.onServer(SUBTASK, "checked_at"))
    }

    @Test
    fun reopen() = databases.resolving {
        tasks.completeTask(TaskId(CHECKLIST_TASK.id), OpenSubtaskChoice.COMPLETE_ALL)
        scene.pushAll()
        assertIs<TaskUpdated>(tasks.reopenTask(TaskId(CHECKLIST_TASK.id)))
        refused("reopen")
        appliesAgain()
        assertEquals(NONE to NONE, scene.onServer(CHECKLIST_TASK, "completed_at") to scene.onServer(SUBTASK, "checked_at"))
    }

    /** An ID that was deleted meanwhile is not used again, and the subtasks follow the new one. */
    @Test
    fun taskCreate() = databases.resolving(limit = 2) {
        val id = key(TASK, 101)
        val draft = draft("Trip").withItems("Passport", "Charger")
        assertIs<TaskCreated>(tasks.createTask(draft, TODAY, TaskId(id.id)))
        refused("task_create")
        account.commit(gone(id, 0), gone(RowKey(TASK_ITEM, draft.checklist[1].id.value), 0))
        scene.pull()
        appliesAgain()
        val task = onServer(TASK, "Trip").single()
        assertNotEquals(id, task.key)
        assertEquals(json(task.key.id), onServer(TASK_ITEM, "Charger").single().values["task_id"])
        assertEquals(draft.checklist[0].id.value, onServer(TASK_ITEM, "Passport").single().key.id)
    }

    @Test
    fun taskSave() = databases.resolving(limit = 2) {
        val edited = draft(task(CHECKLIST_TASK)).let { it.copy(title = "Mine", checklist = it.checklist + checklist("Two", "Three")) }
        assertIs<TaskUpdated>(tasks.editTask(TaskId(CHECKLIST_TASK.id), edited, ChangeScope.THIS_OCCURRENCE, TODAY))
        refused("task_save")
        account.edit(SUBTASK, "title" to "Theirs")
        scene.pull()
        appliesAgain()
        assertEquals(listOf("Theirs", "Two", "Three"), draft(task(CHECKLIST_TASK)).checklist.map { it.title })
        assertEquals(json("Mine"), scene.onServer(CHECKLIST_TASK, "title"))
    }

    private suspend fun ResolverScene.import() {
        assertIs<ItemsImported>(lists.addFromTasks(ListId(ERRANDS.id), setOf(TaskId(NOTES_TASK.id), TaskId(CHECKLIST_TASK.id))))
        refused("items_import")
    }

    @Test
    fun itemsImport() = databases.resolving(limit = 1) {
        import()
        appliesAgain()
        assertEquals(1 to 1, onServer(LIST_ITEM, "Prepare").size to onServer(LIST_ITEM, "Confirm").size)
    }

    /** A large import names no tasks, and a task can be gone by now: the titles are still in the change. */
    @Test
    fun itemsImportWithoutItsTasks() = databases.resolving(limit = 1) {
        import()
        account.commit(gone(NOTES_TASK, 0))
        scene.pull()
        appliesAgain()
        assertEquals(1 to 1, onServer(LIST_ITEM, "Prepare").size to onServer(LIST_ITEM, "Confirm").size)
    }

    @Test
    fun itemsUntick() = databases.resolving {
        account.edit(SUBTASK, "checked_at" to "2027-01-04T07:00:00.000Z")
        scene.pull()
        asked("items_untick", "taskId" to CHECKLIST_TASK.id, "itemId" to SUBTASK.id, key = SUBTASK)
        done(ConflictAction.APPLY_AGAIN)
        assertEquals(listOf("update 6 checked @2"), waiting())
        assertSettles()
    }

    @Test
    fun reorderOfAList() = databases.resolving {
        asked("reorder", "itemId" to SEND.id, "toIndex" to 0, key = SEND)
        done(ConflictAction.APPLY_AGAIN)
        assertEquals(listOf("update 12 sort_key @1"), waiting())
        assertSettles()
    }

    /** The place is limited to the rows there are now. */
    @Test
    fun reorderOfCategories() = databases.resolving {
        account.commit(live(category("events"), 0, "name" to "Events", "sort_key" to "b"))
        scene.pull()
        asked("reorder", "categoryId" to "work_tasks", "toIndex" to 9, key = category("work_tasks"))
        done(ConflictAction.APPLY_AGAIN)
        assertEquals("work_tasks", database.categoryDao().findAll().last().id)
        assertSettles()
    }

    @Test
    fun reorderThatAddedASubtask() = databases.resolving {
        val item = key(TASK_ITEM, 90)
        account.commit(gone(item, 0))
        scene.pull()
        val values = live(item, 0, "task_id" to CHECKLIST_TASK.id, "title" to "Copy", "sort_key" to "w").values
        asked("reorder", "taskId" to CHECKLIST_TASK.id, "itemId" to item.id, "toIndex" to 0, ops = listOf(IntendedOp(item, CREATE, values = values)), key = item)
        appliesAgain()
        assertEquals(listOf("Copy", "Step"), draft(task(CHECKLIST_TASK)).checklist.map { it.title })
        assertNotEquals(item, onServer(TASK_ITEM, "Copy").single().key)
    }

    @Test
    fun occurrenceGenerate() = databases.resolving {
        asked("occurrence_generate", "taskId" to key(TASK, 101).id, "seriesId" to SERIES.id, "occurrenceDate" to "2027-01-05", key = SERIES)
        appliesAgain()
        assertNotNull(planner.row(occurrenceOn("2027-01-05")))
        assertEquals("2027-01-05", planner.value(SERIES, "generated_through"))
    }

    /** What has no operation of its own is written as it was. */
    @Test
    fun aChangeOfAnUnknownTypeIsMadeRowByRow() = databases.resolving {
        val item = key(LIST_ITEM, 90)
        val ops = listOf(
            IntendedOp(item, CREATE, values = live(item, 0, "title" to "New", "sort_key" to "w").values),
            IntendedOp(BUY, UPDATE, mapOf("title" to UnitChange(json("Buy"), json("Mine")))),
        )
        asked("from_the_future", ops = ops, key = BUY)
        done(ConflictAction.APPLY_AGAIN)
        assertEquals(setOf("update 11 title @1", "create 90"), waiting().toSet())
        assertSettles()
    }

    @Test
    fun discardLeavesTheAccountsVersion() = databases.resolving {
        tasks.completeTask(TaskId(CHECKLIST_TASK.id), OpenSubtaskChoice.COMPLETE_ALL)
        refused("complete")
        done(ConflictAction.DISCARD)
        assertEquals(emptyList(), waiting())
        assertSettles()
        assertEquals(false, (account.rows.getValue(CHECKLIST_TASK) as app.dayflow.sync.ServerRow.Live).values.isSet("completed_at"))
    }

    /** No change is made on a row that is gone, and Discard closes each of them. */
    @Test
    fun aMissingRowOnlyOffersDiscard() = databases.resolving {
        val gone = key(TASK, 77).id
        listOf(
            "task_save" to "taskId", "content_switch" to "taskId", "series_enable" to "taskId", "series_split" to "taskId", "series_stop" to "taskId",
            "series_delete_following" to "taskId", "complete" to "taskId", "reopen" to "taskId", "items_import" to "listId", "items_untick" to "itemId",
            "reorder" to "itemId", "reorder" to "categoryId", "occurrence_generate" to "seriesId", "item_schedule" to "itemId",
        ).forEach { (type, column) ->
            asked(type, column to gone, "toIndex" to 0, "categoryId" to if (column == "itemId" && type == "reorder") null else gone.takeIf { column == "categoryId" } ?: "work_tasks".takeIf { type == "item_schedule" }, "weekStart" to "2027-01-04", "occurrenceDate" to "2027-01-05", key = key(TASK, 77))
            assertEquals(listOf(ConflictAction.DISCARD), details().actions, type)
            assertEquals(ResolveOutcome.RowMissing, choose(ConflictAction.APPLY_AGAIN), type)
            done(ConflictAction.DISCARD)
        }
        assertEquals(emptyList(), waiting())
    }
}
