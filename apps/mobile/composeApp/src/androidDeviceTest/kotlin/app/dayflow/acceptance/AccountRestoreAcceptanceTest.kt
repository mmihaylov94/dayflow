package app.dayflow.acceptance

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.dayflow.account.ui.AccountText
import app.dayflow.backup.BackupAppVersion
import app.dayflow.backup.BackupMetadata
import app.dayflow.backup.BackupSummary
import app.dayflow.backup.ExportFailure
import app.dayflow.backup.counts
import app.dayflow.backup.populatedSnapshot
import app.dayflow.backup.ui.BackupPhase
import app.dayflow.backup.ui.BackupScreen
import app.dayflow.backup.ui.BackupScreenActions
import app.dayflow.backup.ui.BackupText
import app.dayflow.backup.ui.BackupUiState
import app.dayflow.planner.LocalTaskDateFormat
import app.dayflow.planner.rememberTaskDateFormat
import app.dayflow.reminder.NotificationAccess
import app.dayflow.reminder.ReminderAccessController
import app.dayflow.sync.restore.PrepareOutcome
import app.dayflow.sync.restore.ui.RestoreTestTags
import app.dayflow.sync.restore.ui.RestoreText
import app.dayflow.theme.DayflowTheme
import kotlin.math.min
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val EMAIL = "sam@example.invalid"

/**
 * The last question before a backup replaces a whole account (V3-17), on a phone in landscape with the largest text: the least
 * room it gets. What the restore does is covered on the host.
 */
@RunWith(AndroidJUnit4::class)
class AccountRestoreAcceptanceTest {
    @get:Rule(order = 0)
    val display = ForcedDisplayRule()

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<AcceptanceHostActivity>()

    private val summary = BackupSummary(
        BackupMetadata(3, false, Instant.parse("2026-12-06T17:42:00Z"), BackupAppVersion("0.1.0", 1), 16),
        populatedSnapshot().counts(),
    )
    private var phase by mutableStateOf(BackupPhase.AccountPreview(PrepareOutcome.Ready("one", summary, pending = 3, EMAIL), isConfirming = true))
    private val snackbars = SnackbarHostState()
    private var isExportRunning by mutableStateOf(false)
    private var exports by mutableIntStateOf(0)
    private var restores by mutableIntStateOf(0)

    private fun start() {
        rule.rotateToLandscape()
        rule.setContent {
            DayflowTheme {
                CompositionLocalProvider(LocalTaskDateFormat provides rememberTaskDateFormat()) {
                    BackupScreen(
                        state = BackupUiState(phase),
                        snackbarHostState = snackbars,
                        backHandler = { _, _ -> },
                        access = ReminderAccessController(NotificationAccess.Allowed, true, {}, {}, {}),
                        timeZone = TimeZone.UTC,
                        actions = BackupScreenActions(
                            onShown = {},
                            onBack = {},
                            onExport = { exports++ },
                            onChooseFile = {},
                            onRequestReplace = {},
                            onDismissConfirmation = { phase = phase.copy(isConfirming = false) },
                            onConfirmReplace = {},
                            onRetryRestore = {},
                            onCancel = {},
                            onDone = {},
                            onConfirmAccountRestore = { restores++ },
                        ),
                        isBound = true,
                        isExportRunning = isExportRunning,
                    )
                }
            }
        }
        rule.awaitText(RestoreText.CONFIRM_TITLE)
    }

    private val dp get() = rule.activity.resources.displayMetrics.density

    /** In the question: the page behind it has a Cancel, too. */
    private fun cancel() = rule.onNode(hasClickAction() and hasText(BackupText.CANCEL) and hasAnyAncestor(isDialog()))

    /** A strip of a line counts as displayed, so three lines of the text, or all of a shorter one, have to show at once. */
    private fun SemanticsNodeInteraction.assertReadable(name: String) {
        performScrollTo().assertIsDisplayed()
        val node = fetchSemanticsNode()
        val needed = min(node.size.height - 1f, 120 * dp)
        assertTrue(node.boundsInRoot.height >= needed, "$name shows ${node.boundsInRoot.height} px of ${node.size.height}")
    }

    @ForcedDisplay(widthDp = 800, fontScale = 2f)
    @Test
    fun theLastQuestionScrollsAsOneInAShortWindowWithLargeText() {
        start()
        rule.waitUntil(5_000) { rule.onAllNodes(isFocused() and hasText(RestoreText.CONFIRM_TITLE)).fetchSemanticsNodes().isNotEmpty() }
        captureScreen("account-restore-question-landscape")
        listOf(RestoreText.CONFIRM_TITLE, RestoreText.confirmBody(EMAIL), checkNotNull(RestoreText.pending(3)), RestoreText.LATER_CHANGES).forEach {
            rule.onNode(hasText(it)).assertReadable(it)
        }
        listOf(rule.onNodeWithTag(RestoreTestTags.EXPORT), rule.onNodeWithTag(RestoreTestTags.CONFIRM), cancel()).forEach {
            it.assertReadable("button")
            it.assertTouchTargetIsAtLeast(48f, dp)
        }
        captureScreen("account-restore-question-landscape-end")

        rule.onNodeWithTag(RestoreTestTags.EXPORT).performScrollTo().performClick()
        rule.onNodeWithTag(RestoreTestTags.CONFIRM).performScrollTo().performClick()
        rule.runOnIdle { assertEquals(1 to 1, exports to restores) }
        cancel().performScrollTo().performClick()
        rule.awaitNoText(RestoreText.CONFIRM_TITLE)

        rule.runOnIdle { phase = phase.copy(isConfirming = true) }
        rule.awaitText(RestoreText.CONFIRM_TITLE)
        rule.pressSystemBack()
        rule.awaitNoText(RestoreText.CONFIRM_TITLE)
        rule.runOnIdle { assertEquals(1 to 1, exports to restores) }
    }

    @Test
    fun anExportThatStillRunsHoldsTheNextOneAndTheRestore() {
        isExportRunning = true
        start()
        rule.onNodeWithTag(RestoreTestTags.EXPORT).performScrollTo().assertIsNotEnabled()
        rule.onNode(hasText(BackupText.EXPORTING) and hasAnyAncestor(isDialog())).performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag(RestoreTestTags.CONFIRM).assertIsNotEnabled()
        cancel().assertIsEnabled()
        val failed = BackupPhase.ExportFailed(ExportFailure.WriteFailed)
        rule.runOnIdle {
            isExportRunning = false
            phase = phase.copy(export = failed)
        }
        rule.awaitText(checkNotNull(AccountText.export(failed)))
        rule.onNodeWithTag(RestoreTestTags.EXPORT).performScrollTo().assertIsEnabled()
        rule.onNodeWithTag(RestoreTestTags.CONFIRM).performScrollTo().assertIsEnabled()
    }
}
