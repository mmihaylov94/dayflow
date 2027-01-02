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
    private fun body(status: AccountStatus, hasData: Boolean = true) = GateText.body(status, hasData).map { it.text }

    @Test
    fun theFirstPageNamesTheAccountAsFarAsItIsKnown() {
        val email = "sam@example.invalid"
        val paused = "Reminders are paused until you sign in."
        assertEquals("Welcome to Dayflow" to listOf("Plan your week, one task at a time."), GateText.title(AccountStatus.NotSignedIn) to body(AccountStatus.NotSignedIn))
        assertEquals("Sign in again", GateText.title(AccountStatus.Ended(email)))
        assertEquals(listOf("Sign in as $email to open your planner. Your tasks are still on this device.", paused), body(AccountStatus.Ended(email)))
        assertEquals(listOf("Sign in as $email to open your planner."), body(AccountStatus.Ended(email), hasData = false))
        for (unknown in listOf(AccountStatus.Ended(null), AccountStatus.Ended(null, isAccountReadable = false))) assertEquals(
            listOf("Dayflow can't read which account was used on this device. Sign in with the same one to open your planner.", paused), body(unknown),
        )
        assertEquals("Your account is scheduled for deletion", GateText.title(AccountStatus.Deleted(email)))
        assertEquals(listOf("To keep it, sign in as $email and cancel the deletion.", paused), body(AccountStatus.Deleted(email)))
        assertEquals("To keep it, sign in and cancel the deletion.", body(AccountStatus.Deleted(null)).first())
    }

    /** Nothing in front of a closed planner promises what only an open one can do. */
    @Test
    fun aClosedPlannerPromisesNoPlanning() {
        val statuses = listOf(
            AccountStatus.NotSignedIn, AccountStatus.Ended("a@example.invalid"), AccountStatus.Ended(null),
            AccountStatus.Ended(null, isAccountReadable = false), AccountStatus.Deleted("a@example.invalid"),
        )
        val texts = statuses.flatMap(::body) + AccountNotice.entries.map(AccountText::notice)
        texts.forEach { text -> listOf("keep planning", "Profile", "sync").forEach { assertFalse(it in text, text) } }
    }

    @Test
    fun everyRefusalSaysWhatToDo() {
        AccountNotice.entries.filter { it != AccountNotice.UNSAVED }.forEach { assertTrue("og out first" in AccountText.notice(it), "$it") }
        assertTrue("Try again" in AccountText.notice(AccountNotice.UNSAVED))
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
            AccountNotice.entries.map(AccountText::notice) +
            AccountMessage.Kind.entries.map { AccountText.message(AccountMessage(1, it)) } + AccountText.CODE_HELP +
            listOf(
                GateText.JOINS, GateText.OPENING, GateText.READING_FAILED, GateText.READING_FAILED_BODY, GateText.GETTING, GateText.GETTING_BODY,
                GateText.FAILED, GateText.OFFLINE_BODY, GateText.FAILED_BODY, GateText.UPGRADE, GateText.UPGRADE_BODY, GateText.NEWER_BODY,
                OwnerText.QUESTION, OwnerText.ONLY_ACCOUNT, OwnerText.FOREIGN, OwnerText.FOREIGN_BODY, OwnerText.REMOVE, OwnerText.REMOVE_TITLE,
                OwnerText.REMOVE_BODY, OwnerText.SAVING, OwnerText.REMOVING, OwnerText.NOT_SAVED, OwnerText.NOT_REMOVED,
            ) + listOf("a@example.invalid", null).flatMap {
                listOf(OwnerText.body(it).text, OwnerText.add(it), OwnerText.useOnly(it), OwnerText.onlyAccountBody(it))
            }
        all.forEach(::assertPlain)
        // "Sign out" is for other devices only.
        all.forEach { text -> if ("sign out" in text.lowercase()) assertTrue("other devices" in text, text) }
    }
}

private val INTERNAL = Regex(
    "\\b(null|token|nonce|http|server|client|engine|outbox|binding|bound|credential|endpoint|revoked|uuid|id|exception|error code|" +
        "(re)?sync\\w*|upload\\w*|revision\\w*|migrat\\w*|set up|setting up|gate|wipe)\\b|_|[0-9a-f]{8}-",
    RegexOption.IGNORE_CASE,
)

/** What a user may see or hear: some text, straight apostrophes, and no internal term, code or ID. */
internal fun assertPlain(text: String) {
    assertTrue(text.isNotBlank())
    assertFalse('\u2019' in text, text)
    assertEquals(null, INTERNAL.find(text)?.value, text)
}
