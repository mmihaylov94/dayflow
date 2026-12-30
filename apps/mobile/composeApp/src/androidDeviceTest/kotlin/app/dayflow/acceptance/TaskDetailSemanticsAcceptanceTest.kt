package app.dayflow.acceptance

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.dayflow.planner.CategoryColorKey
import app.dayflow.planner.LocalTaskDateFormat
import app.dayflow.planner.LocalWeekRangeFormat
import app.dayflow.planner.PlannerTestTags
import app.dayflow.planner.PlannerText
import app.dayflow.planner.PriorityGlyphKey
import app.dayflow.planner.RestoreAnnouncement
import app.dayflow.planner.TaskDetailScreen
import app.dayflow.planner.TaskDetailState
import app.dayflow.task.CategoryColor
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.DeletedSubtask
import app.dayflow.task.TaskChecklist
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskId
import app.dayflow.task.TaskPriority
import app.dayflow.testing.EnglishTaskDateFormat
import app.dayflow.testing.EnglishWeekRangeFormat
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestCategories
import app.dayflow.testing.testChecklistItem
import app.dayflow.testing.testTask
import app.dayflow.theme.DayflowTheme
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The task details page on a device (AC-TF13, AC-TF15, AC-TF24 device part): a row tap opens details; Back and Edit task
 * have labels and click actions; each subtask is a toggleable checkbox row named by its title whose tick is stored at
 * once, the last tick completes the task and any untick reopens it; a notes task shows its notes and no checkboxes.
 */
@RunWith(AndroidJUnit4::class)
class TaskDetailSemanticsAcceptanceTest {
    @get:Rule
    val rule = createAndroidComposeRule<AcceptanceHostActivity>()

    private val week = currentWeek()
    private val packId = TaskId("pack")
    private val notesId = TaskId("notes")

    private fun start(): FakeTaskOperations {
        val fake = FakeTaskOperations().apply {
            seedChecklistTask(
                testTask("pack", title = "Pack bag", weekStart = week),
                listOf(testChecklistItem("x1", "Passport"), testChecklistItem("x2", "Charger", position = 1)),
            )
            seed(testTask("notes", title = "Water plants", weekStart = week, notes = "Back garden"))
        }
        rule.startApp(fake)
        rule.waitForIdle()
        return fake
    }

    private fun openDetails(title: String) {
        rule.onAllNodesWithText(title).onFirst().performScrollTo().performClick()
        rule.awaitText(PlannerText.TASK_DETAILS)
        rule.waitForIdle()
    }

    private fun checkbox(title: String) = rule.onNode(isToggleable() and hasText(title))

