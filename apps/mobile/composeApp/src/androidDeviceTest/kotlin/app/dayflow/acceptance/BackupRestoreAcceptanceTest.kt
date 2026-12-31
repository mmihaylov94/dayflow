package app.dayflow.acceptance

import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.dayflow.App
import app.dayflow.backup.BackupActions
import app.dayflow.backup.BackupAppVersion
import app.dayflow.backup.BackupFileHandle
import app.dayflow.backup.BackupFilePicker
import app.dayflow.backup.BackupFileResult
import app.dayflow.backup.BackupMetadata
import app.dayflow.backup.BackupSummary
import app.dayflow.backup.ExportOutcome
import app.dayflow.backup.LoadOutcome
import app.dayflow.backup.RestoreCoordinator
import app.dayflow.backup.RestoreOutcome
import app.dayflow.backup.RestoreState
import app.dayflow.backup.counts
import app.dayflow.backup.populatedSnapshot
import app.dayflow.backup.ui.BackupTestTags
import app.dayflow.backup.ui.BackupText
import app.dayflow.data.EditorDraft
import app.dayflow.data.EditorDraftTab
import app.dayflow.data.EditorReturn
import app.dayflow.goals.ui.GoalsText
import app.dayflow.planner.PlannerText
import app.dayflow.reminder.NotificationAccess
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskId
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.testing.FakeGoalOperations
import app.dayflow.testing.FakeListOperations
import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.FakeTaskSearch
import app.dayflow.testing.TestCategories
import app.dayflow.testing.testTask
import kotlin.test.assertEquals
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Profile → Backup and restore on a device (v2 section 5, AC-BR1, AC-BR14 to AC-BR17, AC-BR19, AC-BR20): the entry and
 * its semantics, the preview and the replace confirmation, a restore held in flight by [HeldRestoreActions] (which
 * exists only in this test source set) while the activity is recreated, Back ignored while restoring, and, after the
 * release, the Restored screen, Done to Weekly with the restored data and the restored draft opening once. The file
 * picker is bypassed: [pick] hands the result to the app as the host would. The data lives in the harness fakes, so
 * what is proved here is the UI and navigation flow, not Room (that is `PlannerRestoreRaceTest` on the host).
 */
@RunWith(AndroidJUnit4::class)
class BackupRestoreAcceptanceTest {
    @get:Rule
    val rule = createAndroidComposeRule<AcceptanceHostActivity>()

    private val week = currentWeek()
    private val tasks = FakeTaskOperations()
    private val drafts = FakeEditorDraftStore()
    private val categories = FakeCategoryOperations(tasks = tasks)
    private val preferences = FakePlannerPreferences()
    private val search = FakeTaskSearch(tasks)
    private val goals = FakeGoalOperations(tasks = tasks)
    private val epoch = MutableStateFlow(0L)
    private val coordinator = RestoreCoordinator(epoch, Clock.System)
    private val release = CompletableDeferred<Unit>()
    private val actions = HeldRestoreActions()
    private var nextResultId = 1L
    private var fileResult by mutableStateOf<BackupFileResult?>(null)

    private val metadata = BackupMetadata(2, false, Instant.parse("2026-12-06T17:42:00Z"), BackupAppVersion("0.1.0", 1), 13)
    private val summary = BackupSummary(metadata, populatedSnapshot().counts())

    private fun restoredDraft() = EditorDraft(
        targetTaskId = null,
        newTaskId = TaskId("restored-new"),
        editorReturn = EditorReturn.WEEK,
        detailReturn = null,
        listId = null,
        tab = EditorDraftTab.WEEK,
        viewedWeek = week,
        title = "Call the plumber",
        category = TestCategories.RANDOM.id,
        notes = "",
        contentMode = TaskContentMode.NOTES,
        weekStart = week,
        dueDate = null,
        repeatRule = null,
        weekdays = emptySet(),
        reminderAt = null,
        moreExpanded = false,
        initialCategory = TestCategories.RANDOM.id,
        initialWeekStart = week,
        updatedAt = Instant.parse("2026-12-06T17:00:00Z"),
        items = emptyList(),
    )

