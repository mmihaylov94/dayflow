package app.dayflow.data

import app.dayflow.goals.GoalDraft
import app.dayflow.goals.GoalId
import app.dayflow.goals.GoalKind
import app.dayflow.task.CategoryId
import app.dayflow.task.ChangeScope
import app.dayflow.task.ChecklistDraftItem
import app.dayflow.task.ChecklistItem
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.ChecklistItemUpdated
import app.dayflow.task.ConversionSource
import app.dayflow.task.DeadlineConflicts
import app.dayflow.task.DeletedSubtask
import app.dayflow.task.SortKeys
import app.dayflow.task.SubtaskConverted
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.TaskUnchanged
import app.dayflow.task.TaskUpdated
import app.dayflow.task.TasksMoved
import app.dayflow.testing.TestClock
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The 400-change limit of a transaction outside a group (docs/SYNC_PROTOCOL.md, "Transaction size") for the task writes:
 * generation and large moves run in several transactions, each complete on its own, and any other write over the limit is
 * one `edit` group. At the limit nothing differs from an ordinary write.
 */
@RunWith(RobolectricTestRunner::class)
class TaskTransactionBudgetTest {
    private val databases = TestDatabases()
    private val clock = TestClock(Instant.parse("2026-12-07T09:00:00Z"))
    private val today = date("2026-12-07")
    private val week = weekOf("2026-12-07")

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private suspend fun database(capture: Boolean = true): DayflowDatabase =
        databases.open(databases.newName()).also { if (capture) it.enableCapture() }

    private fun repository(database: DayflowDatabase, limit: Int = MAX_TRANSACTION_CHANGES, clock: Clock = this.clock) =
        TaskRepository(database, clock, OccurrenceIds(AndroidSha1Digest), budget = TransactionBudget(limit))

    /** Fails instead of giving the time once [calls] times were read. Each step and each move reads it once. */
    private inner class StoppingClock(private var calls: Int) : Clock {
        override fun now(): Instant = if (calls-- > 0) clock.now else error("stopped")
    }

    private fun number(n: Int) = n.toString().padStart(4, '0')

    private fun days(count: Int): LocalDate = today.plus(count, DateTimeUnit.DAY)

    /** What one local transaction sends. */
    private class Sent(val entries: List<Entry>) {
        val changes = entries.map { it.entity to it.id }.distinct().size
        val group = entries.map { it.group }.distinct().single()
        val intent: JsonObject? = entries.map { it.intent }.distinct().single()?.let { Json.parseToJsonElement(it).jsonObject }

        fun text(key: String): String = assertNotNull(intent).getValue(key).jsonPrimitive.content
    }

    private suspend fun DayflowDatabase.sent(): List<Sent> {
        assertCaptureConsistent()
        return outbox().groupBy { it.tx }.toSortedMap().values.map(::Sent)
    }

    /** The only transaction, with [changes] changed rows: ordinary within the limit, else an `edit` group of [type], which is returned. */
    private suspend fun DayflowDatabase.assertOneTransaction(changes: Int, type: String, limit: Int = MAX_TRANSACTION_CHANGES): Sent? {
        val sent = sent().single()
        assertEquals(changes, sent.changes)
        if (changes <= limit) {
            assertNull(sent.group)
            assertNull(sent.intent)
            return null
        }
        assertNotNull(sent.group)
        assertEquals("edit" to type, sent.text("kind") to sent.text("type"))
        return sent
    }

    private suspend fun DayflowDatabase.lastTxSeq() = rawRows("SELECT last_tx_seq FROM sync_state").single().single()!!.toLong()

    // Fixtures

