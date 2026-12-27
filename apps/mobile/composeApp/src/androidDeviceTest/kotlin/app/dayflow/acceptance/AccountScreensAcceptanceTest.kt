package app.dayflow.acceptance

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.dayflow.account.AccountController
import app.dayflow.account.AccountNotice
import app.dayflow.account.AuthProblem
import app.dayflow.account.AuthResult
import app.dayflow.account.SignInOutcome
import app.dayflow.account.StoredCredential
import app.dayflow.account.ui.AccountText
import app.dayflow.planner.PlannerText
import app.dayflow.testing.ACCOUNT_A
import app.dayflow.testing.FakeAccountBindings
import app.dayflow.testing.FakeAuthApi
import app.dayflow.testing.FakeCredentialStore
import app.dayflow.testing.FakeGoogle
import app.dayflow.testing.FakeTaskOperations
import kotlin.test.assertEquals
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val EMAIL = "sam@example.invalid"
private const val PASSWORD = "a long password"

/**
 * The account card and pages in the real app shell (V3-14), over a real [AccountController] whose backend, storage and
 * Google are the fakes of the shared tests. What the controller decides is covered on the host; here it is what a device
 * adds: the keyboard, recreation, large text, touch targets and the labels a screen reader gets.
 */
@RunWith(AndroidJUnit4::class)
class AccountScreensAcceptanceTest {
    @get:Rule(order = 0)
    val display = ForcedDisplayRule()

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<AcceptanceHostActivity>()

    private val tasks = FakeTaskOperations()
    private val api = FakeAuthApi()
    private val store = FakeCredentialStore()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val accounts = AccountController(api, store, FakeAccountBindings(), FakeGoogle(), scope)

    @After
    fun tearDown() = scope.cancel()

    private fun openProfile(accounts: AccountController = this.accounts) {
        rule.startApp(tasks, accounts = accounts)
        rule.onNode(isSelectable() and hasText(PlannerText.PROFILE)).performClick()
        rule.awaitText(AccountText.ACCOUNT)
    }

    private fun openWelcome() {
        openProfile()
        rule.onNodeWithText(AccountText.START).performScrollTo().performClick()
        rule.awaitText(AccountText.WELCOME)
    }

    private fun field(label: String): SemanticsNodeInteraction = rule.onNode(hasSetTextAction() and hasText(label))
    private fun button(label: String): SemanticsNodeInteraction = rule.onNode(hasClickAction() and hasText(label))
    private fun type(label: String, text: String) = field(label).performScrollTo().performTextInput(text)

    private fun editable(label: String): String =
        field(label).fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    /** Registers through the pages, so that the code page is open. */
    private fun openCodePage() {
        openWelcome()
        button(AccountText.CREATE_WITH_EMAIL).performScrollTo().performClick()
        rule.awaitText(AccountText.REGISTER_BODY)
        type(AccountText.EMAIL, EMAIL)
        type(AccountText.PASSWORD, PASSWORD)
        button("Create account").performClick()
        rule.awaitText(AccountText.codeSent(EMAIL))
    }

    private fun assertTarget(node: SemanticsNodeInteraction) =
        node.assertTouchTargetIsAtLeast(48f, rule.activity.resources.displayMetrics.density)

    @Test
    fun withoutAnAccountControllerProfileHasNoAccountCard() {
        rule.startApp(tasks)
        rule.onNode(isSelectable() and hasText(PlannerText.PROFILE)).performClick()
        rule.awaitText(PlannerText.PROFILE_NAME_FALLBACK)

        rule.onAllNodesWithText(AccountText.ACCOUNT).assertCountEquals(0)
    }

    @Test
    fun theCodeSurvivesRecreationAndSignsInOnlyWhenItIsSubmitted() {
        openCodePage()
        type(AccountText.CODE, "123")
        rule.recreateApp(tasks, accounts = accounts)
        rule.awaitText(AccountText.codeSent(EMAIL))
        assertEquals("123", editable(AccountText.CODE))
        rule.onAllNodesWithText(PASSWORD).assertCountEquals(0)

        button("Verify email").performClick()
        rule.awaitText("Enter all 6 digits of the code.")
        field(AccountText.CODE).performTextReplacement("123456")
        assertEquals("123456", editable(AccountText.CODE))
        rule.runOnIdle { assertEquals(1, api.formCalls.size, "only the registration was sent") }

        button("Verify email").performClick()
        rule.awaitText(AccountText.signedInAs(EMAIL))
        rule.runOnIdle { assertEquals(ACCOUNT_A, store.session?.accountId) }
        button(AccountText.SIGN_OUT).performScrollTo().assertIsEnabled()
        rule.onAllNodesWithText(AccountText.START).assertCountEquals(0)
    }

