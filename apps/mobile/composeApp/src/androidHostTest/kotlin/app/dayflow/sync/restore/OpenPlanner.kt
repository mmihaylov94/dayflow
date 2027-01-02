package app.dayflow.sync.restore

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composition
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.lifecycle.viewmodel.compose.viewModel
import app.dayflow.AccountPlanner
import app.dayflow.PlannerStore
import app.dayflow.TakeDownEffect
import app.dayflow.backup.UnsavedWork
import app.dayflow.data.CategoryRepository
import app.dayflow.data.EditorDraft
import app.dayflow.data.EditorDraftStore
import app.dayflow.data.GoalRepository
import app.dayflow.data.ListRepository
import app.dayflow.data.RoomEditorDraftStore
import app.dayflow.data.RoomPlannerPreferences
import app.dayflow.data.TaskRepository
import app.dayflow.data.rawRows
import app.dayflow.goals.ui.GoalsViewModel
import app.dayflow.lists.ui.ListsViewModel
import app.dayflow.planner.CategoriesViewModel
import app.dayflow.planner.WeekContent
import app.dayflow.planner.WeeklyPlannerUiState
import app.dayflow.planner.WeeklyPlannerViewModel
import app.dayflow.sync.migration.MigrationScene
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.datetime.TimeZone

/** The drafts of the database, with a store that a test can break or hold. */
internal class TroubledDraftStore(private val inner: EditorDraftStore) : EditorDraftStore by inner {
    /** Thrown by every [save] while it is set; nothing is written. */
    @Volatile
    var failure: Exception? = null

    /** While it is set, a [save] waits for it before it writes. */
    @Volatile
    var gate: CompletableDeferred<Unit>? = null

    /** Completes when a [save] has reached [gate]. */
    @Volatile
    var reached = CompletableDeferred<Unit>()

    override suspend fun save(draft: EditorDraft) {
        gate?.let {
            reached.complete(Unit)
            it.await()
        }
        failure?.let { throw it }
        inner.save(draft)
    }
}

/** The app's planner on the present process of a scene, on the scene's database. The seed's draft is open in its editor. */
internal class OpenPlanner(private val scene: MigrationScene, val model: WeeklyPlannerViewModel, val drafts: TroubledDraftStore) {
    private val process = scene.process

    suspend fun type(title: String) = process.onMain { model.updateTitle(title) }

    suspend fun title(): String? = process.onMain { model.uiState.editor?.fields?.title }

    /** Real time only bounds a hang. */
    suspend fun await(what: String, predicate: (WeeklyPlannerUiState) -> Boolean) = process.background {
        while (!process.onMain { predicate(model.uiState) }) delay(5.milliseconds)
    }

    suspend fun storedTitle(): String? = scene.storedTitle()

    suspend fun awaitStored(title: String) = process.background { while (storedTitle() != title) delay(5.milliseconds) }
}

internal suspend fun MigrationScene.storedTitle(): String? = database.backupDao().drafts().singleOrNull()?.title

internal suspend fun MigrationScene.openPlanner(): OpenPlanner {
    val drafts = TroubledDraftStore(RoomEditorDraftStore(database, process.epoch))
    val model = process.onMain {
        WeeklyPlannerViewModel(
            TaskRepository(database, clock, epoch = process.epoch), clock, { TimeZone.UTC }, drafts, CategoryRepository(database, clock, process.epoch),
            RoomPlannerPreferences(database, process.epoch), process.screenScope(), restore = process.restores,
        )
    }
    return OpenPlanner(this, model, drafts).also { planner -> planner.await("the draft") { it.editor != null && it.content is WeekContent.Loaded } }
}

/** One of the app's forms without a stored draft, on the present process of a scene. */
internal class OpenForms(
    private val scene: MigrationScene,
    val name: String,
    private val opening: () -> Unit,
    private val typing: (String) -> Unit,
    private val reading: () -> String?,
    private val discarding: () -> Unit,
    private val saving: () -> Unit,
    /** The names in the database that this form can write. */
    val stored: suspend () -> List<String?>,
) {
    suspend fun open() = scene.process.onMain(opening)
    suspend fun type(text: String) = scene.process.onMain { typing(text) }
    suspend fun text(): String? = scene.process.onMain(reading)
    suspend fun discard() = scene.process.onMain(discarding)
    suspend fun save() = scene.process.onMain(saving)
}

