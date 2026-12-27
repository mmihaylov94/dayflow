package app.dayflow.data

import app.dayflow.lists.ItemAdded
import app.dayflow.lists.ListCreated
import app.dayflow.lists.ListId
import app.dayflow.lists.ListItem
import app.dayflow.lists.ListKind
import app.dayflow.task.ChangeScope
import app.dayflow.task.ChecklistDraftItem
import app.dayflow.task.ChecklistItem
import app.dayflow.task.ChecklistItemDeleted
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.ChecklistItemNotFound
import app.dayflow.task.ChecklistItemUnchanged
import app.dayflow.task.ChecklistItemUpdated
import app.dayflow.task.ChecklistProgress
import app.dayflow.task.ConversionAlreadySaved
import app.dayflow.task.ConversionSource
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.SubtaskConverted
import app.dayflow.task.RepeatRule
import app.dayflow.task.TASK_TITLE_MAX_CODE_POINTS
import app.dayflow.task.Task
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskDeleted
import app.dayflow.task.TaskId
import app.dayflow.task.TaskInputError
import app.dayflow.task.TaskInputRejected
import app.dayflow.task.TaskNeedsSubtaskChoice
import app.dayflow.task.TaskUnchanged
import app.dayflow.task.TaskUpdated
import app.dayflow.testing.today
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A task's own checklist on the real repository (plan 003 section 8): atomic create, ownership (AC-87, AC-88), the Save
 * diff that never writes a tick (AC-90), the automatic rules I1 to I5 (AC-91, AC-92), U-2 storage, the orphan sweep and
 * progress freshness. Recurrence of checklists is in [TaskChecklistRecurrenceTest]; reminders in
 * `ChecklistCompletionReminderTest`; linked List items in [ListLinkedTaskTest].
 *
 * The harness clock starts on Sat 5 Dec 2026; tasks sit in the week of Mon 7 Dec ([current]) unless noted.
 */
@RunWith(RobolectricTestRunner::class)
class TaskChecklistRepositoryTest {

    private val harness = RepositoryHarness()
    private val repository get() = harness.repository
    private val current = weekOf("2026-12-07")

    @AfterTest
    fun tearDown() {
        harness.close()
    }

    private suspend fun checklistTask(vararg titles: String, title: String = "Shopping"): Task =
        harness.create(harness.draft(title = title).withChecklist(*titles))

    private suspend fun Task.items(): List<ChecklistItem> = harness.checklist(id)

    private suspend fun Task.stored(): Task = checkNotNull(repository.getTask(id))

    private suspend fun Task.progress(): ChecklistProgress? =
        (harness.weekTasks(current) + harness.inbox()).single { it.id == id }.checklistProgress

    private suspend fun tick(item: ChecklistItem, checked: Boolean = true) = repository.setChecklistItemChecked(item.id, checked)

    private fun List<ChecklistItem>.view() = map { "${it.title}:${if (it.isChecked) "x" else "-"}${if (it.checkedByCompletion) "!" else ""}" }

    /** [task]'s items as a draft, with [change] applied to the list. */
    private suspend fun draftWith(task: Task, change: (List<ChecklistDraftItem>) -> List<ChecklistDraftItem>) =
        harness.checklistDraftOf(task).let { it.copy(checklist = change(it.checklist)) }

    private fun draftItem(title: String) = checklistDraftItem(title)

    // AC-87: creating

    @Test
    fun createStoresTrimmedItemsInOrderUntickedAndAsAChecklistTask() = runTest {
        val task = checklistTask("Bread", "  Eggs  ", "Milk")

        val stored = task.stored()
        assertEquals(TaskContentMode.CHECKLIST, stored.contentMode)
        assertNull(stored.notes)
        assertEquals(listOf("Bread:-", "Eggs:-", "Milk:-"), task.items().view())
        assertEquals(listOf(0, 1, 2), task.items().map { it.position })
        assertEquals("checklist", harness.database.rawTaskModes().getValue(task.id.value))
        assertEquals(ChecklistProgress(0, 3), task.progress())
        assertTrue(task.items().all { it.sourceListId == null && it.sourceItemId == null })
    }

    @Test
    fun anEmptyChecklistIsAllowedAndShowsNoProgressOfItsOwn() = runTest {
        val task = harness.create(harness.draft().withChecklist())

        assertEquals(emptyList(), task.items())
        assertEquals(TaskContentMode.CHECKLIST, task.stored().contentMode)
        assertEquals(ChecklistProgress(0, 0), task.progress())
        assertNull(task.stored().completedAt)
    }

    @Test
    fun aBlankOrTooLongItemRejectsTheWholeCreateInlineAndWritesNothing() = runTest {
        val tooLong = "x".repeat(TASK_TITLE_MAX_CODE_POINTS + 1)
        val draft = harness.draft().copy(
            contentMode = TaskContentMode.CHECKLIST,
            checklist = listOf(draftItem("Bread"), draftItem("   "), draftItem(tooLong)),
        )

        val result = repository.createTask(draft, harness.clock.today(), TaskId.random())

        assertEquals(
            TaskInputRejected(
                listOf(
                    TaskInputError.ChecklistItemBlank(1),
                    TaskInputError.ChecklistItemTooLong(2, TASK_TITLE_MAX_CODE_POINTS + 1, TASK_TITLE_MAX_CODE_POINTS),
                ),
            ),
            result,
        )
        assertEquals(emptyMap(), harness.rawTasks())
        assertEquals(emptyList(), harness.database.rawChecklistItems())
    }

    @Test
    fun createIsAtomicSoAReusedItemIdLeavesNoTaskBehind() = runTest {
        val first = checklistTask("Bread")
        val reused = first.items().single().id
        val before = harness.rawSnapshot()
        val itemsBefore = harness.database.rawChecklistItems()

        assertFailsWith<Exception> {
            repository.createTask(
                harness.draft(title = "Second").copy(
                    contentMode = TaskContentMode.CHECKLIST,
                    checklist = listOf(draftItem("Eggs"), ChecklistDraftItem(reused, "Bread again")),
                ),
                harness.clock.today(),
                TaskId.random(),
            )
        }

        assertEquals(before, harness.rawSnapshot(), "no task row was written")
        assertEquals(itemsBefore, harness.database.rawChecklistItems(), "the first item of the failed create was rolled back")
    }

