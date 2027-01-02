package app.dayflow

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composition
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.lifecycle.ViewModel
import app.dayflow.account.AccountPage
import app.dayflow.account.AccountScene
import app.dayflow.account.AccountStatus
import app.dayflow.account.AccountSyncState
import app.dayflow.account.AuthResult
import app.dayflow.account.LogoutStep
import app.dayflow.account.PlannerAccess
import app.dayflow.account.SAM
import app.dayflow.account.SignInOutcome
import app.dayflow.account.StoredCredential
import app.dayflow.account.StoredSession
import app.dayflow.account.accountTest
import app.dayflow.account.ui.AccountEffects
import app.dayflow.backup.DraftFlush
import app.dayflow.planner.CategoriesViewModel
import app.dayflow.planner.CategoryEditorEffect
import app.dayflow.sync.bootstrap.PlannerGate
import app.dayflow.testing.ACCOUNT_A
import app.dayflow.testing.ACCOUNT_B
import app.dayflow.testing.FakeAuthApi
import app.dayflow.testing.FakeCategoryOperations
import kotlin.reflect.KClass
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What the planner saves is found again by the account that it belongs to, and by nobody else (AC10). */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class AccountPlannerTest {
    private object Nothing : AbstractApplier<Unit>(Unit) {
        override fun insertBottomUp(index: Int, instance: Unit) = Unit
        override fun insertTopDown(index: Int, instance: Unit) = Unit
        override fun move(from: Int, to: Int, count: Int) = Unit
        override fun onClear() = Unit
        override fun remove(index: Int, count: Int) = Unit
    }

    /** The app's screen over the account of [scene], from the state [saved] by the one before. The effects are the app's own. */
    private class Screen(private val test: TestScope, private val scene: AccountScene, saved: Map<String, List<Any?>>? = null) {
        private val registry = SaveableStateRegistry(saved) { true }
        private val frames = BroadcastFrameClock()
        private val scope = CoroutineScope(test.backgroundScope.coroutineContext + Job(test.backgroundScope.coroutineContext[Job]) + frames)
        private val recomposer = Recomposer(scope.coroutineContext)
        private val composition = Composition(Nothing, recomposer)
        private val accounts = scene.accounts

        /** How often a planner was composed anew. */
        var planners = 0
            private set
        /** Something that cannot be stored, in the app's store. */
        class Form : ViewModel()
        private val store = PlannerStore().apply { viewModelStore.put("form", Form()) }
        val hasForm: Boolean get() = store.viewModelStore["form"] != null
        var categories: CategoriesViewModel? = null
            private set

        /** Stands for everything else that the planner saves, such as an open conflict. */
        var note by mutableStateOf<String?>(null)
        private var write: (String) -> Unit = {}
        private var isOnProfile by mutableStateOf(false)

        init {
            scope.launch { recomposer.runRecomposeAndApplyChanges() }
            composition.setContent {
                CompositionLocalProvider(LocalSaveableStateRegistry provides registry) {
                    AccountPlanner(accounts, accounts.gate, closed = {
                        categories = null
                        TakeDownEffect(store, it, { DraftFlush.FAILED }, restore = null, remember { SnackbarHostState() })
                    }) { store.Content { Planner() } }
                }
            }
            draw()
        }

        @Composable
        private fun Planner() {
            val viewModel = remember { CategoriesViewModel(FakeCategoryOperations(), scope).also { planners++ } }
            categories = viewModel
            var text by rememberSaveable { mutableStateOf<String?>(null) }
            note = text
            write = { text = it }
            CategoryEditorEffect(viewModel) { isOnProfile = true }
            AccountEffects(accounts, isOnProfile, onOpenProfile = { isOnProfile = true }, remember { SnackbarHostState() })
        }

        fun draw() = repeat(4) {
            Snapshot.sendApplyNotifications()
            test.runCurrent()
            frames.sendFrame(0)
            test.runCurrent()
        }

        /** Leaves a category form, an account page and something else open. */
        fun type(name: String) {
            isOnProfile = true
            draw()
            checkNotNull(categories).startCreate()
            checkNotNull(categories).updateName(name)
            write(name)
            scene.act { openAccount(AccountPage.METHODS) }
            draw()
            assertOpen(name)
        }

        fun assertOpen(name: String?) {
            draw()
            assertEquals(PlannerGate.OPEN, accounts.gate)
            assertEquals(name, assertNotNull(categories).uiState.editor?.name)
            assertEquals(name, note)
            assertEquals(AccountPage.METHODS.takeIf { name != null }, accounts.uiState.form?.page)
        }

        /** Ends the process: only what the system has of the screen is left. */
        fun end(): Map<String, List<Any?>> {
            val saved = registry.performSave()
            composition.dispose()
            recomposer.cancel()
            scope.cancel()
            return saved
        }
    }

    private fun AccountScene.logOutNow() {
        act { logOut() }
        act { confirmLogout() }
        assertEquals(AccountStatus.NotSignedIn, state.status)
    }

    private fun AccountScene.signInAs(account: String) {
        api.signIn = AuthResult.Ok(SignInOutcome.Verified(FakeAuthApi.session(account, "token-$account")))
        sync.onRun = { sync.states.value = AccountSyncState(account, PlannerAccess.READY, isBound = true, dataOwner = account) }
        signIn()
        assertEquals(account, store.session?.accountId)
    }

    @Test
    fun theSameAccountFindsItsFormsAfterProcessDeath() = accountTest { test ->
        val saved = Screen(test, this).apply { type("Garden") }.end()
        restart()
        val again = Screen(test, this, saved)
        again.assertOpen("Garden")
        // A rotation or the next process death finds them too.
        val later = again.end()
        restart()
        Screen(test, this, later).assertOpen("Garden")
    }

    /** The session had ended meanwhile, so nobody has read the saved state when the next account opens the planner. */
    @Test
    fun theNextAccountFindsNothingOfTheOneBefore() = accountTest { test ->
        val saved = Screen(test, this).apply { type("Garden") }.end()
        store.credential = StoredCredential.Ended(ACCOUNT_A, SAM, deleted = false)
        restart()
        val screen = Screen(test, this, saved)
        assertEquals(PlannerGate.SIGN_IN, accounts.gate)
        assertNull(screen.categories)
        logOutNow()
        screen.draw()
        signInAs(ACCOUNT_B)
        screen.assertOpen(null)

        // Nor after B's own process death, which keeps what B has typed.
        screen.type("Office")
        val later = screen.end()
        restart()
        Screen(test, this, later).assertOpen("Office")
    }

    /** No frame of the gate shows between the two accounts, so only the account itself tells them apart. */
    @Test
    fun anotherAccountOfTheNextProcessFindsNothing() = accountTest { test ->
        val saved = Screen(test, this).apply { type("Garden") }.end()
        store.credential = StoredCredential.Active(StoredSession("token-b", ACCOUNT_B, SAM))
        sync.states.value = AccountSyncState(ACCOUNT_B, PlannerAccess.READY, isBound = true, dataOwner = ACCOUNT_B)
        restart()
        Screen(test, this, saved).assertOpen(null)
    }

    @Test
    fun theSameAccountFindsItsFormsAfterSigningInAgain() = accountTest { test ->
        val saved = Screen(test, this).apply { type("Garden") }.end()
        store.credential = StoredCredential.Ended(ACCOUNT_A, SAM, deleted = false)
        restart()
        val screen = Screen(test, this, saved)
        assertNull(screen.categories)
        signInAs(ACCOUNT_A)
        screen.assertOpen("Garden")
    }

    /** As long as it is not known that nobody is signed in, the one who typed it may come back. */
    @Test
    fun onlyALogoutDropsWhatCouldNotBeStored() = accountTest { test ->
        val states = listOf<Pair<KClass<out AccountStatus>, () -> Unit>>(
            AccountStatus.Loading::class to { store.beforeLoad = { awaitCancellation() } },
            AccountStatus.Unreadable::class to {
                store.beforeLoad = {}
                store.unreadable = StoredCredential.Unreadable(null, null)
                sync.states.value = AccountSyncState(null, PlannerAccess.UNKNOWN, isBound = false)
            },
            AccountStatus.Ended::class to {
                store.unreadable = null
                store.credential = StoredCredential.Ended(ACCOUNT_A, SAM, deleted = false)
                sync.states.value = ready
            },
        )
        for ((status, set) in states) {
            set()
            restart()
            val screen = Screen(test, this)
            assertTrue(status.isInstance(state.status), "$status: ${state.status}")
            assertNotEquals(PlannerGate.OPEN, accounts.gate)
            assertTrue(screen.hasForm, "$status")
            if (status != AccountStatus.Ended::class) continue
            // The gate has been closed for a while when the log-out comes.
            logOutNow()
            screen.draw()
            assertFalse(screen.hasForm)
        }
    }

    /** The data has gone with the log-out, and so has everything unsaved. */
    @Test
    fun afterALogoutNotEvenTheSameAccountFindsAnything() = accountTest { test ->
        val saved = Screen(test, this).apply { type("Garden") }.end()
        store.credential = StoredCredential.Ended(ACCOUNT_A, SAM, deleted = false)
        restart()
        val screen = Screen(test, this, saved)
        logOutNow()
        screen.draw()
        signInAs(ACCOUNT_A)
        screen.assertOpen(null)
    }

    /** Otherwise an open page would close, or the log-out sheet would start again, in the middle of it. */
    @Test
    fun thePlannerStaysTheSameForAsLongAsTheGateIsOpen() = accountTest { test ->
        val screen = Screen(test, this)
        wipe.afterMarker = { awaitCancellation() }
        act { logOut() }
        screen.draw()
        act { confirmLogout() }
        screen.draw()
        assertEquals(LogoutStep.REMOVING, state.logout?.step)
        assertEquals(PlannerGate.OPEN, accounts.gate)
        assertNotEquals(ACCOUNT_A, sync.states.value?.accountId, "the data is gone already")
        assertEquals(1, screen.planners)
    }

    /** What names the account is then the data alone (AC12). */
    @Test
    fun aFailedReadKeepsTheForms() = accountTest { test ->
        val saved = Screen(test, this).apply { type("Garden") }.end()
        store.unreadable = StoredCredential.Unreadable(null, null)
        sync.states.value = AccountSyncState(null, PlannerAccess.READY, isBound = true, dataOwner = ACCOUNT_A)
        restart()
        assertIs<AccountStatus.Unreadable>(state.status)
        val screen = Screen(test, this, saved)
        assertEquals(PlannerGate.OPEN, accounts.gate)
        assertEquals("Garden", screen.categories?.uiState?.editor?.name)
        assertEquals("Garden", screen.note)
        assertEquals(1, screen.planners)
    }
}
