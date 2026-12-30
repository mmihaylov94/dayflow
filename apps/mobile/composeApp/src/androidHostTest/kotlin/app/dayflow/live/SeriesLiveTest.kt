package app.dayflow.live

import app.dayflow.data.DataEpochCounter
import app.dayflow.data.GroupKind
import app.dayflow.data.WriteIntent
import app.dayflow.data.rawRows
import app.dayflow.sync.RunOutcome
import app.dayflow.sync.SyncSession
import app.dayflow.sync.conflict.ConflictAction
import app.dayflow.sync.conflict.ConflictKind
import app.dayflow.sync.pull.StageOutcome
import app.dayflow.sync.syncParts
import app.dayflow.task.ChangeScope
import app.dayflow.task.ChecklistItemDeleted
import app.dayflow.task.ChecklistItemUpdated
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.TaskDeleted
import app.dayflow.task.TaskId
import app.dayflow.task.TaskUpdated
import app.dayflow.task.searchKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.uuid.Uuid
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Scenario 19: two devices generate the same occurrences, and an occurrence that needs a group of its own. */
@RunWith(RobolectricTestRunner::class)
class SeriesLiveTest : LiveTest() {
    private val through = MONDAY.plus(13, DateTimeUnit.DAY)

    /** A daily series with the given subtasks, and its first week, on both devices. */
    private suspend fun LiveScene.daily(title: String, vararg items: String): String {
        val first = a.create(draft(title, items = items).copy(repeat = RepeatSchedule(RepeatRule.DAILY)))
        converge()
        return checkNotNull(a.task(first).occurrence).seriesId.value
    }

    private suspend fun LiveDevice.occurrences(series: String): Map<String, String> =
        database.rawRows("SELECT occurrence_date, id FROM tasks WHERE series_id = '$series'").also { rows ->
            assertEquals(rows.size, rows.map { it[0] }.toSet().size, "$name has one occurrence a day")
        }.associate { it[0]!! to it[1]!! }

    @Test
    fun bothDevicesGenerateTheSameDays() = live("user3") {
        val series = daily("Stretch", "Neck", "Back")
        a.tasks.prepareOccurrences(a.today, through)
        b.tasks.prepareOccurrences(b.today, through)
        assertEquals(14, b.occurrences(series).size)
        // One of B's own was used before it was sent.
        val used = TaskId(b.occurrences(series).getValue("2027-01-13"))
        b.edit(used) { copy(title = "Stretch longer") }

        converge()

        assertEquals(14, a.occurrences(series).size)
        assertEquals(a.occurrences(series), b.occurrences(series))
        a.occurrences(series).values.forEach { assertEquals(listOf("Neck", "Back"), a.titles(TaskId(it))) }
        assertEquals(listOf("Stretch longer", "Stretch longer"), listOf(a, b).map { it.task(used).title })
        assertNoEntries()
    }

    /** The same day, [on], on both devices, first sent by A. B, or [other], used it before it knew that. */
    private suspend fun LiveScene.sharedDay(
        other: LiveDevice = b, on: LocalDate = LocalDate(2027, 1, 13), use: suspend (TaskId) -> Unit,
    ): TaskId {
        val series = daily("Stretch", "Neck", "Back")
        if (other !== b) other.sync()
        a.tasks.prepareOccurrences(a.today, through)
        other.tasks.prepareOccurrences(other.today, through)
        val day = TaskId(other.occurrences(series).getValue("$on"))
        a.sync()
        use(day)
        return day
    }

    private suspend fun LiveDevice.check(day: TaskId, title: String, checked: Boolean = true) {
        tick()
        assertIs<ChecklistItemUpdated>(tasks.setChecklistItemChecked(item(day, title).id, checked))
    }

    /** Adds "Legs", ticks "Neck" and renames "Back". */
    private suspend fun LiveDevice.useSubtasks(day: TaskId) {
        edit(day) { copy(checklist = checklist.map { if (it.title == "Back") it.copy(title = "Lower back") else it } + subtask("Legs")) }
        check(day, "Neck")
    }

    private suspend fun LiveScene.assertUsed(day: TaskId) = listOf(a, b).forEach { device ->
        assertEquals(listOf("Neck" to true, "Lower back" to false, "Legs" to false), device.items(day).map { it.title to it.isChecked }, device.name)
    }

    /** The server answers every subtask of a day that it already has without looking at it. */
    @Test
    fun subtasksUsedBeforeTheFirstPushReachTheOtherDevice() = live("user3") {
        val day = sharedDay { b.useSubtasks(it) }
        converge(b, a)
        assertUsed(day)
        assertNoEntries()
    }

