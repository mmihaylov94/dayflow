package app.dayflow.live

import app.dayflow.account.AccountInfo
import app.dayflow.account.AccountPage
import app.dayflow.account.AccountStatus
import app.dayflow.backup.BackupFileHandle
import app.dayflow.backup.ExportOutcome
import app.dayflow.data.rawRows
import app.dayflow.goals.GoalDraft
import app.dayflow.goals.GoalId
import app.dayflow.goals.GoalKind
import app.dayflow.lists.ItemAdded
import app.dayflow.lists.ListCreated
import app.dayflow.lists.ListKind
import app.dayflow.sync.RowKey
import app.dayflow.sync.RunOutcome
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.SyncTrigger
import app.dayflow.sync.WireValues
import app.dayflow.sync.conflict.ConflictAction
import app.dayflow.sync.conflict.ConflictKind
import app.dayflow.sync.migration.CancelOutcome
import app.dayflow.sync.migration.ChoiceReason
import app.dayflow.sync.migration.ConfirmOutcome
import app.dayflow.sync.migration.MigrationChoice
import app.dayflow.sync.migration.MigrationLook
import app.dayflow.sync.migration.MigrationPhase
import app.dayflow.sync.migration.SyncNotice
import app.dayflow.sync.rules.text
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.TaskDeleted
import app.dayflow.task.TaskId
import app.dayflow.task.TaskUpdated
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.flow.first
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.plus
import kotlinx.serialization.json.jsonObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A planner that was there before the account (V3-17): it joins an empty or a used account, whatever happens on the way. */
@RunWith(RobolectricTestRunner::class)
class MigrationLiveTest : LiveTest() {
    private val through = MONDAY.plus(6, DateTimeUnit.DAY)

    /** A planner with something of every kind, made without an account. Returns its first task. */
    private suspend fun LiveScene.plan(device: LiveDevice): TaskId = with(device) {
        val errand = create(draft("Errand of $name", at = "10:00"))
        create(draft("Shopping by $name", items = arrayOf("Bread", "Milk")))
        assertIs<TaskUpdated>(tasks.completeTask(create(draft("Done by $name", items = arrayOf("All"))), OpenSubtaskChoice.COMPLETE_ALL))
        create(draft("Water by $name", items = arrayOf("Can")).copy(repeat = RepeatSchedule(RepeatRule.DAILY)))
        tasks.prepareOccurrences(today, through)
        assertIs<ItemAdded>(lists.addItem(assertIs<ListCreated>(lists.createList("List of $name", ListKind.LIST)).list.id, "Tea"))
        val goal = GoalId.random()
        goals.createGoal(GoalDraft("Goal of $name", GoalKind.LINKED_TASKS, "5"), goal)
        goals.linkTask(goal, errand)
        errand
    }

    /** Signs in and confirms, up to the question about the export. */
    private suspend fun LiveScene.begin(device: LiveDevice, choice: MigrationChoice) {
        device.signIn(persona)
        assertEquals(RunOutcome.NOT_BOUND, device.run())
        assertEquals(choice != MigrationChoice.UPLOAD, assertIs<MigrationLook.Ready>(device.migrations.look()).hasAccountData)
        assertEquals(ConfirmOutcome.Started, device.migrations.confirm(choice))
        assertEquals(MigrationPhase.EXPORT, device.migrations.state.first { it.phase != MigrationPhase.NONE }.phase)
    }

    private suspend fun LiveDevice.bound(): String? = database.rawRows("SELECT binding_state FROM sync_state").single().single()

    private suspend fun LiveScene.revision() = counts().string("lastRevision").toInt()

    private fun LiveDevice.sent(step: String) = network.requests.count { it.step == step }

    /** What the user sees of [this]; a file has the order of the rows and not their keys. */
    private fun Map<RowKey, WireValues>.content() = mapValues { (_, values) -> values - "sort_key" }

