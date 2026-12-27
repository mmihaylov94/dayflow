package app.dayflow.acceptance

import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.room.useWriterConnection
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.dayflow.App
import app.dayflow.data.AndroidSha1Digest
import app.dayflow.data.CategoryRepository
import app.dayflow.data.DAYFLOW_DATABASE_NAME
import app.dayflow.data.DayflowDatabase
import app.dayflow.data.GoalRepository
import app.dayflow.data.ListRepository
import app.dayflow.data.OccurrenceIds
import app.dayflow.data.RoomEditorDraftStore
import app.dayflow.data.TaskRepository
import app.dayflow.data.buildDayflowDatabase
import app.dayflow.planner.ConflictText
import app.dayflow.planner.EditorKind
import app.dayflow.planner.PlannerText
import app.dayflow.task.ChecklistDraftItem
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.Task
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.TaskPriority
import app.dayflow.task.TaskUpdated
import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.TestCategories
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Clock
import kotlin.uuid.Uuid
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The task editor when another writer changes or deletes its task (V3-13), on a real database file of the test's own: the
 * app runs on one repository, and a second one on the same file writes meanwhile. It never opens the app's database.
 */
@RunWith(AndroidJUnit4::class)
class EditorConflictAcceptanceTest {
    @get:Rule
    val rule = createAndroidComposeRule<AcceptanceHostActivity>()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "editor-conflict-${Uuid.random()}.db".also { assertNotEquals(DAYFLOW_DATABASE_NAME, it) }
    private val database: DayflowDatabase by lazy { buildDayflowDatabase(context, name) }
    private val app by lazy { repository() }
    private val other by lazy { repository() }
    private val categories by lazy { CategoryRepository(database, Clock.System) }
    private val lists by lazy { ListRepository(database, Clock.System) }
    private val goals by lazy { GoalRepository(database, Clock.System) }
    private val drafts by lazy { RoomEditorDraftStore(database) }
    private val preferences = FakePlannerPreferences()
    private val id = TaskId("conflict")
    /** The request to open the task's page; handled once, so a rotation does not repeat it. */
    private var request by mutableStateOf<TaskId?>(id)
    private val today = Clock.System.todayIn(TimeZone.currentSystemDefault())

    private fun repository() = TaskRepository(database, Clock.System, OccurrenceIds(AndroidSha1Digest))

    @After
    fun tearDown() {
        database.close()
        context.deleteDatabase(name)
    }

    @Composable
    private fun Content() = App(
        tasks = app,
        lists = lists,
        drafts = drafts,
        categories = categories,
        preferences = preferences,
        search = app,
        goals = goals,
        backHandler = { enabled, onBack -> BackHandler(enabled, onBack) },
        openTaskRequest = request,
        onOpenTaskRequestHandled = { request = null },
    )

    private fun draft(title: String, vararg items: String) = TaskDraft(
        title, TestCategories.RANDOM.id, null, currentWeek(),
        contentMode = if (items.isEmpty()) TaskContentMode.NOTES else TaskContentMode.CHECKLIST,
        checklist = items.map { ChecklistDraftItem(ChecklistItemId("item-$it"), it) },
    )

    /** Creates the task and opens its editor from the details page, with its subtasks loaded: Save does nothing before. */
    private fun openEditor(vararg items: String) {
        runBlocking { assertIs<TaskCreated>(app.createTask(draft("Shopping", *items), today, id)) }
        rule.setContent { Content() }
        rule.awaitText(PlannerText.EDIT_TASK)
        rule.onNodeWithText(PlannerText.EDIT_TASK).performClick()
        rule.awaitText(PlannerText.CANCEL)
        items.forEachIndexed { index, title ->
            // The editor's own field: the details page shows the same titles as text.
            val field = SemanticsMatcher.expectValue(SemanticsProperties.HintText, PlannerText.subtaskLabel(index + 1)) and hasText(title)
            rule.waitUntil(10_000) { rule.onAllNodes(field).fetchSemanticsNodes().isNotEmpty() }
        }
    }

    private fun stored(): Task? = runBlocking { app.getTask(id) }

    private fun titles(task: TaskId = id): List<String> =
        runBlocking { app.observeTaskChecklist(task).first() }?.items.orEmpty().map { it.title }

    private fun writeElsewhere(draft: TaskDraft) = runBlocking { assertIs<TaskUpdated>(other.editTask(id, draft, today = today)) }

