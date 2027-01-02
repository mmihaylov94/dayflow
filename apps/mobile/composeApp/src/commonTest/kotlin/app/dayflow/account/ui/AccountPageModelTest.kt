package app.dayflow.account.ui

import androidx.compose.runtime.saveable.SaverScope
import app.dayflow.account.Account
import app.dayflow.account.AccountAlert
import app.dayflow.account.AccountController
import app.dayflow.account.AccountField
import app.dayflow.account.AccountForm
import app.dayflow.account.AccountInfo
import app.dayflow.account.AccountPage
import app.dayflow.account.AccountProgress
import app.dayflow.account.AccountScene
import app.dayflow.account.AccountStatus
import app.dayflow.account.AccountSync
import app.dayflow.account.AccountSyncState
import app.dayflow.account.AuthProblem
import app.dayflow.account.AuthResult
import app.dayflow.account.DeletionCancellation
import app.dayflow.account.DeletionWay
import app.dayflow.account.GoogleIdentityResult
import app.dayflow.account.PASSWORD
import app.dayflow.account.PlannerAccess
import app.dayflow.account.SAM
import app.dayflow.account.SignInMethod
import app.dayflow.account.SignInOutcome
import app.dayflow.account.SignedInDevice
import app.dayflow.account.StoredCredential
import app.dayflow.account.WaitingChanges
import app.dayflow.account.accountTest
import app.dayflow.account.refused
import app.dayflow.backup.BackupCounts
import app.dayflow.backup.ExportFailure
import app.dayflow.backup.ui.BackupPhase
import app.dayflow.sync.ui.SavingProblem
import app.dayflow.testing.ACCOUNT_A
import app.dayflow.testing.EnglishTaskDateFormat
import app.dayflow.testing.FakeAccountSync
import app.dayflow.testing.FakeAccountWipe
import app.dayflow.testing.FakeAuthApi
import app.dayflow.testing.FakeGoogle
import app.dayflow.testing.INSTALLATION
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.datetime.TimeZone

/** What an open page shows, and its buttons, which do here what they do in the app. Every text it reads is checked for internal words. */
@OptIn(ExperimentalCoroutinesApi::class)
private class Shown(
    accounts: AccountController,
    private val settle: () -> Unit,
    export: BackupExport? = null,
    savingProblem: SavingProblem? = null,
) {
    val form = assertNotNull(accounts.uiState.form)
    var asked = 0
    private val dates = DeletionDates(EnglishTaskDateFormat, is24Hour = true, TimeZone.UTC)
    private val model = AccountPageModel(accounts, export, savingProblem, dates) { asked++ }
    val blocks = model.blocks(form).orEmpty()
    val footer = model.footer(form)
    val canGoBack = model.canGoBack(form)
    val progress = model.progress(form)
    val alert = form.alert?.let { AccountText.alert(it, form.waitSeconds > 0, form.page) }
    val info = form.info?.let(AccountText::info)
    val before = blocks.filterIsInstance<PageBlock.BeforeDeletion>().singleOrNull()

    private val actions: List<PageAction> = blocks.flatMap { block ->
        when (block) {
            is PageBlock.Section -> listOfNotNull(block.action)
            is PageBlock.Rows -> block.rows
            is PageBlock.Links -> block.links
            is PageBlock.BeforeDeletion -> block.actions
            else -> emptyList()
        }
    } + footer

    val labels = actions.map { it.label }

    val texts: List<String> = blocks.flatMap { block ->
        when (block) {
            is PageBlock.Heading -> listOf(block.text)
            is PageBlock.Body -> listOf(block.text)
            is PageBlock.Fact -> listOf("${block.label}: ${block.value}")
            is PageBlock.Bullets -> block.lines
            is PageBlock.Section -> listOf(block.title, block.text)
            is PageBlock.BeforeDeletion -> listOfNotNull(block.text, block.problem, block.export?.let(AccountText::export))
            is PageBlock.Rows -> block.rows.mapNotNull { it.detail }
            is PageBlock.Links, PageBlock.NameField, PageBlock.PasswordField, PageBlock.NewPasswordField, PageBlock.CodeField -> emptyList()
        }
    }

    init {
        (texts + labels + listOfNotNull(progress, alert, info, AccountText.title(form.page))).forEach(::assertPlain)
        form.errors.values.forEach { assertPlain(AccountText.fieldError(it, form.page)) }
    }

    fun action(label: String) = actions.single { it.label == label }

    /** Taps [label] [times] times before the page is drawn again, as a double tap does. */
    fun tap(label: String, times: Int = 1) {
        val action = action(label)
        assertTrue(action.isEnabled, "$label is disabled")
        repeat(times) { action.onClick() }
        settle()
    }

    fun isEnabled(label: String) = action(label).isEnabled
    fun error(field: AccountField) = form.errors[field]?.let { AccountText.fieldError(it, form.page) }
}

