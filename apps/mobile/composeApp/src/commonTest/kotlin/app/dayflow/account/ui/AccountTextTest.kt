package app.dayflow.account.ui

import app.dayflow.account.AccountAlert
import app.dayflow.account.AccountFieldError
import app.dayflow.account.AccountForm
import app.dayflow.account.AccountInfo
import app.dayflow.account.AccountMessage
import app.dayflow.account.AccountNotice
import app.dayflow.account.AccountPage
import app.dayflow.account.AccountProgress
import app.dayflow.account.AccountStatus
import app.dayflow.account.DeletionWay
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The account copy where it is computed, and the rule that all of it uses straight apostrophes. */
class AccountTextTest {
    @Test
    fun theFirstPageAsksForTheSameAccountOnlyWhenItIsKnown() {
        val email = "sam@example.invalid"
        fun body(status: AccountStatus) = AccountText.welcomeBody(status, isPlannerOpen = true)
        assertEquals("Sign in or create your account. The tasks on this device stay only here: nothing is uploaded.", body(AccountStatus.NotSignedIn))
        assertEquals("Use the same account as before, $email. Your tasks stay as they are.", body(AccountStatus.Ended(email)))
        assertEquals("Use the same account as before, $email. Your tasks stay as they are.", body(AccountStatus.Deleted(email)))
        assertEquals("Use the same account as before. Your tasks stay as they are.", body(AccountStatus.Ended(null)))
        assertEquals(
            "You can keep planning. Dayflow can't read which account this device used. " +
                "If signing in again doesn't work, log out on Profile first, then sign in.",
            body(AccountStatus.Ended(null, isAccountReadable = false)),
        )
    }

    /** Without an open planner there is nothing to plan with, no Profile, and no tasks that could stay. */
    @Test
    fun aClosedPlannerPromisesNoPlanning() {
        val statuses = listOf(
            AccountStatus.NotSignedIn, AccountStatus.Ended("a@example.invalid"), AccountStatus.Ended(null),
            AccountStatus.Ended(null, isAccountReadable = false), AccountStatus.Deleted("a@example.invalid"),
        )
        val texts = statuses.map { AccountText.welcomeBody(it, isPlannerOpen = false) } +
            statuses.filter(AccountText::isKnown).map(FirstSyncText::endedBody) +
            AccountNotice.entries.flatMap { listOf(AccountText.noticeOnPage(it, false), AccountText.noticeOnProfile(it, false)) }
        texts.forEach { text ->
            listOf("keep planning", "Profile", "tasks stay", "Export").forEach { assertFalse(it in text, text) }
        }
        assertEquals(FirstSyncText.WELCOME_BODY, texts.first())
        assertTrue("cancel it" in FirstSyncText.endedBody(AccountStatus.Deleted(null)))
    }

    @Test
    fun aRefusalWithoutAReadableAccountSaysWhatToDo() {
        assertEquals(
            "This device's account can't be read, so you're not signed in. Log out on Profile first, then sign in. " +
                "You can keep planning, and your tasks stay as they are.",
            AccountText.noticeOnPage(AccountNotice.ACCOUNT_UNREADABLE, isPlannerOpen = true),
        )
        assertEquals(
            "This device's account can't be read, so you weren't signed in. Log out below first, then sign in. Your tasks stay as they are.",
            AccountText.noticeOnProfile(AccountNotice.ACCOUNT_UNREADABLE),
        )
    }

    @Test
    fun theWaitCountsSecondsThenMinutes() {
        assertEquals("You can try again in 1 second.", AccountText.retryIn(1))
        assertEquals("You can try again in 59 seconds.", AccountText.retryIn(59))
        assertEquals("You can try again in 1 minute.", AccountText.retryIn(60))
        assertEquals("You can try again in 2 minutes.", AccountText.retryIn(61))
    }