    @Test
    fun aRepeatingCreateWithAReusedItemIdWritesNeitherTaskNorSeriesNorItems() = runTest {
        val first = checklistTask("Bread")
        val reused = first.items().single().id
        val before = harness.rawSnapshot()

        assertFailsWith<Exception> {
            repository.createTask(
                harness.draft(title = "Weekly", due = "2026-12-09", repeat = RepeatRule.WEEKLY).copy(
                    contentMode = TaskContentMode.CHECKLIST,
                    checklist = listOf(ChecklistDraftItem(reused, "Bread")),
                ),
                harness.clock.today(),
                TaskId.random(),
            )
        }

        assertEquals(before, harness.rawSnapshot(), "no task and no series row")
        assertEquals(emptyList(), harness.database.rawSeriesChecklistItems())
        assertEquals(1, harness.database.rawChecklistItems().size)
    }

    @Test
    fun theSameItemIdTwiceInOneDraftFailsAndWritesNothing() = runTest {
        val id = ChecklistItemId.random()
        val before = harness.rawSnapshot()

        assertFailsWith<Exception> {
            repository.createTask(
                harness.draft().copy(
                    contentMode = TaskContentMode.CHECKLIST,
                    checklist = listOf(ChecklistDraftItem(id, "A"), ChecklistDraftItem(id, "B")),
                ),
                harness.clock.today(),
                TaskId.random(),
            )
        }

        assertEquals(before, harness.rawSnapshot())
        assertEquals(emptyList(), harness.database.rawChecklistItems())
    }

    @Test
    fun aRetriedCreateAfterAnInjectedFailureGivesTheStateOfOneSuccessfulCall() = runTest {
        val draft = harness.draft().withChecklist("Bread", "Eggs")
        harness.database.rawExecute(
            "CREATE TRIGGER refuse_second BEFORE INSERT ON task_checklist_items WHEN NEW.title = 'Eggs' BEGIN SELECT RAISE(ABORT, 'refused'); END",
        )

        assertFailsWith<Exception> { repository.createTask(draft, harness.clock.today(), TaskId.random()) }
        assertEquals(emptyMap(), harness.rawTasks(), "the task row and the first item were rolled back")
        assertEquals(emptyList(), harness.database.rawChecklistItems())

        harness.database.rawExecute("DROP TRIGGER refuse_second")
        val created = assertIs<TaskCreated>(repository.createTask(draft, harness.clock.today(), TaskId.random())).task
        assertEquals(listOf("Bread:-", "Eggs:-"), created.items().view())
        assertEquals(1, harness.rawTasks().size)
    }

    // AC-87 and AC-88: templates and ownership

    private suspend fun template(vararg titles: String, name: String = "Usual groceries"): Triple<ListId, List<ListItem>, ListRepository> {
        val lists = ListRepository(harness.database, harness.clock)
        val list = assertIs<ListCreated>(lists.createList(name, ListKind.CHECKLIST)).list
        val items = titles.map { assertIs<ItemAdded>(lists.addItem(list.id, it)).item }
        return Triple(list.id, items, lists)
    }

    private suspend fun templateItems(lists: ListRepository, id: ListId): List<ListItem> =
        checkNotNull(awaitMatching(lists.observeList(id)) { true }).items

    private fun attach(listId: ListId, items: List<ListItem>) =
        items.map { ChecklistDraftItem(ChecklistItemId.random(), it.title, listId.value, it.id.value) }

    @Test
    fun theTemplatesAreTheChecklistKindListsOldestFirstWithTheirItemsInOrder() = runTest {
        val lists = ListRepository(harness.database, harness.clock)
        val (groceriesId, _, _) = template("Bread", "Eggs", "Yogurt")
        harness.clock.advanceBy(1.minutes)
        lists.createList("Dayflow features", ListKind.LIST)
        harness.clock.advanceBy(1.minutes)
        val (packingId, _, _) = template("Passport", name = "Packing")

        val templates = awaitMatching(repository.observeChecklistTemplates()) { true }

        assertEquals(listOf(groceriesId, packingId), templates.map { it.listId })
        assertEquals(listOf("Usual groceries", "Packing"), templates.map { it.name })
        assertEquals(listOf("Bread", "Eggs", "Yogurt"), templates[0].items.map { it.title })
    }

    @Test
    fun attachingATemplateCopiesSelectedThenOneOffItemsWithSourceIds() = runTest {
        val (listId, items, _) = template("Bread", "Eggs", "Yogurt")
        val selected = attach(listId, items.take(2)) // bread and eggs, not yogurt
        val task = harness.create(
            harness.draft().copy(contentMode = TaskContentMode.CHECKLIST, checklist = selected + draftItem("Coffee")),
        )

        val stored = task.items()

        assertEquals(listOf("Bread:-", "Eggs:-", "Coffee:-"), stored.view())
        assertEquals(listOf(listId.value, listId.value, null), stored.map { it.sourceListId })
        assertEquals(listOf(items[0].id.value, items[1].id.value, null), stored.map { it.sourceItemId })
        assertEquals(selected.map { it.id }, stored.take(2).map { it.id }, "the editor's client ids are the stored ids")
    }

    @Test
    fun twoTasksFromOneTemplateShareNoIdsAndTheirProgressIsIndependent() = runTest {
        val (listId, items, lists) = template("Bread", "Eggs", "Yogurt")
        val templateBefore = templateItems(lists, listId)
        val one = harness.create(harness.draft(title = "Thursday").copy(contentMode = TaskContentMode.CHECKLIST, checklist = attach(listId, items)))
        val two = harness.create(harness.draft(title = "Friday").copy(contentMode = TaskContentMode.CHECKLIST, checklist = attach(listId, items)))

        assertTrue(one.items().map { it.id }.intersect(two.items().map { it.id }.toSet()).isEmpty(), "no shared item ids")
        tick(one.items()[0])

        assertEquals(listOf("Bread:x", "Eggs:-", "Yogurt:-"), one.items().view())
        assertEquals(listOf("Bread:-", "Eggs:-", "Yogurt:-"), two.items().view(), "the other task is unchanged")
        assertEquals(ChecklistProgress(1, 3), one.progress())
        assertEquals(ChecklistProgress(0, 3), two.progress())
        assertEquals(templateBefore, templateItems(lists, listId), "the template is unchanged by a tick")
    }