/** The pages of the signed-in account, as they are read and tapped (V3-16, "Account page" and "Deleting the account"). */
@OptIn(ExperimentalCoroutinesApi::class)
class AccountPageModelTest {
    private fun AccountScene.shown(export: BackupExport? = null, savingProblem: SavingProblem? = null) =
        Shown(accounts, { act { } }, export, savingProblem)

    private fun others(count: Int) =
        AuthResult.Ok(listOf(SignedInDevice(INSTALLATION, isCurrent = true)) + List(count) { SignedInDevice("other-$it", isCurrent = false) })

    /** What the server or the way to it may answer to any request, and the words of each. */
    private val troubles = listOf(
        AuthResult.Offline to "Dayflow can't be reached. Check your connection, then try again.",
        AuthResult.Unexpected to "Something went wrong. Try again.",
        refused(AuthProblem.RATE_LIMITED) to "Too many attempts. Wait a few minutes, then try again.",
        refused(AuthProblem.SYNC_BUSY) to "Dayflow is still working on your account. Wait a moment, then try again.",
    )

    private val counts = BackupCounts(3, 1, 0, 0, 1, 0, 0, false, 6, 0)

    // ---- Account and sign-in methods ----

    @Test
    fun profileSettingsOpensItsPages() = accountTest {
        at(AccountPage.ACCOUNT)
        with(shown()) {
            assertEquals("Profile settings", AccountText.title(form.page))
            assertEquals(listOf("Email: $SAM", "Email and password"), texts)
            assertEquals(listOf("Add your name", "Sign-in methods", "Signed-in devices", "Delete account"), labels)
            assertEquals(PageAction.Style.DANGER, action("Delete account").style)
        }
        mapOf(
            "Add your name" to AccountPage.NAME, "Sign-in methods" to AccountPage.METHODS, "Signed-in devices" to AccountPage.DEVICES,
            "Delete account" to AccountPage.DELETE,
        ).forEach { (label, page) ->
            shown().tap(label, times = 2)
            assertEquals(page, form.page)
            act { back() }
            assertEquals(AccountPage.ACCOUNT, form.page)
        }
        act { back() }
        assertNull(state.form)
    }

    /** The name is the account's own, and how it signs in is only what this device has seen. */
    @Test
    fun profileSettingsShowsWhatIsKnown() = accountTest {
        api.account = AuthResult.Ok(Account(ACCOUNT_A, SAM, "Sam Carter"))
        act { refresh() }
        for ((method, detail) in listOf(SignInMethod.GOOGLE to "Google", null to null)) {
            methods.method = method
            restart()
            at(AccountPage.ACCOUNT)
            with(shown()) {
                assertEquals(listOfNotNull("Sam Carter", "Email: $SAM", detail), texts)
                assertEquals("Sam Carter", action("Name").detail)
            }
        }
    }

    @Test
    fun theMethodsSayOnlyHowThisDeviceSignedIn() = accountTest {
        at(AccountPage.METHODS)
        with(shown()) {
            assertEquals("Add Google to sign in with it too. Use the Google account that has the same email, $SAM.", texts[1])
            assertEquals("You signed in with your email and password on this device.", texts[3])
            assertEquals(listOf("Add Google", "Change password"), labels)
            tap("Add Google")
        }
        assertEquals(AccountPage.ADD_GOOGLE, form.page)

        methods.method = SignInMethod.GOOGLE
        restart()
        at(AccountPage.METHODS)
        with(shown()) {
            assertEquals("You signed in with Google on this device.", texts[1])
            assertTrue("can't add one" in texts[3])
            assertEquals(emptyList(), labels)
        }

        methods.method = null
        restart()
        at(AccountPage.METHODS)
        with(shown()) {
            assertFalse(texts.any { "You signed in with" in it }, "nobody knows that")
            assertEquals(listOf("Add Google"), labels)
        }
    }

    @Test
    fun googleIsAdded() = accountTest {
        at(AccountPage.ADD_GOOGLE)
        with(shown()) {
            assertTrue(PageBlock.PasswordField in blocks)
            assertEquals(PageAction.Style.GOOGLE, action("Continue with Google").style)
            tap("Continue with Google")
        }
        assertEquals("Enter your password.", shown().error(AccountField.PASSWORD))
        assertEquals(AccountField.PASSWORD, form.focus)
        act { setPassword(PASSWORD) }
        shown().tap("Continue with Google", times = 2)
        assertEquals(1, api.calls.count { it.startsWith("link-google") })
        with(shown()) {
            assertEquals("Google was added.", info)
            assertEquals("Added. You can sign in with Google or with your password.", texts[1])
            assertEquals(listOf("Change password"), labels)
        }
    }

