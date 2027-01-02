package app.dayflow.live

import app.dayflow.account.AccountStatus
import app.dayflow.account.wipe.everything
import app.dayflow.data.rawRows
import app.dayflow.goals.GoalDraft
import app.dayflow.goals.GoalId
import app.dayflow.goals.GoalKind
import app.dayflow.lists.ItemAdded
import app.dayflow.lists.ListCreated
import app.dayflow.lists.ListKind
import app.dayflow.sync.RunOutcome
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.SyncTrigger
import app.dayflow.sync.bootstrap.PlannerGate
import app.dayflow.task.CategoryId
import app.dayflow.task.DeleteCategoryResult
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Scenarios 3, 4, 5 and 9: the first synchronization of a device, from the sign-in to the open planner. */
@RunWith(RobolectricTestRunner::class)
class BootstrapLiveTest : LiveTest() {
    private val defaults = setOf("work_tasks", "personal_development", "fitness", "events", "shopping", "random")

    private suspend fun LiveDevice.binding(): List<String?> =
        database.rawRows("SELECT binding_state, account_id, capture_enabled FROM sync_state").single()

    private suspend fun LiveScene.assertOnlyDefaults(vararg on: LiveDevice) {
        assertEquals(defaults, onServer(on.first()).keys.map { it.id }.toSet(), "and no tombstone")
        assertConverged(*on)
        assertNoEntries(*on)
    }

    @Test
    fun anEmptyAccountGetsTheDefaultCategoriesOnce() = live("user7", isJoined = false) {
        startWithoutAccount()
        a.await("the way in") { gate == PlannerGate.SIGN_IN }
        a.enter(persona)
        assertEquals(listOf("bound", a.session().accountId, "1"), a.binding())
        assertOnlyDefaults(a)

        val before = counts()
        b.enter(persona)
        assertEquals(before, counts(), "a second new device adds nothing, not even a revision")
        assertEquals(emptyList(), b.network.pushes)
        assertOnlyDefaults(a, b)
    }

    /** Each sees an empty account, and each sends the six. */
    @Test
    fun twoNewDevicesAtOnceMakeSixCategories() = live("user7", isJoined = false) {
        startWithoutAccount()
        a.signIn(persona)
        b.signIn(persona)
        var hasWaited = false
        a.network.onRequest = {
            if (it.isPush && !hasWaited) {
                hasWaited = true
                b.sync()
            }
            null
        }
        a.sync()
        assertTrue(hasWaited && a.network.pushes.isNotEmpty() && b.network.pushes.isNotEmpty())
        converge()
        assertOnlyDefaults(a, b)
    }

    @Test
    fun aNewDeviceShowsTheAccountAndNothingElse() = live("user7", isJoined = false) {
        startWithoutAccount()
        a.enter(persona)
        val fitness = CategoryId("fitness")
        assertIs<DeleteCategoryResult.CategoryDeleted>(a.categories.deleteCategory(fitness, assertNotNull(a.categories.categoryUsage(fitness)), category))
        val task = a.create(draft("Mow", at = "09:00", items = arrayOf("Front", "Back")))
        val series = a.create(draft("Stretch").copy(repeat = RepeatSchedule(RepeatRule.DAILY)))
        val list = assertIs<ListCreated>(a.lists.createList("Garden", ListKind.LIST)).list.id
        assertIs<ItemAdded>(a.lists.addItem(list, "Seeds"))
        val goal = GoalId.random()
        a.goals.createGoal(GoalDraft("Read more", GoalKind.LINKED_TASKS, "5"), goal)
        a.goals.linkTask(goal, task)
        a.sync()
        assertConverged(a)

        b.enter(persona)
        assertConverged(a, b)
        assertEquals(emptyList(), b.network.pushes, "the defaults of its own are not sent")
        assertEquals(defaults - fitness.value, b.catalog().map { it.id.value }.toSet())
        assertEquals(listOf("Front", "Back"), b.titles(task))
        assertEquals(goal, b.task(task).goalId)
        assertNotNull(b.task(series).occurrence)

        b.edit(task) { copy(title = "Mow the lawn") }
        converge(b, a)
        assertFalse(a.catalog().any { it.id == fitness })
        assertNoEntries()
    }

    /** Version 3.0.0 signed in here and never set the device up, so nobody has said whose the data is. */
    @Test
    fun aDeviceWithDataOfItsOwnStaysApart() = live("user7", isJoined = false) {
        join(b)
        val before = counts()
        val task = a.create(draft("Mine alone", items = arrayOf("One")))
        suspend fun data() = a.database.everything() - "sync_state" - "app_preferences"
        val own = data()

        a.signIn(persona)
        a.await("the question") { uiState.status is AccountStatus.SignedIn && holdsData && !isBound && gate == PlannerGate.QUESTION }
        SyncTrigger.entries.forEach { assertEquals(RunOutcome.NOT_BOUND, a.run(it), "$it") }
        assertEquals(listOf("none", null, "0"), a.binding())
        assertEquals(own, data())

        a.edit(task) { copy(title = "Still mine alone") }
        assertEquals(RunOutcome.NOT_BOUND, a.run())
        assertEquals(emptySet(), a.pending(), "nothing is captured")
        assertEquals(emptyList(), a.network.requests.filter { it.path.startsWith("/v1/sync") })
        assertEquals(before, counts())
        a.assertExports()

        val changed = data()
        a.ui { signOut() }
        a.await("signed out") { uiState.status == AccountStatus.NotSignedIn }
        assertEquals(changed, data())
        assertEquals(PlannerGate.SIGN_IN, a.ui { gate })

        // The first page says that the tasks join the account that is used now, so this sign-in is the answer.
        a.await("the first page") { joinsDeviceData }
        a.enter(persona)
        converge()
        assertEquals("Still mine alone", b.task(task).title)
    }

    /** Whichever answer the process does not live to see. The next start needs no sign-in. */
    @Test
    fun aRestartAnywhereInTheDownloadGoesOn() = live("user7") {
        repeat(4) { a.create(draft("Fetch $it", items = arrayOf("Step"))) }
        a.sync()
        val pages = (onServer(a).size + 4) / 5
        assertTrue(pages > 2)
        for (last in 1..pages) {
            val fresh = device("C$last", pages = PageSizes(changes = 500, snapshot = 5))
            fresh.signIn(persona)
            var seen = 0
            fresh.dieBeforeAnswer { it.path.startsWith("/v1/sync/snapshot") && ++seen == last }
            assertEquals("migrating", fresh.binding().first())
            assertEquals(emptyList(), fresh.rows().keys.filter { it.entity == SyncEntity.TASK }, "nothing shows before all of it is there")

            fresh.await("the planner after page $last") { gate == PlannerGate.OPEN }
            fresh.sync()
            val asked = fresh.network.requests.filter { it.path.startsWith("/v1/sync/snapshot") }.map { it.query("after") }
            assertEquals(pages + 1, asked.size, "only the lost page is asked for again: $asked")
            assertConverged(a, fresh)
            assertNoEntries(fresh)
        }
    }

    @Test
    fun aRestartWhileTheDefaultsAreSentMakesSixCategories() = live("user7", isJoined = false) {
        startWithoutAccount()
        a.signIn(persona)
        a.dieBeforeAnswer { it.isPush }
        a.await("the planner") { gate == PlannerGate.OPEN }
        a.sync()
        val (lost, again) = a.network.pushes
        assertEquals(lost.batchId, again.batchId)
        assertContentEquals(lost.bytes, again.bytes)
        assertOnlyDefaults(a)
    }
}
