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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The account copy where it is computed, and the rule that all of it uses straight apostrophes. */
class AccountTextTest {
    @Test
    fun theCardSaysWhatEachStateMeans() {
        val email = "sam@example.invalid"
        assertEquals("Not signed in" to listOf("You can keep planning without an account."), AccountText.card(AccountStatus.NotSignedIn))
        assertEquals("Signed in as $email" to emptyList(), AccountText.card(AccountStatus.SignedIn(email)))
        assertEquals("Signed in" to listOf(AccountText.EMAIL_UNKNOWN), AccountText.card(AccountStatus.SignedIn(null)))
        assertEquals(listOf(AccountText.OFFLINE_SIGNED_IN), AccountText.card(AccountStatus.SignedIn(email, isOffline = true)).second)
        assertEquals(listOf("You can keep planning. Sign in again with $email."), AccountText.card(AccountStatus.Ended(email)).second)
        assertEquals(listOf("You can keep planning. Sign in again with the same account."), AccountText.card(AccountStatus.Ended(null)).second)
        assertEquals("This account is scheduled for deletion", AccountText.card(AccountStatus.Deleted(email)).first)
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
        assertEquals("Verify email", AccountText.action(AccountForm(AccountPage.CODE)))
        assertEquals("Finish signing in", AccountText.action(AccountForm(AccountPage.CODE, isGoogleCode = true)))
        assertEquals(null, AccountText.action(AccountForm(AccountPage.WELCOME)))
    }

    @Test
    fun everyTextIsThereWithStraightApostrophes() {
        val all = AccountPage.entries.map(AccountText::title) + AccountFieldError.entries.map(AccountText::fieldError) +
            AccountAlert.entries.flatMap { listOf(AccountText.alert(it, true), AccountText.alert(it, false)) } +
            AccountInfo.entries.map(AccountText::info) + AccountProgress.entries.map(AccountText::progress) +
            AccountNotice.entries.flatMap { listOf(AccountText.noticeOnPage(it), AccountText.noticeOnProfile(it)) } +
            AccountMessage.Kind.entries.map { AccountText.message(AccountMessage(1, it)) } + AccountText.DELETED_BODY + AccountText.CODE_HELP
        all.forEach {
            assertTrue(it.isNotBlank())
            assertFalse('\u2019' in it, it)
        }
    }
}
