package app.dayflow.live

import app.dayflow.account.AccountStatus
import app.dayflow.account.AuthProblem
import app.dayflow.account.AuthResult
import app.dayflow.account.KtorAuthApi
import app.dayflow.account.wipe.KEPT_TABLES
import app.dayflow.account.wipe.everything
import app.dayflow.account.wipe.tables
import app.dayflow.data.exec
import app.dayflow.data.hasUserData
import app.dayflow.data.rawRows
import app.dayflow.goals.GoalDraft
import app.dayflow.goals.GoalId
import app.dayflow.goals.GoalKind
import app.dayflow.lists.ItemAdded
import app.dayflow.lists.ListCreated
import app.dayflow.lists.ListKind
import app.dayflow.sync.RowKey
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.WireValues
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.TaskDeleted
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDateTime
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private const val SECRET = "sentinel"

/** Scenarios 15 and 16: what a logout removes, what it keeps, and what the next account finds. */
@RunWith(RobolectricTestRunner::class)
class AccountLiveTest : LiveTest() {
    /** Something of the account in every place a device keeps it. Returns the texts that must be nowhere afterwards. */
    private suspend fun LiveScene.fill(device: LiveDevice, other: LiveDevice): Set<String> = with(device) {
        val task = create(draft(SECRET, at = "10:00", items = arrayOf("$SECRET one", "$SECRET two")).copy(reminderAt = LocalDateTime(2027, 1, 6, 9, 0)))
        create(draft("$SECRET daily").copy(repeat = RepeatSchedule(RepeatRule.DAILY)))
        val list = assertIs<ListCreated>(lists.createList("$SECRET list", ListKind.LIST)).list.id
        assertIs<ItemAdded>(lists.addItem(list, "$SECRET item"))
        val goal = GoalId.random()
        goals.createGoal(GoalDraft("$SECRET goal", GoalKind.LINKED_TASKS, "5"), goal)
        goals.linkTask(goal, task)
        val gone = create(draft("$SECRET gone"))
        converge(device, other)
        assertIs<TaskDeleted>(tasks.deleteTask(gone))
        // Two answers to one question, of which this device's is refused and waits for the user.
        other.edit(task) { copy(title = "$SECRET there") }
        other.sync()
        edit(task) { copy(title = "$SECRET here") }
        converge(device, other)
        assertEquals(1, conflicts().size)
        assertTrue(tombstones().isNotEmpty() && reminders.scheduled().isNotEmpty())

        database.exec("INSERT INTO collapsed_categories (category_id) VALUES ('${category.value}')")
        database.exec("INSERT INTO editor_draft_baseline (id, target_task_id, field_values, items) VALUES (1, '${task.value}', '{}', '[]')")
        listOf(File(context.noBackupFilesDir, "restore/r1/payload"), File(context.filesDir, "sync/upload.json")).forEach {
            checkNotNull(it.parentFile).mkdirs()
            it.writeText(SECRET)
        }
        rows().keys.filter { it.entity != SyncEntity.CATEGORY }.map { it.id }.toSet() + SECRET + persona.email + session().let { setOf(it.accountId, it.token) }
    }

    /** None of [traces] is in any table or private file of [device]. */
    private suspend fun assertNothingOf(traces: Set<String>, device: LiveDevice) {
        for (table in device.database.tables() - KEPT_TABLES.keys) {
            val rows = device.database.rawRows("SELECT * FROM $table")
            assertEquals(emptyList(), rows.filter { row -> row.any { value -> value != null && traces.any { it in value } } }, "$table of ${device.name}")
        }
        val files = listOf(device.context.noBackupFilesDir, device.context.filesDir).flatMap { it.walk().filter(File::isFile) }
        assertEquals(emptyList(), files.filter { file -> file.readText(Charsets.ISO_8859_1).let { text -> traces.any { it in text } } }.map { it.name })
        assertTrue((device.reminders.scheduled() + device.reminders.delivered()).keys.none { it.value in traces })
        assertFalse(device.marker.isSet)
    }

