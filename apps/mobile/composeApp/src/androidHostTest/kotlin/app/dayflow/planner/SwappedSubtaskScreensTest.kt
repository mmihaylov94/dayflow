package app.dayflow.planner

import app.dayflow.data.CategoryRepository
import app.dayflow.data.DataEpochCounter
import app.dayflow.data.RoomEditorDraftStore
import app.dayflow.data.RoomPlannerPreferences
import app.dayflow.data.TaskOperations
import app.dayflow.data.TestDatabases
import app.dayflow.data.rawRows
import app.dayflow.sync.RowKey
import app.dayflow.sync.push.FrozenBatch
import app.dayflow.sync.push.Phones
import app.dayflow.sync.push.lamp
import app.dayflow.sync.push.map
import app.dayflow.sync.push.pack
import app.dayflow.sync.push.phones
import app.dayflow.sync.push.socks
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.TaskChecklist
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskId
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.TimeZone
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The planner's screens over a real database while synchronization gives a restored subtask its old ID back
 * (`docs/SYNC_PROTOCOL.md`, "Restored subtasks"): an open editor goes on under the ID it knows and shows the truth, and Retry
 * reaches the subtask. The ViewModel runs on a serial dispatcher that stands in for the main thread.
 */
@RunWith(RobolectricTestRunner::class)
class SwappedSubtaskScreensTest {
    private val databases = TestDatabases()
    private val main = Dispatchers.Default.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + main)

    @AfterTest
    fun tearDown() {
        runBlocking { scope.coroutineContext.job.cancelAndJoin() }
        databases.closeAndDeleteAll()
    }

    /** The app's repository; [shown] is the checklist the open screen has last received, and the next [failures] writes fail. */
    private class Watched(private val inner: TaskOperations) : TaskOperations by inner {
        var shown: TaskChecklist? = null
        var failures = 0

        private fun failIfAsked() {
            if (failures-- > 0) throw IllegalStateException("disk full")
        }

        override fun observeTaskChecklist(id: TaskId) = inner.observeTaskChecklist(id).onEach { shown = it }

        override suspend fun setChecklistItemChecked(id: ChecklistItemId, checked: Boolean) =
            failIfAsked().let { inner.setChecklistItemChecked(id, checked) }

        override suspend fun cloneChecklistItem(id: ChecklistItemId, newId: ChecklistItemId) =
            failIfAsked().let { inner.cloneChecklistItem(id, newId) }

        override suspend fun deleteChecklistItem(id: ChecklistItemId) = failIfAsked().let { inner.deleteChecklistItem(id) }
    }

    /** Device A with its details page of "Pack" open. "Lamp" was removed and brought back there, as [copy]. */
    private inner class Desk(val phones: Phones, private val batch: FrozenBatch?, val copy: ChecklistItemId) {
        val a = phones.a
        val b = phones.b
        val tasks = Watched(a.tasks)
        lateinit var vm: WeeklyPlannerViewModel

        suspend fun <T> ui(action: WeeklyPlannerViewModel.() -> T): T = withContext(main) { vm.action() }

        /** Real time only bounds a hang. */
        suspend fun await(what: String, condition: WeeklyPlannerViewModel.() -> Boolean) = try {
            withTimeout(10.seconds) { while (!ui(condition)) delay(5.milliseconds) }
        } catch (e: TimeoutCancellationException) {
            throw AssertionError("Not reached: $what. ${ui { "${uiState.message} ${uiState.detail} ${uiState.editor}" }}", e)
        }

        suspend fun open() {
            val clock = a.scene.planner.clock
            val epoch = DataEpochCounter()
            vm = withContext(main) {
                WeeklyPlannerViewModel(
                    tasks, clock, { TimeZone.UTC }, RoomEditorDraftStore(a.database, epoch), CategoryRepository(a.database, clock, epoch),
                    RoomPlannerPreferences(a.database, epoch), scope,
                )
            }
            val task = assertNotNull(a.tasks.getTask(TaskId(pack.id)))
            ui { openTask(task) }
            await("the page") { uiState.detail?.items?.size == 3 }
        }

        suspend fun edit() {
            ui { editFromDetail() }
            await("the editor") { uiState.editor?.isChecklistLoaded == true }
        }

        /** The account did not delete the subtask, so it has its old ID again, and the open screen has seen it. */
        suspend fun swap() {
            if (batch != null) a.scene.apply(batch, a.scene.answer(batch)) else a.sync()
            assertEquals(1, a.database.rawRows("SELECT id FROM task_checklist_items WHERE id = '${lamp.id}'").size)
            awaitShown { shown -> shown.any { it.value == lamp.id } }
        }

        suspend fun awaitShown(condition: (List<ChecklistItemId>) -> Boolean) =
            await("the new checklist") { condition(tasks.shown?.items.orEmpty().map { it.id }) }
    }

    private val WeeklyPlannerViewModel.editor get() = assertNotNull(uiState.editor)

    /**
     * The swap comes with the refusal of the removal, because the other device has renamed "Lamp" to "Head lamp", or before the
     * next batch when nothing of the removal was sent.
     */
    private fun desks(isTicked: Boolean = false, block: suspend Desk.(isSent: Boolean) -> Unit) {
        for (isSent in listOf(true, false)) databases.phones {
            if (isSent) {
                b.scene.planner.edit(lamp, "title" to "Head lamp")
                b.sync()
            }
            val deleted = a.delete()
            val batch = if (isSent) a.scene.device.freeze() else null
            val copy: RowKey = a.undo(deleted)
            if (isTicked) a.check(copy)
            Desk(this, batch, ChecklistItemId(copy.id)).apply { open() }.block(isSent)
        }
    }

    private fun item(key: RowKey) = ChecklistItemId(key.id)

    // An open editor (F001-N2)

    @Test
    fun aTickedRowStaysTickedInAnOpenEditor() = desks(isTicked = true) { isSent ->
        edit()
        ui {
            removeSubtask(item(socks))
            removeSubtask(item(map))
            updateSubtask(copy, "Torch")
        }
        val before = ui { editor }
        assertTrue(before.isItemChecked(copy) && before.showsAllCheckedNotice)
        swap()
        val after = ui { editor }
        assertEquals(before.fields, after.fields, "the rows, their keys and the typed text")
        assertEquals(before.removedSubtasks, after.removedSubtasks)
        assertTrue(after.isItemChecked(copy), "the tick")
        assertTrue(after.showsAllCheckedNotice, "the notice")
        ui {
            selectContentMode(TaskContentMode.NOTES)
            save()
        }
        assertEquals(ContentRemovalPrompt.Checklist(checked = 1, total = 1), ui { editor.contentRemovalPrompt })
        ui {
            dismissContentRemoval()
            selectContentMode(TaskContentMode.CHECKLIST)
        }
        // The other device's title would be asked about.
        if (isSent) return@desks
        ui { save() }
        await("the save") { uiState.editor == null }
        phones.converge()
        assertEquals(listOf("Torch" to true), b.items())
        assertEquals(lamp, b.id("Torch"))
    }

    /** Another device's tick arrives in the open editor, too. */
    @Test
    fun aTickFromElsewhereShowsAfterTheSwap() = desks { isSent ->
        if (isSent) return@desks
        edit()
        swap()
        assertEquals(false, ui { editor.isItemChecked(copy) })
        a.check(lamp)
        await("the tick") { editor.isItemChecked(copy) }
        assertEquals(false, ui { editor.isItemChecked(item(socks)) })
    }

    @Test
    fun aRemovedRowComesBackAsTheSameSubtask() = desks { isSent ->
        edit()
        val opened = ui { editor }
        ui { removeSubtask(copy) }
        swap()
        ui { undoSubtaskRemoval() }
        val restored = ui { editor }
        assertEquals(opened.fields, restored.fields)
        assertEquals(opened.baseline, restored.baseline, "it is not a new row")
        assertEquals(false, restored.hasUnsavedChanges)
        ui {
            updateTitle("Packing")
            save()
        }
        await("an answer") { uiState.editor?.let { !it.isSaving } ?: true }
        assertNull(ui { uiState.editor?.conflict }, "nothing is asked about a row that the user left as it was")
        assertNull(ui { uiState.editor })
        phones.converge()
        assertEquals(listOf("Socks", if (isSent) "Head lamp" else "Lamp", "Map"), b.titles())
    }

    @Test
    fun aConversionTakesTheSubtaskWithIt() = desks { _ ->
        ui { convertSubtask(copy) }
        swap()
        ui { save() }
        await("the save") { uiState.editor == null }
        val message = ui { uiState.message }
        assertTrue(message !is PlannerMessage.ConvertedSourceGone, "$message")
        assertEquals(listOf("Socks", "Map"), a.titles())
        assertEquals(1, a.database.rawRows("SELECT 1 FROM tasks WHERE title = 'Lamp'").size)
    }

    // Retry on the details page (F001-N3)

    @Test
    fun retryOfATickReachesTheSubtask() = desks { isSent ->
        tasks.failures = 1
        ui { setChecklistItemChecked(copy, true) }
        await("the failure") { uiState.message is PlannerMessage.ChecklistTickFailed }
        swap()
        ui { onMessageAction(uiState.message!!) }
        await("the tick") { uiState.detail?.items?.singleOrNull { it.id == item(lamp) }?.isChecked == true && uiState.detail?.pendingTicks?.isEmpty() == true }
        assertNull(ui { uiState.message })
        assertEquals(if (isSent) "Head lamp" else "Lamp", ui { uiState.detail?.tickAnnouncement?.title }, "as the page shows it")
    }

    @Test
    fun retryOfACloneOrADeleteReachesTheSubtask() {
        for (action in listOf(SubtaskAction.CLONE, SubtaskAction.DELETE)) desks { isSent ->
            tasks.failures = 1
            ui { if (action == SubtaskAction.CLONE) cloneSubtask(copy) else deleteSubtask(copy) }
            await("the failure") { uiState.message is PlannerMessage.SubtaskActionFailed }
            swap()
            ui { onMessageAction(uiState.message!!) }
            val lamps = List(if (action == SubtaskAction.CLONE) 2 else 0) { if (isSent) "Head lamp" else "Lamp" }
            await("$action") { uiState.detail?.items?.map { it.title } == listOf("Socks") + lamps + "Map" }
            await("$action to end") { uiState.detail?.pendingSubtaskActions?.isEmpty() == true }
            assertNull(ui { uiState.message })
        }
    }

    @Test
    fun retryOnASubtaskThatIsGoneSaysSo() {
        val actions = listOf<WeeklyPlannerViewModel.() -> Unit>(
            { setChecklistItemChecked(item(socks), true) }, { cloneSubtask(item(socks)) }, { deleteSubtask(item(socks)) },
        )
        for (action in actions) desks { isSent ->
            if (isSent) return@desks
            tasks.failures = 1
            ui(action)
            await("the failure") { uiState.message != null }
            a.delete(socks)
            awaitShown { shown -> item(socks) !in shown }
            ui { onMessageAction(uiState.message!!) }
            await("the answer") { uiState.message != null }
            assertEquals("Socks", assertIs<PlannerMessage.TaskMissing>(ui { uiState.message }).title)
            assertEquals(listOf("Lamp", "Map"), a.titles())
        }
    }
}