    /** A daily series "[id]" from today on, today's occurrence already generated, with [items] subtasks. */
    private suspend fun DayflowDatabase.insertDaily(id: String, items: Int = 0, reminder: Boolean = false, until: String? = null) = writeFixture {
        backupDao().insertSeries(
            listOf(
                TaskSeriesEntity(
                    id = id, chainId = id, title = "Daily $id", categoryId = "random", notes = null, repeatRule = "daily",
                    anchorDate = "$today", startDate = "$today", untilDate = until, generatedThrough = "$today", createdAt = 1, updatedAt = 1,
                    reminderOffsetDays = if (reminder) 0 else null, reminderTime = if (reminder) "08:00" else null,
                    contentMode = if (items > 0) "checklist" else "notes",
                ),
            ),
        )
        backupDao().insertSeriesChecklistItems(
            SortKeys.initial(items).mapIndexed { i, key -> SeriesChecklistItemEntity("$id-${number(i)}", id, "Item $i", key, null, null, 1, 1) },
        )
    }

    private suspend fun DayflowDatabase.mark(series: String): LocalDate =
        date(rawRows("SELECT generated_through FROM task_series WHERE id = '$series'").single().single()!!)

    /** Every date of [series] up to its high-water mark is stored with all [items] subtasks, and none after it. */
    private suspend fun DayflowDatabase.assertWholeUpToTheMark(series: String, items: Int) {
        val mark = mark(series)
        val expected = generateSequence(1) { it + 1 }.map(::days).takeWhile { it <= mark }.map { listOf("$it", "$items") }.toList()
        assertEquals<List<List<String?>>>(
            expected,
            rawRows(
                "SELECT occurrence_date, (SELECT COUNT(*) FROM task_checklist_items WHERE task_id = tasks.id) FROM tasks " +
                    "WHERE series_id = '$series' ORDER BY occurrence_date",
            ),
        )
    }

    /** The rows of the tables generation writes. The seeded categories hold the real time they were created at. */
    private suspend fun DayflowDatabase.taskRows() = liveRows().filterKeys { it in setOf("task", "task_series", "task_checklist_item") }

    private fun item(id: String, key: String, checked: Boolean = false) =
        TaskChecklistItemEntity(id, "t", "Item $id", "item $id", key, if (checked) 1 else null, checked, null, null, 1, 1)

    /** The unfinished checklist task "t" with [items]. */
    private suspend fun DayflowDatabase.insertChecklistTask(items: List<TaskChecklistItemEntity>) = writeFixture {
        backupDao().insertTasks(listOf(TaskEntity("t", "Pack", "pack", "random", null, null, "$week", 1, 1, null, contentMode = "checklist")))
        backupDao().insertTaskChecklistItems(items)
    }

    /** [count] tasks in the week before, t0000 first. */
    private suspend fun DayflowDatabase.insertTasks(count: Int): Set<TaskId> {
        val ids = List(count) { "t${number(it)}" }
        writeFixture {
            backupDao().insertTasks(ids.map { TaskEntity(it, "Task", "task", "random", null, null, "2026-11-30", 1, 1, null) })
        }
        return ids.mapTo(mutableSetOf(), ::TaskId)
    }

    private fun draft(items: List<ChecklistDraftItem>, title: String = "Pack") = TaskDraft(
        title = title,
        categoryId = CategoryId("random"),
        notes = null,
        weekStart = week,
        dueDate = null,
        contentMode = TaskContentMode.CHECKLIST,
        checklist = items,
    )

    private fun newItems(count: Int) = List(count) { ChecklistDraftItem(ChecklistItemId("n${number(it)}"), "New $it") }

    // Statements

    /** A statement takes 999 parameters on the oldest Android and 32766 on a new one. */
    @Test
    fun aChecklistOfAnySizeIsRemovedInOneSave() = runTest {
        val database = database(capture = false)
        val keys = SortKeys.initial(33_000)
        database.insertChecklistTask(keys.mapIndexed { i, key -> item("i$i", key) })
        assertIs<TaskUpdated>(repository(database).editTask(TaskId("t"), draft(emptyList()).copy(contentMode = TaskContentMode.NOTES), ChangeScope.THIS_OCCURRENCE, today))
        assertEquals("0", database.rawRows("SELECT COUNT(*) FROM task_checklist_items").single().single())
    }