    /** As a synchronized deletion: the rows go, with none of the app's own delete. */
    private fun deleteElsewhere() = runBlocking {
        database.useWriterConnection { connection ->
            connection.usePrepared("DELETE FROM task_checklist_items WHERE task_id = '${id.value}'") { it.step() }
            connection.usePrepared("DELETE FROM tasks WHERE id = '${id.value}'") { it.step() }
        }
    }

    private fun typeTitle(text: String) {
        rule.editorField("Title").performScrollTo().performTextReplacement(text)
        rule.waitForIdle()
    }

    private fun inPrompt(text: String): SemanticsNodeInteraction = rule.onNode(hasText(text) and hasAnyAncestor(isDialog()))

    private fun option(text: String): SemanticsNodeInteraction =
        rule.onNode(hasText(text, substring = true) and isSelectable() and hasAnyAncestor(isDialog()))

    private fun saveAndAwait(text: String) {
        rule.onNodeWithText(PlannerText.SAVE).performClick()
        rule.awaitText(text)
    }

    private fun awaitEditorClosed() = rule.awaitNoText(PlannerText.CANCEL)

    private val conflictTitle = ConflictText.title(EditorKind.TASK)

    @Test
    fun aConflictKeepsMineAndAnUnrelatedChangeSurvives() {
        openEditor()
        writeElsewhere(draft("Theirs").copy(priority = TaskPriority.HIGH))
        typeTitle("Mine")
        saveAndAwait(conflictTitle)
        option(ConflictText.KEEP_MINE).assertIsNotSelected()
        option(ConflictText.USE_OTHER).assertIsNotSelected()
        inPrompt(PlannerText.SAVE).performScrollTo().assertIsNotEnabled()
        captureScreen("editor-conflict")

        inPrompt(PlannerText.KEEP_EDITING).performScrollTo().performClick()
        rule.awaitNoText(conflictTitle)
        assertEquals("Theirs", stored()?.title, "Keep editing writes nothing")

        saveAndAwait(conflictTitle)
        option(ConflictText.KEEP_MINE).performScrollTo().performClick()
        inPrompt(PlannerText.SAVE).performScrollTo().assertIsEnabled().performClick()
        awaitEditorClosed()
        assertEquals("Mine" to TaskPriority.HIGH, stored()?.let { it.title to it.priority })
    }

    @Test
    fun aConflictUsesTheOtherDevicesValueAndRotationKeepsTheAnswer() {
        openEditor()
        writeElsewhere(draft("Theirs"))
        typeTitle("Mine")
        saveAndAwait(conflictTitle)
        option(ConflictText.USE_OTHER).performScrollTo().performClick()
        option(ConflictText.USE_OTHER).assertIsSelected()

        rule.activityRule.scenario.recreate()
        rule.activityRule.scenario.onActivity { activity -> activity.setContent { Content() } }
        rule.awaitText(conflictTitle)
        option(ConflictText.USE_OTHER).assertIsSelected()
        inPrompt(PlannerText.SAVE).performScrollTo().performClick()
        awaitEditorClosed()
        assertEquals("Theirs", stored()?.title)
    }

    @Test
    fun aSubtaskAddedElsewhereStays() {
        openEditor("Bread", "Milk")
        writeElsewhere(draft("Shopping", "Bread", "Eggs", "Milk"))
        typeTitle("Mine")
        rule.onNodeWithText(PlannerText.SAVE).performClick()
        awaitEditorClosed()
        assertEquals("Mine", stored()?.title)
        assertEquals(listOf("Bread", "Eggs", "Milk"), titles())
    }

    @Test
    fun aTaskDeletedElsewhereIsSavedAsANewOne() {
        openEditor("Bread", "Milk")
        typeTitle("Mine")
        deleteElsewhere()
        saveAndAwait(ConflictText.DELETED_TITLE)
        captureScreen("editor-task-deleted")
        inPrompt(ConflictText.SAVE_AS_NEW).performScrollTo().performClick()
        awaitEditorClosed()
        val saved = runBlocking { app.observeWeek(currentWeek()).first() }.single()
        assertNotEquals(id, saved.id)
        assertEquals("Mine", saved.title)
        assertEquals(listOf("Bread", "Milk"), titles(saved.id))
    }

    @Test
    fun aTaskDeletedElsewhereIsDiscarded() {
        openEditor()
        typeTitle("Mine")
        deleteElsewhere()
        saveAndAwait(ConflictText.DELETED_TITLE)
        assertNotNull(rule.onNodeWithText(ConflictText.DELETED_BODY).fetchSemanticsNode())
        inPrompt(PlannerText.DISCARD).performScrollTo().performClick()
        awaitEditorClosed()
        assertNull(stored())
        rule.waitUntil(10_000) { runBlocking { drafts.load() } == null }
    }
}
