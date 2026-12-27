package app.dayflow.data

import app.dayflow.planner.WeekContent
import app.dayflow.planner.WeeklyPlannerUiState
import app.dayflow.planner.WeeklyPlannerViewModel
import app.dayflow.planner.week
import app.dayflow.task.ChecklistDraftItem
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.TestCategories
import app.dayflow.testing.TestClock
import app.dayflow.testing.today
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.TimeZone
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * AC-SY13 (F001-1): the subtask the user moved in the editor is the one row an ordering save changes, from the real
 * editor through the real repository and draft store, with capture on. Read from the stored rows and the outbox.
 */
@RunWith(RobolectricTestRunner::class)
class MovedSubtaskReproTest {
    private val databases = TestDatabases()
    private val clock = TestClock(Instant.parse("2026-12-07T09:00:00Z"))
    private val main = Dispatchers.Default.limitedParallelism(1)
    private val scopes = mutableListOf<CoroutineScope>()
    private val taskId = TaskId("t")

    @AfterTest
    fun tearDown() {
        runBlocking { scopes.forEach { it.coroutineContext.job.cancelAndJoin() } }
        databases.closeAndDeleteAll()
    }

    private data class Row(val id: String, val key: String?, val updatedAt: String?, val rest: List<String?>)

    /** An editor and the scope that stands for its process. */
    private class Open(val database: DayflowDatabase, val vm: WeeklyPlannerViewModel, val scope: CoroutineScope)

    /** Subtasks a to d, a ticked and b from a template, captured from here on. */
    private suspend fun device(): DayflowDatabase {
        val database = databases.open(databases.newName())
        val tasks = TaskRepository(database, clock)
        val draft = TaskDraft(
            "Pack", TestCategories.RANDOM.id, null, week("2026-12-07"), contentMode = TaskContentMode.CHECKLIST,
            checklist = listOf(item("a"), item("b").copy(sourceListId = "list", sourceItemId = "item"), item("c"), item("d")),
        )
        assertIs<TaskCreated>(tasks.createTask(draft, clock.today(), taskId))
        tasks.setChecklistItemChecked(ChecklistItemId("a"), true)
        database.enableCapture()
        return database
    }

    private fun item(id: String) = ChecklistDraftItem(ChecklistItemId(id), "Item $id")

    private suspend fun DayflowDatabase.items(): List<Row> = rawRows(
        "SELECT id, sort_key, updated_at, title, checked_at, checked_by_completion, source_list_id, source_item_id " +
            "FROM task_checklist_items ORDER BY sort_key, id",
    ).map { Row(it[0]!!, it[1], it[2], it.drop(3)) }

    private suspend fun <T> WeeklyPlannerViewModel.onMain(action: WeeklyPlannerViewModel.() -> T): T = withContext(main) { action() }

    private suspend fun WeeklyPlannerViewModel.await(what: String, predicate: (WeeklyPlannerUiState) -> Boolean): Unit =
        withContext(Dispatchers.Default) {
            withTimeoutOrNull(15.seconds) { while (!onMain { predicate(uiState) }) delay(10.milliseconds) }
        } ?: throw AssertionError("Timed out waiting for $what")

    private suspend fun process(database: DayflowDatabase): Open {
        val scope = CoroutineScope(SupervisorJob() + main).also { scopes += it }
        val vm = withContext(main) {
            WeeklyPlannerViewModel(
                TaskRepository(database, clock), clock, { TimeZone.UTC }, RoomEditorDraftStore(database), FakeCategoryOperations(),
                FakePlannerPreferences(), scope,
            )
        }
        vm.await("the week") { it.content is WeekContent.Loaded }
        return Open(database, vm, scope)
    }

    private suspend fun editor(database: DayflowDatabase): Open {
        val open = process(database)
        val task = assertNotNull(TaskRepository(database, clock).getTask(taskId))
        open.vm.onMain { startEditing(task) }
        open.vm.await("the subtasks") { it.editor?.isChecklistLoaded == true }
        return open
    }

    private suspend fun Open.save() {
        clock.advanceBy(1.minutes)
        vm.onMain { save() }
        vm.await("the save") { it.editor == null }
        // The draft is cleared after the editor closed; a later process must not restore it.
        awaitDraft(database, null)
        scope.coroutineContext.job.cancelAndJoin()
    }

