package app.dayflow.sync.conflict

import app.dayflow.data.TestDatabases
import app.dayflow.goals.GoalId
import app.dayflow.lists.ListId
import app.dayflow.sync.SyncEntity.CATEGORY
import app.dayflow.sync.SyncEntity.LIST_ITEM
import app.dayflow.sync.SyncEntity.TASK
import app.dayflow.sync.rows.BUY
import app.dayflow.sync.rows.CHECKLIST_TASK
import app.dayflow.sync.rows.ERRANDS
import app.dayflow.sync.rows.GOAL
import app.dayflow.sync.rows.NOTES_TASK
import app.dayflow.sync.rows.SUBTASK
import app.dayflow.sync.rows.WORK
import app.dayflow.sync.rows.category
import app.dayflow.sync.rows.gone
import app.dayflow.sync.rows.json
import app.dayflow.sync.rows.key
import app.dayflow.sync.rows.live
import app.dayflow.sync.rows.values
import app.dayflow.task.CategoryId
import app.dayflow.task.ChangeScope
import app.dayflow.task.DeleteCategoryResult
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.TaskId
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The one action of each notice, and Dismiss. */
@RunWith(RobolectricTestRunner::class)
class NoticeChoicesTest {
    private val databases = TestDatabases()

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    /** The server refused the delete, so the rows are back and a notice says so. */
    private suspend fun ResolverScene.notDeleted() {
        refuseGroups("group_conflict")
        assertEquals(listOf(ConflictAction.DELETE_AGAIN, ConflictAction.DISMISS), details().actions)
    }

    @Test
    fun deleteAgainDeletesTheTask() = databases.resolving {
        tasks.deleteTask(TaskId(CHECKLIST_TASK.id), ChangeScope.THIS_OCCURRENCE)
        notDeleted()
        done(ConflictAction.DELETE_AGAIN)
        assertSettles()
        assertTrue(scene.isDeletedOnServer(CHECKLIST_TASK) && scene.isDeletedOnServer(SUBTASK))
    }

    @Test
    fun deleteAgainDeletesTheList() = databases.resolving {
        lists.deleteList(ListId(ERRANDS.id))
        notDeleted()
        done(ConflictAction.DELETE_AGAIN)
        assertSettles()
        assertTrue(scene.isDeletedOnServer(ERRANDS) && scene.isDeletedOnServer(BUY))
    }

    @Test
    fun deleteAgainDeletesTheGoal() = databases.resolving {
        goals.deleteGoal(GoalId(GOAL.id))
        notDeleted()
        done(ConflictAction.DELETE_AGAIN)
        assertSettles()
        assertTrue(scene.isDeletedOnServer(GOAL))
    }

    /** The category that was to take over is deleted itself by now, so its own replacement does. */
    @Test
    fun deleteAgainOfACategoryUsesTheReplacementThatIsValidNow() = databases.resolving {
        account.commit(live(category("events"), 0, "name" to "Events", "sort_key" to "b"), live(category("fitness"), 0, "name" to "Fitness", "sort_key" to "c"))
        scene.pull()
        val usage = checkNotNull(categories.categoryUsage(CategoryId("work_tasks")))
        assertIs<DeleteCategoryResult.CategoryDeleted>(categories.deleteCategory(CategoryId("work_tasks"), usage, CategoryId("fitness")))
        notDeleted()
        account.commit(gone(category("fitness"), 0, replacedBy = "events"))
        scene.pull()
        done(ConflictAction.DELETE_AGAIN)
        assertEquals("events", planner.value(NOTES_TASK, "category_id"))
        assertSettles()
        assertTrue(scene.isDeletedOnServer(WORK))
    }

    /** A delete without a group names only its row. */
    @Test
    fun deleteAgainOfASingleRow() = databases.resolving {
        account.edit(BUY, "title" to "Theirs")
        planner.delete(BUY)
        scene.push()
        scene.pull()
        assertEquals(ConflictKind.NOTICE to "changed", entry().let { it.kind to it.code })
        done(ConflictAction.DELETE_AGAIN)
        assertEquals(listOf("delete 11 @2"), waiting())
        assertSettles()
        assertTrue(scene.isDeletedOnServer(BUY))
    }

    @Test
    fun deleteAgainOfAMissingRowIsDone() = databases.resolving {
        asked("task_delete", "taskId" to key(TASK, 77).id, kind = ConflictKind.NOTICE, key = key(TASK, 77))
        assertEquals(listOf(ConflictAction.DISMISS), details().actions)
        done(ConflictAction.DELETE_AGAIN)
        assertEquals(emptyList(), waiting())
    }