    @Test
    fun subtasksUsedBeforeTheFirstPushSurviveALostAnswerAndAReset() = live("user3") {
        val day = sharedDay { b.useSubtasks(it) }
        backend.post("/sync/drop-response", "email" to persona.email, "installationId" to b.installationId)
        assertEquals(RunOutcome.OFFLINE, b.run())
        backend.post("/generation/raise", "email" to persona.email)
        b.clock.advanceBy(1.minutes)
        converge(b, a)
        assertUsed(day)
        assertNoEntries()
    }

    /**
     * Sends what [device] made of a shared day. The server has the day, so it skips the create of the changed subtask [title]
     * unseen, and that create goes again. A last group of the batch, of [kind], that the server [takes] is done: the create
     * follows alone and must not undo it. One that it refuses goes again whole, because nothing of it was written.
     */
    private suspend fun LiveScene.assertItsCreateGoesAgain(device: LiveDevice, day: TaskId, title: String, kind: String, takes: Boolean = true) {
        val item = device.item(day, title).id.value
        val shown = device.task(day).let { it.title to it.completedAt } to device.items(day).map { it.title to it.isChecked }
        device.network.requests.clear()
        device.sync()
        val (first, second) = device.network.pushes
        assertEquals(2, device.network.pushes.size)
        fun JsonObject.members() = getValue("changes").jsonArray.map { it.jsonObject.string("id") }.toSet()
        val (group, status) = first.groups.last()
        assertEquals(kind to if (takes) "applied" else "rejected", group.getValue("intent").jsonObject.string("kind") to status)
        val again = second.groups.map { (group, status) -> Triple(group.getValue("intent").jsonObject.string("kind"), group.members(), status) }
        assertEquals(if (takes) emptyList() else listOf(Triple(kind, group.members(), "applied")), again)
        assertTrue(item in group.members() && day.value in group.members(), "one batch had all of it")
        assertEquals(listOf(item), second.operations.filter { it.string("kind") == "create" }.map { it.string("id") })
        assertEquals(1 + again.sumOf { it.second.size }, second.operations.size)

        converge(device, a)
        listOf(device, a).forEach {
            assertEquals(shown, it.task(day).let { task -> task.title to task.completedAt } to it.items(day).map { item -> item.title to item.isChecked }, it.name)
        }
        assertNoEntries(device, a)
    }

    /** With a subtask that both devices have, and with one that the server never saw, so it cannot untick it. */
    @Test
    fun aTickTakenBackWithTheCompletionStaysTakenBack() = live("user3") {
        for (title in listOf("Neck", "Legs")) {
            val day = sharedDay { day ->
                if (title == "Legs") b.edit(day) { copy(checklist = checklist + subtask(title)) }
                b.check(day, title)
                b.tick()
                assertIs<TaskUpdated>(b.tasks.completeTask(day, OpenSubtaskChoice.COMPLETE_ALL))
                b.check(day, title, checked = false)
            }
            assertFalse(b.task(day).isCompleted)
            assertFalse(b.item(day, title).isChecked)
            assertEquals(setOf("complete", "reopen"), b.waitingGroups("completion"))
            assertItsCreateGoesAgain(b, day, title, "completion", takes = title == "Neck")
        }
    }

    /** The limit is below what the second save changes, and no lower than a generated day. */
    @Test
    fun aTitleSetBackWithAnEditGroupStaysSetBack() = live("user3") {
        val small = join(device("C", transactionLimit = 4))
        val day = sharedDay(small) { day ->
            small.edit(day) { copy(checklist = checklist.map { if (it.title == "Neck") it.copy(title = "Shoulders") else it }) }
            small.edit(day) {
                val renamed = checklist.map { if (it.title == "Shoulders") it.copy(title = "Neck") else it.copy(title = "Lower back") }
                copy(title = "Stretch longer", checklist = renamed + subtask("Legs") + subtask("Arms"))
            }
            // Not part of the group, so sending the task's part of it again would undo this.
            small.edit(day) { copy(title = "Stretch longest") }
        }
        assertEquals(setOf("task_save"), small.waitingGroups("edit"))
        assertItsCreateGoesAgain(small, day, "Neck", "edit")
        assertEquals("Stretch longest", a.task(day).title)
        assertEquals(listOf("Neck", "Lower back", "Legs", "Arms"), a.titles(day))
    }

