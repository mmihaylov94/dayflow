package app.dayflow.sync.bootstrap

import app.dayflow.account.PlannerWipe
import app.dayflow.backup.PausingDraftStore
import app.dayflow.backup.RestoreCoordinator
import app.dayflow.backup.realTime
import app.dayflow.data.AndroidSha1Digest
import app.dayflow.data.CategoryRepository
import app.dayflow.data.DataEpoch
import app.dayflow.data.EditorDraftStore
import app.dayflow.data.Entry
import app.dayflow.data.GoalRepository
import app.dayflow.data.ListRepository
import app.dayflow.data.OccurrenceIds
import app.dayflow.data.PlannerWriter
import app.dayflow.data.RoomEditorDraftStore
import app.dayflow.data.RoomPlannerPreferences
import app.dayflow.data.TaskOperations
import app.dayflow.data.TaskRepository
import app.dayflow.data.TestDatabases
import app.dayflow.data.TransactionBudget
import app.dayflow.data.WriteOrigin
import app.dayflow.data.outbox
import app.dayflow.goals.GoalId
import app.dayflow.goals.ui.GoalDetailState
import app.dayflow.goals.ui.GoalListState
import app.dayflow.goals.ui.GoalsViewModel
import app.dayflow.lists.ListId
import app.dayflow.lists.ui.ListDetailState
import app.dayflow.lists.ui.ListsScreen
import app.dayflow.lists.ui.ListsViewModel
import app.dayflow.planner.CategoriesViewModel
import app.dayflow.planner.PlannerMessage
import app.dayflow.planner.WeekContent
import app.dayflow.planner.WeeklyPlannerViewModel
import app.dayflow.planner.loadedTasks
import app.dayflow.sync.RowKey
import app.dayflow.sync.ServerRow
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.SyncRuntime
import app.dayflow.sync.SyncRuntimeStore
import app.dayflow.sync.conflict.ConflictEntry
import app.dayflow.sync.conflict.ConflictKind
import app.dayflow.sync.conflict.PlannerRepositories
import app.dayflow.sync.conflict.ResolveOutcome
import app.dayflow.sync.conflict.RoomConflictResolver
import app.dayflow.sync.conflict.RoomConflictStore
import app.dayflow.sync.conflict.TODAY
import app.dayflow.sync.rows.BUY
import app.dayflow.sync.rows.CHECKLIST_TASK
import app.dayflow.sync.rows.ERRANDS
import app.dayflow.sync.rows.GOAL
import app.dayflow.sync.rows.NOTES_TASK
import app.dayflow.sync.rows.SUBTASK
import app.dayflow.sync.rows.WORK
import app.dayflow.sync.rows.json
import app.dayflow.task.CategoryId
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.DeadlineChoice
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.Task
import app.dayflow.task.TaskChangeResult
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.WeekStart
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * What the user is doing while a reset or repair of the same account replaces the planner's data: the screens on a real
 * database, with the real bootstrap. Their ViewModels run on a serial dispatcher that stands in for the main thread.
 */