    /** While it runs, the button keeps Google's colors; the page says what goes on. */
    @Test
    fun theGoogleButtonSaysWhetherItIsBusyOrNotUsable() = accountTest { test ->
        at(AccountPage.ADD_GOOGLE)
        val mayAnswer = CompletableDeferred<Unit>()
        api.beforeAnswer = { mayAnswer.await() }
        confirmDeletion()
        with(shown().action("Continue with Google")) { assertEquals(false to true, isEnabled to isBusy) }
        api.beforeAnswer = { }
        api.linkGoogle = refused(AuthProblem.SYNC_BUSY, retryAfter = 20)
        act { mayAnswer.complete(Unit) }
        with(shown().action("Continue with Google")) { assertEquals(false to false, isEnabled to isBusy) }
        test.advanceTimeBy(20_001)
        test.runCurrent()
        with(shown().action("Continue with Google")) { assertEquals(true to false, isEnabled to isBusy) }
    }

    @Test
    fun aNameIsSavedOnItsOwnPage() = accountTest {
        at(AccountPage.NAME)
        with(shown()) {
            assertEquals("Your name", AccountText.title(form.page))
            assertEquals(listOf<PageBlock>(PageBlock.NameField), blocks)
            assertEquals(listOf("Save"), labels)
            tap("Save")
        }
        assertEquals("Enter your name.", shown().error(AccountField.NAME))
        act { setName("x".repeat(101)) }
        shown().tap("Save")
        assertEquals("Use 100 characters or fewer.", shown().error(AccountField.NAME))
        assertEquals(emptyList(), api.calls)
        troubles.forEach { (answer, words) ->
            api.updateAccount = answer
            act { setName(" Sam  Example ") }
            shown().tap("Save")
            assertEquals(words, shown().alert)
            assertEquals("Sam Example", form.name, "what was typed is kept")
        }
        api.updateAccount = refused(AuthProblem.INVALID, null, "displayName")
        shown().tap("Save")
        assertEquals("Use 100 characters or fewer.", shown().error(AccountField.NAME))
        api.updateAccount = null
        shown().tap("Save", times = 2)
        assertEquals("update-account stored Sam Example", api.calls.last { it.startsWith("update-account") })
        assertEquals("Your name was saved.", shown().info)
        assertEquals(AccountPage.ACCOUNT, form.page)
        assertEquals("Sam Example", assertIs<AccountStatus.SignedIn>(state.status).name)
        assertEquals("Sam Example", store.session?.name)
    }

    @Test
    fun aChangedPasswordSaysWhatItDoesToTheOtherDevices() = accountTest {
        at(AccountPage.METHODS)
        shown().tap("Change password")
        assertEquals(AccountPage.CHANGE_PASSWORD, form.page)
        with(shown()) {
            assertEquals(listOf("Enter your current password, then choose a new one.", "Your other devices are signed out. This one stays signed in."), texts)
            assertTrue(blocks.indexOf(PageBlock.PasswordField) in 0 until blocks.indexOf(PageBlock.NewPasswordField))
            assertEquals(listOf("Change password"), labels)
            tap("Change password")
        }
        assertEquals(List(2) { "Enter a password." }, listOf(AccountField.PASSWORD, AccountField.NEW_PASSWORD).map(shown()::error))
        api.changePassword = refused(AuthProblem.INVALID_CREDENTIALS)
        fun change() = act {
            setPassword(PASSWORD)
            setNewPassword("another long phrase")
            submit()
        }
        change()
        assertEquals("The current password is incorrect.", shown().error(AccountField.PASSWORD))
        for (answer in listOf(AuthResult.Offline, AuthResult.Unexpected)) {
            api.changePassword = answer
            change()
            assertEquals(
                "Dayflow didn't answer, so it isn't clear whether your password was changed. Try again. If your current password is refused then, " +
                    "the new one is already in use.",
                shown().alert,
            )
        }
        val answer = CompletableDeferred<Unit>()
        api.beforeAnswer = { answer.await() }
        api.changePassword = AuthResult.Ok(Unit)
        change()
        assertFalse(shown().isEnabled("Change password"))
        answer.complete(Unit)
        act { }
        with(shown()) {
            assertEquals("Sign-in methods", AccountText.title(form.page))
            assertEquals("Your password was changed and your other devices were signed out.", info)
        }
    }