    /**
     * Stands in for the backup controller: load gives the populated snapshot; restore begins in the coordinator, then
     * waits for [release] (the slowed restore, test-only), commits the restored data into the fakes, advances the data
     * epoch and finishes, as `BackupController` and `RoomBackupStore` do.
     */
    private inner class HeldRestoreActions : BackupActions {
        override suspend fun export(target: BackupFileHandle): ExportOutcome = error("not used")

        override suspend fun load(source: BackupFileHandle): LoadOutcome =
            LoadOutcome.Loaded(summary, populatedSnapshot(), populatedSnapshot().counts())

        override suspend fun restore(
            loaded: LoadOutcome.Loaded,
            notificationAccess: () -> NotificationAccess,
            exactTimingAllowed: () -> Boolean,
        ): RestoreOutcome {
            val id = coordinator.begin() ?: return RestoreOutcome.Failed
            return withContext(NonCancellable) {
                release.await()
                tasks.seed(testTask("restored", title = "Restored plan", weekStart = week))
                drafts.save(restoredDraft())
                epoch.value += 1
                val outcome = RestoreOutcome.Restored(loaded.summary, notificationsUnavailable = false)
                coordinator.finish(id, outcome)
                outcome
            }
        }
    }

    private val picker = BackupFilePicker(
        requestExport = { _, _ -> },
        requestImport = { fileResult = BackupFileResult.ImportSource(nextResultId++, BackupFileHandle("content://test/backup.json")) },
    )

    @Composable
    private fun Root() {
        App(
            tasks = tasks,
            lists = FakeListOperations(tasks = tasks),
            drafts = drafts,
            categories = categories,
            preferences = preferences,
            search = search,
            goals = goals,
            backHandler = { enabled, onBack -> BackHandler(enabled, onBack) },
            backup = actions,
            backupFilePicker = picker,
            backupFileResult = fileResult,
            onBackupFileResultHandled = { fileResult = null },
            restoreCoordinator = coordinator,
        )
    }

    private fun start() {
        rule.runOnUiThread { rule.activity.setContent { Root() } }
        rule.waitForIdle()
    }

    /** Recreates the activity as a rotation does: the view models stay, the content is set again. */
    private fun recreate() {
        rule.activityRule.scenario.recreate()
        rule.activityRule.scenario.onActivity { activity -> activity.setContent { Root() } }
        rule.waitForIdle()
    }