    @Test
    fun editingOrDeletingTheTemplateNeverChangesTaskChecklists() = runTest {
        val (listId, items, lists) = template("Bread", "Eggs")
        val task = harness.create(harness.draft().copy(contentMode = TaskContentMode.CHECKLIST, checklist = attach(listId, items)))
        tick(task.items()[0])
        val before = task.items()
        val taskTables = harness.database.rawTaskTables()

        lists.editItem(items[0].id, "Sourdough")
        lists.deleteItem(items[1].id)
        lists.renameList(listId, "Weekend")
        assertEquals(before, task.items(), "titles, order, ticks and source ids are exactly as before")
        lists.deleteList(listId)

        assertEquals(before, task.items(), "deleting the template list leaves the task checklist alone")
        assertEquals(taskTables, harness.database.rawTaskTables())
        assertEquals(listOf(listId.value, listId.value), task.items().map { it.sourceListId }, "the dangling source stays; nothing reads it")
    }

    // AC-90 and AC-91: ticks

    @Test
    fun tickingAnItemStoresItImmediatelyAndItSurvivesAReopenOfTheDatabase() = runTest {
        val task = checklistTask("Bread", "Eggs", "Milk")
        harness.clock.advanceBy(5.minutes)

        val result = assertIs<ChecklistItemUpdated>(tick(task.items()[0]))

        assertEquals(harness.clock.now, result.item.checkedAt)
        assertNull(result.task.completedAt)
        assertEquals(listOf("Bread:x", "Eggs:-", "Milk:-"), task.items().view())
        harness.reopen()
        assertEquals(listOf("Bread:x", "Eggs:-", "Milk:-"), task.items().view(), "survives a restart")
        assertEquals(ChecklistProgress(1, 3), task.progress())
    }

    @Test
    fun tickingAnItemAlreadyInThatStateChangesNothing() = runTest {
        val task = checklistTask("Bread", "Eggs")
        tick(task.items()[0])
        val before = harness.rawSnapshot() + harness.database.rawRows("SELECT * FROM task_checklist_items ORDER BY id")
        harness.clock.advanceBy(3.minutes)

        assertIs<ChecklistItemUnchanged>(tick(task.items()[0], true))
        assertIs<ChecklistItemUnchanged>(tick(task.items()[1], false))

        assertEquals(before, harness.rawSnapshot() + harness.database.rawRows("SELECT * FROM task_checklist_items ORDER BY id"))
    }

    @Test
    fun anUnknownItemIsNotFoundAndNothingIsWritten() = runTest {
        checklistTask("Bread")
        val before = harness.rawSnapshot()
        val ghost = ChecklistItemId("00000000-0000-4000-8000-0000000000ff")

        assertEquals(ChecklistItemNotFound(ghost), repository.setChecklistItemChecked(ghost, true))

        assertEquals(before, harness.rawSnapshot())
    }

    @Test
    fun tickingTheLastUncheckedItemCompletesTheTaskOnceAndFlagsOnlyThatItem() = runTest {
        val task = checklistTask("Bread", "Eggs")
        tick(task.items()[0])
        harness.clock.advanceBy(10.minutes)

        val last = assertIs<ChecklistItemUpdated>(tick(task.items()[1]))

        assertEquals(harness.clock.now, last.task.completedAt, "completed_at is set by the completing tick")
        assertEquals(listOf("Bread:x", "Eggs:x!"), task.items().view())
        assertEquals(listOf(task.id), harness.completedTasks().map { it.id }, "exactly one History entry")
        assertEquals(ChecklistProgress(2, 2), harness.completedTasks().single().checklistProgress)
        harness.clock.advanceBy(1.minutes)
        assertIs<ChecklistItemUnchanged>(tick(task.items()[1]))
        assertEquals(last.task.completedAt, task.stored().completedAt, "completed_at is not set again")
    }

    @Test
    fun tickingTheLastItemOfACompletedTaskIsNotFlaggedAndKeepsItsCompletion() = runTest {
        // Not reachable through the API (completing ticks every item); a row written by another path is still safe.
        val task = checklistTask("Bread", "Eggs")
        tick(task.items()[0])
        val completedAt = harness.clock.now.toEpochMilliseconds()
        harness.database.rawExecute("UPDATE tasks SET completed_at = $completedAt WHERE id = '${task.id.value}'")
        harness.clock.advanceBy(5.minutes)

        val result = assertIs<ChecklistItemUpdated>(tick(task.items()[1]))

        assertEquals(listOf("Bread:x", "Eggs:x"), task.items().view(), "ticked, but not flagged as ticked by a completion")
        assertEquals(completedAt, result.task.completedAt?.toEpochMilliseconds(), "the completion time stays")
    }

    @Test
    fun unTickingAnItemOfACompletedTaskReopensItAndClearsEveryFlag() = runTest {
        val task = checklistTask("Bread", "Eggs")
        tick(task.items()[0])
        tick(task.items()[1])
        assertNotNull(task.stored().completedAt)
        harness.clock.advanceBy(10.minutes)

        val result = assertIs<ChecklistItemUpdated>(tick(task.items()[0], false))

        assertNull(result.task.completedAt)
        assertEquals(harness.clock.now, result.task.reopenedAt, "reopened_at is set")
        assertEquals(listOf("Bread:-", "Eggs:x"), task.items().view(), "the other tick stays and no flag remains")
        assertEquals(emptyList(), harness.completedTasks(), "the History entry goes")
    }