    // Generation

    @Test
    fun generationRunsInTransactionsOfAtMostTheLimit() = runTest {
        // The advance of the series is a change too.
        for ((occurrences, expected) in listOf(399 to listOf(400), 400 to listOf(400, 2), 798 to listOf(400, 400))) {
            val database = database()
            database.insertDaily("s")

            repository(database).prepareOccurrences(today, days(occurrences))

            val sent = database.sent()
            assertEquals(expected, sent.map { it.changes })
            assertTrue(sent.all { it.group == null && it.entries.all { entry -> entry.origin == "generated" } })
            assertEquals(days(occurrences), database.mark("s"))
            database.assertWholeUpToTheMark("s", items = 0)
        }
    }

    /** Whatever the limit, the same rows are stored; a transaction is within it or is one occurrence as a group. */
    @Test
    fun everyLimitGeneratesTheSameRows() = runTest {
        suspend fun generated(limit: Int): DayflowDatabase {
            val database = database()
            database.insertDaily("a", items = 2)
            database.insertDaily("b")
            database.insertDaily("c", items = 1, until = "${days(3)}")
            val before = database.liveRows()
            repository(database, limit).prepareOccurrences(today, days(5))
            assertEquals(database.liveRows(), database.replayOutbox(before))
            return database
        }
        val whole = generated(MAX_TRANSACTION_CHANGES)
        assertEquals(1, whole.sent().size)
        for (limit in 1..9) {
            val database = generated(limit)
            assertEquals(whole.taskRows(), database.taskRows(), "limit $limit")
            database.sent().forEach { sent ->
                if (sent.group == null) {
                    assertTrue(sent.changes <= limit, "limit $limit: ${sent.changes}")
                } else {
                    assertTrue(sent.changes > limit, "limit $limit: a group of ${sent.changes}")
                    assertEquals(listOf(sent.text("taskId")), sent.entries.filter { it.entity == "task" }.map { it.id })
                }
            }
        }
    }

    @Test
    fun generationStoppedAfterAnyStepContinuesWhereItStopped() = runTest {
        suspend fun fixture() = database().also { it.insertDaily("a", items = 1); it.insertDaily("b", items = 1) }
        val whole = fixture()
        repository(whole).prepareOccurrences(today, days(6))

        val limit = 5
        val steps = fixture().also { repository(it, limit).prepareOccurrences(today, days(6)) }.sent().size
        assertTrue(steps > 3)
        for (done in 0 until steps) {
            val database = fixture()
            assertFailsWith<IllegalStateException> { repository(database, limit, StoppingClock(done)).prepareOccurrences(today, days(6)) }

            assertEquals(done, database.sent().size)
            database.assertWholeUpToTheMark("a", items = 1)
            database.assertWholeUpToTheMark("b", items = 1)

            repository(database, limit).prepareOccurrences(today, days(6))
            assertEquals(steps, database.sent().size, "stopped after $done: nothing is generated twice")
            assertEquals(whole.taskRows(), database.taskRows(), "stopped after $done")
        }
    }

    @Test
    fun anOccurrenceOverTheLimitIsOneGroupWithItsAdvance() = runTest {
        for (items in listOf(398, 399)) {
            val database = database()
            database.insertDaily("s", items)

            repository(database).prepareOccurrences(today, days(1))

            assertEquals(days(1), database.mark("s"))
            database.assertWholeUpToTheMark("s", items)
            // The occurrence, its subtasks and the advance.
            val sent = database.assertOneTransaction(items + 2, "occurrence_generate") ?: continue
            assertTrue(sent.entries.all { it.origin == "generated" })
            assertEquals(listOf("s", "${days(1)}"), listOf(sent.text("seriesId"), sent.text("occurrenceDate")))
            assertEquals(sent.entries.single { it.entity == "task" }.id, sent.text("taskId"))
            assertEquals("${days(1)}", sent.entries.single { it.entity == "task_series" }.to)
            assertEquals(true, database.untouched(sent.text("taskId")))
        }
    }