@RunWith(RobolectricTestRunner::class)
class PlannerDuringResetTest {
    private val databases = TestDatabases()
    private val main = Dispatchers.Default.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + main)
    private val week = WeekStart.containing(TODAY)

    @AfterTest
    fun tearDown() {
        runBlocking { scope.coroutineContext.job.cancelAndJoin() }
        databases.closeAndDeleteAll()
    }

    private suspend fun <T> onMain(action: () -> T): T = withContext(main) { action() }

    private suspend fun <T> awaitOn(read: () -> T, predicate: (T) -> Boolean): T {
        var value = onMain(read)
        while (!predicate(value)) {
            delay(10.milliseconds)
            value = onMain(read)
        }
        return value
    }

    /** Holds a bootstrap at the end of its transaction, with every row written and the writer held. */
    private class HoldingRuntime(private val inner: SyncRuntimeStore) : SyncRuntimeStore by inner {
        val holding = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()

        override suspend fun update(change: (SyncRuntime) -> SyncRuntime) {
            holding.complete(Unit)
            release.await()
            inner.update(change)
        }
    }

    /** A bound device and the parts its screens are made of. */
    private inner class Desk(val scene: BootstrapScene) {
        val database = scene.database
        val epoch = scene.scene.epoch
        val clock = scene.planner.clock
        val restore = RestoreCoordinator(epoch.value, clock)
        val tasks = repository()
        val lists = ListRepository(database, clock, epoch)
        val categories = CategoryRepository(database, clock, epoch)
        val goals = GoalRepository(database, clock, epoch)
        val resolver = RoomConflictResolver(
            database, epoch, PlannerRepositories(tasks, lists, categories, goals), clock, { TODAY }, runtime = scene.scene.runtime,
        )

        fun repository(clock: Clock = this.clock, limit: Int = 400) =
            TaskRepository(database, clock, OccurrenceIds(AndroidSha1Digest), epoch, TransactionBudget(limit))

        suspend fun planner(tasks: TaskOperations = this.tasks, drafts: EditorDraftStore = RoomEditorDraftStore(database, epoch)): WeeklyPlannerViewModel {
            val vm = onMain {
                WeeklyPlannerViewModel(
                    tasks, clock, { TimeZone.UTC }, drafts, categories, RoomPlannerPreferences(database, epoch), scope,
                    goals = goals, restore = restore, conflicts = resolver,
                )
            }
            awaitOn({ vm.uiState.content }) { it is WeekContent.Loaded }
            return vm
        }

        suspend fun task(key: RowKey): Task = assertNotNull(tasks.getTask(TaskId(key.id)))

        /** Runs [act] on the main thread while a [reason] bootstrap holds the writer, so what it writes is refused. */
        suspend fun meet(reason: BootstrapReason, act: () -> Unit) = coroutineScope {
            val runtime = HoldingRuntime(scene.scene.runtime)
            val before = epoch.value.value
            val replacing = async {
                withContext(DataEpoch(before)) { scene.bootstrapper(runtime = runtime).run(SESSION, reason) }
            }
            runtime.holding.await()
            onMain(act)
            onMain { }
            runtime.release.complete(Unit)
            assertIs<BootstrapOutcome.Done>(replacing.await())
            assertEquals(before + 1, epoch.value.value)
            onMain { }
        }

        /** A whole [reason] bootstrap, which the screens have noticed afterwards. */
        suspend fun replace(reason: BootstrapReason) {
            assertIs<BootstrapOutcome.Done>(scene.bootstrap(reason))
            repeat(3) { onMain { } }
        }

        suspend fun entries(key: RowKey): List<Entry> = scene.planner.pending(key)

        /** The user's changes of [key], all from one transaction and each column once. */
        suspend fun assertCapturedOnce(key: RowKey) {
            val entries = entries(key).filter { it.origin == "user" }
            assertEquals(1, entries.map { it.tx }.distinct().size, "$entries")
            assertEquals(entries.size, entries.distinctBy { it.kind to it.column }.size, "$entries")
        }

        fun onServer(entity: SyncEntity, title: String) = scene.account.rows.values.filterIsInstance<ServerRow.Live>()
            .filter { it.key.entity == entity && (it.values["title"] ?: it.values["name"]).text() == title }

        fun isLive(key: RowKey) = scene.account.rows[key] is ServerRow.Live
    }

    private fun desk(block: suspend Desk.() -> Unit) = runBlocking<Unit> { realTime { Desk(BootstrapScene.bound(databases)).block() } }

    /** The same for a reset, which the server asked for, and for a repair. */
    private fun both(block: suspend Desk.(BootstrapReason) -> Unit) =
        listOf(BootstrapReason.RESET, BootstrapReason.REPAIR).forEach { reason -> desk { block(reason) } }

    // A write that the epoch refused

    @Test
    fun aCompletionIsRepeatedOnce() = both { reason ->
        val vm = planner()
        val task = task(NOTES_TASK)
        scene.account.edit(NOTES_TASK, "priority" to "high")

        meet(reason) { vm.setCompleted(task, true) }

        awaitOn({ vm.uiState }) { it.pendingCompletion.isEmpty() }
        assertNotNull(task(NOTES_TASK).completedAt)
        assertCapturedOnce(NOTES_TASK)
        assertNull(onMain { vm.uiState.message })
        scene.assertSettles()
        assertNotNull(scene.scene.onServer(NOTES_TASK, "completed_at").text())
        assertEquals("high", scene.scene.onServer(NOTES_TASK, "priority").text())
    }

    @Test
    fun aDeletionIsRepeatedOnce() = both { reason ->
        val vm = planner()
        val task = task(NOTES_TASK)

        meet(reason) {
            vm.requestDelete(task)
            vm.confirmDelete()
        }

        awaitOn({ vm.uiState }) { it.pendingDeletion.isEmpty() }
        assertNull(tasks.getTask(task.id))
        assertCapturedOnce(NOTES_TASK)
        scene.assertSettles()
        assertTrue(scene.scene.isDeletedOnServer(NOTES_TASK))
    }

    /** The row went away with the reset, so the user reads the same as at any other time. */
    @Test
    fun aRepeatOnARowThatIsGoneGivesItsNormalAnswer() = both { reason ->
        val vm = planner()
        val task = task(NOTES_TASK)
        scene.replaceAccount(NOTES_TASK)

        meet(reason) { vm.setCompleted(task, true) }

        assertIs<PlannerMessage.TaskMissing>(awaitOn({ vm.uiState.message }) { it != null })
        assertEquals(emptyList(), entries(NOTES_TASK))
        assertTrue(onMain { vm.uiState.pendingCompletion.isEmpty() })
        scene.assertSettles()
    }

    @Test
    fun aSavedEditIsRepeatedOnceOnTheCurrentRow() = both { reason ->
        val vm = planner()
        val task = task(NOTES_TASK)
        scene.account.edit(NOTES_TASK, "priority" to "high")
        onMain {
            vm.startEditing(task)
            vm.updateTitle("Mine")
        }

        meet(reason) { vm.save() }

        awaitOn({ vm.uiState.editor }) { it == null }
        assertEquals("Mine", task(NOTES_TASK).title)
        assertCapturedOnce(NOTES_TASK)
        scene.assertSettles()
        assertEquals("Mine", scene.scene.onServer(NOTES_TASK, "title").text())
        assertEquals("high", scene.scene.onServer(NOTES_TASK, "priority").text(), "the other device's change stays")
    }

    @Test
    fun anAddedTaskIsStoredOnce() = both { reason ->
        val vm = planner()
        onMain {
            vm.startNewTask(CategoryId(WORK.id))
            vm.updateTitle("New one")
        }

        meet(reason) { vm.save() }

        awaitOn({ vm.uiState.editor }) { it == null }
        val rows = tasks.observeWeek(week).first().filter { it.title == "New one" }
        assertCapturedOnce(RowKey(SyncEntity.TASK, rows.single().id.value))
        scene.assertSettles()
        assertEquals(1, onServer(SyncEntity.TASK, "New one").size)
    }

    @Test
    fun aTickOnTheDetailsPageIsRepeatedOnce() = both { reason ->
        val vm = planner()
        val task = task(CHECKLIST_TASK)
        onMain { vm.openTask(task) }
        awaitOn({ vm.uiState.detail?.items.orEmpty() }) { it.isNotEmpty() }

        meet(reason) { vm.setChecklistItemChecked(ChecklistItemId(SUBTASK.id), true) }

        val detail = assertNotNull(awaitOn({ vm.uiState.detail }) { it?.pendingTicks?.isEmpty() == true })
        assertEquals(true, detail.task?.isCompleted, "the page stayed and shows the answer")
        assertCapturedOnce(SUBTASK)
        scene.assertSettles()
        assertNotNull(scene.scene.onServer(SUBTASK, "checked_at").text())
    }

    @Test
    fun writesInListsAreRepeatedOnceAndTheListStaysOpen() = both { reason ->
        val vm = onMain { ListsViewModel(lists, clock, { TimeZone.UTC }, categories, scope, epoch.value) }
        onMain { vm.openList(ListId(ERRANDS.id)) }
        val open = assertIs<ListDetailState.Loaded>(awaitOn({ vm.uiState.detail }) { it is ListDetailState.Loaded })
        val item = open.detail.items.single { it.id.value == BUY.id }

        meet(reason) {
            vm.toggleChecked(item)
            vm.updateQuickAdd("Typed")
            vm.submitQuickAdd()
        }

        awaitOn({ vm.uiState }) { it.pending.isEmpty() && !it.quickAdd.isSaving }
        assertEquals(ListsScreen.Detail(ListId(ERRANDS.id)), onMain { vm.uiState.screen })
        assertEquals("", onMain { vm.uiState.quickAdd.text })
        assertCapturedOnce(BUY)
        scene.assertSettles()
        assertNotNull(scene.scene.onServer(BUY, "checked_at").text())
        assertEquals(1, onServer(SyncEntity.LIST_ITEM, "Typed").size)
    }

    @Test
    fun namesTypedInGoalsAndCategoriesAreRepeatedOnce() = both { reason ->
        val goalsVm = onMain { GoalsViewModel(goals, scope, epoch.value) }
        val categoriesVm = onMain { CategoriesViewModel(categories, scope, epoch.value) }
        awaitOn({ goalsVm.uiState.goals }) { it is GoalListState.Loaded }
        awaitOn({ categoriesVm.uiState.categories }) { it != null }
        onMain { goalsVm.openGoal(GoalId(GOAL.id)) }
        awaitOn({ goalsVm.uiState.detail }) { it is GoalDetailState.Loaded }
        onMain {
            goalsVm.editOpenGoal()
            goalsVm.updateName("Run far")
            categoriesVm.startRename(CategoryId(WORK.id))
            categoriesVm.updateName("Office")
        }

        meet(reason) {
            goalsVm.saveForm()
            categoriesVm.save()
        }

        awaitOn({ goalsVm.uiState.form }) { it == null }
        awaitOn({ categoriesVm.uiState.editor }) { it == null }
        assertEquals(GoalId(GOAL.id), onMain { goalsVm.uiState.openGoalId }, "the goal's page stays")
        assertCapturedOnce(GOAL)
        assertCapturedOnce(WORK)
        scene.assertSettles()
        assertEquals("Run far", scene.scene.onServer(GOAL, "name").text())
        assertEquals("Office", scene.scene.onServer(WORK, "name").text())
    }

    /** Each attempt meets another replacement, so the user has to know that nothing was stored. */
    @Test
    fun aSecondRefusalSaysSoAndRetryWorks() = desk {
        val real = tasks
        var refusals = 2
        val busy = object : TaskOperations by real {
            override suspend fun completeTask(id: TaskId, choice: OpenSubtaskChoice?): TaskChangeResult {
                if (refusals-- > 0) epoch.advance(keepsViews = true)
                return real.completeTask(id, choice)
            }
        }
        val vm = planner(busy)
        val task = task(NOTES_TASK)
        onMain { vm.setCompleted(task, true) }

        val failed = assertIs<PlannerMessage.CompletionFailed>(awaitOn({ vm.uiState.message }) { it != null })
        assertNull(task(NOTES_TASK).completedAt)
        assertEquals(emptyList(), entries(NOTES_TASK))

        onMain { vm.onMessageAction(failed) }
        awaitOn({ vm.uiState }) { it.pendingCompletion.isEmpty() }
        assertNotNull(task(NOTES_TASK).completedAt)
        assertCapturedOnce(NOTES_TASK)
    }

    // An operation of several transactions

    /** Runs [onRead] at the first reading, inside the transaction that asks for the time. */
    private class HookClock(private val inner: Clock, private var onRead: (() -> Unit)?) : Clock {
        override fun now(): Instant {
            onRead?.also { onRead = null }?.invoke()
            return inner.now()
        }
    }

    /**
     * One task moves in each transaction. While the first one runs, a replacement of the same account's data queues for the
     * writer, so it commits before the second, which is refused. What moved stays moved, nothing moves twice, and Retry moves
     * the rest, here after a whole bootstrap.
     */
    @Test
    fun aMoveThatIsInterruptedInTheMiddleIsNotRepeatedFromTheStart() = both { reason ->
        listOf(NOTES_TASK, CHECKLIST_TASK).forEach { key ->
            scene.account.edit(key, "week_start" to week.previous().date.toString(), "due_date" to null, "planned_time" to null)
        }
        scene.scene.pull()
        val replaced = CompletableDeferred<Unit>()
        val hook = HookClock(clock) {
            scope.launch(Dispatchers.Default) {
                PlannerWriter(database, epoch).replace(keepsViews = true) { }
                replaced.complete(Unit)
            }
            Thread.sleep(300) // The replacement asks for the writer, which this transaction holds.
        }
        val small = repository(hook, limit = 1)
        val vm = planner(
            object : TaskOperations by tasks {
                override suspend fun moveTasks(ids: Set<TaskId>, week: WeekStart?, deadlines: Map<TaskId, DeadlineChoice>) =
                    small.moveTasks(ids, week, deadlines)
            },
        )
        onMain { vm.openReview() }
        awaitOn({ vm.uiState.review.loadedTasks }) { it.size == 2 }
        onMain {
            vm.selectAllReview()
            vm.openMoveChooser()
            vm.confirmMove()
        }
        replaced.await()

        val failed = assertIs<PlannerMessage.MoveFailed>(awaitOn({ vm.uiState.message }) { it != null })
        assertEquals(week, task(NOTES_TASK).weekStart, "the first transaction is stored")
        assertEquals(week.previous(), task(CHECKLIST_TASK).weekStart)

        replace(reason)
        onMain { vm.onMessageAction(failed) }
        while (task(CHECKLIST_TASK).weekStart != week) delay(10.milliseconds)
        assertCapturedOnce(NOTES_TASK)
        assertCapturedOnce(CHECKLIST_TASK)
        scene.assertSettles()
    }

    /** Occurrences are made in the background, without an epoch: the reset neither refuses nor doubles them. */
    @Test
    fun occurrencesAreNotMadeTwice() = both { reason ->
        val vm = planner()
        meet(reason) { vm.showNextWeek() }
        awaitOn({ vm.uiState.content }) { it is WeekContent.Loaded }
        tasks.prepareOccurrences(TODAY, LocalDate(2027, 1, 17))
        val dates = database.outbox().filter { it.kind == "create" && it.entity == SyncEntity.TASK.wire }.map { it.id }
        assertEquals(dates.distinct(), dates)
        scene.assertSettles()
    }

    // An open editor

    @Test
    fun theEditorOfATaskStaysAsItIsAndSavesAfterwards() = both { reason ->
        val vm = planner()
        val task = task(NOTES_TASK)
        onMain {
            vm.startEditing(task)
            vm.updateTitle("Typed")
            vm.updateNotes("Still typing")
        }
        val before = onMain { vm.uiState.editor }
        scene.account.edit(NOTES_TASK, "priority" to "high")

        replace(reason)

        assertEquals(before, onMain { vm.uiState.editor }, "the text, the baseline and the focus")
        onMain { vm.save() }
        awaitOn({ vm.uiState.editor }) { it == null }
        assertCapturedOnce(NOTES_TASK)
        scene.assertSettles()
        assertEquals("Typed", scene.scene.onServer(NOTES_TASK, "title").text())
        assertEquals("Still typing", scene.scene.onServer(NOTES_TASK, "notes").text())
        assertEquals("high", scene.scene.onServer(NOTES_TASK, "priority").text())
    }

    @Test
    fun aFieldThatChangedMeanwhileIsAskedAbout() = both { reason ->
        val vm = planner()
        val task = task(NOTES_TASK)
        onMain {
            vm.startEditing(task)
            vm.updateTitle("Mine")
        }
        scene.account.edit(NOTES_TASK, "title" to "Theirs")

        replace(reason)
        onMain { vm.save() }

        val editor = assertNotNull(awaitOn({ vm.uiState.editor }) { it?.conflict != null })
        assertEquals(true, editor.conflict?.question?.isOpen)
        assertEquals("Mine", editor.fields.title)
        assertEquals("Theirs", task(NOTES_TASK).title)
        assertEquals(emptyList(), entries(NOTES_TASK))
    }

    @Test
    fun theEditorOfANewTaskStaysAndSavesAfterwards() = both { reason ->
        val vm = planner()
        onMain {
            vm.startNewTask(CategoryId(WORK.id))
            vm.updateTitle("New one")
        }
        val before = onMain { vm.uiState.editor }

        replace(reason)

        assertEquals(before, onMain { vm.uiState.editor })
        onMain { vm.save() }
        awaitOn({ vm.uiState.editor }) { it == null }
        scene.assertSettles()
        assertEquals(1, onServer(SyncEntity.TASK, "New one").size)
    }

    @Test
    fun theEditorOfATaskThatIsGoneOffersToSaveItAsANewOne() = both { reason ->
        val vm = planner()
        val task = task(NOTES_TASK)
        onMain {
            vm.openTask(task)
            vm.editFromDetail()
            vm.updateTitle("Typed")
        }
        scene.replaceAccount(NOTES_TASK)

        replace(reason)

        assertEquals("Typed", onMain { vm.uiState.editor?.fields?.title })
        assertEquals(true, awaitOn({ vm.uiState.detail }) { it?.isMissing == true }?.isMissing)
        onMain { vm.save() }
        val editor = assertNotNull(awaitOn({ vm.uiState.editor }) { it?.showsDeletedPrompt == true })
        assertEquals("Typed", editor.fields.title)
        onMain { vm.saveAsNewTask() }
        awaitOn({ vm.uiState.editor }) { it == null }
        scene.assertSettles()
        assertEquals(1, onServer(SyncEntity.TASK, "Typed").size)
        assertTrue(!isLive(NOTES_TASK))
    }

    @Test
    fun anEditorForAConflictKeepsItsLinkAndClosesTheConflict() = both { reason ->
        PlannerWriter(database, epoch).write(WriteOrigin.REMOTE) {
            RoomConflictStore(database).put(
                this,
                ConflictEntry("entry", ConflictKind.FIELD, null, NOTES_TASK, "title", json("Mine"), json("Prepare"), null, null, null, clock.now()),
            )
        }
        val vm = planner()
        val task = task(NOTES_TASK)
        val draft = TaskDraft(
            title = "Mine", categoryId = task.categoryId, notes = task.notes, weekStart = task.weekStart, dueDate = task.dueDate,
            priority = task.priority, plannedTime = task.plannedTime,
        )
        onMain { vm.openConflictEditor(ResolveOutcome.OpenEditor("entry", task.id.value, draft, rule = "T1"), task, null, "Hint") }

        replace(reason)

        assertEquals("Hint", onMain { vm.conflictHint })
        assertEquals("Mine", onMain { vm.uiState.editor?.fields?.title })
        assertEquals(listOf("entry"), scene.planner.entries().map { it.id })
        meet(BootstrapReason.RESET) { vm.save() }
        awaitOn({ vm.uiState.editor }) { it == null }
        assertEquals(emptyList(), scene.planner.entries(), "the save and the closing are one change, repeated as one")
        assertCapturedOnce(NOTES_TASK)
        scene.assertSettles()
        assertEquals("Mine", scene.scene.onServer(NOTES_TASK, "title").text())
    }

    /** The app starts while the engine resets: the stored text comes back, although its first read is out of date. */
    @Test
    fun aStoredDraftIsReadAgainWhenTheResetCommitsDuringTheStart() = both { reason ->
        val first = planner()
        val task = task(NOTES_TASK)
        onMain {
            first.startEditing(task)
            first.updateTitle("Unsaved")
            first.flushDraft()
        }
        while (RoomEditorDraftStore(database, epoch).load()?.title != "Unsaved") delay(10.milliseconds)
        val store = PausingDraftStore(RoomEditorDraftStore(database, epoch))
        val next = planner(drafts = store)
        assertEquals("Unsaved", store.firstRead.await()?.title)

        replace(reason)
        store.resume.complete(Unit)

        assertEquals("Unsaved", awaitOn({ next.uiState.editor }) { it != null }?.fields?.title)
        assertEquals(2, store.loads.get())
    }

    // Other data

    @Test
    fun afterAWipeTheScreensStartAgainAndARefusedWriteStaysRefused() = desk {
        val vm = planner()
        val goalsVm = onMain { GoalsViewModel(goals, scope, epoch.value) }
        val task = task(NOTES_TASK)
        onMain {
            goalsVm.startNewGoal()
            goalsVm.updateName("Typed")
            vm.startEditing(task)
            vm.updateTitle("Typed")
        }

        // The wipe waits for the writer first, then the save.
        val holding = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val other = scope.launch(Dispatchers.Default) {
            PlannerWriter(database, epoch).write { holding.complete(Unit); release.await() }
        }
        holding.await()
        val wipe = scope.launch(Dispatchers.Default) { PlannerWipe(database, epoch, clock).clear() }
        delay(200.milliseconds)
        onMain { vm.save() }
        delay(200.milliseconds)
        release.complete(Unit)
        other.join()
        wipe.join()

        awaitOn({ vm.uiState.editor }) { it == null }
        awaitOn({ goalsVm.uiState.form }) { it == null }
        assertNull(onMain { vm.uiState.message })
        assertEquals(emptyList(), tasks.observeWeek(week).first())
    }

    /** The first download brings an account's data into a planner that showed something else. */
    @Test
    fun afterAFirstDownloadTheScreensStartAgain() = runBlocking<Unit> {
        realTime {
            val account = BootstrapScene.bound(databases).account
            Desk(BootstrapScene.fresh(databases, account)).apply {
                val vm = planner()
                onMain {
                    vm.startNewTask(CategoryId(DEFAULTS.first().id))
                    vm.updateTitle("Typed")
                }

                meet(BootstrapReason.FIRST) { vm.save() }

                awaitOn({ vm.uiState.editor }) { it == null }
                assertNull(onMain { vm.uiState.message })
                assertEquals(emptyList(), tasks.observeWeek(week).first().filter { it.title == "Typed" })
            }
        }
    }

    private fun JsonElement?.text(): String? = this?.jsonPrimitive?.contentOrNull
}