    @Test
    fun anEmptyChecklistNeverAutoCompletesEvenAfterItsItemsAreRemoved() = runTest {
        val empty = harness.create(harness.draft().withChecklist())
        val notes = harness.create(harness.draft(title = "Notes", notes = "just text"))

        assertNull(empty.stored().completedAt)
        assertEquals(emptyList(), notes.items(), "a notes task has no items to tick")
        assertNull(notes.stored().completedAt)
    }

    @Test
    fun aSingleItemChecklistCompletesWhenItIsTicked() = runTest {
        val task = checklistTask("Only")

        tick(task.items().single())

        assertNotNull(task.stored().completedAt)
        assertEquals(listOf("Only:x!"), task.items().view())
    }

    @Test
    fun aFailedTickLeavesEverythingUntouchedAndARetrySucceeds() = runTest {
        val task = checklistTask("Only")
        val item = task.items().single()
        val before = harness.rawSnapshot() + harness.database.rawRows("SELECT * FROM task_checklist_items")
        harness.database.rawExecute(
            "CREATE TRIGGER refuse_tick BEFORE UPDATE OF checked_at ON task_checklist_items BEGIN SELECT RAISE(ABORT, 'refused'); END",
        )

        assertFailsWith<Exception> { tick(item) }
        assertEquals(before, harness.rawSnapshot() + harness.database.rawRows("SELECT * FROM task_checklist_items"), "the completion rolled back too")

        harness.database.rawExecute("DROP TRIGGER refuse_tick")
        harness.clock.advanceBy(1.minutes)
        val first = assertIs<ChecklistItemUpdated>(tick(item))
        val again = assertIs<ChecklistItemUnchanged>(tick(item))
        assertEquals(first.task.completedAt, again.task.completedAt)
        assertEquals(listOf(task.id), harness.completedTasks().map { it.id })
        harness.reopen()
        assertEquals(listOf("Only:x!"), task.items().view())
    }

    // I4 / U-1: manual completion and reopen

    @Test
    fun aManualCompleteTicksAndFlagsAndReopenUnticksExactlyThose() = runTest {
        val task = checklistTask("Bread", "Eggs", "Milk")
        tick(task.items()[0]) // ticked by the user before
        harness.clock.advanceBy(5.minutes)

        val done = assertIs<TaskUpdated>(repository.completeTask(task.id, OpenSubtaskChoice.COMPLETE_ALL)).task

        assertEquals(listOf("Bread:x", "Eggs:x!", "Milk:x!"), task.items().view())
        assertTrue(task.items().all { it.isChecked }, "a completed task has every item checked")
        assertNotNull(done.completedAt)
        assertEquals(ChecklistProgress(3, 3), harness.completedTasks().single().checklistProgress)
        harness.clock.advanceBy(5.minutes)

        val reopened = assertIs<TaskUpdated>(repository.reopenTask(task.id)).task

        assertNull(reopened.completedAt)
        assertEquals(harness.clock.now, reopened.reopenedAt)
        assertEquals(listOf("Bread:x", "Eggs:-", "Milk:-"), task.items().view(), "only the items the completion ticked are unticked")
    }

    // D-91: a manual completion with open items asks first

    @Test
    fun aManualCompleteWithOpenItemsAndNoChoiceAsksAndWritesNothing() = runTest {
        val task = checklistTask("Bread", "Eggs", "Milk")
        tick(task.items()[0])
        val before = harness.rawSnapshot() + harness.database.rawRows("SELECT * FROM task_checklist_items ORDER BY id")
        harness.clock.advanceBy(5.minutes)

        val asked = assertIs<TaskNeedsSubtaskChoice>(repository.completeTask(task.id))

        assertEquals(task.id to (2 to 3), asked.task.id to (asked.open to asked.total))
        assertEquals(before, harness.rawSnapshot() + harness.database.rawRows("SELECT * FROM task_checklist_items ORDER BY id"))
    }

    @Test
    fun keepingItemsOpenCompletesTheTaskAndChangesNoItem() = runTest {
        val task = checklistTask("Bread", "Eggs", "Milk")
        tick(task.items()[0])
        val itemsBefore = harness.database.rawChecklistItems()

        val done = assertIs<TaskUpdated>(repository.completeTask(task.id, OpenSubtaskChoice.KEEP_OPEN)).task

        assertNotNull(done.completedAt)
        assertEquals(itemsBefore, harness.database.rawChecklistItems(), "no item row is written")
        assertEquals(ChecklistProgress(1, 3), harness.completedTasks().single().checklistProgress)
        assertIs<TaskUpdated>(repository.reopenTask(task.id))
        assertEquals(listOf("Bread:x", "Eggs:-", "Milk:-"), task.items().view(), "the reopen has nothing to untick")
    }

    @Test
    fun aTaskWithoutOpenItemsCompletesWithoutAChoice() = runTest {
        val notes = harness.create(harness.draft(title = "Plain"))
        val empty = harness.create(harness.draft(title = "Empty").withChecklist())

        assertIs<TaskUpdated>(repository.completeTask(notes.id))
        assertIs<TaskUpdated>(repository.completeTask(empty.id))
    }

    @Test
    fun aTaskCompletedByItsLastTickReopensByUnTickingOnlyTheCompletingItem() = runTest {
        val task = checklistTask("Bread", "Eggs")
        tick(task.items()[0])
        tick(task.items()[1]) // the completing tick: Eggs is flagged
        assertEquals(listOf("Bread:x", "Eggs:x!"), task.items().view())

        assertIs<TaskUpdated>(repository.reopenTask(task.id))

        assertEquals(listOf("Bread:x", "Eggs:-"), task.items().view(), "Bread was the user's tick and stays")
        assertNull(task.stored().completedAt)
    }