    private val completed = values("completed_at" to "2027-01-04T07:00:00.000Z", "reopened_at" to null)
    private val open = values("completed_at" to null, "reopened_at" to "2027-01-04T07:30:00.000Z")

    @Test
    fun completeAgainAsksAboutOpenSubtasks() = databases.resolving {
        put(ConflictKind.NOTICE, "completion_changed", CHECKLIST_TASK, "completion", completed, open)
        assertEquals(ResolveOutcome.NeedsSubtaskChoice(1, 1), choose(ConflictAction.COMPLETE_AGAIN))
        done(ConflictAction.COMPLETE_AGAIN, OpenSubtaskChoice.KEEP_OPEN)
        assertSettles()
        assertNotEquals(NONE, scene.onServer(CHECKLIST_TASK, "completed_at"))
        assertEquals(NONE, scene.onServer(SUBTASK, "checked_at"))
    }

    @Test
    fun reopenReopens() = databases.resolving {
        account.edit(NOTES_TASK, "completed_at" to "2027-01-04T07:00:00.000Z")
        scene.pull()
        put(ConflictKind.NOTICE, "completion_changed", NOTES_TASK, "completion", open, completed)
        assertEquals(listOf(ConflictAction.REOPEN, ConflictAction.DISMISS), details().actions)
        done(ConflictAction.REOPEN)
        assertSettles()
        assertEquals(NONE, scene.onServer(NOTES_TASK, "completed_at"))
    }

    @Test
    fun aCompletionOfAMissingTaskIsOnlyDismissed() = databases.resolving {
        put(ConflictKind.NOTICE, "completion_changed", key(TASK, 77), "completion", completed, open)
        assertEquals(listOf(ConflictAction.DISMISS), details().actions)
        assertEquals(ResolveOutcome.RowMissing, choose(ConflictAction.COMPLETE_AGAIN))
        done(ConflictAction.DISMISS)
    }

    /** The deleted ID never comes back, and a name that is taken by now is numbered. */
    @Test
    fun recreateMakesTheCategoryAgain() = databases.resolving {
        val old = key(CATEGORY, 101)
        account.commit(gone(old, 0, replacedBy = "work_tasks"), live(category("events"), 0, "name" to "Garden", "sort_key" to "b"))
        scene.pull()
        val values = live(old, 0, "name" to "Garden", "color" to "teal", "sort_key" to "c").values
        put(ConflictKind.NOTICE, "category_deleted", old, snapshot = RowSnapshot(old, mapOf(old to values)))
        assertEquals(listOf(ConflictAction.RECREATE, ConflictAction.DISMISS), details().actions)
        done(ConflictAction.RECREATE)
        assertSettles()
        val category = onServer(CATEGORY, "Garden (2)").single()
        assertNotEquals(old, category.key)
        assertEquals(json("teal"), category.values["color"])
    }

    @Test
    fun deleteDuplicateDeletesTheOwnTask() = databases.resolving {
        val duplicate = key(TASK, 101)
        planner.create(duplicate, "title" to "Buy")
        scene.pushAll()
        put(ConflictKind.NOTICE, "link_taken", BUY, "linked_task_id", json(duplicate.id), json(NOTES_TASK.id))
        assertEquals(listOf(ConflictAction.DELETE_DUPLICATE, ConflictAction.DISMISS), details().actions)
        done(ConflictAction.DELETE_DUPLICATE)
        assertNull(planner.row(duplicate))
        assertSettles()
        assertTrue(scene.isDeletedOnServer(duplicate))
        assertEquals("Prepare", planner.value(NOTES_TASK, "title"))
    }

    @Test
    fun aMissingDuplicateIsDone() = databases.resolving {
        put(ConflictKind.NOTICE, "link_taken", key(LIST_ITEM, 77), "linked_task_id", json(key(TASK, 77).id), json(NOTES_TASK.id))
        assertEquals(listOf(ConflictAction.DISMISS), details().actions)
        done(ConflictAction.DELETE_DUPLICATE)
    }

    @Test
    fun dismissOnlyClosesTheNotice() = databases.resolving {
        put(ConflictKind.NOTICE, "name_taken", WORK, "name", json("Garden"), json("Garden (2)"))
        put(ConflictKind.NOTICE, "goal_deleted", NOTES_TASK, "goal_id", json(GOAL.id), NONE, id = "2")
        put(ConflictKind.NOTICE, "category_replaced", WORK, intent = values("count" to 4), id = "3")
        assertEquals(4, resolver.observeFirst().single { it.id == "3" }.count)
        repeat(3) {
            assertEquals(listOf(ConflictAction.DISMISS), resolver.observeFirst().first().actions)
            done(ConflictAction.DISMISS)
        }
        assertEquals(emptyList(), waiting())
        assertSettles()
    }
}