    @Test
    fun everyAnswerAboutGoogleKeepsThePageAndHasItsWords() = accountTest {
        at(AccountPage.ADD_GOOGLE)
        fun tryAgain(): Shown {
            act { setPassword(PASSWORD) }
            shown().tap("Continue with Google")
            assertEquals(AccountPage.ADD_GOOGLE, form.page)
            return shown()
        }
        (troubles + (refused(AuthProblem.IDENTITY_CONFLICT) to AccountText.alert(AccountAlert.GOOGLE_NOT_LINKABLE, false, form.page)))
            .forEach { (answer, words) ->
                api.linkGoogle = answer
                assertEquals(words, tryAgain().alert)
                assertEquals(PASSWORD, form.password, "what was typed is kept")
            }
        api.linkGoogle = refused(AuthProblem.INVALID_CREDENTIALS)
        with(tryAgain()) {
            assertNull(alert)
            assertEquals("The password is incorrect. If your account has no password, you already sign in with Google.", error(AccountField.PASSWORD))
            assertEquals("", form.password)
            assertEquals(AccountField.PASSWORD, form.focus)
        }
        google.result = { GoogleIdentityResult.Unavailable }
        assertEquals("Google isn't available right now. Try again later.", tryAgain().alert)
        google.result = { GoogleIdentityResult.Failed }
        assertEquals("Google couldn't confirm this account. Try again.", tryAgain().alert)
        google.result = { GoogleIdentityResult.Cancelled }
        assertEquals("Google sign-in was cancelled. Nothing has changed.", tryAgain().info)
        google.isConfigured = false
        assertTrue("isn't available in this version" in assertNotNull(tryAgain().alert))
        assertIs<AccountStatus.SignedIn>(state.status)
    }

    // ---- Devices ----

    @Test
    fun theDevicesAreCountedAndTheOthersSignedOutOnlyAfterTheQuestion() = accountTest {
        val answer = CompletableDeferred<Unit>()
        api.devices = others(2)
        api.beforeAnswer = { answer.await() }
        at(AccountPage.DEVICES)
        with(shown()) {
            assertEquals("Checking your devices…", progress)
            assertEquals(emptyList(), blocks, "nothing is said before it is known")
            assertEquals(emptyList(), labels)
        }
        answer.complete(Unit)
        act { }
        with(shown()) {
            assertEquals(
                listOf(
                    "This device", "Signed in as $SAM.", "Other devices",
                    "2 other devices are signed in to your account. Dayflow knows only how many, not which ones.",
                ),
                texts,
            )
            tap("Sign out other devices")
            assertEquals(1, asked)
        }
        assertEquals(listOf("devices stored"), api.calls, "it only asked")
        assertEquals("Sign out 2 other devices?", AccountText.signOutOthersTitle(2))

        act {
            signOutOthers()
            signOutOthers()
        }
        assertEquals(1, api.calls.count { it.startsWith("others-sign-out") })
        with(shown()) {
            assertEquals("Other devices were signed out.", info)
            assertEquals("No other device is signed in.", texts.last())
            assertEquals(emptyList(), labels)
        }

        api.devices = others(1)
        at(AccountPage.DEVICES)
        assertEquals(listOf("Sign out the other device"), shown().labels)
        assertEquals("Sign out the other device?", AccountText.signOutOthersTitle(1))
    }

    @Test
    fun devicesThatCannotBeCountedAreCountedAgain() = accountTest {
        troubles.forEach { (answer, words) ->
            api.devices = answer
            at(AccountPage.DEVICES)
            with(shown()) {
                assertEquals(words, alert)
                assertEquals(emptyList(), blocks)
                api.devices = others(0)
                tap("Try again")
            }
            assertEquals("No other device is signed in.", shown().texts.last())
        }
        api.devices = others(3)
        at(AccountPage.DEVICES)
        api.signOutOthers = AuthResult.Offline
        act { signOutOthers() }
        assertEquals(listOf("Try again"), shown().labels, "they may be signed out all the same")
        shown().tap("Try again")
        api.signOutOthers = refused(AuthProblem.SYNC_BUSY)
        act { signOutOthers() }
        assertEquals(listOf("Sign out other devices"), shown().labels, "a refusal changed nothing")
    }

    // ---- Before a deletion ----

    @Test
    fun whatADeletionLosesIsShownFirst() = accountTest {
        sync.waiting = WaitingChanges(pending = 3, conflicts = 1)
        at(AccountPage.DELETE)
        var exports = 0
        with(shown(BackupExport(BackupPhase.Idle, canStart = true) { exports++ }, savingProblem = SavingProblem.OFFLINE)) {
            assertEquals("This deletes $SAM and everything in it.", texts.first())
            assertEquals("The tasks on this device are removed now. Files you exported are kept.", texts[4])
            val card = assertNotNull(before)
            assertEquals("These would be lost:", card.text)
            assertEquals(WaitingChanges(3, 1), card.lost)
            assertEquals("There's no connection right now.", card.problem)
            assertEquals(listOf("Export a backup", "Cancel", "Continue"), labels)
            tap("Export a backup")
            assertEquals(1, exports)
        }
        assertEquals(emptyList(), api.calls)

        sync.waiting = WaitingChanges(conflicts = 1)
        at(AccountPage.DELETE)
        assertEquals(listOf("Cancel", "Continue"), shown().labels, "this app has no export")

        sync.waiting = WaitingChanges()
        at(AccountPage.DELETE)
        with(shown(BackupExport(BackupPhase.Idle, canStart = true) { }, savingProblem = SavingProblem.OFFLINE)) {
            assertEquals("A backup is the only copy left after 30 days.", before?.text)
            assertNull(before?.lost)
            assertNull(before?.problem)
            assertEquals(listOf("Export a backup", "Cancel", "Continue"), labels)
            tap("Cancel", times = 1)
        }
        assertEquals(AccountPage.ACCOUNT, form.page)
    }

