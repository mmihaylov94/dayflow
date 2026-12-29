package app.dayflow.acceptance

import android.view.KeyEvent
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.dayflow.account.AccountBinding
import app.dayflow.account.AccountController
import app.dayflow.account.AccountInfo
import app.dayflow.account.AccountStatus
import app.dayflow.account.AccountSyncState
import app.dayflow.account.AuthProblem
import app.dayflow.account.AuthResult
import app.dayflow.account.BindingState
import app.dayflow.account.StoredCredential
import app.dayflow.account.StoredSession
import app.dayflow.account.WaitingChanges
import app.dayflow.account.ui.AccountText
import app.dayflow.account.ui.FirstSyncText
import app.dayflow.planner.PlannerTestTags
import app.dayflow.planner.PlannerText
import app.dayflow.sync.SyncOverview
import app.dayflow.sync.SyncStatus
import app.dayflow.sync.ui.BannerCause
import app.dayflow.sync.ui.ConflictSamples
import app.dayflow.sync.ui.ConflictsText
import app.dayflow.sync.ui.FakeConflictResolver
import app.dayflow.sync.ui.LogoutText
import app.dayflow.testing.ACCOUNT_A
import app.dayflow.testing.FakeAccountBindings
import app.dayflow.testing.FakeAccountSync
import app.dayflow.testing.FakeAccountWipe
import app.dayflow.testing.FakeAuthApi
import app.dayflow.testing.FakeCredentialStore
import app.dayflow.testing.FakeGoogle
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.INSTALLATION
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val EMAIL = "sam@example.invalid"

/**
 * Synchronization on Profile and in the planner (V3-16) in the real app shell, over a real [AccountController] with fakes for
 * the backend, the engine and the removal. The states and their words are covered on the host; here it is what a device
 * adds: recreation, Back, focus, spoken names, large text and touch targets.
 */
@RunWith(AndroidJUnit4::class)
class SyncProfileAcceptanceTest {
    @get:Rule(order = 0)
    val display = ForcedDisplayRule()

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<AcceptanceHostActivity>()

    private val tasks = FakeTaskOperations()
    private val api = FakeAuthApi()
    private val store = FakeCredentialStore(StoredCredential.Active(StoredSession("stored", ACCOUNT_A, EMAIL)))
    private val bindings = FakeAccountBindings(AccountBinding(BindingState.BOUND, ACCOUNT_A, EMAIL, INSTALLATION))
    private val sync = FakeAccountSync()
    private val wipe = FakeAccountWipe(store, bindings, sync)
    private val resolver = FakeConflictResolver(ConflictSamples.schedule, ConflictSamples.changed)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val accounts by lazy {
        AccountController(api, store, bindings, FakeGoogle(), scope, sync = sync, wipe = wipe)
    }

    @After
    fun tearDown() = scope.cancel()

    private fun engine(status: SyncStatus, pending: Int = 0) {
        sync.waiting = WaitingChanges(pending)
        sync.states.value = AccountSyncState(isPlannerReady = true, isBound = true, overview = SyncOverview(status, null, pending, 2))
    }

    private fun start(status: SyncStatus, pending: Int = 0) {
        engine(status, pending)
        rule.startApp(tasks, accounts = accounts, conflicts = resolver)
        rule.waitUntil(5_000) { accounts.uiState.status is AccountStatus.SignedIn }
        rule.waitForIdle()
    }

    private fun recreate() = rule.recreateApp(tasks, accounts = accounts, conflicts = resolver)

    private fun tab(label: String) = rule.onNode(isSelectable() and hasText(label))

    private fun openProfile() {
        tab(PlannerText.PROFILE).performClick()
        rule.awaitText(AccountText.ACCOUNT)
    }

    private fun button(label: String): SemanticsNodeInteraction = rule.onNode(hasClickAction() and hasText(label))
    private fun assertTarget(node: SemanticsNodeInteraction) =
        node.assertTouchTargetIsAtLeast(48f, rule.activity.resources.displayMetrics.density)

    private fun awaitFocus(text: String) = rule.waitUntil(5_000) {
        rule.onAllNodes(isFocused() and hasText(text)).fetchSemanticsNodes().isNotEmpty()
    }