    private fun systemBack() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }

    private fun openBackup() {
        rule.onNode(isSelectable() and hasText(PlannerText.PROFILE)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(PlannerText.MENU_BACKUP).performClick()
        rule.waitForIdle()
    }

    /** Backup → Restore from backup → (picked file) → preview. */
    private fun openPreview() {
        openBackup()
        rule.onNodeWithTag(BackupTestTags.RESTORE).performClick()
        rule.awaitText(BackupText.PREVIEW_TITLE)
    }

    /** Preview → Replace data… → Replace data; the restore is now held. */
    private fun confirmReplace() {
        rule.onNodeWithTag(BackupTestTags.PRIMARY).performClick()
        rule.awaitText(BackupText.CONFIRM_TITLE)
        rule.onNodeWithText(BackupText.CONFIRM_ACTION).performClick()
        rule.awaitText(BackupText.RESTORING)
    }

    private fun awaitFocusedText(text: String) {
        rule.waitUntil(10_000) { rule.onAllNodes(hasText(text) and isFocused()).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun profileOpensBackupWithItsSemanticsAndTargetsOfAtLeast48dp() {
        start()
        openBackup()

        assertEquals(true, rule.onAllNodesWithText(BackupText.TITLE).fetchSemanticsNodes().isNotEmpty())
        rule.onNodeWithText(BackupText.PRIVACY_TITLE).assertIsDisplayed()
        rule.onNodeWithTag(BackupTestTags.EXPORT).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        rule.onNodeWithTag(BackupTestTags.RESTORE).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        // The icon button lays out a 40 dp container and enlarges its touch target to 48 dp: assert the touch target.
        rule.onNode(hasClickAction() and hasAnyDescendant(hasContentDescription(PlannerText.BACK)), useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTouchTargetIsAtLeast(48f, rule.activity.resources.displayMetrics.density)

        systemBack()
        rule.onNodeWithText(PlannerText.PROFILE_NAME_FALLBACK).assertIsDisplayed()
    }

    @Test
    fun thePreviewShowsCategoriesGoalsAndTheDeviceCardAndAsksBeforeReplacing() {
        start()
        openPreview()

        awaitFocusedText(BackupText.PREVIEW_TITLE)
        // Both cards, the backup's and the device's, have a Categories and a Goals row.
        rule.onAllNodesWithText(BackupText.COUNT_CATEGORIES).assertCountEquals(2)
        rule.onAllNodesWithText(BackupText.COUNT_GOALS).assertCountEquals(2)
        rule.onAllNodesWithText(BackupText.COUNT_CATEGORIES)[0].performScrollTo().assertIsDisplayed()
        rule.onAllNodesWithText(BackupText.COUNT_GOALS)[0].performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(BackupText.DEVICE_HEADING).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(BackupText.REPLACES_BODY).performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag(BackupTestTags.PRIMARY).assertHeightIsAtLeast(48.dp)
        rule.onNodeWithTag(BackupTestTags.CANCEL).assertHeightIsAtLeast(48.dp)

        rule.onNodeWithTag(BackupTestTags.PRIMARY).performClick()
        rule.awaitText(BackupText.CONFIRM_TITLE)
        rule.onNodeWithText(BackupText.CONFIRM_ACTION).assertIsDisplayed()
        assertEquals(RestoreState.Idle, coordinator.state.value, "nothing runs before the confirmation")
        release.complete(Unit)
    }

    @Test
    fun aRestoreInFlightSurvivesRecreationIgnoresBackAndFinishesWithTheRestoredDataAndDraftOnce() {
        start()
        openPreview()
        confirmReplace()
        awaitFocusedText(BackupText.RESTORING)
        assertEquals(true, coordinator.state.value is RestoreState.Restoring)

        recreate()
        rule.awaitText(BackupText.RESTORING)
        systemBack()
        rule.onNodeWithText(BackupText.RESTORING).assertIsDisplayed()
        assertEquals(true, coordinator.state.value is RestoreState.Restoring, "Back does not leave a running restore")

        release.complete(Unit)
        rule.awaitText(BackupText.RESTORED_TITLE)
        awaitFocusedText(BackupText.RESTORED_TITLE)
        rule.onNodeWithText(BackupText.DRAFT_REOPENS).assertIsDisplayed()
        rule.onNodeWithTag(BackupTestTags.PRIMARY).assertHeightIsAtLeast(48.dp)
        rule.onAllNodesWithText("Call the plumber").assertCountEquals(0)

        rule.onNodeWithTag(BackupTestTags.PRIMARY).performClick()
        rule.waitUntil(10_000) { coordinator.state.value == RestoreState.Idle }
        rule.awaitText("Call the plumber")
        assertEquals("Call the plumber", rule.runOnIdle { drafts.stored?.title }, "the restored draft, not a pre-restore one")

        // Discarding the editor and recreating the activity does not bring the draft back through Done again.
        rule.onNodeWithText(PlannerText.CANCEL).performClick()
        rule.awaitText(PlannerText.DISCARD_TITLE)
        rule.onNodeWithText(PlannerText.DISCARD).performClick()
        rule.waitForIdle()
        rule.onAllNodesWithText("Call the plumber").assertCountEquals(0)

        recreate()
        rule.waitForIdle()
        rule.onAllNodesWithText("Call the plumber").assertCountEquals(0)
        assertEquals(RestoreState.Idle, coordinator.state.value)
    }

    @Test
    fun backOnTheRestoredResultActsAsDoneAndShowsWeeklyWithTheRestoredTask() {
        start()
        openPreview()
        confirmReplace()
        release.complete(Unit)
        rule.awaitText(BackupText.RESTORED_TITLE)

        systemBack()

        rule.waitUntil(10_000) { coordinator.state.value == RestoreState.Idle }
        // Done reopens the restored draft over Weekly; discarding it shows the restored task.
        rule.awaitText("Call the plumber")
        rule.onNodeWithText(PlannerText.CANCEL).performClick()
        rule.awaitText(PlannerText.DISCARD_TITLE)
        rule.onNodeWithText(PlannerText.DISCARD).performClick()
        rule.awaitText("Restored plan")
        rule.onNode(isSelectable() and hasText(PlannerText.WEEKLY)).assertIsDisplayed()
    }

    /**
     * A restore into the account can come while a task is open (F1-A3). The task stays in front until the data is replaced;
     * then its editor is closed, the result shows, and Done opens the draft of the backup.
     */
    @Test
    fun aRestoreThatClosesAnOpenTaskShowsItsResult() {
        start()
        rule.openNewTaskEditor(TestCategories.FITNESS)
        rule.editorField(PlannerText.TITLE).performTextInput("Typed before the restore")
        rule.waitForIdle()
        val id = checkNotNull(rule.runOnIdle { coordinator.begin() })
        rule.waitForIdle()
        rule.onNodeWithText("Typed before the restore").assertIsDisplayed()
        rule.onAllNodesWithText(BackupText.RESTORING).assertCountEquals(0)

        runBlocking {
            // As the restore does first; no write of the editor comes after the backup's draft then.
            coordinator.flushDraft()
            tasks.seed(testTask("restored", title = "Restored plan", weekStart = week))
            drafts.save(restoredDraft())
        }
        rule.runOnUiThread {
            epoch.value += 1
            coordinator.finish(id, RestoreOutcome.Restored(summary, notificationsUnavailable = false))
        }
        rule.awaitText(BackupText.RESTORED_TITLE)
        rule.onAllNodesWithText("Typed before the restore").assertCountEquals(0)

        rule.onNodeWithTag(BackupTestTags.PRIMARY).performClick()
        rule.waitUntil(10_000) { coordinator.state.value == RestoreState.Idle }
        rule.awaitText("Call the plumber")
    }

    /** A goal form with changes stays as it is while a restore looks at it and then replaces nothing (F1-M1). */
    @Test
    fun aRestoreThatReplacesNothingKeepsAFormWithChanges() {
        start()
        rule.onNode(isSelectable() and hasText(PlannerText.PROFILE)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(PlannerText.MENU_GOALS).performClick()
        rule.awaitText(GoalsText.EMPTY)
        rule.onNodeWithContentDescription(GoalsText.NEW_GOAL).performClick()
        rule.awaitText(GoalsText.CREATE)
        rule.onNode(hasSetTextAction() and hasText(GoalsText.NAME)).performTextInput("Read more")
        rule.waitForIdle()
        assertEquals(true, coordinator.hasUnstoredText)
        val id = checkNotNull(rule.runOnIdle { coordinator.begin() })
        rule.waitForIdle()
        rule.onNodeWithText("Read more").assertIsDisplayed()
        rule.onAllNodesWithText(BackupText.RESTORING).assertCountEquals(0)

        rule.runOnUiThread { coordinator.release(id) }
        rule.waitForIdle()
        rule.onNodeWithText("Read more").assertIsDisplayed()
        rule.onNodeWithText(GoalsText.CANCEL).performClick()
        rule.awaitText(PlannerText.DISCARD)
        rule.onNodeWithText(PlannerText.DISCARD).performClick()
        rule.waitUntil(10_000) { !coordinator.hasUnstoredText }
    }

    /** An untouched form goes behind the Backup page and is open again when the restore replaced nothing (F1-N1). */
    @Test
    fun aRestoreThatReplacesNothingBringsAnUntouchedFormBack() {
        start()
        rule.onNode(isSelectable() and hasText(PlannerText.PROFILE)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(PlannerText.MENU_GOALS).performClick()
        rule.awaitText(GoalsText.EMPTY)
        rule.onNodeWithContentDescription(GoalsText.NEW_GOAL).performClick()
        rule.awaitText(GoalsText.CREATE)
        val id = checkNotNull(rule.runOnIdle { coordinator.begin() })
        rule.awaitText(BackupText.RESTORING)
        rule.onAllNodesWithText(GoalsText.CREATE).assertCountEquals(0)

        rule.runOnUiThread { coordinator.release(id) }
        rule.awaitText(GoalsText.CREATE)
        rule.onAllNodesWithText(BackupText.RESTORING).assertCountEquals(0)
    }
}