    @Test
    fun nothingCanBeAgreedToWhileChangesAreSavedOrAnExportRuns() = accountTest { test ->
        sync.waiting = WaitingChanges(pending = 3)
        sync.onRun = { CompletableDeferred<Unit>().await() }
        at(AccountPage.DELETE)
        with(shown(BackupExport(BackupPhase.Idle, canStart = true) { })) {
            assertNull(progress, "it is said once, in the card")
            assertEquals(true, before?.isSaving)
            assertNull(before?.lost, "not counted yet")
            assertEquals(listOf(false, true, false), listOf("Export a backup", "Cancel", "Continue").map(::isEnabled))
        }
        sync.waiting = WaitingChanges(pending = 1)
        test.advanceTimeBy(10_001)
        test.runCurrent()
        assertEquals(WaitingChanges(pending = 1), shown().before?.lost)
        assertTrue(shown().isEnabled("Continue"))

        with(shown(BackupExport(BackupPhase.Exporting, canStart = false) { })) {
            assertEquals(List(3) { false }, listOf("Export a backup", "Cancel", "Continue").map(::isEnabled))
            assertFalse(canGoBack, "its result comes first")
            assertTrue("Saving backup…" in texts)
        }
        with(shown(BackupExport(BackupPhase.Exporting, canStart = false, isSlow = true) { })) {
            assertEquals(listOf(false, true, false), listOf("Export a backup", "Cancel", "Continue").map(::isEnabled), "it may never end")
            assertTrue(canGoBack)
        }
        var cancels = 0
        with(shown(BackupExport(BackupPhase.Exporting, canStart = false, onCancel = { cancels++ }) { })) {
            assertEquals(listOf("Cancel export", "Cancel", "Continue"), labels)
            assertEquals(listOf(true, false, false), labels.map(::isEnabled))
            tap("Cancel export")
            assertEquals(1, cancels)
        }
        val cancelled = shown(BackupExport(BackupPhase.ExportFailed(ExportFailure.Cancelled), canStart = true, onCancel = { }) { })
        assertTrue("Export cancelled. The file you chose may be incomplete." in cancelled.texts)
        assertTrue(cancelled.isEnabled("Export a backup") && cancelled.isEnabled("Continue"))
        val saved = shown(BackupExport(BackupPhase.ExportSaved(counts), canStart = true) { })
        assertTrue(saved.texts.any { it.startsWith("Backup saved. 3 tasks") })
        val failed = shown(BackupExport(BackupPhase.ExportFailed(ExportFailure.WriteFailed), canStart = true) { })
        assertTrue(failed.texts.any { it.startsWith("Couldn't save the backup. Check") })
        assertTrue(failed.isEnabled("Export a backup"))
        assertNothingRemoved()
    }

    @Test
    fun tasksThatNeverJoinedTheAccountAreSaidToStay() = accountTest(isBound = false) {
        at(AccountPage.DELETE)
        with(shown(BackupExport(BackupPhase.Idle, canStart = true) { })) {
            assertEquals("The tasks on this device stay, because they aren't part of the account.", texts.last())
            assertNull(before)
            assertEquals(listOf("Cancel", "Continue"), labels)
            tap("Continue")
        }
        confirmDeletion()
        assertEquals("The tasks on this device stay.", lastLines().last())
    }

    @Test
    fun whatCannotBeCountedIsNotPromisedAndCountedAgain() = accountTest { test ->
        val fake = FakeAccountSync()
        var fails = true
        val sync = object : AccountSync by fake {
            override suspend fun waiting() = if (fails) throw IllegalStateException("storage") else WaitingChanges(pending = 2)
        }
        fake.states.value = AccountSyncState(ACCOUNT_A, PlannerAccess.READY, isBound = true)
        val wipe = FakeAccountWipe(store, bindings, fake)
        val accounts = AccountController(FakeAuthApi(), store, bindings, FakeGoogle(), test.backgroundScope, clock, sync, wipe)
        test.runCurrent()
        accounts.openAccount(AccountPage.DELETE)
        val counting = Shown(accounts, test::runCurrent)
        assertFalse(counting.isEnabled("Continue"))
        assertFalse(counting.texts.any { "on this device" in it }, "not known yet")
        test.runCurrent()
        with(Shown(accounts, test::runCurrent)) {
            assertEquals("Something went wrong. Try again.", alert)
            fails = false
            tap("Try again")
        }
        with(Shown(accounts, test::runCurrent)) {
            assertEquals(AccountPage.DELETE, form.page)
            assertEquals(WaitingChanges(pending = 2), before?.lost)
            assertTrue(isEnabled("Continue"))
        }
    }