    /** The other device's title is in the account, and this one never learned that before the Undo. */
    @Test
    fun aCopyRemovedAndRestoredStaysOne() = live("user3") {
        for (isChanged in listOf(true, false)) {
            val day = sharedDay { day ->
                if (isChanged) {
                    a.edit(day) { copy(checklist = checklist.map { if (it.title == "Neck") it.copy(title = "Shoulders") else it }) }
                    a.sync()
                }
                b.tick()
                val deleted = assertIs<ChecklistItemDeleted>(b.tasks.deleteChecklistItem(b.item(day, "Neck").id)).deleted
                b.tick()
                assertIs<ChecklistItemUpdated>(b.tasks.restoreChecklistItem(deleted))
            }
            converge(b, a)
            listOf(a, b).forEach { assertEquals(listOf(if (isChanged) "Shoulders" else "Neck", "Back"), it.titles(day), it.name) }
            assertNoEntries()
        }
    }

    /** Takes what the account has. The connection was gone again before anything was sent. */
    private suspend fun LiveScene.pullOnly(device: LiveDevice) {
        val parts = syncParts(device.database, DataEpochCounter(), device.clock, device.api)
        val session = device.session()
        assertIs<StageOutcome.Complete>(parts.stager.stage(SyncSession(session.token, session.accountId, device.installationId)))
        parts.applier.apply()
    }

    /**
     * The last day that is planned, so the change removes no other day and is in the batch of the subtask's create. The series
     * came first, because the server refuses a change of one that moved since ([aSeriesThatMovedMeanwhileIsAsked]).
     */
    @Test
    fun aTitleSetBackWithASeriesGroupStaysSetBack() = live("user3") {
        val day = sharedDay(on = through) { day ->
            b.edit(day) { copy(checklist = checklist.map { if (it.title == "Neck") it.copy(title = "Shoulders") else it }) }
            pullOnly(b)
            b.changeFollowing(day)
        }
        assertEquals(1, b.waitingGroups("series").size)
        assertItsCreateGoesAgain(b, day, "Neck", "series")
        assertEquals(listOf("Neck", "Back"), a.titles(day))
    }

    private suspend fun LiveDevice.changeFollowing(day: TaskId) = edit(day, ChangeScope.THIS_AND_FOLLOWING) {
        copy(title = "Stretch longer", checklist = checklist.map { if (it.title == "Shoulders") it.copy(title = "Neck") else it })
    }

    /** M13: the server refuses the group. The user is asked, with all that the group had, and can save it again. */
    @Test
    fun aSeriesThatMovedMeanwhileIsAsked() = live("user3") {
        val day = sharedDay(on = through) { day ->
            b.edit(day) { copy(checklist = checklist.map { if (it.title == "Neck") it.copy(title = "Shoulders") else it }) }
            b.changeFollowing(day)
        }
        converge(b, a)
        listOf(a, b).forEach { assertEquals("Stretch" to listOf("Shoulders", "Back"), it.task(day).title to it.titles(day), it.name) }
        val entry = b.conflicts().single()
        assertEquals(ConflictKind.SERIES, entry.kind)
        assertTrue(ConflictAction.APPLY_AGAIN in entry.actions)
        val kept = b.entries().single().also { assertEquals("chain_changed", it.code) }.intent.toString()
        assertTrue("Stretch longer" in kept && "Neck" in kept, "the entry has the change")

        b.changeFollowing(day)
        converge(b, a)
        listOf(a, b).forEach { assertEquals("Stretch longer" to listOf("Neck", "Back"), it.task(day).title to it.titles(day), it.name) }
        assertNoEntries(a)
    }

    /** The app has no such group with a subtask that stays, so it is written here: a page of notes that becomes a checklist. */
    @Test
    fun aTitleSetBackWithAContentGroupStaysSetBack() = live("user3") {
        val page = a.create(draft("Notes").copy(notes = "Later"))
        val day = sharedDay { day ->
            b.edit(day) { copy(checklist = checklist.map { if (it.title == "Neck") it.copy(title = "Shoulders") else it }) }
            val items = b.database.taskChecklistDao()
            val item = items.findItems(day.value).single { it.title == "Shoulders" }
            b.tick()
            val now = b.clock.now().toEpochMilliseconds()
            b.write(WriteIntent(GroupKind.CONTENT, "content_switch") { put("taskId", page.value) }) {
                items.updateStructure(item.id, "Neck", searchKey("Neck"), item.sortKey, now)
                b.rewrite(day, now, title = "Stretch longer")
                b.rewrite(page, now, mode = "checklist")
            }
        }
        assertItsCreateGoesAgain(b, day, "Neck", "content")
        assertEquals("Stretch longer", a.task(day).title)
    }