    @Test
    fun completingATaskWithEveryItemTickedFlagsNothingAndReopenKeepsEveryTick() = runTest {
        val task = checklistTask("Bread", "Eggs")
        // Make the checklist fully ticked without completing: tick one, then remove the other in a Save (I3).
        tick(task.items()[0])
        assertIs<TaskUpdated>(repository.editTask(task.id, draftWith(task) { it.take(1) }, today = harness.clock.today()))
        assertNull(task.stored().completedAt, "removing items never completes the task (I3)")
        assertEquals(listOf("Bread:x"), task.items().view())

        val done = assertIs<TaskUpdated>(repository.completeTask(task.id)).task
        assertNotNull(done.completedAt)
        assertEquals(listOf("Bread:x"), task.items().view(), "nothing was outstanding, so nothing is flagged")

        assertIs<TaskUpdated>(repository.reopenTask(task.id))
        assertEquals(listOf("Bread:x"), task.items().view(), "the user's tick survives the reopen")
        assertNull(task.stored().completedAt)
    }

    @Test
    fun completeAndReopenAreIdempotentAndNeverWriteTwice() = runTest {
        val task = checklistTask("Bread", "Eggs")
        repository.completeTask(task.id, OpenSubtaskChoice.COMPLETE_ALL)
        val before = harness.rawSnapshot() + harness.database.rawRows("SELECT * FROM task_checklist_items ORDER BY id")
        harness.clock.advanceBy(2.minutes)

        assertIs<TaskUnchanged>(repository.completeTask(task.id))

        assertEquals(before, harness.rawSnapshot() + harness.database.rawRows("SELECT * FROM task_checklist_items ORDER BY id"))
        repository.reopenTask(task.id)
        val afterReopen = harness.rawSnapshot() + harness.database.rawRows("SELECT * FROM task_checklist_items ORDER BY id")
        harness.clock.advanceBy(2.minutes)
        assertIs<TaskUnchanged>(repository.reopenTask(task.id))
        assertEquals(afterReopen, harness.rawSnapshot() + harness.database.rawRows("SELECT * FROM task_checklist_items ORDER BY id"))
    }

    @Test
    fun anInboxChecklistTaskCompletesAndReopensLikeAnyOther() = runTest {
        val task = assertIs<TaskCreated>(repository.createTask(harness.inboxDraft("Inbox list").withChecklist("A", "B"), harness.clock.today(), TaskId.random())).task

        assertIs<TaskUpdated>(repository.completeTask(task.id, OpenSubtaskChoice.COMPLETE_ALL))
        assertEquals(listOf("A:x!", "B:x!"), task.items().view())
        assertEquals(ChecklistProgress(2, 2), harness.inbox().single().checklistProgress)
        assertIs<TaskUpdated>(repository.reopenTask(task.id))
        assertEquals(listOf("A:-", "B:-"), task.items().view())
    }

    // AC-90 and finding 8: the Save diff never writes a tick

    @Test
    fun tickRenameSaveKeepsTheTickAndItsTimestampAndOnlyTitleAndPositionChange() = runTest {
        val task = checklistTask("Bread", "Eggs", "Milk")
        harness.clock.advanceBy(5.minutes)
        tick(task.items()[0])
        val ticked = task.items()[0]
        val rawBefore = harness.database.rawChecklistItems()
        harness.clock.advanceBy(5.minutes)

        // The editor draft was loaded before the tick: ids and titles only, no tick state.
        val draft = draftWith(task) { items -> listOf(items[0], items[1].copy(title = "Free-range eggs"), items[2]) }
        assertIs<TaskUpdated>(repository.editTask(task.id, draft, today = harness.clock.today()))

        val after = task.items()
        assertEquals(listOf("Bread:x", "Free-range eggs:-", "Milk:-"), after.view())
        assertEquals(ticked.checkedAt, after[0].checkedAt, "the tick's timestamp is untouched")
        val rawAfter = harness.database.rawChecklistItems()
        assertEquals(rawBefore[0], rawAfter[0], "the ticked row is not rewritten at all")
        assertEquals(rawBefore[2], rawAfter[2])
        assertEquals(rawBefore[1].copy(title = "Free-range eggs"), rawAfter[1])
    }

    @Test
    fun aSaveAddsNewIdsUntickedDeletesMissingOnesAndReordersByPosition() = runTest {
        val task = checklistTask("Bread", "Eggs", "Milk")
        tick(task.items()[2])
        val (bread, eggs, milk) = task.items()
        val coffee = draftItem("Coffee")

        val draft = harness.checklistDraftOf(task).copy(
            checklist = listOf(
                ChecklistDraftItem(milk.id, milk.title), // moved to the front, ticked
                coffee, // new
                ChecklistDraftItem(bread.id, "Bread"), // kept
            ), // eggs removed
        )
        assertIs<TaskUpdated>(repository.editTask(task.id, draft, today = harness.clock.today()))

        val after = task.items()
        assertEquals(listOf("Milk:x", "Coffee:-", "Bread:-"), after.view())
        assertEquals(listOf(0, 1, 2), after.map { it.position })
        assertEquals(coffee.id, after[1].id, "the client's id is the stored id")
        assertFalse(after.any { it.id == eggs.id }, "the missing id was deleted")
        assertEquals(3, harness.database.rawChecklistItems().size)
    }

    @Test
    fun savingTheSameDraftAgainIsUnchangedAndNeverDuplicatesItems() = runTest {
        val task = checklistTask("Bread", "Eggs")
        val draft = draftWith(task) { it + draftItem("Milk") }
        assertIs<TaskUpdated>(repository.editTask(task.id, draft, today = harness.clock.today()))
        val before = harness.rawSnapshot() + harness.database.rawRows("SELECT * FROM task_checklist_items ORDER BY id")
        harness.clock.advanceBy(2.minutes)

        // A retried save, as after a lost response: the same draft with the same client ids.
        assertIs<TaskUnchanged>(repository.editTask(task.id, draft, today = harness.clock.today()))

        assertEquals(listOf("Bread:-", "Eggs:-", "Milk:-"), task.items().view())
        assertEquals(before, harness.rawSnapshot() + harness.database.rawRows("SELECT * FROM task_checklist_items ORDER BY id"))
    }