    // ---- The proof ----

    @Test
    fun theProofOpensOnTheWayOfTheSignInAndNamesItsResult() = accountTest {
        at(AccountPage.DELETE)
        shown().tap("Continue", times = 2)
        with(shown()) {
            assertEquals(AccountPage.DELETE_PROOF, form.page)
            assertEquals(listOf("To delete $SAM, confirm that the account is yours."), texts)
            assertTrue(PageBlock.PasswordField in blocks)
            assertEquals(listOf("Use an emailed code", "Use Google", "Delete account"), labels)
            tap("Use Google")
        }
        with(shown()) {
            assertEquals(listOf("Use your password", "Use an emailed code", "Continue with Google and delete"), labels)
            assertTrue("deleted as soon as Google confirms it" in texts.last())
            assertEquals(PageAction.Style.PRIMARY, action("Continue with Google and delete").style, "it is no sign-in (D-230)")
            tap("Use an emailed code")
        }
        with(shown()) {
            assertEquals("Dayflow emails a 6-digit code to $SAM.", texts.last())
            assertFalse(PageBlock.CodeField in blocks)
            assertEquals(listOf("Use your password", "Use Google", "Send code"), labels)
            tap("Send code", times = 2)
        }
        assertEquals(1, api.calls.count { it.startsWith("deletion-code") })
        with(shown()) {
            assertEquals("If a new code was due, it is on its way to $SAM. The code works for 10 minutes.", texts.last())
            assertTrue(PageBlock.CodeField in blocks)
            assertEquals(AccountField.CODE, form.focus)
            assertEquals(listOf("Request a new code", "Use your password", "Use Google", "Delete account"), labels)
            tap("Delete account")
        }
        assertEquals("Enter all 6 digits of the code.", shown().error(AccountField.CODE))
        assertEquals(0, api.calls.count { it.startsWith("deletion ") })
    }

    @Test
    fun everyAnswerToADeletionKeepsThePageAndDeletesNothing() = accountTest {
        at(AccountPage.DELETE_PROOF)
        fun delete(): Shown {
            confirmDeletion()
            assertEquals(AccountPage.DELETE_PROOF, form.page)
            assertNothingRemoved()
            return shown()
        }
        // After no answer the account is asked for, and it is still there.
        troubles.forEach { (answer, words) ->
            api.requestDeletion = answer
            assertEquals(words, delete().alert)
        }
        api.account = AuthResult.Offline
        api.requestDeletion = AuthResult.Offline
        assertEquals(
            "Dayflow can't be reached, so it isn't clear whether your account is being deleted. " +
                "Nothing was removed from this device. Check your connection, then try again.",
            delete().alert,
        )
        api.requestDeletion = refused(AuthProblem.INVALID_CREDENTIALS)
        with(delete()) {
            assertEquals("The password is incorrect. If you sign in with Google, confirm with Google or an emailed code.", error(AccountField.PASSWORD))
            tap("Use Google")
        }
        fun google(): String? {
            shown().tap("Continue with Google and delete")
            assertNothingRemoved()
            return shown().alert
        }
        assertEquals("This Google account isn't the one you use with Dayflow. Choose another, or confirm another way.", google())
        this.google.result = { GoogleIdentityResult.Unavailable }
        assertEquals("Google isn't available right now. Try again later.", google())
        this.google.result = { GoogleIdentityResult.Failed }
        assertEquals("Google couldn't confirm this account. Try again, or confirm another way.", google())
        this.google.result = { GoogleIdentityResult.Cancelled }
        assertNull(google())
        assertEquals("Google sign-in was cancelled. Nothing has changed.", shown().info)

        shown().tap("Use an emailed code")
        api.deletionCode = AuthResult.Offline
        shown().tap("Send code")
        assertEquals(troubles.first().second, shown().alert)
        assertTrue("Send code" in shown().labels, "no code was sent")
        api.deletionCode = AuthResult.Ok(Unit)
        shown().tap("Send code")
        api.requestDeletion = refused(AuthProblem.INVALID_CODE)
        act { setCode("123456") }
        shown().tap("Delete account")
        assertEquals("This code is wrong or has expired. Check it, or request a new one.", shown().error(AccountField.CODE))
        shown().tap("Request a new code")
        assertEquals("If a new code was due, it is on its way. Use the newest code you have.", shown().info)
        assertNothingRemoved()
    }

