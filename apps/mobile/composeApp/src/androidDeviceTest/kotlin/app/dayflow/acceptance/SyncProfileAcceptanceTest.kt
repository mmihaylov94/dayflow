package app.dayflow.acceptance

import android.view.KeyEvent
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertAll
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
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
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
import app.dayflow.account.PlannerAccess
import app.dayflow.account.SetupFailure
import app.dayflow.account.StoredCredential
import app.dayflow.account.StoredSession
import app.dayflow.account.WaitingChanges
import app.dayflow.account.ui.AccountText
import app.dayflow.account.ui.GateText
import app.dayflow.planner.PlannerTestTags
import app.dayflow.planner.PlannerText
import app.dayflow.sync.SyncOverview
import app.dayflow.sync.SyncStatus
import app.dayflow.sync.ui.Attention
import app.dayflow.sync.ui.ConflictSamples
import app.dayflow.sync.ui.ConflictsText
import app.dayflow.sync.ui.FailureText
import app.dayflow.sync.ui.FakeConflictResolver
import app.dayflow.sync.ui.LogoutText
import app.dayflow.sync.ui.StatusTestTags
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
 * The account on Profile and what the planner says about its data, in the real app shell, over a real [AccountController] with
 * fakes for the backend, the engine and the removal. The states and their words are covered on the host; here it is what a
 * device adds: recreation, Back, focus, spoken names, large text and touch targets.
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
        sync.states.value = AccountSyncState(ACCOUNT_A, PlannerAccess.READY, isBound = true, overview = SyncOverview(status, null, pending, 2))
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
        awaitHeader()
    }

    private fun header() = rule.onNodeWithTag(PlannerTestTags.PROFILE_HEADER)
    private fun awaitHeader() =
        rule.waitUntil(5_000) { rule.onAllNodes(hasTestTag(PlannerTestTags.PROFILE_HEADER)).fetchSemanticsNodes().isNotEmpty() }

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
    fun theHeaderAndEveryRowAreReachableOnceWithLargeText() {
        start(SyncStatus.Pending(3), pending = 3)
        openProfile()
        rule.onAllNodes(hasTestTag(PlannerTestTags.PROFILE_HEADER)).assertCountEquals(1)
        header().performScrollTo().assertIsDisplayed()
            .assert(hasContentDescription("$EMAIL, ${PlannerText.MENU_PROFILE_SETTINGS}"))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        assertTarget(header())
        // The app shell of these tests has no backups.
        val rows = listOf(
            PlannerText.MENU_LISTS, PlannerText.MENU_HISTORY, PlannerText.MENU_REVIEW, PlannerText.MENU_GOALS, PlannerText.MENU_CATEGORIES,
            PlannerText.MENU_PROFILE_SETTINGS, PlannerText.LOG_OUT,
        )
        rows.forEach { label ->
            rule.onAllNodesWithText(label).assertCountEquals(1)
            val row = button(label).performScrollTo().assertIsDisplayed()
            row.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            assertTarget(row)
        }
        val conflicts = rule.onNode(conflictsRow).performScrollTo().assertIsDisplayed()
        conflicts.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        assertTarget(conflicts)
        captureScreen("profile-large-text")
        rule.onAllNodesWithText("sync", substring = true, ignoreCase = true).assertCountEquals(0)
    }

    private val conflictsRow = hasClickAction() and hasText(ConflictsText.REVIEW) and hasText("1 change to decide · 1 notice")

    @Test
    fun theHeaderAndTheRowOpenProfileSettingsAndBackLeadsToProfile() {
        start(SyncStatus.Synced(null))
        openProfile()
        listOf(header(), button(PlannerText.MENU_PROFILE_SETTINGS)).forEach { way ->
            way.performScrollTo().performClick()
            rule.awaitText(AccountText.ADD_NAME)
            listOf("Sign-in methods", "Signed-in devices", "Delete account").forEach { button(it).performScrollTo().assertIsDisplayed() }
            recreate()
            rule.awaitText(AccountText.ADD_NAME)
            back()
            awaitHeader()
        }
        captureScreen("profile")
    }

    /** In one place only, or a screen reader would say it twice. */
    private fun announced(text: String): Boolean {
        val places = rule.onAllNodes(hasContentDescription(text)).fetchSemanticsNodes()
        assertTrue(places.size <= 1, "$text is spoken ${places.size} times")
        return places.any { it.config.getOrNull(SemanticsProperties.TestTag) == PlannerTestTags.ANNOUNCEMENT }
    }

    private fun isSilent() =
        rule.onAllNodes(hasTestTag(PlannerTestTags.ANNOUNCEMENT) and SemanticsMatcher.keyIsDefined(SemanticsProperties.ContentDescription))
            .fetchSemanticsNodes().isEmpty()

    @Test
    fun anUpdateIsAnnouncedPolitelyAndAMissingConnectionIsNot() {
        start(SyncStatus.Synced(null))
        rule.waitUntil(5_000) { isSilent() }
        // Weekly has its own beside this one, for what it hides. Each speaks only its own words.
        rule.onAllNodes(hasTestTag(PlannerTestTags.ANNOUNCEMENT)).assertCountEquals(2)
            .assertAll(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        listOf(SyncStatus.Offline(1), SyncStatus.Syncing, SyncStatus.Offline(2)).forEach { status ->
            rule.runOnIdle { engine(status, pending = 2) }
            rule.mainClock.advanceTimeBy(1_000)
            assertTrue(isSilent(), "$status")
        }
        rule.runOnIdle { engine(SyncStatus.UpgradeRequired(isNewer = false), pending = 2) }
        rule.waitUntil(5_000) { announced(Attention.Upgrade.text) }
        rule.waitUntil(5_000) { isSilent() }
        rule.onNodeWithText(Attention.Upgrade.text).assertIsDisplayed()
        captureScreen("upgrade-banner")
    }

    /** AS9: the same card wherever it shows, and it goes by itself. */
    @ForcedDisplay(widthDp = 320, fontScale = 2f)
    @Test
    fun theFailureCardIsReachableWithLargeTextAndGoesByItself() {
        start(SyncStatus.Synced(null))
        val ready = checkNotNull(sync.states.value)
        rule.runOnIdle { sync.states.value = ready.copy(setupFailure = SetupFailure.STORAGE) }
        listOf(PlannerText.WEEKLY, PlannerText.INBOX, PlannerText.PROFILE).forEach { page ->
            tab(page).performClick()
            rule.awaitText(FailureText.reason(SetupFailure.STORAGE))
            rule.onAllNodes(hasTestTag(StatusTestTags.FAILURE)).assertCountEquals(1)
            assertTarget(rule.onNodeWithTag(StatusTestTags.TRY_AGAIN).performScrollTo().assertIsDisplayed())
        }
        captureScreen("failure-card-large-text")
        rule.runOnIdle { sync.states.value = ready }
        rule.awaitNoText(FailureText.TITLE)
    }

    @ForcedDisplay(widthDp = 320, fontScale = 2f)
    @Test
    fun signingInAgainIsReachableWithLargeText() = assertSignInAgain("gate-again-large-text")

    @ForcedDisplay(widthDp = 411, fontScale = 2f)
    @Test
    fun signingInAgainIsReachableWithLargeTextOnAnOrdinaryPhone() = assertSignInAgain("gate-again-large-text-411")

    private fun assertSignInAgain(screenshot: String) {
        api.account = AuthResult.Problem(AuthProblem.SESSION_REVOKED)
        engine(SyncStatus.Synced(null))
        rule.startApp(tasks, accounts = accounts, conflicts = resolver)
        rule.runOnIdle { accounts.refresh() }
        rule.awaitText(AccountText.SIGN_IN_AGAIN)
        listOf(AccountText.CONTINUE_WITH_GOOGLE, AccountText.SIGN_IN_WITH_EMAIL, GateText.LOG_OUT).forEach {
            assertTarget(button(it).performScrollTo().assertIsDisplayed())
        }
        captureScreen(screenshot)
    }

    @Test
    fun theConflictPagesSurviveRecreationAndBackLeadsToProfile() {
        start(SyncStatus.Synced(null))
        openProfile()
        rule.onNode(conflictsRow).performScrollTo().performClick()
        rule.awaitText(ConflictsText.INTRO)
        recreate()
        rule.awaitText(ConflictsText.INTRO)
        back()
        awaitHeader()
    }

    @Test
    fun aSessionThatEndsTakesThePlannerAway() {
        start(SyncStatus.UpgradeRequired(isNewer = false), pending = 1)
        rule.awaitText(Attention.Upgrade.text)
        tab(PlannerText.INBOX).performClick()
        rule.awaitText(Attention.Upgrade.text)
        captureScreen("upgrade-banner-backlog")
        api.account = AuthResult.Problem(AuthProblem.SESSION_REVOKED)
        rule.runOnIdle { accounts.refresh() }
        rule.awaitText(AccountText.SIGN_IN_AGAIN)
        rule.onAllNodesWithText(Attention.Upgrade.text).assertCountEquals(0)
        rule.onAllNodesWithText(PlannerText.INBOX).assertCountEquals(0)
        recreate()
        rule.awaitText(AccountText.SIGN_IN_AGAIN)
        button(AccountText.SIGN_IN_WITH_EMAIL).performScrollTo().performClick()
        rule.awaitText(AccountText.FORGOT)
        back()
        rule.awaitText(AccountText.SIGN_IN_AGAIN)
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
        rule.onNode(hasText(AccountText.NOT_SAVED_CHANGES) and hasText("3")).performScrollTo().assertIsDisplayed()
        rule.onAllNodesWithText(AccountText.NOT_DECIDED).assertCountEquals(0)
        assertTarget(button(LogoutText.CONFIRM_LOSING).performScrollTo().assertIsDisplayed())
        captureScreen("sync-logout-large-text")
        // The question has a window of its own, so Back goes through the system.
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        rule.awaitNoText(LogoutText.QUESTION_LOSING)
        rule.runOnIdle { assertEquals(0, wipe.wipes) }
        header().performScrollTo().assertIsDisplayed()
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
        rule.awaitText(PlannerText.WEEKLY)
        tab(PlannerText.WEEKLY).assert(isSelected())
    }

    @Test
    fun withoutAccountsNothingOfItShows() {
        rule.startApp(tasks)
        rule.waitForIdle()
        rule.onAllNodesWithText(Attention.Upgrade.text).assertCountEquals(0)
        tab(PlannerText.PROFILE).performClick()
        rule.awaitText(PlannerText.MENU_LISTS)
        rule.onAllNodes(hasTestTag(PlannerTestTags.PROFILE_HEADER)).assertCountEquals(0)
        // Nothing that cannot be used is there.
        listOf(PlannerText.MENU_PROFILE_SETTINGS, PlannerText.LOG_OUT).forEach { rule.onAllNodesWithText(it).assertCountEquals(0) }
        rule.onAllNodes(hasClickAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.Disabled)).assertCountEquals(0)
    }
}