    /** An occurrence that only does not fit beside others waits for the next transaction, as an ordinary change. */
    @Test
    fun anOccurrenceThatFitsAloneNeedsNoGroup() = runTest {
        val database = database()
        database.insertDaily("s", items = 2)
        repository(database, limit = 4).prepareOccurrences(today, days(3))
        assertEquals(listOf(4, 4, 4), database.sent().map { it.changes })
        assertTrue(database.sent().all { it.group == null })
    }

    @Test
    fun reminderGenerationStepsToo() = runTest {
        val database = database()
        database.insertDaily("plain")
        database.insertDaily("reminding", reminder = true)
        repository(database, limit = 3).prepareReminderOccurrences(today, days(5))
        assertEquals(listOf(3, 3, 2), database.sent().map { it.changes })
        assertEquals(today to days(5), database.mark("plain") to database.mark("reminding"))
        database.assertWholeUpToTheMark("reminding", items = 0)
    }

    @Test
    fun withNothingToGenerateNoTransactionIsOpened() = runTest {
        val database = database()
        database.insertDaily("s", reminder = true)
        val repository = repository(database)
        repository.prepareOccurrences(today, days(3))
        val before = database.lastTxSeq()

        repository.prepareOccurrences(today, days(3))
        repository.prepareOccurrences(today, days(1))
        repository.prepareReminderOccurrences(today, days(3))

        assertEquals(before, database.lastTxSeq())
        repository.prepareOccurrences(today, days(4))
        assertEquals(before + 1, database.lastTxSeq(), "one transaction when there is something to generate")
    }

    // Tasks with many subtasks

    @Test
    fun creatingATaskWithManySubtasksIsOneGroupOverTheLimit() = runTest {
        for (items in listOf(399, 400)) {
            val database = database()
            assertIs<TaskCreated>(repository(database).createTask(draft(newItems(items)), today, TaskId("new")))
            assertEquals(items, database.count("task_checklist_items"))
            val sent = database.assertOneTransaction(items + 1, "task_create") ?: continue
            assertEquals("new", sent.text("taskId"))
            assertEquals("Pack", sent.intent!!.getValue("draft").jsonObject.getValue("title").jsonPrimitive.content)
        }
    }

    /** The source is already gone, so this is a create; with the source it is a `convert` group whatever its size. */
    @Test
    fun convertingASubtaskThatIsGoneIsOneGroupOverTheLimit() = runTest {
        for (items in listOf(399, 400)) {
            val database = database()
            val source = ConversionSource(ChecklistItemId("gone"), TaskId("t"))
            val converted = repository(database).convertSubtaskToTask(source, draft(newItems(items)), today, TaskId("new"))
            assertEquals(false, assertIs<SubtaskConverted>(converted).sourceRemoved)
            val sent = database.assertOneTransaction(items + 1, "subtask_convert") ?: continue
            assertEquals(listOf("t", "gone", "new"), listOf("parentTaskId", "itemId", "taskId").map(sent::text))
        }
    }

    @Test
    fun convertingAStoredSubtaskStaysAConvertGroup() = runTest {
        val database = database()
        database.insertChecklistTask(listOf(item("i", "V")))
        val source = ConversionSource(ChecklistItemId("i"), TaskId("t"))
        repository(database, limit = 1).convertSubtaskToTask(source, draft(newItems(3)), today, TaskId("new"))
        assertEquals("convert", database.sent().single().text("kind"))
    }

    @Test
    fun savingManySubtasksIsOneGroupOverTheLimit() = runTest {
        for (items in listOf(400, 401)) {
            val database = database()
            database.insertChecklistTask(emptyList())
            assertIs<TaskUpdated>(repository(database).editTask(TaskId("t"), draft(newItems(items)), ChangeScope.THIS_OCCURRENCE, today))
            assertEquals(items, database.count("task_checklist_items"))
            assertEquals("t", (database.assertOneTransaction(items, "task_save") ?: continue).text("taskId"))
        }
    }

