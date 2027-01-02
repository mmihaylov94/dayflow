package app.dayflow.live

import app.dayflow.account.AccountField
import app.dayflow.account.AccountFieldError
import app.dayflow.account.AccountInfo
import app.dayflow.account.AccountNotice
import app.dayflow.account.AccountPage
import app.dayflow.account.AccountStatus
import app.dayflow.data.hasUserData
import app.dayflow.sync.RowKey
import app.dayflow.sync.RunOutcome
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.SyncStatus
import app.dayflow.sync.SyncTrigger
import app.dayflow.sync.WireValues
import app.dayflow.sync.bootstrap.PlannerGate
import app.dayflow.task.TaskId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Scenarios 10 to 14: a session ends, the account is deleted, or it is gone, while this device still has work to send. */
@RunWith(RobolectricTestRunner::class)
class SessionLiveTest : LiveTest() {
    private class Held(val rows: Map<RowKey, WireValues>, val pending: Set<String>)

    private suspend fun LiveDevice.held() = Held(rows(), pending()).also { assertTrue(it.pending.isNotEmpty()) }

    /** Everything of [before] is still here and can be exported. Only the account itself opens the planner again (D-224). */
    private suspend fun LiveDevice.assertHolds(before: Held) {
        assertEquals(before.rows, rows())
        assertEquals(before.pending, pending())
        assertEquals(PlannerGate.SIGN_IN, ui { gate })
        assertExports()
    }

    /** Runs into the refusal, and waits until the account client knows what it means. */
    private suspend inline fun <reified S : AccountStatus> LiveDevice.runInto(email: String) {
        assertEquals(RunOutcome.BLOCKED, run())
        await("a session that ended") { uiState.status is S }
        assertEquals(email, ui { uiState.status }.let { if (it is AccountStatus.Deleted) it.email else assertIs<AccountStatus.Ended>(it).email })
    }

    private suspend fun LiveDevice.assertRefused(with: Persona, notice: AccountNotice) {
        val before = held()
        network.requests.clear()
        continueWithGoogle(with)
        await("the refusal") { uiState.notice == notice }
        // The ended session is not stored any more, and the other account's never was.
        SyncTrigger.entries.forEach { assertEquals(RunOutcome.NOT_BOUND, run(it), "$it") }
        assertEquals(emptyList(), network.requests.filter { it.path.startsWith("/v1/sync") }, "nothing goes to the other account")
        assertHolds(before)
    }

    @Test
    fun workWaitsForTheSameAccountOnly() = live("user7", isJoined = false) {
        val other = Persona("user8")
        a.enter(persona)
        join(b)
        join(device("D"), other)
        val account = a.session().accountId
        for ((path, title) in listOf("/sessions/expire" to "Expired", "/sessions/revoke" to "Revoked")) {
            backend.post(path, "email" to persona.email, "installationId" to a.installationId)
            val task = a.create(draft(title))
            val before = a.held()
            a.runInto<AccountStatus.Ended>(persona.email)
            a.awaitStatus(SyncStatus.AuthRequired(accountDeleted = false))
            a.assertHolds(before)
            a.edit(task) { copy(title = "$title twice") }

            val others = counts(other)
            a.assertRefused(other, AccountNotice.REFUSED)
            assertEquals(others, counts(other))

            a.enter(persona)
            assertEquals(account, a.session().accountId)
            converge(a, b)
            assertEquals("$title twice", b.task(task).title)
        }
        assertNoEntries()
    }

    @Test
    fun aDeletionIsRequestedHereAndTakenBackThere() = live("user7", isJoined = false) {
        a.enter(persona)
        b.enter(persona)
        val shared = a.create(draft("Shared"))
        converge()
        val account = a.session().accountId
        val file = a.export()
        val work = b.create(draft("Unsent", items = arrayOf("One")))
        b.edit(shared) { copy(notes = "Unsent too") }
        val before = b.held()
        val held = counts()

        a.ui { openAccount(AccountPage.DELETE) }
        a.await("the counts") { uiState.form?.waiting?.isEmpty == true }
        a.ui {
            goTo(AccountPage.DELETE_PROOF)
            submit()
        }
        a.await("deleted") { uiState.form?.page == AccountPage.DELETED }
        assertFalse(a.database.hasUserData())
        assertEquals(PlannerGate.SIGN_IN, a.ui { gate })

        b.runInto<AccountStatus.Deleted>(persona.email)
        b.awaitStatus(SyncStatus.AuthRequired(accountDeleted = true))
        b.assertHolds(before)
        assertEquals(before.pending.size, b.askToLogOut().pending, "leaving is offered, and says what is lost")
        b.ui { cancelLogout() }
        b.assertHolds(before)
        assertEquals(held, counts(), "the account keeps its data while it can come back")

        b.continueWithGoogle(persona)
        b.ui {
            assertEquals(AccountPage.DELETION, uiState.form?.page)
            assertNotNull(uiState.form?.cancellation)
            cancelDeletion()
        }
        b.await("taken back") { uiState.form?.info == AccountInfo.DELETION_CANCELLED }
        b.assertHolds(before)
        b.enter(persona)
        assertEquals(account, b.session().accountId)
        assertConverged(b)

        a.enter(persona)
        converge()
        assertEquals(listOf("One"), a.titles(work))
        assertEquals("Unsent too", a.task(shared).notes)
        assertNoEntries()

        // The file that was saved before the deletion, on a device of its own.
        val alone = device("E")
        alone.restore(file)
        assertNotNull(alone.tasks.getTask(shared))
    }