    @Test
    fun anEmptyAccountGetsThePlannerAndWhatIsDoneMeanwhile() = live("user5", isJoined = false) {
        startWithoutAccount()
        val planner = device("P", chunkBytes = 4_096)
        val errand = plan(planner)
        val before = planner.rows()
        begin(planner, MigrationChoice.UPLOAD)
        assertEquals(before, planner.rows())
        assertEquals(0, revision(), "nothing is sent before the question about the export is answered")
        planner.edit(errand) { copy(notes = "Before the export") }
        var made: TaskId? = null
        planner.network.onAnswer = { if (it.step == "chunk" && made == null) made = planner.create(draft("Made during the upload", items = arrayOf("One"))) }

        assertIs<ExportOutcome.Exported>(planner.migrations.export(BackupFileHandle("before")))
        planner.sync()
        assertTrue(planner.sent("chunk") > 1)
        assertEquals("bound", planner.bound())
        assertEquals(listOf(SyncNotice.Kind.DONE), planner.news())

        join(b)
        converge(planner, b)
        assertEquals("Before the export", b.task(errand).notes)
        assertEquals(listOf("One"), b.titles(checkNotNull(made)))
        b.edit(errand) { copy(title = "Errand for both") }
        converge(b, planner)
        assertEquals("Errand for both", planner.task(errand).title)
        assertNoEntries(planner, b)

        val alone = device("E")
        alone.restore(planner.documents.files.getValue("before"))
        assertEquals(before.content(), alone.rows().content(), "the exported file has the planner as it was")
    }

    /** M2, M6: each request once with its answer lost after the work, and once with a proxy's answer in place of it. */
    @Test
    fun everyLostAnswerIsAskedForAgain() = live("user5", isJoined = false) {
        for (step in listOf("open", "chunk", "commit")) for (isApplied in listOf(true, false)) {
            val case = "$step, ${if (isApplied) "applied" else "a proxy"}"
            startWithoutAccount()
            val device = device("$step-$isApplied", chunkBytes = 4_096)
            plan(device)
            val before = device.rows()
            begin(device, MigrationChoice.UPLOAD)
            lose(device, step, isApplied)
            device.migrations.skipExport()
            assertEquals(RunOutcome.OFFLINE, device.run(SyncTrigger.MANUAL), case)
            assertEquals("migrating", device.bound(), case)
            val applied = revision()
            assertEquals(step == "commit" && isApplied, applied > 0, case)
            assertEquals(before, device.rows(), case)

            device.restart()
            device.clock.advanceBy(1.minutes)
            device.start()
            assertEquals("bound", device.bound(), case)
            assertEquals(listOf(SyncNotice.Kind.DONE), device.news(), case)
            if (applied > 0) assertEquals(applied, revision(), "the second commit has the answer of the first")
            assertEquals(before, device.rows(), case)
            assertConverged(device)
        }
    }

    private suspend fun LiveDevice.delete(id: TaskId) {
        tick()
        assertIs<TaskDeleted>(tasks.deleteTask(id))
    }

    /** The same rows changed on both sides, a row deleted there, and a planner of its own on each. */
    @Test
    fun aUsedAccountAndThisPlannerAreCombined() = live("user5", isJoined = false) {
        startWithoutAccount()
        join(b)
        val shared = b.create(draft("Shared", items = arrayOf("One", "Two")))
        val gone = b.create(draft("Gone there"))
        plan(b)
        // A has B's planner from a file, without knowing of the account.
        a.restore(b.export())
        val own = plan(a)
        a.edit(shared) { copy(title = "Shared by A") }
        a.edit(gone) { copy(notes = "Still wanted") }
        b.edit(shared) { copy(title = "Shared by B") }
        b.delete(gone)
        b.sync()

        begin(a, MigrationChoice.MERGE)
        backend.post("/migration/fail", "count" to 1, "answer" to "timeout", "retryAfterSeconds" to 5)
        a.migrations.skipExport()
        assertEquals(RunOutcome.OFFLINE, a.run(SyncTrigger.MANUAL), "the server took too long")
        lose(a, "commit", isApplied = true)
        a.clock.advanceBy(1.minutes)
        assertEquals(RunOutcome.OFFLINE, a.run(SyncTrigger.MANUAL), "and then its answer was lost")
        val merged = revision()
        a.edit(own) { copy(notes = "While nobody answers") }
        // The account's rows do not arrive either.
        a.network.onRequest = { if (it.path.startsWith("/v1/sync/snapshot")) Refusal(503, "sync_busy") else null }
        a.clock.advanceBy(5.minutes)
        assertEquals(RunOutcome.OFFLINE, a.run(SyncTrigger.MANUAL))
        assertEquals(merged, revision(), "nothing is added twice")
        assertNoEntries(a)

        a.restart()
        a.clock.advanceBy(10.minutes)
        a.start()
        a.sync()
        assertEquals(listOf(SyncNotice.Kind.DONE), a.news())
        assertEquals(setOf(ConflictKind.FIELD to shared.value, ConflictKind.DELETED to gone.value), a.entries().map { it.kind to it.key.id }.toSet())
        assertEquals("Shared by B", a.task(shared).title)
        converge()
        assertEquals("While nobody answers", b.task(own).notes)
        assertEquals(listOf("One", "Two"), b.titles(shared))
        assertEquals(6, b.catalog().size, "both had the same default categories")

        a.choose(ConflictAction.KEEP_MINE, kind = ConflictKind.FIELD)
        a.choose(ConflictAction.RESTORE)
        converge()
        assertEquals("Shared by A", b.task(shared).title)
        assertEquals(listOf("Still wanted"), b.rows().values.filter { it.text("title") == "Gone there" }.map { it.text("notes") })
        assertNoEntries()
    }