/** The goal, the list and the category form, as `App` makes them. */
internal suspend fun MigrationScene.openForms(): List<OpenForms> = process.onMain { FormModels(this).let { formsOf(it.goals(), it.lists(), it.catalog()) } }

private class FormModels(private val scene: MigrationScene) {
    private val process = scene.process
    private val epoch = process.epoch
    private val categories = CategoryRepository(scene.database, scene.clock, epoch)

    fun goals() = GoalsViewModel(GoalRepository(scene.database, scene.clock, epoch), process.screenScope(), epoch.value, process.restores)
    fun lists() = ListsViewModel(
        ListRepository(scene.database, scene.clock, epoch = epoch), scene.clock, { TimeZone.UTC }, categories, process.screenScope(), epoch.value, process.restores,
    )
    fun catalog() = CategoriesViewModel(categories, process.screenScope(), epoch.value, process.restores)
}

private object NoNodes : AbstractApplier<Unit>(Unit) {
    override fun insertBottomUp(index: Int, instance: Unit) = Unit
    override fun insertTopDown(index: Int, instance: Unit) = Unit
    override fun move(from: Int, to: Int, count: Int) = Unit
    override fun onClear() = Unit
    override fun remove(index: Int, count: Int) = Unit
}

/** The app's gate over the present process of a scene: its forms are in the app's [PlannerStore], which the app's effect takes down. */
internal class GatedForms(private val scene: MigrationScene) {
    private val process = scene.process
    private val store = PlannerStore()

    /** The forms of the planner that is open, as it found them; null while the gate is closed. Only on the main thread. */
    private var shown: List<OpenForms>? = null

    suspend fun start() {
        val accounts = process.ui { this }
        val models = FormModels(scene)
        val unsaved = UnsavedWork(process.epoch, process.restores) { scene.writesLimit }
        val frames = BroadcastFrameClock()
        val scope = process.screenScope() + frames
        process.onMain {
            val recomposer = Recomposer(scope.coroutineContext)
            scope.launch { recomposer.runRecomposeAndApplyChanges() }
            Composition(NoNodes, recomposer).setContent {
                AccountPlanner(accounts, accounts.gate, closed = { controller ->
                    TakeDownEffect(store, controller, unsaved::settleForGate, process.restores, remember { SnackbarHostState() })
                }) {
                    store.Content {
                        val goals = viewModel(key = "goals") { models.goals() }
                        val lists = viewModel(key = "lists") { models.lists() }
                        val catalog = viewModel(key = "categories") { models.catalog() }
                        DisposableEffect(Unit) {
                            shown = scene.formsOf(goals, lists, catalog)
                            onDispose { shown = null }
                        }
                    }
                }
            }
        }
        scope.launch {
            while (true) {
                Snapshot.sendApplyNotifications()
                frames.sendFrame(0)
                delay(5.milliseconds)
            }
        }
    }

    suspend fun awaitShown(): List<OpenForms> = process.background {
        var forms = process.onMain { shown }
        while (forms == null) {
            delay(5.milliseconds)
            forms = process.onMain { shown }
        }
        forms
    }

    suspend fun awaitClosed() = process.background { while (process.onMain { shown } != null) delay(5.milliseconds) }

    /** How many ViewModels are in memory. */
    suspend fun models(): Int = process.onMain { listOf("goals", "lists", "categories").count { store.viewModelStore[it] != null } }

    suspend fun awaitNoModels() = process.background { while (models() > 0) delay(5.milliseconds) }
}

private fun MigrationScene.formsOf(goals: GoalsViewModel, lists: ListsViewModel, catalog: CategoriesViewModel): List<OpenForms> {
    suspend fun names(table: String) = database.rawRows("SELECT name FROM $table").map { it.single() }
    return listOf(
        OpenForms(
            this, "goal", goals::startNewGoal, { goals.updateName(it); goals.updateTarget("5") }, { goals.uiState.form?.name },
            { goals.requestCloseForm(); goals.confirmDiscard() }, goals::saveForm, { names("goals") },
        ),
        OpenForms(this, "list", lists::openNewList, lists::updateNewListName, { lists.uiState.newList?.name }, lists::dismissNewList, lists::createList, { names("lists") }),
        OpenForms(
            this, "category", catalog::startCreate, catalog::updateName, { catalog.uiState.editor?.name },
            { catalog.requestCloseEditor(); catalog.confirmDiscard() }, catalog::save, { names("categories") },
        ),
    )
}