    @Test
    fun aWaitFromTheServerHoldsTheButtonBackAndNotTheWayOut() = accountTest { test ->
        at(AccountPage.DELETE_PROOF)
        api.requestDeletion = refused(AuthProblem.SYNC_BUSY, retryAfter = 20)
        confirmDeletion()
        with(shown()) {
            assertEquals("Dayflow is still working on your account.", alert)
            assertEquals(20, form.waitSeconds)
            assertFalse(isEnabled("Delete account"))
            assertTrue(isEnabled("Use Google"))
        }
        test.advanceTimeBy(20_001)
        test.runCurrent()
        assertNull(shown().alert)
        assertTrue(shown().isEnabled("Delete account"))
    }

    @Test
    fun moreToLoseIsShownWithItsNewCounts() = accountTest {
        at(AccountPage.DELETE_PROOF)
        sync.waiting = WaitingChanges(pending = 1)
        confirmDeletion()
        with(shown()) {
            assertEquals(
                "Something changed on this device in the meantime, so nothing was deleted. Check again what would be lost, then continue.",
                alert,
            )
            assertEquals(WaitingChanges(pending = 1), before?.lost)
            tap("Continue")
        }
        assertEquals(AccountPage.DELETE_PROOF, form.page)
        assertNothingRemoved()
    }

    // ---- After the request ----

    /** The server names no date here, so none is promised: no time, and "around". */
    @Test
    fun aRequestedDeletionShowsAnEstimate() = accountTest {
        at(AccountPage.DELETE_PROOF)
        act { setPassword(PASSWORD) }
        shown().tap("Delete account", times = 2)
        assertEquals(1, api.calls.count { it.startsWith("deletion ") })
        assertRemoved()
        assertEquals(
            listOf(
                "It will be permanently deleted around Wednesday 27 January 2027. Until then, sign in to cancel the deletion.",
                "Your tasks were removed from this device. Files you exported are kept.",
            ),
            lastLines(),
        )
        act {
            leave()
            leave()
        }
        assertNull(state.form)
    }

    /** The last page is drawn like those of the gate, so its words are not among the blocks. */
    private fun AccountScene.lastLines(): List<String> {
        assertEquals(AccountPage.DELETED, form.page)
        return deletedLines(form, DeletionDates(EnglishTaskDateFormat, is24Hour = true, TimeZone.UTC)).map { it.text }.onEach(::assertPlain)
    }

    private val purgeAt = Instant.parse("2027-01-20T14:20:00Z")

    private fun AccountScene.atOffer() {
        store.credential = StoredCredential.None
        restart()
        api.signIn = AuthResult.Ok(SignInOutcome.DeletionPending(purgeAt, DeletionCancellation("cancel-token", purgeAt)))
        signIn()
        assertEquals(AccountPage.DELETION, form.page)
    }

    @Test
    fun aSignInDuringTheThirtyDaysShowsTheExactDateAndTheOffer() = accountTest(isBound = false) {
        atOffer()
        with(shown()) {
            assertEquals("This account is scheduled for deletion", texts[0])
            assertEquals("It will be permanently deleted on Wednesday 20 January 2027 at 14:20.", texts[1])
            assertEquals(listOf("Not now", "Cancel deletion"), labels)
            tap("Not now")
        }
        assertNull(state.form)
        assertEquals(0, api.calls.count { it.startsWith("cancel-deletion") })

        atOffer()
        shown().tap("Cancel deletion", times = 2)
        assertEquals(1, api.calls.count { it.startsWith("cancel-deletion") })
        assertEquals(AccountPage.SIGN_IN, form.page)
        assertEquals("The deletion was cancelled. Sign in again to continue.", shown().info)
    }

    @Test
    fun anOfferThatCannotBeAnsweredStaysAndAnExpiredOneSaysSo() = accountTest(isBound = false) {
        atOffer()
        troubles.forEach { (answer, words) ->
            api.cancelDeletion = answer
            shown().tap("Cancel deletion")
            assertEquals(AccountPage.DELETION, form.page)
            assertEquals(words, shown().alert)
        }
        api.cancelDeletion = refused(AuthProblem.INVALID_CREDENTIALS)
        shown().tap("Cancel deletion")
        assertEquals(AccountPage.SIGN_IN, form.page)
        assertEquals("This took too long. Sign in again to cancel the deletion.", shown().alert)
    }

    // ---- Leaving and returning ----