    @Test
    fun theKeyboardLeavesTheCodeAndItsActionVisible() {
        openCodePage()
        field(AccountText.CODE).performScrollTo().performClick()
        rule.activity.awaitImeVisible()
        rule.activity.awaitImeSettled()
        rule.waitForIdle()

        val limit = rule.activity.bottomLimitPx()
        field(AccountText.CODE).assertCompletelyVisible(0, limit, "code field")
        button("Verify email").assertCompletelyVisible(0, limit, "Verify email")
        captureScreen("account-code-keyboard")
    }

    @ForcedDisplay(widthDp = 320, fontScale = 2f)
    @Test
    fun largeTextOnANarrowScreenKeepsEveryActionReachable() {
        openWelcome()
        listOf(AccountText.CONTINUE_WITH_GOOGLE, AccountText.CREATE_WITH_EMAIL, AccountText.SIGN_IN_WITH_EMAIL).forEach {
            assertTarget(button(it).performScrollTo().assertIsDisplayed())
        }
        captureScreen("account-welcome-large-text")
        button(AccountText.CREATE_WITH_EMAIL).performScrollTo().performClick()
        rule.awaitText(AccountText.REGISTER_BODY)
        type(AccountText.EMAIL, EMAIL)
        type(AccountText.PASSWORD, PASSWORD)
        assertTarget(button(AccountText.HAVE_ACCOUNT).performScrollTo().assertIsDisplayed())
        button("Create account").performClick()
        rule.awaitText(AccountText.codeSent(EMAIL))
        listOf(AccountText.REQUEST_NEW_CODE, AccountText.CHANGE_EMAIL, AccountText.SIGN_IN).forEach {
            assertTarget(button(it).performScrollTo().assertIsDisplayed())
        }
        assertTarget(button("Verify email").assertIsDisplayed())
        captureScreen("account-code-large-text")
    }

    @Test
    fun passwordsHavePasswordSemanticsAndErrorsAreAnnouncedOnTheirField() {
        openWelcome()
        button(AccountText.SIGN_IN_WITH_EMAIL).performScrollTo().performClick()
        rule.awaitText(AccountText.FORGOT)
        type(AccountText.EMAIL, EMAIL)
        type(AccountText.PASSWORD, PASSWORD)
        field(AccountText.PASSWORD).assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Password))
        assertTarget(rule.onNodeWithContentDescription(AccountText.SHOW_PASSWORD))

        api.signIn = AuthResult.Problem(AuthProblem.INVALID_CREDENTIALS)
        rule.onNode(hasClickAction() and hasText(AccountText.SIGN_IN) and !isSelectable()).performClick()
        rule.waitUntil(10_000) {
            field(AccountText.PASSWORD).fetchSemanticsNode().config.contains(SemanticsProperties.Error)
        }
        assertEquals(EMAIL, editable(AccountText.EMAIL))
    }

    @Test
    fun anAccountThatCannotBeReadIsExplainedOnTheCardAndTheFirstPage() {
        // Its own controller: the shared one may already have read the empty store.
        val unreadable = FakeCredentialStore(StoredCredential.Ended(accountId = null, email = null, deleted = false))
        openProfile(AccountController(api, unreadable, FakeAccountBindings(), FakeGoogle(), scope))
        rule.awaitText(AccountText.ACCOUNT_UNREADABLE)
        button(AccountText.SIGN_OUT).performScrollTo().assertIsDisplayed()
        button(AccountText.SIGN_IN_AGAIN).performScrollTo().performClick()

        rule.awaitText(AccountText.CONTINUE_WITH_GOOGLE)
        rule.onNodeWithText(AccountText.ACCOUNT_UNREADABLE).performScrollTo().assertIsDisplayed()
        button(AccountText.CONTINUE_WITH_GOOGLE).performScrollTo().performClick()
        rule.awaitText(AccountText.noticeOnPage(AccountNotice.ACCOUNT_UNREADABLE))
        rule.onNodeWithText(AccountText.ACCOUNT_UNREADABLE).performScrollTo().assertIsDisplayed()
        rule.onAllNodesWithText("Use the same account as before", substring = true).assertCountEquals(0)
        captureScreen("account-unreadable")
    }

    @Test
    fun anAccountScheduledForDeletionIsExplainedAndBackLeadsToProfileNotSignedIn() {
        api.signIn = AuthResult.Ok(SignInOutcome.DeletionPending(Clock.System.now() + 20.days))
        openWelcome()
        button(AccountText.SIGN_IN_WITH_EMAIL).performScrollTo().performClick()
        rule.awaitText(AccountText.FORGOT)
        type(AccountText.EMAIL, EMAIL)
        type(AccountText.PASSWORD, PASSWORD)
        button(AccountText.SIGN_IN).performClick()

        rule.awaitText(AccountText.DELETION_SCHEDULED)
        rule.onNodeWithText(AccountText.DELETION_NOT_SIGNED_IN).performScrollTo().assertIsDisplayed()
        button(AccountText.BACK_TO_PROFILE).performClick()
        rule.awaitText(AccountText.NOT_SIGNED_IN)
        rule.runOnIdle { assertEquals(null, store.session) }
    }
}