    @Test
    fun aSaveThatCannotInsertAnItemLeavesTheChecklistAndTheTaskUntouched() = runTest {
        val other = checklistTask("Taken", title = "Other")
        val task = checklistTask("Bread", "Eggs")
        val before = harness.rawSnapshot() + harness.database.rawRows("SELECT * FROM task_checklist_items ORDER BY id")
        harness.clock.advanceBy(1.minutes)
        // Renames Bread, drops Eggs and inserts an item whose id belongs to the other task: all or nothing.
        val draft = harness.checklistDraftOf(task).copy(
            title = "Renamed",
            checklist = listOf(
                ChecklistDraftItem(task.items()[0].id, "Sourdough"),
                ChecklistDraftItem(other.items().single().id, "Stolen id"),
            ),
        )

        assertFailsWith<Exception> { repository.editTask(task.id, draft, today = harness.clock.today()) }

        assertEquals(before, harness.rawSnapshot() + harness.database.rawRows("SELECT * FROM task_checklist_items ORDER BY id"))
    }

    @Test
    fun aBlankItemInAnEditRejectsItAndWritesNothing() = runTest {
        val task = checklistTask("Bread")
        val before = harness.rawSnapshot() + harness.database.rawRows("SELECT * FROM task_checklist_items ORDER BY id")

        val result = repository.editTask(task.id, draftWith(task) { it + draftItem("  ") }, today = harness.clock.today())

        assertEquals(TaskInputRejected(listOf(TaskInputError.ChecklistItemBlank(1))), result)
        assertEquals(before, harness.rawSnapshot() + harness.database.rawRows("SELECT * FROM task_checklist_items ORDER BY id"))
    }

    // I3, and I5 as withdrawn by D-91

    @Test
    fun aSaveThatLeavesEveryRemainingItemTickedDoesNotCompleteTheTask() = runTest {
        val task = checklistTask("Bread", "Eggs", "Milk")
        tick(task.items()[0])
        tick(task.items()[1])

        assertIs<TaskUpdated>(repository.editTask(task.id, draftWith(task) { it.take(2) }, today = harness.clock.today()))

        assertNull(task.stored().completedAt, "I3: only a tick auto-completes")
        assertEquals(ChecklistProgress(2, 2), task.progress(), "the row shows 2/2 with an unticked task checkbox")
        assertEquals(emptyList(), harness.completedTasks())
        assertEquals(listOf("Bread:x", "Eggs:x"), task.items().view())
    }

    @Test
    fun removingEveryItemNeverCompletesTheTask() = runTest {
        val task = checklistTask("Bread")
        tick(task.items()[0]) // completes
        repository.reopenTask(task.id)

        assertIs<TaskUpdated>(repository.editTask(task.id, draftWith(task) { emptyList() }, today = harness.clock.today()))

        assertNull(task.stored().completedAt)
        assertEquals(ChecklistProgress(0, 0), task.progress())
    }

    @Test
    fun aSaveThatAddsAnItemToACompletedTaskKeepsItCompletedWithTheNewItemOpen() = runTest {
        val task = checklistTask("Bread", "Eggs", "Milk")
        tick(task.items()[0]) // the user's own tick
        repository.completeTask(task.id, OpenSubtaskChoice.COMPLETE_ALL) // ticks and flags Eggs and Milk
        assertEquals(listOf("Bread:x", "Eggs:x!", "Milk:x!"), task.items().view())
        val completedAt = task.stored().completedAt
        harness.clock.advanceBy(10.minutes)

        val saved = assertIs<TaskUpdated>(repository.editTask(task.id, draftWith(task) { it + draftItem("Coffee") }, today = harness.clock.today())).task

        // D-91 withdraws I5: adding an item no longer reopens a completed task.
        assertEquals(completedAt, saved.completedAt)
        assertNull(saved.reopenedAt)
        assertEquals(listOf("Bread:x", "Eggs:x!", "Milk:x!", "Coffee:-"), task.items().view())
        assertEquals(listOf(task.id), harness.completedTasks().map { it.id })
    }

    @Test
    fun savingARenameOrARemovalOnACompletedTaskKeepsItCompleted() = runTest {
        val task = checklistTask("Bread", "Eggs")
        repository.completeTask(task.id, OpenSubtaskChoice.COMPLETE_ALL)
        val completedAt = task.stored().completedAt

        assertIs<TaskUpdated>(repository.editTask(task.id, draftWith(task) { listOf(it[0].copy(title = "Sourdough"), it[1]) }, today = harness.clock.today()))
        assertIs<TaskUpdated>(repository.editTask(task.id, draftWith(task) { it.take(1) }, today = harness.clock.today()))

        assertEquals(completedAt, task.stored().completedAt)
        assertEquals(listOf("Sourdough:x!"), task.items().view())
    }

    // U-2: one mode is stored

    @Test
    fun switchingFromNotesToAChecklistStoresOnlyTheChecklistAndClearsTheNotes() = runTest {
        val task = harness.create(harness.draft(notes = "Remember the bags"))

        val draft = harness.draft(notes = "Remember the bags").copy(contentMode = TaskContentMode.CHECKLIST, checklist = listOf(draftItem("Bread")))
        val saved = assertIs<TaskUpdated>(repository.editTask(task.id, draft, today = harness.clock.today())).task

        assertEquals(TaskContentMode.CHECKLIST, saved.contentMode)
        assertNull(saved.notes, "Remove and save: the other mode's content is cleared in the same transaction")
        assertEquals(listOf("Bread:-"), task.items().view())
    }

    @Test
    fun switchingFromAChecklistToNotesStoresOnlyTheNotesAndDeletesTheItems() = runTest {
        val task = checklistTask("Bread", "Eggs")
        tick(task.items()[0])

        val draft = harness.draft(notes = "Plain text now")
        val saved = assertIs<TaskUpdated>(repository.editTask(task.id, draft, today = harness.clock.today())).task

        assertEquals(TaskContentMode.NOTES, saved.contentMode)
        assertEquals("Plain text now", saved.notes)
        assertNull(saved.checklistProgress)
        assertEquals(emptyList(), harness.database.rawChecklistItems(), "no leftover items")
        assertEquals("notes", harness.database.rawTaskModes().getValue(task.id.value))
    }