    private suspend fun LiveDevice.rewrite(id: TaskId, now: Long, title: String? = null, mode: String? = null) {
        val row = checkNotNull(database.taskDao().findById(id.value))
        val name = title ?: row.title
        val notes = row.notes.takeIf { mode == null }
        database.taskDao().updateDetails(
            row.id, name, searchKey(name), row.categoryId, notes, notes?.let(::searchKey), row.weekStart, row.dueDate, row.reminderAt,
            mode ?: row.contentMode, row.priority, row.plannedTime, now,
        )
    }

    @Test
    fun aCopiedSubtaskDeletedThereAndTickedHereIsAsked() = live("user3") {
        val day = sharedDay { day ->
            a.tick()
            assertIs<ChecklistItemDeleted>(a.tasks.deleteChecklistItem(a.item(day, "Neck").id))
            a.sync()
            b.check(day, "Neck")
        }
        b.sync()
        assertEquals(ConflictKind.DELETED, b.conflicts().single().kind)
        assertEquals(listOf("Back"), b.titles(day))
        b.choose(ConflictAction.RESTORE)
        converge(b, a)
        listOf(a, b).forEach { assertEquals(setOf("Neck" to true, "Back" to false), it.items(day).map { item -> item.title to item.isChecked }.toSet()) }
        assertNoEntries()
    }

    /** M25: the days were generated offline here, and one of them was deleted there before they were sent. */
    @Test
    fun aDayGeneratedHereAndDeletedThereGoes() = live("user3") {
        val series = daily("Stretch", "Neck", "Back")
        listOf(a, b).forEach { it.tasks.prepareOccurrences(it.today, through) }
        val (day, changed) = listOf("2027-01-12", "2027-01-13").map { TaskId(a.occurrences(series).getValue(it)) }
        for (gone in listOf(day, changed)) {
            a.tick()
            assertIs<TaskDeleted>(a.tasks.deleteTask(gone))
        }
        a.sync()
        b.edit(changed) { copy(title = "Stretch longer") }
        b.network.requests.clear()
        converge(b, a)
        listOf(a, b).forEach { assertEquals(12, it.occurrences(series).size, it.name) }
        // Only the one that the user had changed is asked about.
        assertEquals(ConflictKind.DELETED to changed.value, b.entries().single().let { it.kind to it.key.id })
        b.choose(ConflictAction.DISCARD)
        converge(b, a)
        assertNoEntries()
    }

    /** M28: a day from before the shared IDs, under an ID of its own. */
    @Test
    fun aDayUnderTwoIdsBecomesOneDayAndOneTask() = live("user3") {
        val series = daily("Stretch")
        a.tasks.prepareOccurrences(a.today, through)
        a.sync()
        val theirs = a.occurrences(series).getValue("2027-01-13")
        val own = TaskId(Uuid.random().toString())
        b.write {
            val like = checkNotNull(b.database.taskDao().findById(b.occurrences(series).getValue("2027-01-04")))
            b.database.taskDao().insert(
                like.copy(
                    id = own.value, occurrenceDate = "2027-01-13", dueDate = "2027-01-13", weekStart = "2027-01-11",
                    title = "Mine", titleKey = searchKey("Mine"),
                ),
            )
        }
        converge(b, a)
        listOf(a, b).forEach { device ->
            assertEquals(theirs, device.occurrences(series).getValue("2027-01-13"), device.name)
            assertEquals("Mine" to null, device.task(own).let { it.title to it.occurrence })
        }
        assertEquals(ConflictKind.COPY to own.value, b.entries().single().let { it.kind to it.key.id })
        b.choose(ConflictAction.DELETE_COPY)
        converge(b, a)
        assertNull(a.tasks.getTask(own))
        assertNoEntries()
    }

    /** Open point of the plan: the server takes an `edit` group with a generated occurrence. */
    @Test
    fun anOccurrenceTooLargeForATransactionIsAGroup() = live("user3") {
        val series = daily("Clean", "Sink", "Floor", "Windows", "Oven")
        val small = join(device("C", transactionLimit = 3))
        small.tasks.prepareOccurrences(small.today, through)
        assertEquals(setOf("occurrence_generate"), small.waitingGroups("edit"))
        // The other device has generated the same days, and its answer to them comes first or last.
        a.tasks.prepareOccurrences(a.today, through)
        b.tasks.prepareOccurrences(b.today, MONDAY.plus(9, DateTimeUnit.DAY))

        b.sync()
        converge(small, a)
        b.sync()
        assertConverged(a, b, small)

        assertEquals(14, small.occurrences(series).size)
        small.occurrences(series).values.forEach { assertEquals(4, small.titles(TaskId(it)).size) }
        assertTrue(small.network.pushes.isNotEmpty())
        assertNoEntries(a, b, small)
    }
}
