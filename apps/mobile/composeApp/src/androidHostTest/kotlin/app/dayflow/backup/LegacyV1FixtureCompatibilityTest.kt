package app.dayflow.backup

import app.dayflow.data.CategorySeed
import app.dayflow.data.RoomBackupStore
import app.dayflow.data.RoomEditorDraftStore
import app.dayflow.data.TaskRepository
import app.dayflow.data.TestDatabases
import app.dayflow.task.TaskId
import app.dayflow.task.TaskPriority
import app.dayflow.task.WeekStart
import app.dayflow.testing.TestClock
import app.dayflow.testing.TestCategories
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Instant
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The committed fixture's path under the module and on the test classpath. */
private const val FIXTURE_RESOURCE = "backup/provisional-v1-populated.json"

/** The SHA-256 of the committed legacy bytes (`-text`, so byte-exact on every checkout); they must never change. */
private const val FIXTURE_SHA256 = "bef9a544cf6b1f6d96539db8baace1eb71aa255f5bfb882486195dc96df18f62"

/**
 * The legacy version 1 fixture (D-146, AC-BR7). `provisional-v1-populated.json` is committed bytes written by the
 * provisional f23d50b build and is never regenerated: this build writes version 2 only. The test decodes that file
 * with the frozen version 1 classes, upgrades it ([upgradeV1]: the six default categories timestamped with the file's
 * `createdAt`, no collapsed rows, no preferences, no goals) and restores it into a database the app's read paths accept.
 */
@RunWith(RobolectricTestRunner::class)
class LegacyV1FixtureCompatibilityTest {
    private val databases = TestDatabases()

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private fun committedBytes(): ByteArray =
        assertNotNull(javaClass.classLoader?.getResourceAsStream(FIXTURE_RESOURCE), "$FIXTURE_RESOURCE is committed")
            .use { it.readBytes() }

    private fun decoded() = assertIs<BackupDecodeResult.Decoded>(BackupCodec.decode(committedBytes(), Sha256BackupDigest))

    @Test
    fun theCommittedFixtureBytesArePinned() {
        val sha = java.security.MessageDigest.getInstance("SHA-256").digest(committedBytes()).joinToString("") { "%02x".format(it) }
        assertEquals(FIXTURE_SHA256, sha)
    }

    @Test
    fun theCommittedFixtureDecodesWithItsFixedValues() {
        val decoded = decoded()
        assertEquals(fixtureMetadata, decoded.metadata)
        val snapshot = decoded.snapshot
        assertEquals(fixtureSnapshot(), snapshot)

        assertEquals(listOf("fx-task-1", "fx-task-2", "fx-task-3", "fx-task-4", "fx-task-5"), snapshot.tasks.map { it.id })
        val series = snapshot.taskSeries.single()
        assertEquals("fx-series-1", series.id)
        assertEquals("2026-12-27", series.generatedThrough)
        assertEquals(6, series.endCount)
        assertEquals("Café ☕ with Zoë — 日本語 🎉", snapshot.tasks.single { it.id == "fx-task-3" }.title)
        assertEquals("fx-task-deleted", snapshot.listItems.single { it.id == "fx-item-2" }.linkedTaskId)
        assertEquals("shopping", snapshot.lists.single { it.id == "fx-list-2" }.kind)
        assertEquals(listOf("fx-trip-1"), snapshot.legacyChecklistTrips.map { it.id })
        assertEquals("fx-trip-gone", snapshot.legacyChecklistTripItems.single { it.id == "fx-trip-item-orphan" }.tripId)
        val draft = assertNotNull(snapshot.editorDraft.draft)
        assertEquals("fx-task-3", draft.targetTaskId)
        assertNull(draft.priority, "a version 9 style draft")
        assertEquals(2, snapshot.editorDraft.items.size)
        assertEquals(1, snapshot.editorDraft.removedItems.size)
        assertEquals(listOf(DeliveredMark("fx-task-1", "2026-12-07T18:00")), snapshot.reminderDelivery)
        assertEquals(
            BackupCounts(
                tasks = 5, completedTasks = 1, repeatingSeries = 1, subtasks = 4, lists = 3, listItems = 4,
                tasksWithReminders = 2, hasDraft = true, categories = 6, goals = 0,
            ),
            assertIs<BackupValidation.Valid>(validateBackup(snapshot)).counts,
        )
    }