    @Test
    fun theNextAccountSeesNothingOfTheFirst() = live("user7", isJoined = false) {
        val other = Persona("user8")
        a.enter(persona)
        join(b)
        val theirs = join(device("D"), other)
        theirs.create(draft("Theirs", items = arrayOf("One")))
        theirs.sync()
        val traces = fill(a, b)
        val unsent = a.create(draft("$SECRET unsent"))
        a.network.isOnline = false
        assertEquals(1 to 1, a.askToLogOut().let { it.pending.coerceAtMost(1) to it.conflicts })
        val (first, second) = counts() to counts(other)
        a.confirmLogout()
        assertNothingOf(traces, a)
        assertFalse(a.database.hasUserData())
        assertEquals(emptyMap(), a.reminders.scheduled())
        assertEquals("none", a.database.rawRows("SELECT binding_state FROM sync_state").single().single())

        a.network.isOnline = true
        a.enter(other)
        assertNothingOf(traces, a)
        assertEquals(second, counts(other), "nothing came with the device")
        assertConverged(theirs, a, of = other)
        a.create(draft("Theirs too"))
        converge(theirs, a, of = other)
        assertEquals(first, counts(), "and nothing went to the first account")

        // Back in the first account, everything is there but what was given up.
        assertTrue(a.askToLogOut().isEmpty)
        a.confirmLogout()
        a.enter(persona)
        assertConverged(a, b)
        assertNull(a.tasks.getTask(unsent))
        assertEquals("$SECRET there", b.rows().values.mapNotNull { it["title"]?.toString()?.trim('"') }.single { it == "$SECRET there" })
        assertNoEntries()
    }

    @Test
    fun aLogoutWithAConnectionSendsEverythingFirst() = live("user7", isJoined = false) {
        a.enter(persona)
        join(b)
        val task = a.create(draft("Last minute", items = arrayOf("One")))
        val token = a.session().token
        val installation = a.installationId
        assertTrue(a.askToLogOut().isEmpty, "the last synchronization has sent it")
        val rows = a.rows()
        val file = a.export()
        a.confirmLogout()
        assertEquals(AccountStatus.NotSignedIn, a.ui { uiState.status })
        assertEquals(installation, a.installationId)
        val answer = KtorAuthApi(b.network.engine, APP_ENDPOINT).account(token)
        assertEquals(AuthProblem.SESSION_REVOKED, assertIs<AuthResult.Problem>(answer).problem)

        b.sync()
        assertConverged(b)
        assertEquals(listOf("One"), b.titles(task))
        assertRestores(file, rows)

        // What a new installation has, it has too.
        val new = device("N")
        assertEquals(new.database.everything(), a.database.everything())
    }

    /** With no connection, and with a server that does not take the changes. */
    @Test
    fun aLogoutWithWaitingWorkAsksFirst() = live("user7", isJoined = false) {
        join(b)
        for (isOffline in listOf(true, false)) {
            a.enter(persona)
            val shared = a.create(draft("Shared"))
            a.sync()
            b.sync()
            val before = counts()
            if (isOffline) a.network.isOnline = false else backend.post("/sync/fail", "count" to 100, "answer" to "busy")
            val unsent = a.create(draft("Unsent", items = arrayOf("One", "Two")))
            a.edit(shared) { copy(notes = "Unsent too") }
            val rows = a.rows()

            assertEquals(a.pending().size, a.askToLogOut().pending)
            a.ui { cancelLogout() }
            assertEquals(rows, a.rows(), "nothing happens before the answer")
            val file = a.export()
            assertEquals(4, a.askToLogOut().pending)
            a.confirmLogout()
            assertFalse(a.database.hasUserData())
            assertEquals(emptySet(), a.pending())
            assertEquals(before, counts())
            assertRestores(file, rows)

            a.network.isOnline = true
            backend.post("/sync/fail", "count" to 0, "answer" to "busy")
            a.enter(persona)
            b.sync()
            assertConverged(a, b)
            assertNull(a.tasks.getTask(unsent))
            assertNull(a.task(shared).notes)
            assertTrue(a.askToLogOut().isEmpty)
            a.confirmLogout()
        }
    }

    /** [file] brings [rows] back on a device without an account, whatever became of the account. */
    private suspend fun LiveScene.assertRestores(file: ByteArray, rows: Map<RowKey, WireValues>) {
        val alone = device("E")
        alone.restore(file)
        assertEquals(rows, alone.rows())
        alone.assertExports()
    }
}