    @Test
    fun aDraftHoldingBothContentsStoresOnlyTheSelectedMode() = runTest {
        val both = harness.draft(notes = "Kept in the draft only").copy(contentMode = TaskContentMode.CHECKLIST, checklist = listOf(draftItem("Bread")))

        val created = assertIs<TaskCreated>(repository.createTask(both, harness.clock.today(), TaskId.random())).task

        assertNull(created.stored().notes)
        assertEquals(listOf("Bread:-"), created.items().view())
    }

    // Orphans

    @Test
    fun deletingATaskDeletesItsItemsAndLeavesOtherTasksItemsAlone() = runTest {
        val gone = checklistTask("Bread", "Eggs", title = "Gone")
        val kept = checklistTask("Milk", title = "Kept")

        assertEquals(TaskDeleted(gone.id), repository.deleteTask(gone.id))

        assertEquals(emptyList(), harness.database.orphanedChecklistItems())
        assertEquals(listOf("Milk"), harness.database.rawChecklistItems().map { it.title })
        assertEquals(listOf("Milk:-"), kept.items().view())
    }

    @Test
    fun theOrphanSweepAlsoRemovesAnItemWhoseTaskVanishedEarlier() = runTest {
        val survivor = checklistTask("Milk", title = "Survivor")
        val doomed = checklistTask("Bread", title = "Doomed")
        harness.database.rawExecute(
            "INSERT INTO task_checklist_items (id, task_id, title, sort_key, checked_at, checked_by_completion, source_list_id, source_item_id, created_at, updated_at) " +
                "VALUES ('orphan-1', 'ghost-task', 'Orphan', 'V', NULL, 0, NULL, NULL, 1, 1)",
        )
        assertEquals(listOf("orphan-1"), harness.database.orphanedChecklistItems())

        repository.deleteTask(doomed.id)

        assertEquals(emptyList(), harness.database.orphanedChecklistItems(), "every delete transaction ends with the sweep")
        assertEquals(listOf("Milk"), harness.database.rawChecklistItems().map { it.title })
        assertEquals(listOf("Milk:-"), survivor.items().view())
    }

    // Freshness

    @Test
    fun aTickThatDoesNotCompleteReEmitsTheProgressOfEveryListWithoutAnyOtherWrite() = runTest {
        val scope = CoroutineScope(Dispatchers.Default)
        val inWeek = checklistTask("A", "B", "C", title = "In week")
        val inInbox = assertIs<TaskCreated>(repository.createTask(harness.inboxDraft("In inbox").withChecklist("A", "B"), harness.clock.today(), TaskId.random())).task
        val missed = harness.create(harness.draft(title = "Missed", week = weekOf("2026-11-30")).withChecklist("A", "B"))
        val due = harness.create(harness.draft(title = "Due", due = "2026-12-04", week = weekOf("2026-11-30")).withChecklist("A", "B"))
        val week = FlowRecorder(scope, repository.observeWeek(current))
        val inbox = FlowRecorder(scope, repository.observeInbox())
        val before = FlowRecorder(scope, repository.observeUnfinishedBefore(current))
        val dueFlow = FlowRecorder(scope, repository.observeUnfinishedDueThrough(date("2026-12-05")))
        try {
            week.awaitMatching { rows -> rows.any { it.id == inWeek.id && it.checklistProgress == ChecklistProgress(0, 3) } }
            inbox.awaitMatching { rows -> rows.any { it.id == inInbox.id && it.checklistProgress == ChecklistProgress(0, 2) } }
            before.awaitMatching { rows -> rows.any { it.id == missed.id && it.checklistProgress == ChecklistProgress(0, 2) } }
            dueFlow.awaitMatching { rows -> rows.any { it.id == due.id && it.checklistProgress == ChecklistProgress(0, 2) } }
            val rawTasks = harness.rawTasks()

            tick(inWeek.items()[0])
            tick(inInbox.items()[0])
            tick(missed.items()[0])
            tick(due.items()[0])

            week.awaitMatching { rows -> rows.any { it.id == inWeek.id && it.checklistProgress == ChecklistProgress(1, 3) } }
            inbox.awaitMatching { rows -> rows.any { it.id == inInbox.id && it.checklistProgress == ChecklistProgress(1, 2) } }
            before.awaitMatching { rows -> rows.any { it.id == missed.id && it.checklistProgress == ChecklistProgress(1, 2) } }
            dueFlow.awaitMatching { rows -> rows.any { it.id == due.id && it.checklistProgress == ChecklistProgress(1, 2) } }
            assertEquals(rawTasks, harness.rawTasks(), "no task row was written by a tick that does not complete")
        } finally {
            listOf(week, inbox, before, dueFlow).forEach { it.cancel() }
        }
    }

    @Test
    fun theCompletedListShowsFullProgressAndTheChecklistFlowFollowsTicks() = runTest {
        val task = checklistTask("A", "B")
        val scope = CoroutineScope(Dispatchers.Default)
        val completed = FlowRecorder(scope, repository.observeCompleted())
        val items = FlowRecorder(scope, repository.observeTaskChecklist(task.id))
        try {
            assertEquals(2, items.awaitMatching { true }?.items?.size)
            tick(task.items()[0])
            items.awaitMatching { it?.items?.first()?.isChecked == true }
            tick(task.items()[1])

            val row = completed.awaitMatching { rows -> rows.any { it.id == task.id } }.single { it.id == task.id }
            assertEquals(ChecklistProgress(2, 2), row.checklistProgress)
            items.awaitMatching { flow -> flow?.items?.all { it.isChecked } == true }
        } finally {
            completed.cancel()
            items.cancel()
        }
    }

    @Test
    fun theChecklistOfAMissingTaskIsNullAndOfANotesTaskIsEmpty() = runTest {
        val notes = harness.create(harness.draft(notes = "text"))
        val gone = checklistTask("A")
        repository.deleteTask(gone.id)

        assertNull(awaitMatching(repository.observeTaskChecklist(gone.id)) { true })
        assertEquals(emptyList(), checkNotNull(awaitMatching(repository.observeTaskChecklist(notes.id)) { true }).items)
        assertNull(harness.weekTasks(current).single { it.id == notes.id }.checklistProgress, "a notes task has no progress")
    }