    @Test
    fun theCommittedFixtureRestoresIntoADatabaseTheAppReads() = runBlocking<Unit> {
        val database = databases.open(databases.newName())
        val snapshot = decoded().snapshot
        RoomBackupStore(database).replaceAll(snapshot, 1L)

        assertEquals(snapshot.copy(reminderDelivery = emptyList()), RoomBackupStore(database).readSnapshot())
        assertEquals(CategorySeed.defaults.map { it.first }, snapshot.categories.map { it.id })
        val tasks = TaskRepository(database, TestClock(Instant.parse("2026-12-13T12:00:00Z")))
        val planned = assertNotNull(tasks.getTask(TaskId("fx-task-3")))
        assertEquals(TestCategories.EVENTS.id, planned.categoryId)
        assertEquals(TaskPriority.LOW, planned.priority)
        assertEquals(LocalDateTime(2026, 12, 9, 14, 0), planned.reminderAt)
        val legacy = assertNotNull(tasks.getTask(TaskId("fx-task-5")))
        assertEquals(WeekStart.containing(LocalDate(2026, 12, 7)), legacy.weekStart, "a non-Monday week is normalized")
        assertEquals(LocalDate(2026, 12, 14), tasks.getTask(TaskId("fx-task-2"))?.occurrence?.occurrenceDate)
        assertEquals(listOf("fx-task-2", "fx-task-3"), tasks.reminderCandidates().map { it.id.value }.sorted())
        val draft = assertNotNull(RoomEditorDraftStore(database).load())
        assertEquals(2, draft.items.size)
        assertEquals(1, draft.removedItems.size)
        assertNull(draft.priority)
    }

}

internal val fixtureMetadata = BackupMetadata(
    formatVersion = 1,
    provisional = true,
    createdAt = Instant.parse("2026-12-13T12:00:00Z"),
    appVersion = BackupAppVersion("provisional-fixture", 0),
    roomSchemaVersion = 11,
)

/**
 * The fixture's data: a weekly checklist series with a reminder template, an "After 6" end and a deleted occurrence
 * (2026-12-21, kept deleted by `generatedThrough`), a completed occurrence with a delivered mark, a planned task with
 * non-ASCII and emoji text, a Backlog task, a legacy non-Monday week, Lists with a scheduled item, a dangling link, a
 * legacy `shopping` list and a checklist template, legacy trip rows with an orphan, and a version 9 style draft with
 * items and a removed subtask.
 */