    private val isCheckbox = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox)

    @Test
    fun aRowTapOpensDetailsWithLabelledBackAndEditActions() {
        start()

        openDetails("Pack bag")

        rule.onNodeWithText(PlannerText.TASK_DETAILS).assertIsDisplayed()
        rule.onNodeWithText("Pack bag").assertIsDisplayed()
        val back = rule.onNodeWithContentDescription(PlannerText.BACK)
        back.assertHasClickAction()
        back.assertIsEnabled()
        val edit = rule.onNode(hasText(PlannerText.EDIT_TASK) and hasClickAction())
        edit.assertIsDisplayed()
        edit.assertIsEnabled()
        edit.assertHeightIsAtLeast(48.dp)
        captureScreen("task-details-subtasks")
    }

    @Test
    fun eachSubtaskIsAToggleableCheckboxNamedByItsTitleAndATickIsStoredAtOnce() {
        val fake = start()
        openDetails("Pack bag")

        listOf("Passport", "Charger").forEach { title ->
            val node = checkbox(title)
            node.assertIsDisplayed()
            node.assert(isCheckbox)
            node.assertIsOff()
            node.assertHeightIsAtLeast(48.dp)
        }
        rule.onNodeWithContentDescription(PlannerText.subtaskProgressLabel(0, 2)).assertExists()

        checkbox("Passport").performClick()
        rule.waitForIdle()

        checkbox("Passport").assertIsOn()
        checkbox("Charger").assertIsOff()
        assertEquals(listOf(true, false), rule.onFake(fake) { checklistOf(packId).map { it.isChecked } }, "stored at once")
        rule.onNodeWithContentDescription(PlannerText.subtaskProgressLabel(1, 2)).assertExists()
        rule.onNodeWithText(PlannerText.SUBTASKS).assertExists()
    }

    @Test
    fun theLastTickCompletesTheTaskAndAnUntickReopensIt() {
        val fake = start()
        openDetails("Pack bag")

        checkbox("Passport").performClick()
        checkbox("Charger").performClick()
        rule.waitForIdle()

        rule.onNodeWithText(PlannerText.TASK_COMPLETED).assertExists()
        assertEquals(true, rule.onFake(fake) { tasks.single { it.id == packId }.isCompleted })

        checkbox("Charger").performClick()
        rule.waitForIdle()

        rule.onNodeWithText(PlannerText.TASK_COMPLETED).assertDoesNotExist()
        rule.onNodeWithText(PlannerText.SUBTASKS).assertExists()
        assertEquals(false, rule.onFake(fake) { tasks.single { it.id == packId }.isCompleted })
        assertEquals(ChecklistItemId("x1"), rule.onFake(fake) { checklistOf(packId).first { it.isChecked }.id }, "the user's tick stays")
    }

    @Test
    fun aNotesTaskShowsItsNotesWithNoCheckboxes() {
        start()

        openDetails("Water plants")

        rule.onNodeWithText(PlannerText.NOTES_HEADING).assertExists()
        rule.onNodeWithText("Back garden").assertIsDisplayed()
        rule.onAllNodes(isToggleable()).assertCountEquals(0)
    }

    @Test
    fun backReturnsToTheWeekAndEditOpensTheEditorWithTheTask() {
        start()
        openDetails("Water plants")

        rule.onNodeWithContentDescription(PlannerText.BACK).performClick()
        rule.awaitNoText(PlannerText.TASK_DETAILS)
        rule.onAllNodesWithText("Water plants").onFirst().assertExists()

        openDetails("Water plants")
        rule.onNode(hasText(PlannerText.EDIT_TASK) and hasClickAction()).performClick()
        rule.awaitText(PlannerText.SAVE)
        rule.editorField("Title").assertExists()
        assertEquals("Water plants", rule.editorField("Title").editableText())
    }

    /** F001 F3: one priority line for every value, read once as its text (the arrow is decorative). */
    @Test
    fun thePriorityLineIsReadOnceAsItsText() {
        val fake = FakeTaskOperations().apply {
            seed(
                testTask("hi", title = "High task", weekStart = week, priority = TaskPriority.HIGH),
                testTask("mid", title = "Medium task", weekStart = week),
                testTask("lo", title = "Low task", weekStart = week, priority = TaskPriority.LOW),
            )
        }
        rule.startApp(fake)
        rule.waitForIdle()
        listOf("High task" to TaskPriority.HIGH, "Medium task" to TaskPriority.MEDIUM, "Low task" to TaskPriority.LOW)
            .forEach { (title, priority) ->
                openDetails(title)
                val line = rule.onNodeWithTag(PlannerTestTags.DETAIL_PRIORITY)
                line.assertIsDisplayed()
                line.assertTextEquals(PlannerText.priorityDetail(priority))
                line.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ContentDescription))
                rule.onNodeWithContentDescription(PlannerText.BACK).performClick()
                rule.waitForIdle()
            }
    }

    /** Post-v2 smoke fixes AC2.6: the details line keeps its text and High and Low are led by the rows' glyph. */
    @Test
    fun theHighAndLowPriorityLinesCarryTheGlyphAndMediumDoesNot() {
        val fake = FakeTaskOperations().apply {
            seed(
                testTask("hi", title = "High task", weekStart = week, priority = TaskPriority.HIGH),
                testTask("mid", title = "Medium task", weekStart = week),
                testTask("lo", title = "Low task", weekStart = week, priority = TaskPriority.LOW),
            )
        }
        rule.startApp(fake)
        rule.waitForIdle()
        listOf("High task" to TaskPriority.HIGH, "Medium task" to TaskPriority.MEDIUM, "Low task" to TaskPriority.LOW)
            .forEach { (title, priority) ->
                openDetails(title)
                rule.onNodeWithTag(PlannerTestTags.DETAIL_PRIORITY).assertTextEquals(PlannerText.priorityDetail(priority))
                val glyphs = rule.onAllNodes(
                    SemanticsMatcher.keyIsDefined(PriorityGlyphKey) and hasAnyAncestor(hasTestTag(PlannerTestTags.DETAIL_PRIORITY)),
                    useUnmergedTree = true,
                ).fetchSemanticsNodes().map { it.config[PriorityGlyphKey] }
                assertEquals(if (priority == TaskPriority.MEDIUM) emptyList() else listOf(priority.id), glyphs, "$title's glyph")
                rule.onNodeWithContentDescription(PlannerText.BACK).performClick()
                rule.waitForIdle()
            }
    }

    /**
     * While changes are captured, a restored subtask gets a new ID ([DeletedSubtask.restoredId]); its Undo is still
     * announced, with the row it came back to. The page is composed on its own because the fake restores the old ID.
     */
    @Test
    fun undoAnnouncesASubtaskThatComesBackUnderANewId() = assertUndoIsAnnounced(restoredId = "new", "new")

    @Test
    fun undoAnnouncesASubtaskThatComesBackUnderItsOwnId() = assertUndoIsAnnounced(restoredId = "x2", "x2")

    /** The delete did not happen in the account, so the old ID is found at once in place of the planned one (F001-A7). */
    @Test
    fun undoAnnouncesASubtaskThatIsFoundUnderItsOldId() = assertUndoIsAnnounced(restoredId = "new", "x2")

    /** Synchronization gives the old ID back just after the new one was listed (F001-A7). */
    @Test
    fun undoAnnouncesASubtaskOnceWhenItsOldIdReturns() = assertUndoIsAnnounced(restoredId = "new", "new", "x2")

    /** The page of an Undo that planned [restoredId], after which the checklist lists the item under each of [listedIds] in turn. */
    private fun assertUndoIsAnnounced(restoredId: String, vararg listedIds: String) {
        val passport = testChecklistItem("x1", "Passport")
        val charger = testChecklistItem("x2", "Charger", position = 1)
        val deleted = DeletedSubtask(packId, charger, parentCompletedAt = null, restoredId = ChecklistItemId(restoredId))
        var detail by mutableStateOf(
            TaskDetailState(
                taskId = packId,
                task = testTask("pack", title = "Pack bag", weekStart = week, contentMode = TaskContentMode.CHECKLIST),
                checklist = TaskChecklist(packId, listOf(passport)),
                deletedSubtask = deleted,
            ),
        )
        rule.setContent {
            CompositionLocalProvider(
                LocalWeekRangeFormat provides EnglishWeekRangeFormat,
                LocalTaskDateFormat provides EnglishTaskDateFormat,
            ) {
                DayflowTheme {
                    TaskDetailScreen(
                        detail = detail,
                        today = week.date,
                        categories = TestCategories.all,
                        snackbarHostState = SnackbarHostState(),
                        backHandler = { _, _ -> },
                        onBack = {},
                        onEdit = {},
                        onTick = { _, _ -> },
                        onTickAnnounced = {},
                        onRetryChecklist = {},
                        onCloneSubtask = {},
                        onConvertSubtask = {},
                        onDeleteSubtask = {},
                        onUndoSubtaskDelete = { detail = detail.copy(pendingSubtaskActions = setOf(charger.id)) },
                        onRestoreAnnounced = { id ->
                            if (detail.restoreAnnouncement?.id == id) detail = detail.copy(restoreAnnouncement = null)
                        },
                    )
                }
            }
        }
        rule.waitForIdle()

        // From here on every frame is looked at: TalkBack speaks a live region each time its words change.
        val restored = PlannerText.subtaskRestored("Charger", 2)
        val live = SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)
        val words = mutableListOf<String?>()
        val others = mutableSetOf<String>()
        fun watch() = repeat(20) {
            rule.mainClock.advanceTimeByFrame()
            rule.waitForIdle()
            words += rule.onNodeWithTag(PlannerTestTags.ANNOUNCEMENT).fetchSemanticsNode().config
                .getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
            others += rule.onAllNodes(live and !hasTestTag(PlannerTestTags.ANNOUNCEMENT), useUnmergedTree = true).fetchSemanticsNodes().flatMap { node ->
                node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() +
                    node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
            }
        }
        rule.mainClock.autoAdvance = false
        rule.onNodeWithText(PlannerText.UNDO).performClick()
        watch()

        // As the ViewModel does: storage has the item, the bar hides, the action ends, and the checklist lists the item.
        rule.runOnIdle {
            detail = detail.copy(deletedSubtask = null, restoreAnnouncement = RestoreAnnouncement(1, charger.title, number = 2))
        }
        rule.runOnIdle { detail = detail.copy(pendingSubtaskActions = emptySet()) }
        watch()
        val listed = listedIds.map { charger.copy(id = ChecklistItemId(it)) }
        listed.forEach { item ->
            rule.runOnIdle { detail = detail.copy(checklist = TaskChecklist(packId, listOf(passport, item))) }
            watch()
        }
        val back = listed.last()
        // The list changes again, for example because the change was synced.
        rule.runOnIdle { detail = detail.copy(checklist = TaskChecklist(packId, listOf(passport.copy(title = "Passport and visa"), back))) }
        watch()

        val spoken = words.filterIndexed { at, text -> text != null && (at == 0 || text != words[at - 1]) }
        assertEquals(1, spoken.count { it == restored }, "$spoken")
        assertEquals(restored, spoken.last(), "nothing is said after it")
        assertEquals(emptyList(), others.filter { "restored" in it.lowercase() }, "no other node says it too")
    }

    /** Post-v2 smoke fixes AC3.4: the details page draws the task's category icon in the category's color. */
    @Test
    fun theDetailsCategoryIconCarriesTheCategoryColor() {
        val fake = FakeTaskOperations().apply {
            seed(testTask("pack", title = "Pack bag", category = TestCategories.WORK_TASKS, weekStart = week))
        }
        val categories = FakeCategoryOperations(
            listOf(
                TestCategories.WORK_TASKS.copy(colorKey = CategoryColor.BLUE.key),
                *TestCategories.all.drop(1).toTypedArray(),
            ),
            tasks = fake,
        )
        rule.startApp(fake, categories)
        rule.waitForIdle()

        openDetails("Pack bag")

        val keys = rule.onAllNodes(SemanticsMatcher.keyIsDefined(CategoryColorKey), useUnmergedTree = true)
            .fetchSemanticsNodes().map { it.config[CategoryColorKey] }
        assertTrue(CategoryColor.BLUE.key in keys, "the details icon is blue: $keys")
    }
}