    @Test
    fun aTickedItemThatIsRenamedByASaveKeepsItsTickAcrossARestart() = runTest {
        val task = checklistTask("Bread", "Eggs")
        tick(task.items()[0])
        assertIs<TaskUpdated>(repository.editTask(task.id, draftWith(task) { listOf(it[0].copy(title = "Bagel"), it[1]) }, today = harness.clock.today()))
        harness.reopen()

        assertEquals(listOf("Bagel:x", "Eggs:-"), task.items().view())
        assertNotNull(task.items()[0].checkedAt)
    }

    @Test
    fun aSaveOfAStandaloneChecklistTaskIgnoresTheScopeAndATickNeverAsksForOne() = runTest {
        val task = checklistTask("Bread", "Eggs")

        assertIs<ChecklistItemUpdated>(tick(task.items()[0]))
        assertIs<TaskUpdated>(repository.editTask(task.id, draftWith(task) { it + draftItem("Milk") }, ChangeScope.THIS_AND_FOLLOWING, harness.clock.today()))

        assertEquals(listOf("Bread:x", "Eggs:-", "Milk:-"), task.items().view())
    }

    // V2 task actions: subtask clone, delete with Undo, and conversion

    @Test
    fun cloningASubtaskInsertsAnOpenCopyAfterItAndARetryAddsNoSecondCopy() = runTest {
        val task = checklistTask("Bread", "Eggs")
        tick(task.items()[0])
        val copyId = ChecklistItemId.random()

        val cloned = assertIs<ChecklistItemUpdated>(repository.cloneChecklistItem(task.items()[0].id, copyId))

        assertEquals(copyId, cloned.item.id)
        assertEquals(listOf("Bread:x", "Bread:-", "Eggs:-"), task.items().view())
        assertEquals(listOf(0, 1, 2), task.items().map { it.position })
        assertIs<ChecklistItemUnchanged>(repository.cloneChecklistItem(task.items()[0].id, copyId))
        assertEquals(3, task.items().size)
        assertIs<ChecklistItemNotFound>(repository.cloneChecklistItem(ChecklistItemId.random(), ChecklistItemId.random()))
    }

    @Test
    fun deletingASubtaskThenUndoRestoresItAtItsPlaceWithItsTick() = runTest {
        val task = checklistTask("Bread", "Eggs", "Milk")
        tick(task.items()[1])
        val eggs = task.items()[1]

        val deleted = assertIs<ChecklistItemDeleted>(repository.deleteChecklistItem(eggs.id))

        assertEquals(listOf("Bread:-", "Milk:-"), task.items().view())
        assertNull(task.stored().completedAt, "deleting never completes the task")
        val restored = assertIs<ChecklistItemUpdated>(repository.restoreChecklistItem(deleted.deleted))
        assertEquals(eggs.checkedAt, restored.item.checkedAt)
        assertEquals(listOf("Bread:-", "Eggs:x", "Milk:-"), task.items().view())
        assertIs<ChecklistItemUnchanged>(repository.restoreChecklistItem(deleted.deleted), "a repeated Undo adds nothing")
    }

    @Test
    fun anUndoKeepsTheCompletionFlagOnlyWhileTheSameCompletionStands() = runTest {
        val task = checklistTask("Bread", "Eggs")
        repository.completeTask(task.id, OpenSubtaskChoice.COMPLETE_ALL)
        val first = assertIs<ChecklistItemDeleted>(repository.deleteChecklistItem(task.items()[0].id))

        assertIs<ChecklistItemUpdated>(repository.restoreChecklistItem(first.deleted))
        assertEquals(listOf("Bread:x!", "Eggs:x!"), task.items().view(), "the same completion: the flag comes back")

        val second = assertIs<ChecklistItemDeleted>(repository.deleteChecklistItem(task.items()[0].id))
        repository.reopenTask(task.id)
        assertIs<ChecklistItemUpdated>(repository.restoreChecklistItem(second.deleted))
        assertEquals(listOf("Bread:x", "Eggs:-"), task.items().view(), "after a reopen the restored tick is the user's")
    }

    @Test
    fun convertingASubtaskCreatesTheTaskAndRemovesTheItem() = runTest {
        val task = checklistTask("Bread", "Eggs")
        val eggs = task.items()[1]
        val source = ConversionSource(eggs.id, task.id)
        val id = TaskId.random()

        val converted = assertIs<SubtaskConverted>(
            repository.convertSubtaskToTask(source, harness.draft(title = "Eggs"), harness.clock.today(), id),
        )

        assertTrue(converted.sourceRemoved)
        assertEquals("Eggs", assertNotNull(repository.getTask(id)).title)
        assertEquals(listOf("Bread:-"), task.items().view())
        assertEquals(listOf(0), task.items().map { it.position })
        assertIs<ConversionAlreadySaved>(
            repository.convertSubtaskToTask(source, harness.draft(title = "Eggs"), harness.clock.today(), id),
        )
        assertEquals(listOf("Bread:-"), task.items().view())
    }

    @Test
    fun aRejectedConversionWritesNothingAndAGoneSourceStillCreatesTheTask() = runTest {
        val task = checklistTask("Bread", "Eggs")
        val source = ConversionSource(task.items()[1].id, task.id)
        val before = harness.rawSnapshot() + harness.database.rawRows("SELECT * FROM task_checklist_items ORDER BY id")

        assertIs<TaskInputRejected>(
            repository.convertSubtaskToTask(source, harness.draft(title = "  "), harness.clock.today(), TaskId.random()),
        )
        assertEquals(before, harness.rawSnapshot() + harness.database.rawRows("SELECT * FROM task_checklist_items ORDER BY id"))

        repository.deleteChecklistItem(source.itemId)
        val converted = assertIs<SubtaskConverted>(
            repository.convertSubtaskToTask(source, harness.draft(title = "Eggs"), harness.clock.today(), TaskId.random()),
        )
        assertFalse(converted.sourceRemoved)
        assertEquals(listOf("Bread:-"), task.items().view())
    }
}