    @Test
    fun whatIsSecretIsGoneAfterLeavingAndNeverSaved() = accountTest {
        val saver = reopenedFormSaver(accounts)
        fun saved(): List<String> = with(saver) { SaverScope { true }.save(ReopenedForm(null)) }.orEmpty()

        listOf(AccountPage.ADD_GOOGLE, AccountPage.DELETE_PROOF).forEach { page ->
            at(page)
            act { setPassword(PASSWORD) }
            assertFalse(saved().any { PASSWORD in it })
            act { back() }
            at(page)
            assertEquals("", form.password, "$page")
            assertEquals(AccountField.PASSWORD, form.focus, "a new page starts at its empty field")
        }
        at(AccountPage.CHANGE_PASSWORD)
        act { setNewPassword(PASSWORD) }
        assertEquals(listOf("METHODS", ""), saved())
        act { back() }
        at(AccountPage.CHANGE_PASSWORD)
        assertEquals("", form.newPassword)
        at(AccountPage.DELETE_PROOF)
        act { chooseDeletionWay(DeletionWay.CODE) }
        shown().tap("Send code")
        act { setCode("123456") }
        assertEquals(listOf("DELETE", ""), saved())
        act { chooseDeletionWay(DeletionWay.PASSWORD) }
        act { chooseDeletionWay(DeletionWay.CODE) }
        assertEquals("", form.code)

        // After a process death the page counts again, and asks again who it is.
        val reopened = assertNotNull(assertNotNull(saver.restore(saved())).form)
        restart()
        act { restore(reopened) }
        assertEquals(AccountPage.DELETE, form.page)
        assertEquals(WaitingChanges(), form.waiting)
        assertNull(assertNotNull(saver.restore(emptyList())).form)
    }

    @Test
    fun aRunningDeletionLocksThePage() = accountTest {
        val answer = CompletableDeferred<Unit>()
        api.beforeAnswer = { answer.await() }
        at(AccountPage.DELETE_PROOF)
        confirmDeletion()
        with(shown()) {
            assertEquals("Deleting your account…", progress)
            assertEquals(labels.map { false }, labels.map(::isEnabled))
        }
        act { back() }
        assertEquals(AccountPage.DELETE_PROOF, form.page)
        answer.complete(Unit)
        act { }
        assertEquals(AccountPage.DELETED, form.page)
    }

    /** Every page with every message, progress and wait has only words a user knows, and one way on at most. */
    @Test
    fun noPageInAnyStateShowsAnInternalWord() = accountTest {
        val exports = listOf(null, BackupPhase.Idle, BackupPhase.Exporting, BackupPhase.ExportSaved(counts)) +
            listOf(ExportFailure.ReadFailed, ExportFailure.WriteFailed, ExportFailure.TooLarge, ExportFailure.TimedOut, ExportFailure.Cancelled).map(BackupPhase::ExportFailed)
        val dates = DeletionDates(EnglishTaskDateFormat, is24Hour = true, TimeZone.UTC)
        val messages = AccountAlert.entries.map { AccountForm(AccountPage.ACCOUNT, alert = it) } +
            AccountInfo.entries.map { AccountForm(AccountPage.ACCOUNT, info = it) } +
            AccountProgress.entries.map { AccountForm(AccountPage.ACCOUNT, progress = it) } + AccountForm(AccountPage.ACCOUNT, waitSeconds = 5)
        for (page in AccountPage.entries) for (message in messages) for (way in DeletionWay.entries) for (isKnown in listOf(true, false)) {
            val form = message.copy(
                page = page, way = way, isCodeSent = isKnown, removesData = isKnown, purgeAt = purgeAt.takeIf { isKnown },
                otherDevices = 2.takeIf { isKnown }, waiting = WaitingChanges(1, 2).takeIf { isKnown },
            )
            exports.forEach { phase ->
                val export = phase?.let { BackupExport(it, canStart = true) { } }
                val model = AccountPageModel(accounts, export, SavingProblem.UPGRADE, dates) { }
                val footer = model.footer(form)
                assertTrue(footer.count { it.style == PageAction.Style.PRIMARY } <= 1, "$page")
                footer.forEach { assertPlain(it.label) }
                model.progress(form)?.let(::assertPlain)
                model.blocks(form).orEmpty().forEach { block ->
                    when (block) {
                        is PageBlock.Heading -> assertPlain(block.text)
                        is PageBlock.Body -> assertPlain(block.text)
                        is PageBlock.Fact -> assertPlain(block.value)
                        is PageBlock.Bullets -> block.lines.forEach(::assertPlain)
                        is PageBlock.Section -> listOfNotNull(block.title, block.text, block.action?.label).forEach(::assertPlain)
                        is PageBlock.Rows -> block.rows.forEach { assertPlain(it.label) }
                        is PageBlock.Links -> block.links.forEach { assertPlain(it.label) }
                        is PageBlock.BeforeDeletion ->
                            (listOfNotNull(block.text, block.problem, block.export?.let(AccountText::export)) + block.actions.map { it.label })
                                .forEach(::assertPlain)
                        PageBlock.NameField, PageBlock.PasswordField, PageBlock.NewPasswordField, PageBlock.CodeField -> Unit
                    }
                }
            }
        }
    }
}
