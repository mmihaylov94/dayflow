package app.dayflow.acceptance

import androidx.activity.compose.BackHandler
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.dayflow.account.AccountAlert
import app.dayflow.account.AccountBinding
import app.dayflow.account.AccountController
import app.dayflow.account.AccountInfo
import app.dayflow.account.AccountNotice
import app.dayflow.account.AccountPage
import app.dayflow.account.AccountStatus
import app.dayflow.account.AccountSyncState
import app.dayflow.account.AuthProblem
import app.dayflow.account.AuthResult
import app.dayflow.account.BindingState
import app.dayflow.account.DeletionCancellation
import app.dayflow.account.PlannerAccess
import app.dayflow.account.SignInMethod
import app.dayflow.account.SignInOutcome
import app.dayflow.account.SignedInDevice
import app.dayflow.account.StoredCredential
import app.dayflow.account.StoredSession
import app.dayflow.account.WaitingChanges
import app.dayflow.account.ui.AccountPages
import app.dayflow.account.ui.AccountText
import app.dayflow.account.ui.BackupExport
import app.dayflow.account.ui.GateText
import app.dayflow.backup.ExportFailure
import app.dayflow.backup.ui.BackupPhase
import app.dayflow.backup.ui.BackupText
import app.dayflow.planner.AndroidTaskDateFormat
import app.dayflow.planner.LocalTaskDateFormat
import app.dayflow.planner.PlannerTestTags
import app.dayflow.planner.PlannerText
import app.dayflow.testing.ACCOUNT_A
import app.dayflow.testing.FakeAccountBindings
import app.dayflow.testing.FakeAccountSync
import app.dayflow.testing.FakeAccountWipe
import app.dayflow.testing.FakeAuthApi
import app.dayflow.testing.FakeCredentialStore
import app.dayflow.testing.FakeGoogle
import app.dayflow.testing.FakeSignInMethods
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.INSTALLATION
import app.dayflow.theme.DayflowTheme
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertTrue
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
 * The account pages in the real app shell (V3-14), over a real [AccountController] whose backend, storage and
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

    /** A device without any data: whoever signs in gets the planner with the next run. */
    private val newDevice = FakeAccountSync().apply {
        states.value = AccountSyncState(accountId = null, access = PlannerAccess.UNKNOWN, isBound = false)
        onRun = { if (store.session != null) states.value = AccountSyncState(ACCOUNT_A, PlannerAccess.READY, isBound = true) }
    }
    private val accounts = AccountController(api, store, FakeAccountBindings(), FakeGoogle(), scope, sync = newDevice)

    @After
    fun tearDown() = scope.cancel()

    /** After a sign-in the planner is there, and Profile says whose it is. */
    private fun assertSignedIn() {
        rule.awaitText(PlannerText.PROFILE)
        rule.onNode(isSelectable() and hasText(PlannerText.PROFILE)).performClick()
        rule.waitUntil(10_000) { rule.onAllNodes(hasTestTag(PlannerTestTags.PROFILE_HEADER) and hasContentDescription(EMAIL, substring = true)).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun openWelcome() {
        rule.startApp(tasks, accounts = accounts)
        rule.awaitText(AccountText.WELCOME)
        rule.onAllNodesWithText(PlannerText.PROFILE).assertCountEquals(0)
    }

    private fun field(label: String): SemanticsNodeInteraction = rule.onNode(hasSetTextAction() and hasText(label))
    private fun button(label: String): SemanticsNodeInteraction = rule.onNode(hasClickAction() and hasText(label))

    /**
     * Types once the keyboard is connected to the field, as a person has to. A keyboard that connects later still knows the
     * field as it was before, and what it commits then puts that back over the typed text.
     */
    private fun type(label: String, text: String) {
        openKeyboard(label)
        field(label).performTextInput(text)
        rule.waitForIdle()
    }

    private fun openKeyboard(label: String) {
        awaitKeyboardSettled()
        field(label).performScrollTo().performClick()
        rule.activity.awaitImeVisible()
        awaitKeyboardSettled()
    }

    /** The page moves with the keyboard, and a tap or a check that meets it finds its target elsewhere. */
    private fun awaitKeyboardSettled() {
        rule.activity.awaitImeSettled()
        rule.waitForIdle()
    }

    private fun editable(label: String): String =
        field(label).fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    /** Registers through the pages, so that the code page is open. */
    private fun openCodePage() {
        openWelcome()
        button(AccountText.CREATE_ACCOUNT).performScrollTo().performClick()
        rule.awaitText(AccountText.REGISTER_BODY)
        type(AccountText.NAME, "Sam Example")
        type(AccountText.EMAIL, EMAIL)
        type(AccountText.PASSWORD, PASSWORD)
        button("Create account").performClick()
        rule.awaitText(AccountText.codeSent(EMAIL))
    }

    private fun assertTarget(node: SemanticsNodeInteraction) =
        node.assertTouchTargetIsAtLeast(48f, rule.activity.resources.displayMetrics.density)

    @Test
    fun withoutAnAccountControllerProfileHasNoHeader() {
        rule.startApp(tasks)
        rule.onNode(isSelectable() and hasText(PlannerText.PROFILE)).performClick()
        rule.awaitText(PlannerText.MENU_LISTS)

        rule.onAllNodes(hasTestTag(PlannerTestTags.PROFILE_HEADER)).assertCountEquals(0)
        rule.onAllNodesWithText(PlannerText.MENU_PROFILE_SETTINGS).assertCountEquals(0)
    }

    @Test
    fun theCodeSurvivesRecreationAndSignsInOnlyWhenItIsSubmitted() {
        openCodePage()
        type(AccountText.CODE, "123")
        rule.recreateApp(tasks, accounts = accounts)
        rule.awaitText(AccountText.codeSent(EMAIL))
        assertEquals("123", editable(AccountText.CODE))
        rule.onAllNodesWithText(PASSWORD).assertCountEquals(0)

        // The field had the focus, so the keyboard opens again by itself, and the page moves with it.
        awaitOpenKeyboard()
        button("Verify email").performClick()
        rule.awaitText("Enter all 6 digits of the code.")
        openKeyboard(AccountText.CODE)
        field(AccountText.CODE).performTextReplacement("123456")
        assertEquals("123456", editable(AccountText.CODE))
        rule.runOnIdle { assertEquals(1, api.formCalls.size, "only the registration was sent") }

        button("Verify email").performClick()
        assertSignedIn()
        rule.runOnIdle { assertEquals(ACCOUNT_A, store.session?.accountId) }
        button(PlannerText.LOG_OUT).performScrollTo().assertIsEnabled()
    }

    // ---- The keyboard and focus of a rejected attempt (F001-2) ----

    private val codeField = hasSetTextAction() and hasText(AccountText.CODE)
    private val incomplete = "Enter all 6 digits of the code."

    private fun verify() = button("Verify email").performClick()

    /** The code field has focus and its error, no message stands beside it, and the keyboard is open. */
    private fun assertRejected(message: String, digits: String) {
        rule.waitUntil(10_000) {
            rule.onAllNodes(codeField and isFocused()).fetchSemanticsNodes()
                .any { it.config.getOrNull(SemanticsProperties.Error) == message }
        }
        awaitOpenKeyboard()
        assertEquals(digits, editable(AccountText.CODE))
        rule.onAllNodes(isFocused()).assertCountEquals(1)
        rule.onAllNodesWithText(message).assertCountEquals(1)
        rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion) and hasText(message, substring = true))
            .assertCountEquals(0)
        rule.runOnIdle { assertEquals(null, accounts.uiState.form?.focus, "asked for once") }
    }

    /** Nobody taps the field: the page opens it. */
    private fun awaitOpenKeyboard() {
        rule.waitUntil("The keyboard is not open", 10_000) { rule.activity.imeVisible() }
        awaitKeyboardSettled()
        assertTrue(rule.activity.imeVisible(), "The keyboard closed again")
    }

    private fun closeKeyboard() {
        awaitOpenKeyboard()
        rule.pressSystemBack()
        assertTrue(rule.activity.awaitImeHidden(), "Back closes the keyboard first")
        awaitKeyboardSettled()
        rule.awaitText(AccountText.codeSent(EMAIL))
    }

    private fun assertRequests(expected: Int) = rule.runOnIdle { assertEquals(expected, api.formCalls.size) }

    @Test
    fun anEmptyCodeIsRejectedOnItsFieldWithTheKeyboardOpen() {
        openCodePage()
        closeKeyboard()
        verify()
        assertRejected(incomplete, "")
        assertRequests(1)
    }

    @Test
    fun everyRejectedAttemptOpensTheKeyboardThatWasClosedByHand() {
        openCodePage()
        type(AccountText.CODE, "123")
        repeat(3) {
            closeKeyboard()
            verify()
            assertRejected(incomplete, "123")
        }
        // With the keyboard open as well.
        verify()
        assertRejected(incomplete, "123")
        assertRequests(1)
        captureScreen("account-code-rejected")
    }

    @Test
    fun aWrongCodeComesBackToItsFieldAndTheRightOneSignsIn() {
        openCodePage()
        val accepted = api.verifyEmail
        api.verifyEmail = AuthResult.Problem(AuthProblem.INVALID_CODE)
        type(AccountText.CODE, "123456")
        assertRequests(1)
        val wrong = "This code is wrong or has expired. Check it, or request a new one."
        verify()
        assertRejected(wrong, "123456")
        assertRequests(2)
        closeKeyboard()
        verify()
        assertRejected(wrong, "123456")
        assertRequests(3)

        api.verifyEmail = accepted
        field(AccountText.CODE).performTextReplacement("654321")
        rule.waitForIdle()
        assertRequests(3)
        verify()
        rule.awaitText(PlannerText.PROFILE)
        assertRequests(4)
        rule.runOnIdle { assertEquals(null, accounts.uiState.form) }
        assertTrue(rule.activity.awaitImeHidden(), "the planner has no field open")
    }

    /** What the page said before is not said again, and the field that the user is in keeps focus and its digits. */
    private fun assertStaysInTheCode(recreate: () -> Unit) {
        openCodePage()
        button(AccountText.REQUEST_NEW_CODE).performScrollTo().performClick()
        val said = AccountText.info(AccountInfo.CODE_REQUESTED)
        rule.awaitText(said)
        awaitFocus(said)
        type(AccountText.CODE, "123")
        recreate()
        rule.awaitText(said)
        rule.waitUntil(5_000) { rule.onAllNodes(codeField and isFocused()).fetchSemanticsNodes().isNotEmpty() }
        awaitOpenKeyboard()
        rule.onAllNodes(isFocused()).assertCountEquals(1)
        field(AccountText.CODE).assert(isFocused())
        assertEquals("123", editable(AccountText.CODE))

        verify()
        assertRejected(incomplete, "123")
        rule.onAllNodesWithText(said).assertCountEquals(0)
        assertRequests(2)
    }

    @Test
    fun aRecreatedPageKeepsTheFieldAndTheNextRejectionOpensTheKeyboard() =
        assertStaysInTheCode { rule.recreateApp(tasks, accounts = accounts) }

    @Test
    fun aRotatedPageKeepsTheFieldAndTheNextRejectionOpensTheKeyboard() =
        assertStaysInTheCode { rule.recreateApp(tasks, accounts = accounts, recreate = { rule.rotateToLandscape() }) }

    /** The same effect on the other pages: a rejected password, over a field whose keyboard was closed by hand. */
    @Test
    fun aRejectedPasswordOpensTheKeyboardAgain() {
        openAccountPage(AccountPage.CHANGE_PASSWORD)
        type(AccountText.CURRENT_PASSWORD, PASSWORD)
        type(AccountText.NEW_PASSWORD, "short")
        repeat(2) {
            awaitOpenKeyboard()
            rule.pressSystemBack()
            assertTrue(rule.activity.awaitImeHidden(), "Back closes the keyboard first")
            awaitKeyboardSettled()
            button("Change password").performClick()
            rule.waitUntil(10_000) {
                rule.onAllNodes(hasSetTextAction() and hasText(AccountText.NEW_PASSWORD) and isFocused()).fetchSemanticsNodes()
                    .any { SemanticsProperties.Error in it.config }
            }
            awaitOpenKeyboard()
        }
        rule.runOnIdle { assertEquals(0, api.calls.count { it.startsWith("change-password") }) }
    }

    @Test
    fun theKeyboardLeavesTheCodeAndItsActionVisible() {
        openCodePage()
        field(AccountText.CODE).performScrollTo().performClick()
        rule.activity.awaitImeVisible()
        awaitKeyboardSettled()

        val limit = rule.activity.bottomLimitPx()
        field(AccountText.CODE).assertCompletelyVisible(0, limit, "code field")
        button("Verify email").assertCompletelyVisible(0, limit, "Verify email")
        captureScreen("account-code-keyboard")
    }

    /** The keyboard leaves about 130 dp there, less than the header, a field and the action need together. */
    @Test
    fun theKeyboardInLandscapeLeavesTheCodeAndItsActionVisible() {
        rule.rotateToLandscape()
        openCodePage()
        field(AccountText.CODE).performScrollTo().performClick()
        rule.activity.awaitImeVisible()
        awaitKeyboardSettled()

        val limit = rule.activity.bottomLimitPx()
        field(AccountText.CODE).assertCompletelyVisible(rule.activity.statusBarBottomPx(), limit, "code field")
        button("Verify email").assertCompletelyVisible(0, limit, "Verify email")
        // The page stays in the middle of a wide window.
        val bounds = field(AccountText.CODE).fetchSemanticsNode().boundsInRoot
        assertEquals(rule.activity.window.decorView.width / 2f, bounds.center.x, 80f)
        captureScreen("account-code-keyboard-landscape")
    }

    @ForcedDisplay(widthDp = 320, fontScale = 2f)
    @Test
    fun largeTextOnANarrowScreenKeepsEveryActionReachable() {
        openWelcome()
        listOf(AccountText.CONTINUE_WITH_GOOGLE, AccountText.SIGN_IN_WITH_EMAIL, AccountText.CREATE_ACCOUNT).forEach {
            assertTarget(button(it).performScrollTo().assertIsDisplayed())
        }
        captureScreen("account-welcome-large-text")
        button(AccountText.CREATE_ACCOUNT).performScrollTo().performClick()
        rule.awaitText(AccountText.REGISTER_BODY)
        type(AccountText.NAME, "Sam Example")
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
    fun anAccountThatIsLostIsExplainedOnTheFirstPage() {
        // Its own controller: the shared one may already have read the empty store.
        val unreadable = FakeCredentialStore(StoredCredential.Ended(accountId = null, email = null, deleted = false))
        rule.startApp(tasks, accounts = AccountController(api, unreadable, FakeAccountBindings(), FakeGoogle(), scope, sync = newDevice))
        rule.awaitText(AccountText.SIGN_IN_AGAIN)
        rule.onNodeWithText(GateText.UNREADABLE).performScrollTo().assertIsDisplayed()
        button(GateText.LOG_OUT).performScrollTo().assertIsDisplayed()
        button(AccountText.CONTINUE_WITH_GOOGLE).performScrollTo().performClick()
        rule.awaitText(AccountText.notice(AccountNotice.ACCOUNT_UNREADABLE))
        rule.onAllNodesWithText("Use the same account as before", substring = true).assertCountEquals(0)
        captureScreen("account-unreadable")
    }

    @Test
    fun aDeletionOfferShowsItsDateAndNotNowLeadsBackNotSignedIn() {
        val purgeAt = Clock.System.now() + 20.days
        api.signIn = AuthResult.Ok(SignInOutcome.DeletionPending(purgeAt, DeletionCancellation("cancel-token", purgeAt)))
        openWelcome()
        button(AccountText.SIGN_IN_WITH_EMAIL).performScrollTo().performClick()
        rule.awaitText(AccountText.FORGOT)
        type(AccountText.EMAIL, EMAIL)
        type(AccountText.PASSWORD, PASSWORD)
        button(AccountText.SIGN_IN).performClick()

        rule.awaitText(AccountText.DELETION_SCHEDULED)
        rule.onNodeWithText(AccountText.DELETION_CANCEL_BODY).performScrollTo().assertIsDisplayed()
        assertTarget(button(AccountText.CANCEL_DELETION).assertIsDisplayed())
        captureScreen("account-deletion-offer")
        assertTarget(button(AccountText.NOT_NOW).assertIsDisplayed())
        button(AccountText.NOT_NOW).performClick()
        rule.awaitText(AccountText.WELCOME)
        rule.runOnIdle { assertEquals(null, store.session) }
    }

    // ---- The signed-in account's pages, opened as Profile's header does ----

    private val sync = FakeAccountSync().apply {
        waiting = WaitingChanges(pending = 3, conflicts = 1)
        states.value = AccountSyncState(ACCOUNT_A, PlannerAccess.READY, isBound = true)
    }
    private var exports = 0
    private var exportPhase by mutableStateOf<BackupPhase>(BackupPhase.Idle)

    /** Only the pages, over an account whose planner is on this device. Its own controller, because the store is read once. */
    private fun openAccountPage(page: AccountPage, method: SignInMethod = SignInMethod.PASSWORD): AccountController {
        val signedIn = FakeCredentialStore(StoredCredential.Active(StoredSession("stored", ACCOUNT_A, EMAIL)))
        val bindings = FakeAccountBindings(AccountBinding(BindingState.BOUND, ACCOUNT_A, EMAIL, INSTALLATION))
        val bound = AccountController(
            api, signedIn, bindings, FakeGoogle(), scope, sync = sync, wipe = FakeAccountWipe(signedIn, bindings, sync),
            signInMethods = FakeSignInMethods(method),
        )
        rule.setContent {
            DayflowTheme {
                CompositionLocalProvider(LocalTaskDateFormat provides AndroidTaskDateFormat(Locale.UK)) {
                    AccountPages(
                        bound, remember { SnackbarHostState() }, { enabled, onBack -> BackHandler(enabled, onBack) },
                        export = BackupExport(exportPhase, canStart = exportPhase != BackupPhase.Exporting) { exports++ },
                    )
                }
            }
        }
        rule.waitUntil(5_000) { bound.uiState.status is AccountStatus.SignedIn }
        rule.runOnIdle { bound.openAccount(page) }
        rule.waitForIdle()
        return bound
    }

    private fun awaitFocus(text: String) = rule.waitUntil(5_000) {
        rule.onAllNodes(isFocused() and hasText(text)).fetchSemanticsNodes().isNotEmpty()
    }

    private fun isHeading(text: String) = rule.onNode(hasText(text) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))

    @ForcedDisplay(widthDp = 320, fontScale = 2f)
    @Test
    fun theAccountRowsAreButtonsAndEveryPageIsReachableWithLargeText() {
        openAccountPage(AccountPage.ACCOUNT)
        listOf("Add your name", "Sign-in methods", "Signed-in devices", "Delete account").forEach {
            val row = button(it).performScrollTo().assertIsDisplayed()
            row.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            assertTarget(row)
        }
        captureScreen("account-manage-large-text")
        button("Delete account").performScrollTo().performClick()
        rule.awaitText(AccountText.deletes(EMAIL))
        awaitFocus(AccountText.deletes(EMAIL))
        isHeading(AccountText.BEFORE_YOU_DELETE).performScrollTo().assertIsDisplayed()
        rule.onNode(hasText(AccountText.NOT_SAVED_CHANGES) and hasText("3")).performScrollTo().assertIsDisplayed()
        rule.onNode(hasText(AccountText.NOT_DECIDED) and hasText("1")).performScrollTo().assertIsDisplayed()
        assertTarget(button(AccountText.EXPORT_BACKUP).performScrollTo().assertIsDisplayed())
        button(AccountText.EXPORT_BACKUP).performClick()
        rule.runOnIdle { assertEquals(1, exports) }
        listOf(AccountText.CANCEL, AccountText.CONTINUE).forEach { assertTarget(button(it).assertIsDisplayed()) }
        captureScreen("account-delete-large-text")
    }

    @Test
    fun backWaitsForTheResultOfARunningExport() {
        val bound = openAccountPage(AccountPage.DELETE)
        fun back() = rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.runOnIdle { exportPhase = BackupPhase.Exporting }
        rule.awaitText(BackupText.EXPORTING)
        back()
        rule.waitForIdle()
        button(AccountText.CANCEL).assertIsNotEnabled()
        rule.runOnIdle { assertEquals(AccountPage.DELETE, bound.uiState.form?.page) }
        rule.runOnIdle { exportPhase = BackupPhase.ExportFailed(ExportFailure.WriteFailed) }
        rule.awaitText(checkNotNull(AccountText.export(exportPhase)))
        back()
        rule.waitForIdle()
        rule.runOnIdle { assertEquals(AccountPage.ACCOUNT, bound.uiState.form?.page) }
    }

    /** Both fields are passwords, a refusal belongs to the current one, and the result says what it did to the other devices. */
    @ForcedDisplay(widthDp = 320, fontScale = 2f)
    @Test
    fun thePasswordIsChangedWithTheCurrentOne() {
        openAccountPage(AccountPage.CHANGE_PASSWORD)
        awaitKeyboardSettled()
        listOf(AccountText.CURRENT_PASSWORD, AccountText.NEW_PASSWORD).forEach { label ->
            assertTrue(SemanticsProperties.Password in field(label).performScrollTo().fetchSemanticsNode().config, label)
        }
        rule.onNodeWithText(AccountText.CHANGE_PASSWORD_HELP).performScrollTo().assertIsDisplayed()
        api.changePassword = AuthResult.Problem(AuthProblem.INVALID_CREDENTIALS)
        type(AccountText.CURRENT_PASSWORD, "not this one")
        type(AccountText.NEW_PASSWORD, "another long password")
        button("Change password").performClick()
        val wrong = "The current password is incorrect."
        rule.awaitText(wrong)
        assertEquals(wrong, field(AccountText.CURRENT_PASSWORD).fetchSemanticsNode().config[SemanticsProperties.Error])
        captureScreen("account-change-password")
        api.changePassword = AuthResult.Ok(Unit)
        type(AccountText.CURRENT_PASSWORD, PASSWORD)
        button("Change password").performClick()
        rule.awaitText("Your password was changed and your other devices were signed out.")
    }

    @Test
    fun theOtherDevicesAreSignedOutOnlyAfterTheQuestion() {
        api.devices = AuthResult.Ok(listOf(SignedInDevice(INSTALLATION, isCurrent = true), SignedInDevice("other", isCurrent = false)))
        openAccountPage(AccountPage.DEVICES)
        isHeading(AccountText.THIS_DEVICE).assertIsDisplayed()
        awaitFocus(AccountText.THIS_DEVICE)
        button(AccountText.signOutOthers(1)).performScrollTo().performClick()
        rule.awaitText(AccountText.signOutOthersTitle(1))
        captureScreen("account-devices-question")
        button(AccountText.CANCEL).performClick()
        rule.runOnIdle { assertEquals(0, api.calls.count { it.startsWith("others-sign-out") }) }

        button(AccountText.signOutOthers(1)).performClick()
        rule.awaitText(AccountText.signOutOthersTitle(1))
        button(AccountText.SIGN_OUT_THERE).performClick()
        rule.awaitText(AccountText.info(AccountInfo.OTHERS_SIGNED_OUT))
        awaitFocus(AccountText.info(AccountInfo.OTHERS_SIGNED_OUT))
    }

    @Test
    fun aRefusedProofIsAnErrorOfItsFieldAndAFailureTakesFocus() {
        openAccountPage(AccountPage.DELETE)
        button(AccountText.CONTINUE).performClick()
        rule.awaitText(AccountText.proveDeletion(EMAIL))
        field(AccountText.PASSWORD).assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Password))
        rule.waitUntil(5_000) { rule.onAllNodes(isFocused() and hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }

        api.requestDeletion = AuthResult.Problem(AuthProblem.INVALID_CREDENTIALS)
        type(AccountText.PASSWORD, PASSWORD)
        button("Delete account").performClick()
        rule.waitUntil(10_000) { field(AccountText.PASSWORD).fetchSemanticsNode().config.contains(SemanticsProperties.Error) }

        api.requestDeletion = AuthResult.Problem(AuthProblem.SYNC_BUSY)
        type(AccountText.PASSWORD, PASSWORD)
        button("Delete account").performClick()
        val busy = AccountText.alert(AccountAlert.BUSY, isTimed = false, AccountPage.DELETE_PROOF)
        rule.awaitText(busy)
        awaitFocus(busy)
        captureScreen("account-delete-busy")
    }

    @Test
    fun aDeletedAccountHasNoWayBackAndDoneClosesIt() {
        val bound = openAccountPage(AccountPage.DELETE)
        button(AccountText.CONTINUE).performClick()
        rule.awaitText(AccountText.proveDeletion(EMAIL))
        type(AccountText.PASSWORD, PASSWORD)
        button("Delete account").performClick()
        rule.awaitText(AccountText.DELETED_TITLE)
        awaitFocus(AccountText.DELETED_TITLE)
        rule.onAllNodesWithContentDescription(PlannerText.BACK).assertCountEquals(0)
        rule.onNodeWithText(AccountText.deletedHere(removedData = true)).performScrollTo().assertIsDisplayed()
        captureScreen("account-deleted")
        button(AccountText.DONE).performClick()
        rule.runOnIdle { assertEquals(null, bound.uiState.form) }
    }
}