    private fun back() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }

    private fun askToLogOut() {
        openProfile()
        button(PlannerText.LOG_OUT).performScrollTo().assertIsEnabled().performClick()
    }

    @ForcedDisplay(widthDp = 320, fontScale = 2f)
    @Test
    fun theCardKeepsEveryActionReachableWithLargeText() {
        start(SyncStatus.Pending(3), pending = 3)
        openProfile()
        rule.onNode(hasText("3 changes waiting to sync")).performScrollTo().assertIsDisplayed()
        // It also shows what only comes and goes; the lasting changes are spoken beside it.
        rule.onNode(hasText("3 changes waiting to sync")).assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion))
        listOf(AccountText.SYNC_NOW, AccountText.MANAGE_ACCOUNT, PlannerText.LOG_OUT).forEach {
            assertTarget(button(it).performScrollTo().assertIsDisplayed())
        }
        val conflicts = rule.onNodeWithContentDescription("Sync conflicts, 1 conflict to decide · 1 notice").performScrollTo()
        conflicts.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        assertTarget(conflicts)
        captureScreen("sync-card-large-text")
    }

    private fun announced(text: String) =
        rule.onAllNodes(hasTestTag(PlannerTestTags.ANNOUNCEMENT) and hasContentDescription(text)).fetchSemanticsNodes().isNotEmpty()

    private fun isSilent() =
        rule.onAllNodes(hasTestTag(PlannerTestTags.ANNOUNCEMENT) and SemanticsMatcher.keyIsDefined(SemanticsProperties.ContentDescription))
            .fetchSemanticsNodes().isEmpty()

    @Test
    fun aLastingChangeIsAnnouncedPolitelyAndSyncingIsNot() {
        start(SyncStatus.Synced(null))
        openProfile()
        rule.waitUntil(5_000) { isSilent() }
        rule.onNode(hasTestTag(PlannerTestTags.ANNOUNCEMENT))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        rule.runOnIdle { engine(SyncStatus.Offline(1), pending = 1) }
        rule.waitUntil(5_000) { announced("Not connected") }
        rule.waitUntil(5_000) { isSilent() }
        listOf(SyncStatus.Syncing, SyncStatus.Offline(2)).forEach { status ->
            rule.runOnIdle { engine(status, pending = 2) }
            rule.mainClock.advanceTimeBy(1_000)
            assertTrue(isSilent(), "$status")
        }
        rule.runOnIdle { engine(SyncStatus.Synced(null)) }
        rule.waitUntil(5_000) { announced("Up to date") }
    }

    @ForcedDisplay(widthDp = 320, fontScale = 2f)
    @Test
    fun theBannersActionGoesBelowItsLargeText() = assertTheBannersActionIsBelow("sync-banner-large-text")

    /** An ordinary phone's width: beside the action, the text would have room for one or two words a line. */
    @ForcedDisplay(widthDp = 411, fontScale = 2f)
    @Test
    fun theBannersActionGoesBelowItsLargeTextOnAnOrdinaryPhone() = assertTheBannersActionIsBelow("sync-banner-large-text-411")

    private fun assertTheBannersActionIsBelow(screenshot: String) {
        api.account = AuthResult.Problem(AuthProblem.SESSION_REVOKED)
        engine(SyncStatus.Synced(null))
        rule.startApp(tasks, accounts = accounts, conflicts = resolver)
        rule.runOnIdle { accounts.refresh() }
        rule.awaitText(BannerCause.ENDED.text)
        val text = rule.onNode(hasText(BannerCause.ENDED.text)).fetchSemanticsNode().boundsInRoot
        val action = button(AccountText.SIGN_IN_AGAIN)
        assertTarget(action)
        assertTrue(action.fetchSemanticsNode().boundsInRoot.top >= text.bottom)
        captureScreen(screenshot)
    }

    @Test
    fun theConflictPagesSurviveRecreationAndBackLeadsToProfile() {
        start(SyncStatus.Synced(null))
        openProfile()
        rule.onNodeWithContentDescription("Sync conflicts, 1 conflict to decide · 1 notice").performScrollTo().performClick()
        rule.awaitText(ConflictsText.INTRO)
        recreate()
        rule.awaitText(ConflictsText.INTRO)
        back()
        rule.awaitText(AccountText.ACCOUNT)
    }

    @Test
    fun aBannerScrollsWithTheListAndLeadsToTheSignIn() {
        start(SyncStatus.Offline(1), pending = 1)
        rule.awaitText(BannerCause.OFFLINE.text)
        tab(PlannerText.INBOX).performClick()
        rule.awaitText(BannerCause.OFFLINE.text)
        captureScreen("sync-banner-backlog")
        api.account = AuthResult.Problem(AuthProblem.SESSION_REVOKED)
        rule.runOnIdle { accounts.refresh() }
        rule.awaitText(BannerCause.ENDED.text)
        rule.onAllNodesWithText(BannerCause.OFFLINE.text).assertCountEquals(0)
        assertTarget(button(AccountText.SIGN_IN_AGAIN))
        button(AccountText.SIGN_IN_AGAIN).performClick()
        rule.awaitText(AccountText.CONTINUE_WITH_GOOGLE)
        back()
        rule.awaitText(AccountText.ACCOUNT)
    }

    @ForcedDisplay(widthDp = 320, fontScale = 2f)
    @Test
    fun theQuestionSurvivesRecreationReadsItsCountsAndCancelKeepsEverything() {
        start(SyncStatus.Offline(3), pending = 3)
        askToLogOut()
        rule.awaitText(LogoutText.QUESTION_LOSING)
        awaitFocus(LogoutText.QUESTION_LOSING)
        recreate()
        rule.awaitText(LogoutText.QUESTION_LOSING)
        rule.onNode(hasText(AccountText.NOT_SYNCED) and hasText("3")).performScrollTo().assertIsDisplayed()
        rule.onNode(hasText(AccountText.NOT_DECIDED) and hasText("0")).performScrollTo().assertIsDisplayed()
        assertTarget(button(LogoutText.CONFIRM_LOSING).performScrollTo().assertIsDisplayed())
        captureScreen("sync-logout-large-text")
        // The question has a window of its own, so Back goes through the system.
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        rule.awaitNoText(LogoutText.QUESTION_LOSING)
        rule.runOnIdle { assertEquals(0, wipe.wipes) }
        rule.onNode(hasText(AccountText.ACCOUNT)).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun afterALogoutAndANewSignInThePlannerOpensOnWeekly() {
        start(SyncStatus.Synced(null))
        askToLogOut()
        rule.awaitText(LogoutText.QUESTION)
        // Profile's own Log out, behind the question, has the same words.
        rule.onNode(hasClickAction() and hasText(LogoutText.CONFIRM) and hasAnyAncestor(isDialog())).performClick()
        rule.awaitText(AccountText.info(AccountInfo.LOGGED_OUT))
        rule.runOnIdle { assertEquals(1, wipe.wipes) }

        button(AccountText.CONTINUE_WITH_GOOGLE).performScrollTo().performClick()
        rule.waitUntil(5_000) { accounts.uiState.status is AccountStatus.SignedIn }
        rule.runOnIdle { engine(SyncStatus.Synced(null)) }
        rule.awaitText(FirstSyncText.READY)
        tab(PlannerText.WEEKLY).assert(isSelected())
        recreate()
        rule.onAllNodesWithText(FirstSyncText.READY).assertCountEquals(0)
    }

    @Test
    fun withoutAccountsNothingOfItShows() {
        rule.startApp(tasks)
        rule.waitForIdle()
        BannerCause.entries.forEach { rule.onAllNodesWithText(it.text).assertCountEquals(0) }
        tab(PlannerText.PROFILE).performClick()
        rule.awaitText(PlannerText.PROFILE_NAME_FALLBACK)
        rule.onAllNodesWithText(AccountText.ACCOUNT).assertCountEquals(0)
        rule.onNode(hasText(PlannerText.LOG_OUT)).performScrollTo()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Disabled))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
    }
}