    @Test
    fun theActionNamesWhatItDoes() {
        assertEquals("Verify email", AccountText.submit(AccountForm(AccountPage.CODE)))
        assertEquals("Finish signing in", AccountText.submit(AccountForm(AccountPage.CODE, isGoogleCode = true)))
        assertEquals("Continue with Google", AccountText.submit(AccountForm(AccountPage.ADD_GOOGLE)))
        val proof = AccountForm(AccountPage.DELETE_PROOF)
        assertEquals("Delete account", AccountText.submit(proof.copy(way = DeletionWay.PASSWORD)))
        assertEquals("Send code", AccountText.submit(proof.copy(way = DeletionWay.CODE)))
        assertEquals("Delete account", AccountText.submit(proof.copy(way = DeletionWay.CODE, isCodeSent = true)))
        assertEquals("Continue with Google and delete", AccountText.submit(proof.copy(way = DeletionWay.GOOGLE)))
    }

    /** A signed-in account has no "email instead" to go to. */
    @Test
    fun whatCanBeDoneAboutGoogleDependsOnThePage() {
        val google = listOf(AccountAlert.GOOGLE_UNAVAILABLE, AccountAlert.GOOGLE_NOT_CONFIGURED, AccountAlert.GOOGLE_UNCONFIRMED)
        google.forEach { alert ->
            assertTrue("your email" in AccountText.alert(alert, false, AccountPage.WELCOME))
            listOf(AccountPage.ADD_GOOGLE, AccountPage.CHANGE_PASSWORD, AccountPage.DELETE_PROOF).forEach { page ->
                assertFalse("your email" in AccountText.alert(alert, false, page))
            }
        }
        assertEquals("Enter a password.", AccountText.fieldError(AccountFieldError.PASSWORD_MISSING, AccountPage.SIGN_IN))
        assertEquals("Enter your password.", AccountText.fieldError(AccountFieldError.PASSWORD_MISSING, AccountPage.DELETE_PROOF))
    }

    /** Each has words of its own, and only an unknown wait says how long to wait. */
    @Test
    fun busyWaitingAndOfflineAreToldApart() {
        fun alert(alert: AccountAlert, isTimed: Boolean = false) = AccountText.alert(alert, isTimed, AccountPage.DELETE_PROOF)
        assertEquals("Dayflow is still working on your account. Wait a moment, then try again.", alert(AccountAlert.BUSY))
        assertEquals("Dayflow is still working on your account.", alert(AccountAlert.BUSY, isTimed = true))
        assertEquals("Too many attempts.", alert(AccountAlert.RATE_LIMITED, isTimed = true))
        AccountPage.entries.forEach { page ->
            val all = AccountAlert.entries.map { AccountText.alert(it, false, page) }
            assertEquals(all.size, all.toSet().size, "$page")
        }
    }

    @Test
    fun everyTextIsThereWithStraightApostrophesAndNoInternalWord() {
        val open = listOf(true, false)
        val all = AccountPage.entries.flatMap { page ->
            listOf(AccountText.title(page), AccountText.submit(AccountForm(page))) +
                AccountFieldError.entries.map { AccountText.fieldError(it, page) } +
                AccountAlert.entries.flatMap { alert -> open.map { AccountText.alert(alert, it, page) } }
        } + AccountInfo.entries.map(AccountText::info) + AccountProgress.entries.map(AccountText::progress) +
            AccountNotice.entries.flatMap { notice ->
                open.flatMap { listOf(AccountText.noticeOnPage(notice, it), AccountText.noticeOnProfile(notice, it)) }
            } +
            AccountMessage.Kind.entries.map { AccountText.message(AccountMessage(1, it)) } + AccountText.CODE_HELP +
            FirstSyncText.UPGRADE_REASON + FirstSyncText.EXISTING_DATA
        all.forEach(::assertPlain)
        // "Sign out" is for other devices only.
        all.forEach { text -> if ("sign out" in text.lowercase()) assertTrue("other devices" in text, text) }
    }
}

private val INTERNAL = Regex(
    "\\b(null|token|nonce|http|server|client|engine|outbox|binding|bound|credential|endpoint|revoked|uuid|id|exception|error code|" +
        "synchroniz\\w*|gate|wipe)\\b|_|[0-9a-f]{8}-",
    RegexOption.IGNORE_CASE,
)

/** What a user may see or hear: some text, straight apostrophes, and no internal term, code or ID. */
internal fun assertPlain(text: String) {
    assertTrue(text.isNotBlank())
    assertFalse('\u2019' in text, text)
    assertEquals(null, INTERNAL.find(text)?.value, text)
}