    /** Deleted, renamed, moved and added subtasks and the task row each count once, the unchanged ones not at all. */
    @Test
    fun aSaveCountsExactlyWhatItChanges() = runTest {
        val keys = SortKeys.initial(5)
        fun kept(id: String, title: String = "Item $id") = ChecklistDraftItem(ChecklistItemId(id), title)
        // "a" is deleted, "b" renamed, "e" moved to the front, "c" and "d" stay, one is added.
        val order = listOf(kept("e"), kept("b", "Renamed"), kept("c"), kept("d")) + newItems(1)
        val goal = GoalDraft("Read", GoalKind.LINKED_TASKS, "3")
        val cases = listOf(
            draft(order) to 4,
            draft(order, title = "Pack bags") to 5,
            draft(order).copy(goalId = GoalId("g")) to 5,
            draft(order, title = "Pack bags").copy(goalId = GoalId("g")) to 5,
            draft(order).copy(goalId = GoalId("deleted")) to 4,
        )
        for ((draft, changes) in cases) {
            for (limit in listOf(changes, changes - 1)) {
                val database = databases.open(databases.newName())
                GoalRepository(database, clock).createGoal(goal, GoalId("g"))
                database.insertChecklistTask("abcde".mapIndexed { i, id -> item("$id", keys[i]) })
                database.enableCapture()
                val moved = draft.copy(movedItems = listOf(ChecklistItemId("e")))
                assertIs<TaskUpdated>(repository(database, limit).editTask(TaskId("t"), moved, ChangeScope.THIS_OCCURRENCE, today))
                database.assertOneTransaction(changes, "task_save", limit)
                assertEquals(listOf("e", "b", "c", "d", "n0000"), database.rawRows("SELECT id FROM task_checklist_items ORDER BY sort_key, id").flatten())
            }
        }
    }

    @Test
    fun savingWhatIsStoredWritesNothing() = runTest {
        val database = database()
        val keys = SortKeys.initial(3)
        database.insertChecklistTask(List(3) { item("i$it", keys[it]) })
        val same = draft(List(3) { ChecklistDraftItem(ChecklistItemId("i$it"), "Item i$it") })
        // An item moved away and back is where it was.
        val movedBack = same.copy(movedItems = listOf(ChecklistItemId("i1")))
        for (draft in listOf(same, movedBack)) {
            assertIs<TaskUnchanged>(repository(database, limit = 1).editTask(TaskId("t"), draft, ChangeScope.THIS_OCCURRENCE, today))
        }
        assertEquals(emptyList(), database.outbox())
    }

    /** Flags on an unfinished task: what a merge of two devices can leave. */
    @Test
    fun untickingManyFlagsIsOneGroupOverTheLimit() = runTest {
        for (flagged in listOf(400, 401)) {
            val database = database()
            database.insertChecklistTask(SortKeys.initial(flagged).mapIndexed { i, key -> item("i${number(i)}", key, checked = true) })
            assertIs<ChecklistItemUpdated>(repository(database).setChecklistItemChecked(ChecklistItemId("i0007"), false))
            assertEquals(0, database.rawRows("SELECT id FROM task_checklist_items WHERE checked_by_completion = 1").size)
            val sent = database.assertOneTransaction(flagged, "items_untick") ?: continue
            assertEquals("t" to "i0007", sent.text("taskId") to sent.text("itemId"))
        }
    }