    @Test
    fun theAccountsDataTakesThePlaceOfThisDevices() = live("user5", isJoined = false) {
        startWithoutAccount()
        join(b)
        plan(b)
        b.sync()
        val account = b.rows()
        val held = revision()
        plan(a)
        val before = a.rows()
        begin(a, MigrationChoice.ACCOUNT)
        a.network.onRequest = { if (it.path.startsWith("/v1/sync/snapshot")) Refusal(502, "") else null }
        a.migrations.skipExport()
        assertEquals(RunOutcome.OFFLINE, a.run(SyncTrigger.MANUAL))
        assertEquals(before, a.rows(), "it stays until all of the account's data is here")
        a.restart()
        a.clock.advanceBy(1.minutes)
        a.start()
        assertEquals(listOf(SyncNotice.Kind.ACCOUNT_DATA), a.news())
        assertEquals(account, a.rows())
        assertEquals(held, revision())
        assertEquals(emptyList(), a.network.requests.mapNotNull { it.step }, "nothing of this device was sent")
        converge()
        assertNoEntries()

        assertIs<ExportOutcome.Exported>(a.migrations.exportSavedCopy(BackupFileHandle("later")))
        val alone = device("E")
        alone.restore(a.documents.files.getValue("later"))
        assertEquals(before.content(), alone.rows().content(), "the copy that the app made by itself has what was replaced")
    }

    /** Both saw an empty account. The first one fills it, and the second is asked what it wants now. */
    @Test
    fun twoPlannersForOneEmptyAccount() = live("user5", isJoined = false) {
        startWithoutAccount()
        plan(a)
        val other = plan(b)
        begin(a, MigrationChoice.UPLOAD)
        begin(b, MigrationChoice.UPLOAD)
        a.migrations.skipExport()
        a.sync()
        val held = revision()
        b.migrations.skipExport()
        assertEquals(RunOutcome.NOT_BOUND, b.run(SyncTrigger.MANUAL))
        assertEquals(ChoiceReason.ACCOUNT_NOT_EMPTY, b.migrations.state.first { it.phase == MigrationPhase.CHOICE }.reason)
        assertEquals(held, revision())
        b.edit(other) { copy(notes = "While the question is open") }

        assertIs<MigrationLook.Ready>(b.migrations.look())
        assertEquals(ConfirmOutcome.Started, b.migrations.confirm(MigrationChoice.MERGE))
        b.sync()
        converge()
        assertEquals("While the question is open", a.task(other).notes)
        assertEquals(6, a.catalog().size)
        assertNoEntries()
    }