internal fun fixtureSnapshot(): BackupSnapshot {
    val created = 1_796_000_000_000L
    fun task(
        id: String,
        title: String,
        categoryId: String,
        weekStart: String?,
        dueDate: String? = null,
        seriesId: String? = null,
        occurrenceDate: String? = null,
        reminderAt: String? = null,
        completedAt: Long? = null,
        contentMode: String = "notes",
        priority: String = "medium",
        notes: String? = null,
        plannedTime: String? = null,
    ) = TaskRecord(
        id, title, categoryId, notes, weekStart, created, created + 1, completedAt, dueDate, seriesId, occurrenceDate,
        reminderAt, null, contentMode, priority, plannedTime, goalId = null,
    )
    return BackupSnapshot(
        tasks = listOf(
            task(
                "fx-task-1", "Gym 💪", "fitness", "2026-12-07", "2026-12-07", "fx-series-1", "2026-12-07",
                "2026-12-07T18:00", completedAt = created + 100, contentMode = "checklist", priority = "high",
            ),
            task(
                "fx-task-2", "Gym 💪", "fitness", "2026-12-14", "2026-12-14", "fx-series-1", "2026-12-14",
                "2026-12-14T18:00", contentMode = "checklist", priority = "high",
            ),
            task(
                "fx-task-3", "Café ☕ with Zoë — 日本語 🎉", "events", "2026-12-07", "2026-12-09",
                reminderAt = "2026-12-09T14:00", priority = "low", notes = "Ünïcödé notes 👍\nsecond line",
                plannedTime = "14:30",
            ),
            task("fx-task-4", "Backlog idea", "random", null),
            task("fx-task-5", "Legacy Wednesday week", "personal_development", "2026-12-09"),
        ),
        taskSeries = listOf(
            SeriesRecord(
                id = "fx-series-1", chainId = "fx-series-1", title = "Gym 💪", categoryId = "fitness", notes = null,
                repeatRule = "weekly", anchorDate = "2026-12-07", startDate = "2026-12-07", untilDate = "2027-01-11",
                generatedThrough = "2026-12-27", createdAt = created, updatedAt = created + 1, reminderOffsetDays = 0,
                reminderTime = "18:00", contentMode = "checklist", weekdays = null, dueOffsetDays = 0,
                priority = "high", plannedTime = null, endCount = 6,
            ),
        ),
        taskChecklistItems = listOf(
            TaskChecklistItemRecord("fx-sub-1", "fx-task-1", "Warm-up", 0, created + 100, true, null, null, created, created),
            TaskChecklistItemRecord("fx-sub-2", "fx-task-1", "Stretch", 1, created + 50, false, "fx-list-3", "fx-item-4", created, created),
            TaskChecklistItemRecord("fx-sub-3", "fx-task-2", "Warm-up", 0, null, false, null, null, created, created),
            TaskChecklistItemRecord("fx-sub-4", "fx-task-2", "Stretch", 1, null, false, "fx-list-3", "fx-item-4", created, created),
        ),
        seriesChecklistItems = listOf(
            SeriesChecklistItemRecord("fx-tpl-1", "fx-series-1", "Warm-up", 0, null, null, created, created),
            SeriesChecklistItemRecord("fx-tpl-2", "fx-series-1", "Stretch", 1, "fx-list-3", "fx-item-4", created, created),
        ),
        lists = listOf(
            ListRecord("fx-list-1", "Errands ✉️", "list", created, created),
            ListRecord("fx-list-2", "Groceries 🛒", "shopping", created, created),
            ListRecord("fx-list-3", "Gym template", "checklist", created, created),
        ),
        listItems = listOf(
            ListItemRecord("fx-item-1", "fx-list-1", "Book café", 0, null, "fx-task-3", created, created),
            ListItemRecord("fx-item-2", "fx-list-1", "Deleted task's item", 1, null, "fx-task-deleted", created, created),
            ListItemRecord("fx-item-3", "fx-list-1", "Post office", 2, created + 5, null, created, created),
            ListItemRecord("fx-item-4", "fx-list-3", "Stretch", 0, null, null, created, created),
        ),
        legacyChecklistTrips = listOf(TripRecord("fx-trip-1", "fx-list-2", "in_progress", created, created)),
        legacyChecklistTripItems = listOf(
            TripItemRecord("fx-trip-item-1", "fx-trip-1", null, "Milk 🥛", 0, false, created + 7),
            TripItemRecord("fx-trip-item-orphan", "fx-trip-gone", "fx-gone-item", "Bread", 1, true, null),
        ),
        editorDraft = EditorDraftSection(
            draft = DraftRecord(
                id = 1, targetTaskId = "fx-task-3", newTaskId = null, editorReturn = "week", detailReturn = "week",
                listId = null, tab = "week", viewedWeek = "2026-12-07", title = "Café ☕ edited", categoryId = "events",
                notes = "", contentMode = "checklist", weekStart = "2026-12-07", dueDate = "2026-12-09",
                repeatRule = null, weekdays = null, reminderAt = "2026-12-09T14:00", moreExpanded = true,
                initialCategoryId = "events", initialWeekStart = "2026-12-07", updatedAt = created + 9,
                checklistPending = false, priority = null, plannedTime = null, repeatEnd = null, repeatUntil = null,
                repeatCount = null, convertItemId = null, convertTaskId = null, goalId = null,
            ),
            items = listOf(
                DraftItemRecord("fx-draft-1", 0, "Reserve a table 🍽️", null, null),
                DraftItemRecord("fx-draft-2", 1, "Stretch", "fx-list-3", "fx-item-4"),
            ),
            removedItems = listOf(DraftRemovedItemRecord("fx-draft-removed", 0, 1, "Old step", null, null)),
        ),
        reminderDelivery = listOf(DeliveredMark("fx-task-1", "2026-12-07T18:00")),
        // What upgradeV1 supplies for a version 1 file.
        categories = CategorySeed.defaults.mapIndexed { position, (id, name, icon) ->
            val stamp = fixtureMetadata.createdAt.toEpochMilliseconds()
            CategoryRecord(id, name, icon.key, position, stamp, stamp)
        },
        collapsedCategories = emptyList(),
        appPreferences = emptyList(),
        goals = emptyList(),
    )
}