    /** A subtask placed between equal keys also moves the tied ones on the smaller side. */
    @Test
    fun placingASubtaskBetweenEqualKeysIsOneGroupOverTheLimit() = runTest {
        for (changes in listOf(400, 401)) {
            val tied = List(2 * changes - 1) { "i${number(it)}" }
            val at = changes - 1
            val returned = ChecklistItem(ChecklistItemId("new"), "Back", at, null, false, null, null)
            val writes: List<suspend (TaskRepository) -> Any> = listOf(
                { it.cloneChecklistItem(ChecklistItemId(tied[at - 1]), ChecklistItemId("new")) },
                { it.restoreChecklistItem(DeletedSubtask(TaskId("t"), returned, parentCompletedAt = null)) },
            )
            for (write in writes) {
                val database = database()
                database.insertChecklistTask(tied.map { item(it, "V") })

                assertEquals(at, assertIs<ChecklistItemUpdated>(write(repository(database))).item.position)

                assertEquals<List<String?>>(
                    tied.take(at) + "new" + tied.drop(at),
                    database.rawRows("SELECT id FROM task_checklist_items ORDER BY sort_key, id").flatten(),
                )
                val sent = database.assertOneTransaction(changes, "reorder") ?: continue
                assertEquals(listOf("t", "new", "$at"), listOf("taskId", "itemId", "toIndex").map(sent::text))
            }
        }
    }

    // Moves

    private suspend fun DayflowDatabase.weeks(): Map<String?, Int> =
        rawRows("SELECT week_start, COUNT(*) FROM tasks GROUP BY week_start").associate { it[0] to it[1]!!.toInt() }

    @Test
    fun aMoveRunsInTransactionsOfAtMostTheLimit() = runTest {
        for ((count, expected) in listOf(400 to listOf(400), 401 to listOf(400, 1), 801 to listOf(400, 400, 1))) {
            val database = database()
            val ids = database.insertTasks(count)

            val result = assertIs<TasksMoved>(repository(database).moveTasks(ids + TaskId("missing"), week))

            assertEquals(ids.toList(), result.moved.map { it.id })
            assertTrue(result.moved.all { it.weekStart == week })
            assertEquals(setOf(TaskId("missing")), result.missing)
            assertEquals(expected, database.sent().map { it.changes })
            assertTrue(database.sent().all { it.group == null })
            assertEquals(mapOf<String?, Int>("$week" to count), database.weeks())
        }
    }

    /** Only tasks that move count: 400 of them stay one transaction beside others that are already there. */
    @Test
    fun tasksAlreadyThereDoNotCount() = runTest {
        val database = database()
        val ids = database.insertTasks(5)
        val repository = repository(database, limit = 3)
        repository.moveTasks(setOf(TaskId("t0001"), TaskId("t0003")), week)
        val before = database.outbox().last().seq

        assertEquals(ids.toList(), assertIs<TasksMoved>(repository.moveTasks(ids, week)).moved.map { it.id })
        assertEquals(1, database.outbox(before).map { it.tx }.distinct().size)

        val after = database.outbox().last().seq
        assertEquals(5, assertIs<TasksMoved>(repository.moveTasks(ids, week)).moved.size)
        assertEquals(emptyList(), database.outbox(after), "a move to the week the tasks have writes nothing")
    }

    @Test
    fun aConflictBeyondTheFirstTransactionStopsTheWholeMove() = runTest {
        val database = database()
        val ids = database.insertTasks(401)
        database.writeFixture { exec("UPDATE tasks SET due_date = '2026-12-02' WHERE id = 't0400'") }

        val conflicts = assertIs<DeadlineConflicts>(repository(database).moveTasks(ids, week)).conflicts

        assertEquals(listOf(TaskId("t0400")), conflicts.map { it.id })
        assertEquals(emptyList(), database.outbox())
    }

    /**
     * Runs [change] once t0000 has moved, so after the check of every row and before the second transaction reads its own.
     * A trigger does it, because nothing else can write at a known moment between the two; capture is off for it.
     */
    private suspend fun DayflowDatabase.changeAfterFirstMove(change: String) =
        exec("CREATE TRIGGER other_change AFTER UPDATE OF week_start ON tasks WHEN NEW.id = 't0000' BEGIN $change; END")