    /** M3, M6: the commit has no answer, and neither has the abort at first. */
    @Test
    fun theServerDecidesAboutALateCancellation() = live("user5", isJoined = false) {
        for (isApplied in listOf(true, false)) {
            startWithoutAccount()
            val device = device("Late-$isApplied")
            plan(device)
            val before = device.rows()
            begin(device, MigrationChoice.UPLOAD)
            lose(device, "commit", isApplied)
            device.migrations.skipExport()
            assertEquals(RunOutcome.OFFLINE, device.run(SyncTrigger.MANUAL))
            device.network.isOnline = false
            assertEquals(CancelOutcome.REQUESTED, device.migrations.cancel())
            assertEquals(RunOutcome.OFFLINE, device.run(SyncTrigger.MANUAL))
            device.network.isOnline = true
            val commits = device.sent("commit")
            for (isAnswered in listOf(true, false)) {
                lose(device, "abort", isAnswered)
                device.clock.advanceBy(10.minutes)
                assertEquals(RunOutcome.OFFLINE, device.run(SyncTrigger.MANUAL))
            }
            device.clock.advanceBy(30.minutes)
            assertEquals(if (isApplied) RunOutcome.COMPLETED else RunOutcome.NOT_BOUND, device.run(SyncTrigger.MANUAL))
            assertEquals(commits, device.sent("commit"), "a cancellation never commits")
            assertEquals(before, device.rows())
            assertEquals(listOf(if (isApplied) SyncNotice.Kind.TOO_LATE else SyncNotice.Kind.CANCELLED), device.news())
            assertEquals(if (isApplied) "bound" else "none", device.bound())
            assertEquals(isApplied, revision() > 0)
            if (!isApplied) {
                assertFalse(assertIs<MigrationLook.Ready>(device.migrations.look()).hasAccountData)
                assertEquals(ConfirmOutcome.Started, device.migrations.confirm(MigrationChoice.UPLOAD))
                device.migrations.skipExport()
                device.sync()
            }
            assertConverged(device)
            assertEquals(before, device.rows())
        }
    }

    /** The session ends in the middle, and the same account goes on. */
    @Test
    fun anExpiredSessionWaitsForTheNextSignIn() = live("user5", isJoined = false) {
        startWithoutAccount()
        plan(a)
        val before = a.rows()
        begin(a, MigrationChoice.UPLOAD)
        lose(a, "commit", isApplied = false)
        a.migrations.skipExport()
        assertEquals(RunOutcome.OFFLINE, a.run(SyncTrigger.MANUAL))
        backend.post("/sessions/expire", "email" to persona.email, "installationId" to a.installationId)
        a.clock.advanceBy(1.minutes)
        assertEquals(RunOutcome.BLOCKED, a.run(SyncTrigger.MANUAL))
        assertEquals("migrating" to before, a.bound() to a.rows())
        a.signIn(persona)
        a.sync(SyncTrigger.MANUAL)
        assertEquals("bound" to before, a.bound() to a.rows())
        assertConverged(a)
    }

    /** The account is being deleted, comes back, and has what the upload had brought already. */
    @Test
    fun aDeletedAccountLeavesThePlannerHere() = live("user5", isJoined = false) {
        startWithoutAccount()
        val errand = plan(a)
        val before = a.rows()
        begin(a, MigrationChoice.UPLOAD)
        lose(a, "commit", isApplied = true)
        a.migrations.skipExport()
        assertEquals(RunOutcome.OFFLINE, a.run(SyncTrigger.MANUAL))
        val held = revision()
        backend.post("/deletion/schedule", "email" to persona.email)
        a.clock.advanceBy(1.minutes)
        assertEquals(RunOutcome.BLOCKED, a.run(SyncTrigger.MANUAL))
        a.await("deleted") { uiState.status is AccountStatus.Deleted }
        a.await("apart from the account") { hasUnboundData || !isBound }
        assertEquals(before, a.rows())
        a.edit(errand) { copy(notes = "Still mine") }

        a.continueWithGoogle(persona)
        a.ui {
            assertEquals(AccountPage.DELETION, uiState.form?.page)
            cancelDeletion()
        }
        a.await("taken back") { uiState.form?.info == AccountInfo.DELETION_CANCELLED }
        a.continueWithGoogle(persona)
        a.await("signed in") { uiState.status is AccountStatus.SignedIn }
        assertEquals(RunOutcome.NOT_BOUND, a.run(SyncTrigger.MANUAL))
        assertEquals(held, revision())
        assertTrue(assertIs<MigrationLook.Ready>(a.migrations.look()).hasAccountData)
        assertEquals(ConfirmOutcome.Started, a.migrations.confirm(MigrationChoice.MERGE))
        a.migrations.skipExport()
        a.sync(SyncTrigger.MANUAL)
        assertEquals(before.keys, a.rows().keys, "nothing is there twice")
        // The account has no note, and this device has one: that is a question.
        assertEquals(listOf(ConflictKind.FIELD to RowKey(SyncEntity.TASK, errand.value)), a.entries().map { it.kind to it.key })
        assertConverged(a)
        assertEquals(before.size, counts().getValue("entities").jsonObject.values.sumOf { it.jsonObject.getValue("rows").count })
    }
}
