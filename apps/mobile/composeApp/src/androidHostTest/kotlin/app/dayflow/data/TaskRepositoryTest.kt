package app.dayflow.data

import app.dayflow.task.CategoryId
import app.dayflow.testing.TestCategories
import app.dayflow.task.Category
import app.dayflow.task.TASK_NOTES_MAX_CODE_POINTS
import app.dayflow.task.Task
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskDeleted
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.TaskInputError
import app.dayflow.task.TaskInputRejected
import app.dayflow.task.TaskInputValidationResult
import app.dayflow.task.TaskNotFound
import app.dayflow.task.TaskUnchanged
import app.dayflow.task.TaskUpdated
import app.dayflow.task.TasksMoved
import app.dayflow.task.WeekStart
import app.dayflow.task.validateTaskInput
import app.dayflow.testing.TestClock
import app.dayflow.testing.today
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TaskRepositoryTest {

    private val databases = TestDatabases()
    private val clock = TestClock(Instant.parse("2026-12-07T09:00:00Z"))
    private val week = WeekStart.containing(LocalDate.parse("2026-12-07"))
    private val otherWeek = week.next()
    private var idCalls = 0
    private lateinit var database: DayflowDatabase
    private lateinit var repository: TaskRepository

    @BeforeTest
    fun setUp() {
        database = databases.open(databases.newName())
        repository = TaskRepository(database, clock) {
            idCalls++
            TaskId.random()
        }
    }

    @AfterTest
    fun tearDown() {
        databases.closeAndDeleteAll()
    }

    private fun draft(
        title: String = "Gym",
        categoryId: String? = TestCategories.FITNESS.id.value,
        notes: String? = null,
        weekStart: WeekStart = week,
    ) = TaskDraft(title, categoryId?.let(::CategoryId), notes, weekStart)

    private suspend fun create(draft: TaskDraft = draft()): Task = assertIs<TaskCreated>(repository.createTask(draft, clock.today(), TaskId.random())).task

    private suspend fun snapshot(weekStart: WeekStart): List<Task> =
        awaitMatching(repository.observeWeek(weekStart)) { true }

    /** The raw `category_id` column, read past the mapping so a symmetric write/read regression cannot hide. */
    private suspend fun storedCategoryId(id: TaskId): String? = database.taskDao().findById(id.value)?.categoryId

    private fun expectedErrors(draft: TaskDraft): List<TaskInputError> =
        assertIs<TaskInputValidationResult.Invalid>(validateTaskInput(draft.title, draft.categoryId, draft.notes)).errors

    // Create

    @Test
    fun createStoresValidTaskInRequestedWeek() = runTest {
        val task = create(draft(title = "Gym", categoryId = TestCategories.FITNESS.id.value, notes = "Legs", weekStart = week))

        assertEquals(task, repository.getTask(task.id))
        assertEquals("Gym", task.title)
        assertEquals(TestCategories.FITNESS.id, task.categoryId)
        assertEquals("Legs", task.notes)
        assertEquals(week, task.weekStart)
        assertEquals(clock.now, task.createdAt)
        assertEquals(clock.now, task.updatedAt)
        assertNull(task.completedAt)
        assertEquals(listOf(task), snapshot(week))
        assertEquals("fitness", storedCategoryId(task.id))
    }

    @Test
    fun createNormalizesTitleAndBlankNotes() = runTest {
        val task = create(draft(title = "  Buy\tmilk \n", categoryId = TestCategories.SHOPPING.id.value, notes = " \n\t "))

        assertEquals("Buy\tmilk", task.title)
        assertNull(task.notes)
        assertEquals(task, repository.getTask(task.id))
    }

    @Test
    fun createStoresTheCallersIdAndGeneratesNone() = runTest {
        val firstId = TaskId("6f1c2b3a-0000-4000-8000-000000000011")
        val secondId = TaskId("6f1c2b3a-0000-4000-8000-000000000012")
        val first = assertIs<TaskCreated>(repository.createTask(draft(title = "Same"), clock.today(), firstId)).task
        val second = assertIs<TaskCreated>(repository.createTask(draft(title = "Same"), clock.today(), secondId)).task

        assertEquals(firstId, first.id)
        assertEquals(secondId, second.id)
        assertEquals(0, idCalls, "a created task takes the caller's id; the repository generates none")
        assertEquals(2, snapshot(week).size)

        val rejectedId = TaskId("6f1c2b3a-0000-4000-8000-000000000013")
        assertIs<TaskInputRejected>(repository.createTask(draft(title = " "), clock.today(), rejectedId))
        assertNull(repository.getTask(rejectedId))
        assertEquals(0, idCalls)
    }

    @Test
    fun createRejectsInvalidInputWithoutWriting() = runTest {
        val overLimitNotes = "n".repeat(TASK_NOTES_MAX_CODE_POINTS + 1)
        listOf(
            draft(title = "   "),
            draft(categoryId = null),
            draft(notes = overLimitNotes),
            draft(title = "", categoryId = null, notes = overLimitNotes),
        ).forEach { invalid ->
            val result = repository.createTask(invalid, clock.today(), TaskId.random())
            val errors = expectedErrors(invalid)
            assertTrue(errors.isNotEmpty())
            assertEquals(TaskInputRejected(errors), result)
        }
        assertEquals(3, expectedErrors(draft(title = "", categoryId = null, notes = overLimitNotes)).size)
        // V2 section 3: an id not in the catalog passes the pure checks and is refused inside the write transaction.
        listOf("groceries", "Fitness").forEach { id ->
            assertEquals(
                TaskInputRejected(listOf(TaskInputError.CategoryUnknown(CategoryId(id)))),
                repository.createTask(draft(categoryId = id), clock.today(), TaskId.random()),
            )
        }
        assertEquals(emptyList(), snapshot(week))
        assertEquals(0, idCalls)
    }

    @Test
    fun createKeepsDayPrefixAsPlainTitleText() = runTest {
        val task = create(draft(title = "[Mon] Gym"))

        assertEquals("[Mon] Gym", task.title)
        assertEquals(week, task.weekStart)
        assertEquals(listOf(task), snapshot(week))
        assertEquals(emptyList(), snapshot(week.previous()))
    }

    @Test
    fun returnedTaskEqualsStoredTask() = runTest {
        clock.now = Instant.fromEpochSeconds(1_796_634_000L, 123_456_789)

        val task = create()

        assertEquals(Instant.fromEpochSeconds(1_796_634_000L, 123_000_000), task.createdAt)
        assertEquals(task.createdAt, task.updatedAt)
        assertEquals(task, repository.getTask(task.id))
        assertEquals(listOf(task), snapshot(week))
    }

    @Test
    fun createWithCollidingIdThrowsAndKeepsExistingRow() = runTest {
        val fixedId = TaskId("6f1c2b3a-0000-4000-8000-000000000001")
        val existing = assertIs<TaskCreated>(repository.createTask(draft(title = "Original"), clock.today(), fixedId)).task
        clock.advanceBy(5.minutes)

        assertFails { repository.createTask(draft(title = "Intruder", categoryId = TestCategories.EVENTS.id.value), clock.today(), fixedId) }

        assertEquals(existing, repository.getTask(fixedId))
        assertEquals(listOf(existing), snapshot(week))
    }

    // Read

    @Test
    fun getTaskReturnsNullForMissingId() = runTest {
        create()
        assertNull(repository.getTask(TaskId.random()))
    }

    // Edit

    @Test
    fun editUpdatesAllFieldsAtomicallyAndPreservesIdentity() = runTest {
        val original = create(draft(title = "Draft", categoryId = TestCategories.WORK_TASKS.id.value, notes = "old"))
        clock.advanceBy(1.minutes)
        val completed = assertIs<TaskUpdated>(repository.completeTask(original.id)).task
        clock.advanceBy(1.minutes)

        val result = repository.editTask(
            original.id,
            draft(title = "Final", categoryId = TestCategories.EVENTS.id.value, notes = "new", weekStart = otherWeek),
            today = clock.today(),
        )

        val edited = assertIs<TaskUpdated>(result).task
        assertEquals(
            completed.copy(
                title = "Final",
                categoryId = TestCategories.EVENTS.id,
                notes = "new",
                weekStart = otherWeek,
                updatedAt = clock.now,
            ),
            edited,
        )
        assertEquals(original.id, edited.id)
        assertEquals(original.createdAt, edited.createdAt)
        assertEquals(completed.completedAt, edited.completedAt)
        assertEquals(edited, repository.getTask(original.id))
        assertEquals("events", storedCategoryId(original.id))
        assertEquals(emptyList(), snapshot(week))
        assertEquals(listOf(edited), snapshot(otherWeek))
    }

    @Test
    fun editWithEquivalentInputIsUnchanged() = runTest {
        val original = create(draft(title = "Same", categoryId = TestCategories.RANDOM.id.value, notes = null))
        clock.advanceBy(10.minutes)

        val result = repository.editTask(
            original.id,
            draft(title = "  Same  ", categoryId = TestCategories.RANDOM.id.value, notes = "   "),
            today = clock.today(),
        )

        assertEquals(TaskUnchanged(original), result)
        assertEquals(original, repository.getTask(original.id))
    }

    @Test
    fun editRejectsInvalidInputWithoutPartialChange() = runTest {
        val original = create()
        clock.advanceBy(10.minutes)

        val result = repository.editTask(original.id, draft(title = "  ", weekStart = otherWeek), today = clock.today())

        assertEquals(TaskInputRejected(listOf(TaskInputError.TitleBlank)), result)
        assertEquals(original, repository.getTask(original.id))
        assertEquals(listOf(original), snapshot(week))
        assertEquals(emptyList(), snapshot(otherWeek))
    }

    @Test
    fun editMissingTaskReturnsNotFoundAndDoesNotCreate() = runTest {
        val missing = TaskId.random()

        assertEquals(TaskNotFound(missing), repository.editTask(missing, draft(title = "Ghost"), today = clock.today()))
        assertNull(repository.getTask(missing))
        assertEquals(emptyList(), snapshot(week))

        assertEquals(
            TaskInputRejected(listOf(TaskInputError.CategoryMissing)),
            repository.editTask(missing, draft(categoryId = null), today = clock.today()),
        )
        assertNull(repository.getTask(missing))
    }

    @Test
    fun editKeepsCompletion() = runTest {
        val original = create()
        clock.advanceBy(1.minutes)
        val completed = assertIs<TaskUpdated>(repository.completeTask(original.id)).task
        clock.advanceBy(1.minutes)

        val edited = assertIs<TaskUpdated>(repository.editTask(original.id, draft(title = "Gym, legs day"), today = clock.today())).task

        assertEquals("Gym, legs day", edited.title)
        assertEquals(completed.completedAt, edited.completedAt)
        assertTrue(edited.isCompleted)
        assertEquals(edited, repository.getTask(original.id))
    }

    @Test
    fun editCanClearNotes() = runTest {
        val withNotes = create(draft(notes = "Bring towel"))
        clock.advanceBy(1.minutes)

        val cleared = assertIs<TaskUpdated>(repository.editTask(withNotes.id, draft(notes = null), today = clock.today())).task

        assertNull(cleared.notes)
        assertEquals(cleared, repository.getTask(withNotes.id))

        val other = create(draft(title = "Other", notes = "Some notes"))
        val blanked = assertIs<TaskUpdated>(repository.editTask(other.id, draft(title = "Other", notes = "  \n"), today = clock.today())).task
        assertNull(blanked.notes)
    }

    @Test
    fun editPreservesMultilineNotes() = runTest {
        val original = create()
        val notes = "Warm-up\n  - 10 min bike\n\nMain set\r\nCool-down "

        val edited = assertIs<TaskUpdated>(repository.editTask(original.id, draft(notes = notes), today = clock.today())).task

        assertEquals(notes, edited.notes)
        assertEquals(notes, repository.getTask(original.id)?.notes)
    }

    // Move

    @Test
    fun moveChangesOnlyWeekAndUpdatedAt() = runTest {
        val original = create(draft(notes = "Legs"))
        clock.advanceBy(1.minutes)

        val result = repository.moveTasks(setOf(original.id), otherWeek)

        val moved = original.copy(weekStart = otherWeek, updatedAt = clock.now)
        assertEquals(TasksMoved(listOf(moved), emptySet()), result)
        assertEquals(moved, repository.getTask(original.id))
    }

    @Test
    fun moveCompletedTaskPreservesCompletionAndCategory() = runTest {
        val original = create(draft(categoryId = TestCategories.PERSONAL_DEVELOPMENT.id.value))
        clock.advanceBy(1.minutes)
        val completed = assertIs<TaskUpdated>(repository.completeTask(original.id)).task
        clock.advanceBy(1.minutes)

        val moved = assertIs<TasksMoved>(repository.moveTasks(setOf(original.id), otherWeek)).moved.single()

        assertEquals(completed.completedAt, moved.completedAt)
        assertEquals(TestCategories.PERSONAL_DEVELOPMENT.id, moved.categoryId)
        assertEquals(completed.copy(weekStart = otherWeek, updatedAt = clock.now), moved)
    }

    @Test
    fun moveToSameWeekIsUnchanged() = runTest {
        val original = create()
        clock.advanceBy(1.minutes)

        assertEquals(TasksMoved(listOf(original), emptySet()), repository.moveTasks(setOf(original.id), week))
        assertEquals(original, repository.getTask(original.id))
    }

    @Test
    fun moveMissingTaskReturnsNotFound() = runTest {
        val missing = TaskId.random()

        assertEquals(TasksMoved(emptyList(), setOf(missing)), repository.moveTasks(setOf(missing), otherWeek))
        assertNull(repository.getTask(missing))
        assertEquals(emptyList(), snapshot(otherWeek))
    }

    @Test
    fun moveRemovesTaskFromOldWeekAndAddsToNew() = runTest {
        val oldWeek = FlowRecorder(backgroundScope, repository.observeWeek(week))
        val newWeek = FlowRecorder(backgroundScope, repository.observeWeek(otherWeek))
        val task = create()
        oldWeek.awaitMatching { it == listOf(task) }
        newWeek.awaitMatching { it.isEmpty() }
        clock.advanceBy(1.minutes)

        val moved = assertIs<TasksMoved>(repository.moveTasks(setOf(task.id), otherWeek)).moved.single()

        oldWeek.awaitMatching { it.isEmpty() }
        newWeek.awaitMatching { it == listOf(moved) }
        oldWeek.cancel()
        newWeek.cancel()
    }

    // Complete and reopen

    @Test
    fun completeRecordsCurrentInstant() = runTest {
        val original = create()
        clock.advanceBy(30.minutes)

        val result = repository.completeTask(original.id)

        val completed = original.copy(completedAt = clock.now, updatedAt = clock.now)
        assertEquals(TaskUpdated(completed), result)
        assertEquals(completed, repository.getTask(original.id))
        assertEquals(listOf(completed), snapshot(week))
    }

    @Test
    fun completeAlreadyCompletedIsNoOp() = runTest {
        val original = create()
        clock.advanceBy(1.minutes)
        val completed = assertIs<TaskUpdated>(repository.completeTask(original.id)).task
        clock.advanceBy(1.minutes)

        assertEquals(TaskUnchanged(completed), repository.completeTask(original.id))
        assertEquals(completed, repository.getTask(original.id))
    }

    @Test
    fun reopenClearsCompletedAt() = runTest {
        val original = create()
        clock.advanceBy(1.minutes)
        assertIs<TaskUpdated>(repository.completeTask(original.id))
        clock.advanceBy(1.minutes)

        val result = repository.reopenTask(original.id)

        val reopened = original.copy(completedAt = null, updatedAt = clock.now, reopenedAt = clock.now)
        assertEquals(TaskUpdated(reopened), result)
        assertEquals(reopened, repository.getTask(original.id))
    }

    @Test
    fun reopenIncompleteIsNoOp() = runTest {
        val original = create()
        clock.advanceBy(1.minutes)

        assertEquals(TaskUnchanged(original), repository.reopenTask(original.id))
        assertEquals(original, repository.getTask(original.id))
    }

    @Test
    fun completeAfterReopenRecordsNewInstant() = runTest {
        val original = create()
        clock.advanceBy(1.minutes)
        val firstCompletion = clock.now
        assertIs<TaskUpdated>(repository.completeTask(original.id))
        clock.advanceBy(1.minutes)
        assertIs<TaskUpdated>(repository.reopenTask(original.id))
        clock.advanceBy(1.minutes)

        val completedAgain = assertIs<TaskUpdated>(repository.completeTask(original.id)).task

        assertEquals(clock.now, completedAgain.completedAt)
        assertNotEquals(firstCompletion, completedAgain.completedAt)
        assertEquals(completedAgain, repository.getTask(original.id))
    }

    @Test
    fun completeAndReopenMissingReturnNotFound() = runTest {
        val missing = TaskId.random()

        assertEquals(TaskNotFound(missing), repository.completeTask(missing))
        assertEquals(TaskNotFound(missing), repository.reopenTask(missing))
        assertNull(repository.getTask(missing))
        assertEquals(emptyList(), snapshot(week))
    }

    @Test
    fun completeDoesNotOverwriteOtherFields() = runTest {
        val staleSnapshot = create(draft(title = "Old title", notes = "old notes"))
        clock.advanceBy(1.minutes)
        val edited = assertIs<TaskUpdated>(
            repository.editTask(
                staleSnapshot.id,
                draft(title = "New title", categoryId = TestCategories.EVENTS.id.value, notes = "new notes", weekStart = otherWeek),
                today = clock.today(),
            ),
        ).task
        clock.advanceBy(1.minutes)

        val completed = assertIs<TaskUpdated>(repository.completeTask(staleSnapshot.id)).task

        assertEquals(edited.copy(completedAt = clock.now, updatedAt = clock.now), completed)
        assertEquals("New title", completed.title)
        assertEquals("new notes", completed.notes)
        assertEquals(TestCategories.EVENTS.id, completed.categoryId)
        assertEquals(otherWeek, completed.weekStart)
    }

    // Delete

    @Test
    fun deleteRemovesTask() = runTest {
        val doomed = create(draft(title = "Doomed"))
        val kept = create(draft(title = "Kept"))

        assertEquals(TaskDeleted(doomed.id), repository.deleteTask(doomed.id))
        assertNull(repository.getTask(doomed.id))
        assertEquals(listOf(kept), snapshot(week))
    }

    @Test
    fun deleteMissingReturnsNotFound() = runTest {
        val missing = TaskId.random()
        assertEquals(TaskNotFound(missing), repository.deleteTask(missing))

        val task = create()
        assertEquals(TaskDeleted(task.id), repository.deleteTask(task.id))
        assertEquals(TaskNotFound(task.id), repository.deleteTask(task.id))
    }

    // Observe

    @Test
    fun observeWeekEmitsSavedChanges() = runTest {
        val recorder = FlowRecorder(backgroundScope, repository.observeWeek(week))
        recorder.awaitMatching { it.isEmpty() }

        val first = create(draft(title = "First", categoryId = TestCategories.WORK_TASKS.id.value))
        recorder.awaitMatching { it == listOf(first) }

        clock.advanceBy(1.minutes)
        val second = create(draft(title = "Second", categoryId = TestCategories.WORK_TASKS.id.value))
        // Two unfinished undated Medium tasks: the plan order puts the lower id first (V2 U1), not the older one.
        recorder.awaitMatching { it == listOf(first, second).sortedBy { task -> task.id.value } }

        clock.advanceBy(1.minutes)
        val editedFirst = assertIs<TaskUpdated>(
            repository.editTask(first.id, draft(title = "First, edited", categoryId = TestCategories.WORK_TASKS.id.value), today = clock.today()),
        ).task
        recorder.awaitMatching { it == listOf(editedFirst, second).sortedBy { task -> task.id.value } }

        clock.advanceBy(1.minutes)
        val completedFirst = assertIs<TaskUpdated>(repository.completeTask(first.id)).task
        recorder.awaitMatching { it == listOf(second, completedFirst) }

        assertEquals(TaskDeleted(second.id), repository.deleteTask(second.id))
        recorder.awaitMatching { it == listOf(completedFirst) }
        recorder.cancel()
    }

    @Test
    fun observeWeekReturnsStableOrder() = runTest {
        val ids = ArrayDeque(
            listOf(
                "00000000-0000-4000-8000-000000000001",
                "00000000-0000-4000-8000-000000000005",
                "00000000-0000-4000-8000-000000000002",
                "00000000-0000-4000-8000-000000000004",
                "00000000-0000-4000-8000-000000000003",
            ).map(::TaskId),
        )
        suspend fun add(categoryId: String) =
            assertIs<TaskCreated>(repository.createTask(draft(categoryId = categoryId), clock.today(), ids.removeFirst())).task.id

        // All tasks share one createdAt. The incomplete work pair is inserted in reverse ID order (5 before 3),
        // so only the ID tie-breaker can put work3 first.
        val fitness1 = add(TestCategories.FITNESS.id.value)
        val work5 = add(TestCategories.WORK_TASKS.id.value)
        val work2 = add(TestCategories.WORK_TASKS.id.value)
        val events4 = add(TestCategories.EVENTS.id.value)
        val work3 = add(TestCategories.WORK_TASKS.id.value)
        assertIs<TaskUpdated>(repository.completeTask(work2))

        // Category display order: Work Tasks, Personal Development, Fitness, Events, Shopping, Random.
        val expected = listOf(work3, work5, work2, fitness1, events4)
        assertEquals(expected, snapshot(week).map { it.id })
        // A second, independent read returns the same order.
        assertEquals(expected, snapshot(week).map { it.id })
    }

    @Test
    fun observeWeekExcludesOtherWeeks() = runTest {
        val inWeek = create(draft(title = "This week"))
        create(draft(title = "Next week", weekStart = week.next()))
        create(draft(title = "Last week", weekStart = week.previous()))

        assertEquals(listOf(inWeek), snapshot(week))
    }

    // Clock and timezone

    @Test
    fun taskStaysInAssignedWeekWhenClockAndTimeZoneChange() = runTest {
        clock.now = Instant.parse("2026-12-06T12:00:00Z")
        val assigned = WeekStart.current(clock, TimeZone.of("Pacific/Kiritimati"))
        assertEquals(LocalDate.parse("2026-12-07"), assigned.date)
        val task = create(draft(weekStart = assigned))

        val originalDefault = java.util.TimeZone.getDefault()
        try {
            val pagoPago = TimeZone.of("Pacific/Pago_Pago")
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Pacific/Pago_Pago"))
            assertEquals(LocalDate.parse("2026-11-30"), WeekStart.current(clock, pagoPago).date)
            assertTaskStaysIn(assigned, task, pagoPago)

            clock.advanceBy(21.days)
            assertTaskStaysIn(assigned, task, pagoPago)
        } finally {
            java.util.TimeZone.setDefault(originalDefault)
        }
    }

    private suspend fun assertTaskStaysIn(assigned: WeekStart, task: Task, zone: TimeZone) {
        val current = WeekStart.current(clock, zone)
        assertNotEquals(assigned, current)
        assertEquals(assigned, repository.getTask(task.id)?.weekStart)
        assertEquals(listOf(task), snapshot(assigned))
        assertTrue(snapshot(current).none { it.id == task.id })
    }
}