    /** Waits until the stored draft holds [order]; null is no draft. */
    private suspend fun awaitDraft(database: DayflowDatabase, order: String?) = withContext(Dispatchers.Default) {
        withTimeout(15.seconds) {
            while (RoomEditorDraftStore(database).load()?.items?.joinToString("") { it.id.value } != order) delay(10.milliseconds)
        }
    }

    private suspend fun DayflowDatabase.edit(change: WeeklyPlannerViewModel.() -> Unit) = editor(this).run {
        vm.onMain(change)
        save()
    }

    private fun WeeklyPlannerViewModel.move(id: String, to: Int) = moveSubtask(ChecklistItemId(id), to)

    /** That [after] differs from [before] in [id]'s key and update time only, and the outbox says the same. */
    private suspend fun DayflowDatabase.assertOnlyMoved(id: String, before: List<Row>, seq: Long) {
        val after = items()
        fun List<Row>.others() = filterNot { it.id == id }.sortedBy { it.id }
        assertEquals(before.others(), after.others(), "no other row's key or updated_at changes")
        val from = before.single { it.id == id }
        val to = after.single { it.id == id }
        assertNotEquals(from.key, to.key)
        assertEquals(from.rest, to.rest, "title, tick and source")
        val entry = outbox(seq).single()
        assertEquals(
            listOf("task_checklist_item", id, "update", "sort_key", from.key, to.key),
            listOf(entry.entity, entry.id, entry.kind, entry.column, entry.from, entry.to),
        )
    }

    private suspend fun DayflowDatabase.lastSeq() = outbox().lastOrNull()?.seq ?: 0

    private suspend fun DayflowDatabase.assertMoveWrites(id: String, order: String, change: WeeklyPlannerViewModel.() -> Unit) {
        val before = items()
        val seq = lastSeq()
        edit(change)
        assertEquals(order, items().joinToString("") { it.id })
        assertOnlyMoved(id, before, seq)
    }

    @Test
    fun theMovedRowIsWrittenAlsoWhenAnotherMoveWouldGiveTheSameOrder() = runTest {
        device().assertMoveWrites("b", "bacd") { move("b", 0) }
        device().assertMoveWrites("a", "bacd") { move("a", 1) }
        device().assertMoveWrites("b", "acdb") { move("b", 3) }
    }

    @Test
    fun onlyTheLastExplanationOfTheOrderCounts() = runTest {
        device().assertMoveWrites("b", "bacd") {
            move("a", 1)
            move("a", 0)
            move("b", 0)
        }
    }

    @Test
    fun aNoOpAndAMoveBackWriteNothing() = runTest {
        val database = device()
        val before = database.items()
        val seq = database.lastSeq()
        database.edit { move("b", 1) }
        database.edit {
            move("b", 0)
            move("b", 1)
        }
        assertEquals(before, database.items())
        assertEquals(emptyList(), database.outbox(seq))
    }

    @Test
    fun aRecoveredDraftStillKnowsWhichRowWasMoved() = runTest {
        val database = device()
        val before = database.items()
        val seq = database.lastSeq()
        val first = editor(database)
        first.vm.onMain {
            move("b", 0)
            flushDraft()
        }
        awaitDraft(database, "bacd")
        first.scope.coroutineContext.job.cancelAndJoin()

        val restored = process(database)
        restored.vm.await("the draft") { it.editor?.isChecklistLoaded == true }
        restored.save()

        assertEquals("bacd", database.items().joinToString("") { it.id })
        database.assertOnlyMoved("b", before, seq)
    }

    /** Both devices change the same unit of the same row, which is what M3 needs to see the conflict. */
    @Test
    fun twoDevicesThatMoveTheSameSubtaskChangeTheSameRow() = runTest {
        val one = device()
        val two = device()
        val start = one.items().single { it.id == "b" }.key
        assertEquals(one.items().map { it.id to it.key }, two.items().map { it.id to it.key })
        val seqs = one.lastSeq() to two.lastSeq()

        one.assertMoveWrites("b", "bacd") { move("b", 0) }
        two.assertMoveWrites("b", "acdb") { move("b", 3) }

        val first = one.outbox(seqs.first).single()
        val second = two.outbox(seqs.second).single()
        assertEquals(listOf("b", "sort_key", start), listOf(first.id, first.column, first.from))
        assertEquals(listOf("b", "sort_key", start), listOf(second.id, second.column, second.from))
        assertNotEquals(first.to, second.to)
    }
}