    @Test
    fun aTaskChangedBetweenTwoTransactionsStaysWhereItIs() = runTest {
        val database = database(capture = false)
        val ids = database.insertTasks(401)
        database.changeAfterFirstMove("UPDATE tasks SET due_date = '2026-12-02' WHERE id = 't0400'")

        val result = assertIs<TasksMoved>(repository(database).moveTasks(ids, week))

        assertEquals((ids - TaskId("t0400")).toList(), result.moved.map { it.id })
        assertEquals(emptySet(), result.missing)
        assertEquals(mapOf<String?, Int>("2026-11-30" to 1, "$week" to 400), database.weeks())
    }

    @Test
    fun laterTransactionsReadTheirTasksAgain() = runTest {
        val database = database(capture = false)
        val ids = database.insertTasks(6)
        // t0002 is deleted, t0003 already moved there, t0004 renamed; t0005 is untouched.
        database.changeAfterFirstMove(
            "DELETE FROM tasks WHERE id = 't0002'; UPDATE tasks SET week_start = '$week' WHERE id = 't0003'; " +
                "UPDATE tasks SET title = 'Renamed' WHERE id = 't0004'",
        )

        val result = assertIs<TasksMoved>(repository(database, limit = 2).moveTasks(ids, week))

        assertEquals(setOf(TaskId("t0002")), result.missing)
        assertEquals(listOf("t0000", "t0001", "t0003", "t0004", "t0005"), result.moved.map { it.id.value })
        assertEquals("Renamed", result.moved.single { it.id.value == "t0004" }.title)
        assertEquals(1, database.rawRows("SELECT updated_at FROM tasks WHERE id = 't0003'").single().single()!!.toInt(), "not written again")
        assertEquals(mapOf<String?, Int>("$week" to 5), database.weeks())
    }

    /** An occurrence never leaves its week for the Backlog; the ones checked before stay moved. */
    @Test
    fun aTaskThatGotASeriesMeanwhileStaysOutOfTheBacklog() = runTest {
        val database = database(capture = false)
        val ids = database.insertTasks(4)
        database.insertDaily("s")
        database.changeAfterFirstMove("UPDATE tasks SET series_id = 's', occurrence_date = '2026-12-01' WHERE id = 't0002'")

        val result = assertIs<TasksMoved>(repository(database, limit = 2).moveTasks(ids, null))

        assertEquals(listOf("t0000", "t0001", "t0003"), result.moved.map { it.id.value })
        assertEquals(mapOf("2026-11-30" to 1, null to 3), database.weeks())
    }

    @Test
    fun aMoveThatFailedBetweenTransactionsIsFinishedByTheSameCall() = runTest {
        val database = database()
        val ids = database.insertTasks(5)
        assertFailsWith<IllegalStateException> { repository(database, limit = 2, StoppingClock(1)).moveTasks(ids, week) }
        assertEquals(mapOf<String?, Int>("2026-11-30" to 3, "$week" to 2), database.weeks())

        assertEquals(ids.toList(), assertIs<TasksMoved>(repository(database, limit = 2).moveTasks(ids, week)).moved.map { it.id })
        assertEquals(listOf(2, 2, 1), database.sent().map { it.changes })
    }

    // Capture off, as in the everyday app

    @Test
    fun withoutCaptureLargeWritesLeaveNoTrace() = runTest {
        val database = database(capture = false)
        database.insertDaily("s", items = 2)
        val repository = repository(database, limit = 2)
        repository.prepareOccurrences(today, days(4))
        database.assertWholeUpToTheMark("s", items = 2)
        assertIs<TaskCreated>(repository.createTask(draft(newItems(5)), today, TaskId("new")))
        assertIs<TaskUpdated>(repository.editTask(TaskId("new"), draft(emptyList()), ChangeScope.THIS_OCCURRENCE, today))
        assertEquals(emptyList(), database.outbox())
        assertEquals(0, database.count("sync_tx_context"))
        assertEquals(0, database.lastTxSeq())
    }
}