    private suspend fun LiveDevice.submitEmail(persona: Persona, page: AccountPage, password: String) {
        await("a page to sign in on") { uiState.status != AccountStatus.Loading && !uiState.isSigningOut }
        ui {
            if (uiState.form?.page != page) {
                open()
                goTo(page)
            }
            if (page == AccountPage.REGISTER) setName("Mira Holt")
            setEmail(persona.email)
            setPassword(password)
            submit()
        }
        await("the answer") { uiState.form?.progress == null }
    }

    private suspend fun LiveDevice.awaitPlanner() {
        await("signed in") { uiState.status is AccountStatus.SignedIn && gate == PlannerGate.OPEN }
        sync()
    }

    private suspend fun LiveDevice.changePassword(current: String, new: String) {
        ui {
            if (uiState.form?.page != AccountPage.CHANGE_PASSWORD) openAccount(AccountPage.CHANGE_PASSWORD)
            setPassword(current)
            setNewPassword(new)
            submit()
        }
        await("the answer") { uiState.form?.progress == null }
    }

    /**
     * It ends the other sessions with the old password, and none of them loses its work. The persona is one that only
     * [ResetLiveTest] uses too: an account with a password refuses the Google sign-in that most other tests start with.
     */
    @Test
    fun aChangedPasswordKeepsThisSessionAndEndsTheOthers() = live("workspace", isJoined = false) {
        startWithoutAccount()
        val old = "the first long phrase"
        val new = "the second long phrase"
        a.submitEmail(persona, AccountPage.REGISTER, old)
        assertEquals(AccountPage.CODE, a.ui { uiState.form?.page })
        val code = backend.code(persona)
        a.ui {
            setCode(code)
            submit()
        }
        a.awaitPlanner()
        b.submitEmail(persona, AccountPage.SIGN_IN, old)
        b.awaitPlanner()
        a.create(draft("Shared"))
        converge()
        val session = a.session()

        a.changePassword("not the right phrase", new)
        assertEquals(AccountFieldError.CURRENT_PASSWORD_WRONG, a.ui { uiState.form?.errors?.get(AccountField.PASSWORD) })
        assertIs<AccountStatus.SignedIn>(a.ui { uiState.status })
        converge()

        val unsent = b.create(draft("Unsent"))
        val before = b.held()
        a.changePassword(old, new)
        assertEquals(AccountInfo.OWN_PASSWORD_CHANGED, a.ui { uiState.form?.info })
        assertEquals(session.token, a.session().token)
        a.sync()

        b.runInto<AccountStatus.Ended>(persona.email)
        b.assertHolds(before)
        b.submitEmail(persona, AccountPage.SIGN_IN, old)
        assertEquals(AccountFieldError.CREDENTIALS_WRONG, b.ui { uiState.form?.errors?.get(AccountField.PASSWORD) })
        b.assertHolds(before)
        b.submitEmail(persona, AccountPage.SIGN_IN, new)
        b.awaitPlanner()
        assertEquals(session.accountId, b.session().accountId)
        converge()
        assertEquals("Unsent", a.task(unsent).title)
        assertNoEntries()
    }

    /** What the three devices show differs, because what they know differs. None of them loses anything by itself. */
    @Test
    fun aRevokedSessionADeletionAndAPurgeAreNotTheSame() = live("user7", isJoined = false) {
        val c = device("C")
        val devices = listOf(a, b, c)
        devices.forEach { it.enter(persona) }
        val first = a.session().accountId
        val tasks = devices.map { it.create(draft("From ${it.name}", items = arrayOf("One"))) }
        val before = devices.map { it.held() }

        // A was signed out and comes back; B learns of the deletion; C hears nothing until the account is gone.
        backend.post("/sessions/revoke", "email" to persona.email, "installationId" to a.installationId)
        a.runInto<AccountStatus.Ended>(persona.email)
        a.assertHolds(before[0])
        a.enter(persona)
        assertEquals(emptySet(), a.pending())

        backend.post("/deletion/schedule", "email" to persona.email)
        b.runInto<AccountStatus.Deleted>(persona.email)
        backend.purge()
        c.runInto<AccountStatus.Ended>(persona.email)
        b.assertHolds(before[1])
        c.assertHolds(before[2])

        // The same person registers again.
        val new = device("N")
        new.enter(persona)
        assertNotEquals(first, new.session().accountId)
        val fresh = new.create(draft("Fresh start"))
        new.sync()
        val counts = counts()
        b.assertRefused(persona, AccountNotice.REFUSED_NEW_ACCOUNT)
        c.assertRefused(persona, AccountNotice.REFUSED_NEW_ACCOUNT)
        assertEquals(AccountStatus.Deleted(persona.email), b.ui { uiState.status })
        assertEquals(AccountStatus.Ended(persona.email), c.ui { uiState.status })
        b.awaitStatus(SyncStatus.AuthRequired(accountDeleted = true))
        c.awaitStatus(SyncStatus.AuthRequired(accountDeleted = false))
        assertEquals(counts, counts(), "nothing of the old account reached the new one")

        // Leaving the old account is the way into the new one, and the file keeps what was never sent.
        val file = c.export()
        assertEquals(before[2].pending.size, c.askToLogOut().pending)
        c.confirmLogout()
        assertFalse(c.database.hasUserData())
        c.enter(persona)
        assertConverged(new, c)
        tasks.forEach { assertNull(c.tasks.getTask(it)) }
        assertEquals("Fresh start", c.task(fresh).title)
        assertNoEntries(new, c)
        val alone = device("E")
        alone.restore(file)
        assertEquals(listOf("One"), alone.titles(tasks[2]))
    }
}
