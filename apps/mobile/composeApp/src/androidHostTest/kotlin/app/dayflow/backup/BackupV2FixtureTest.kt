package app.dayflow.backup

import app.dayflow.data.DataEpochCounter
import app.dayflow.data.DayflowDatabase
import app.dayflow.data.GoalRepository
import app.dayflow.data.RoomBackupStore
import app.dayflow.data.RoomEditorDraftStore
import app.dayflow.data.RoomPlannerPreferences
import app.dayflow.data.TaskRepository
import app.dayflow.data.TestDatabases
import app.dayflow.goals.GoalId
import app.dayflow.reminder.NotificationAccess
import app.dayflow.task.CategoryId
import app.dayflow.task.CompletionFilter
import app.dayflow.task.PlannedDayFilter
import app.dayflow.task.SchedulingFilter
import app.dayflow.task.TaskSearchQuery
import app.dayflow.task.categoryNameKey
import app.dayflow.task.searchKey
import app.dayflow.testing.TestClock
import java.security.MessageDigest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalDate
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private const val V2_FIXTURE_RESOURCE = "backup/backup-v2-populated.json"

/** The SHA-256 of the committed version 2 fixture's bytes: a changed file must be a deliberate, reviewed change. */
private const val V2_FIXTURE_SHA256 = "7e2208a470c6254514de24876172221a7f18166ab0fb345755619fad0e868ce0"

/**
 * The frozen version 2 fixture (request section 4, AC-BR7; post-v2 smoke fixes AC3.6): representative data from every
 * supported feature ([v2FixtureSnapshot]), committed as bytes (`-text` in `.gitattributes`, so every checkout is
 * byte-exact) and pinned by SHA-256. This build writes version 3, so the file is never regenerated (the encoder check
 * and the generator moved to [BackupV3FixtureTest]). It must decode through the frozen `backup/v2` classes to the same
 * snapshot with every category Plum, validate, and restore into a database whose rows, rebuilt keys, search,
 * preferences, draft and goal progress the app reads as expected.
 */
@RunWith(RobolectricTestRunner::class)
class BackupV2FixtureTest {
    private val databases = TestDatabases()
    private val clock = TestClock(Instant.parse("2026-12-14T09:00:00Z"))

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private fun committedBytes(): ByteArray =
        assertNotNull(javaClass.classLoader?.getResourceAsStream(V2_FIXTURE_RESOURCE), "$V2_FIXTURE_RESOURCE is committed")
            .use { it.readBytes() }

    private suspend fun restored() = databases.open(databases.newName()).also { database ->
        val decoded = assertIs<BackupDecodeResult.Decoded>(BackupCodec.decode(committedBytes(), Sha256BackupDigest))
        RoomBackupStore(database).replaceAll(decoded.snapshot, 1L)
    }

    @Test
    fun theCommittedFixtureIsPinned() {
        val sha = MessageDigest.getInstance("SHA-256").digest(committedBytes()).joinToString("") { "%02x".format(it) }
        assertEquals(V2_FIXTURE_SHA256, sha)
    }

    /**
     * AC3.6: the committed version 2 payload has no category `color`, so under the version 3 classes it fails the shape
     * check; only the version dispatch (frozen `backup/v2` classes, then `upgradeV2`) accepts it. The envelope's
     * version is relabelled to 3; the payload and its digest are the committed ones.
     */
    @Test
    fun theVersion2PayloadFailsTheVersion3Shape() {
        val text = committedBytes().decodeToString()
        assertTrue("\"formatVersion\": 2," in text)
        val relabelled = text.replaceFirst("\"formatVersion\": 2,", "\"formatVersion\": 3,").encodeToByteArray()
        val failed = assertIs<BackupDecodeResult.Failed>(BackupCodec.decode(relabelled, Sha256BackupDigest))
        assertEquals(BackupProblem.InvalidContent("categories", "sections.categories.[0].color: missing key"), failed.problem)
    }

    @Test
    fun theCommittedFixtureDecodesValidatesAndRestoresRowForRow() = runBlocking<Unit> {
        withTimeout(30.seconds) {
            val decoded = assertIs<BackupDecodeResult.Decoded>(BackupCodec.decode(committedBytes(), Sha256BackupDigest))
            assertEquals(v2FixtureMetadata, decoded.metadata)
            // The file's weekly series has a repeat count (4) but no until date; decoding recovers the until date
            // from the anchor (the 4th weekly date from 2026-12-09), as the app itself stores counted series.
            val literal = v2FixtureSnapshot()
            assertEquals(null, literal.taskSeries.single { it.id == "v2-series-weekly" }.untilDate, "the file omits it")
            val expected = literal.copy(
                taskSeries = literal.taskSeries.map {
                    if (it.id == "v2-series-weekly") it.copy(untilDate = "2026-12-30") else it
                },
            )
            assertEquals(expected, decoded.snapshot)
            assertTrue(decoded.snapshot.categories.all { it.color == "plum" }, "a version 2 file restores every category as Plum")
            assertIs<BackupValidation.Valid>(validateBackup(decoded.snapshot))

            val database = restored()
            assertEquals(decoded.snapshot.copy(reminderDelivery = emptyList()), RoomBackupStore(database).readSnapshot())
        }
    }

    @Test
    fun theRestoreRebuildsTheDerivedKeys() = runBlocking<Unit> {
        withTimeout(30.seconds) {
            val dump = restored().tableDump()
            val planned = dump.getValue("tasks").single { it.startsWith("id=v2-task-planned,") }
            assertTrue(planned.contains("title_key=${searchKey("Среща с екипа")},"), planned)
            assertTrue(planned.contains("notes_key=${searchKey("Бележки за срещата\nвтори ред")},"), planned)
            val backlog = dump.getValue("tasks").single { it.startsWith("id=v2-task-backlog,") }
            assertTrue(backlog.contains("notes_key=${searchKey("Нещо за планините")},"), backlog)
            val categories = dump.getValue("categories")
            assertTrue(categories.single { it.startsWith("id=v2-cat-health,") }.contains("name_key=${categoryNameKey("Здраве")}"))
            assertTrue(categories.single { it.startsWith("id=work_tasks,") }.contains("name_key=${categoryNameKey("Работа и проекти")}"))
        }
    }

    @Test
    fun theAppReadsTheRestoredSearchPreferencesAndDraft() = runBlocking<Unit> {
        withTimeout(30.seconds) {
            val database = restored()
            val tasks = TaskRepository(database, clock)
            suspend fun ids(text: String) = tasks.observeSearch(
                TaskSearchQuery(text, emptySet(), emptySet(), CompletionFilter.ALL, SchedulingFilter.All, PlannedDayFilter.ANY),
            ).first().tasks.map { it.id.value }.toSet()
            assertEquals(setOf("v2-task-planned"), ids("СРЕЩА"))
            assertEquals(setOf("v2-task-planned"), ids("втори ред"))
            assertEquals(setOf("v2-occ-days-1", "v2-occ-days-3"), ids("йога"))

            val preferences = RoomPlannerPreferences(database)
            assertFalse(preferences.observeShowCompleted().first(), "Show completed is off")
            assertEquals(setOf(CategoryId("events")), preferences.observeCollapsedCategories().first())
            assertNotNull(RoomEditorDraftStore(database).load(), "the draft is readable")
        }
    }

    @Test
    fun goalProgressIsComputedFromTheRestoredRows() = runBlocking<Unit> {
        withTimeout(30.seconds) {
            val goals = GoalRepository(restored(), clock).observeGoals().first().associateBy { it.goal.id.value }

            val km = goals.getValue("v2-goal-km")
            assertEquals(450L, km.progress.current.hundredths, "4.50")
            assertEquals(1_025L, km.progress.target.hundredths, "10.25")
            assertEquals("km", km.goal.unit)
            assertFalse(km.progress.isReached)

            val over = goals.getValue("v2-goal-over")
            assertEquals(1_250L, over.progress.current.hundredths)
            assertEquals(100, over.progress.percent, "the bar caps at 100%")
            assertTrue(over.progress.isReached)

            val done = goals.getValue("v2-goal-done")
            assertEquals(5, done.linkedCount)
            assertEquals(4, done.completedCount, "incl. a task hidden by Show completed off, a completed parent and an occurrence")
            assertEquals(400L, done.progress.current.hundredths, "4 / 3")
            assertEquals(300L, done.progress.target.hundredths)
            assertTrue(done.progress.isReached)

            val legacy = goals.getValue("v2-goal-legacy")
            assertEquals(1, legacy.linkedCount, "a recurring occurrence")
            assertEquals(0L, legacy.progress.current.hundredths, "counted from links, not the kept numeric current")
            assertEquals(450L, legacy.goal.current.hundredths)
            assertEquals("km", legacy.goal.unit)
        }
    }

    /**
     * A draft whose goal is gone is a soft link (AC-BR5): the file validates, restores as stored and the draft loads
     * with the stale goal id kept. The planner then shows and saves None for it
     * (`WeeklyPlannerEditorGoalTest.deletedGoalDraftSavesNone`).
     */
    @Test
    fun aDraftWithAStaleGoalIdRestores() = runBlocking<Unit> {
        withTimeout(30.seconds) {
            val fixture = v2FixtureSnapshot()
            val stale = fixture.copy(editorDraft = fixture.editorDraft.copy(draft = fixture.editorDraft.draft?.copy(goalId = "v2-goal-gone")))
            assertIs<BackupValidation.Valid>(validateBackup(stale))

            val database = databases.open(databases.newName())
            RoomBackupStore(database).replaceAll(stale, 1L)

            assertEquals("v2-goal-gone", RoomBackupStore(database).readSnapshot().editorDraft.draft?.goalId)
            val draft = assertNotNull(RoomEditorDraftStore(database).load(), "the draft still loads")
            assertEquals(GoalId("v2-goal-gone"), draft.goalId, "the store keeps the stale goal as stored")
            assertEquals(null, GoalRepository(database, clock).observeGoals().first().find { it.goal.id == GoalId("v2-goal-gone") })
        }
    }

    private val epoch = DataEpochCounter()
    private val io = InMemoryBackupFileIo()
    private val file = BackupFileHandle("content://test/backup.json")

    /** Commits the replacement and reports reminders as done: these cases are about the data, not reminders. */
    private class Platform : BackupPlatform {
        override val appVersion = BackupAppVersion("test", 1)
        override suspend fun deliveredMarks(): List<DeliveredMark> = emptyList()
        override suspend fun replaceData(
            restoreId: Long,
            restoredDelivered: List<DeliveredMark>,
            commit: suspend () -> Unit,
        ): ReminderSync {
            commit()
            return ReminderSync.Done
        }
        override suspend fun remindersExpected(): Boolean = false
        override fun log(message: String, error: Throwable?) = Unit
    }

    private fun controller(database: DayflowDatabase) = BackupController(
        RoomBackupStore(database, epoch), io, Sha256BackupDigest, Platform(), RestoreCoordinator(epoch.value, clock), clock,
        Dispatchers.Default,
    )

    /**
     * Owner case (F001-3): the committed file's weekly series ends after 4 occurrences but stores no until date. Loading
     * it through the controller recovers the until date, so after restoring, generating further weeks adds none past
     * the 4th date.
     */
    @Test
    fun frozenV2CountedSeriesStopsAfterFourOccurrences() = runBlocking<Unit> {
        withTimeout(30.seconds) {
            val db = databases.open(databases.newName())
            val ctrl = controller(db)
            io.files[file.value] = committedBytes()
            val checked = assertIs<LoadOutcome.Loaded>(ctrl.load(file))
            val series = checked.snapshot.taskSeries.single { it.id == "v2-series-weekly" }
            assertEquals(4, series.endCount)
            assertIs<RestoreOutcome.Restored>(ctrl.restore(checked, { NotificationAccess.Allowed }))
            val repository = TaskRepository(db, clock, epoch = epoch)
            repository.prepareOccurrences(LocalDate.parse("2026-12-14"), LocalDate.parse("2027-01-06"))
            val dates = db.backupDao().tasks().filter { it.seriesId == series.id }.mapNotNull { it.occurrenceDate }.sorted()
            assertEquals(
                listOf("2026-12-09", "2026-12-16", "2026-12-23", "2026-12-30"),
                dates,
                "count=${series.endCount} until=${series.untilDate}",
            )
        }
    }

    /** Owner case (F001-3): a repeat count outside 1..999 in an otherwise valid, correctly signed file never reaches the preview. */
    @Test
    fun outOfRangeRepeatCountsAreRejectedBeforePreview() = runBlocking<Unit> {
        withTimeout(30.seconds) {
            val ctrl = controller(databases.open(databases.newName()))
            val reference = v2FixtureSnapshot()
            val accepted = listOf(0, -1, 1000).filter { invalidCount ->
                val bad = reference.copy(
                    taskSeries = reference.taskSeries.map {
                        if (it.id == "v2-series-weekly") it.copy(endCount = invalidCount, untilDate = "2026-12-30") else it
                    },
                )
                io.files[file.value] = BackupCodec.encode(bad, testMetadata, Sha256BackupDigest)
                ctrl.load(file) is LoadOutcome.Loaded
            }
            assertTrue(accepted.isEmpty(), "Out-of-range repeat counts accepted: $accepted")
        }
    }
}

internal val v2FixtureMetadata = BackupMetadata(
    formatVersion = 2,
    provisional = false,
    createdAt = Instant.parse("2026-12-14T09:00:00Z"),
    appVersion = BackupAppVersion("v2-fixture", 0),
    roomSchemaVersion = 13,
)

/**
 * Representative data from every supported feature: planned days and times; all three priorities; a Backlog task; a
 * reopened task; Daily (end date, reminder template, plan time, series subtasks), Once per week (end after 4) and
 * Choose days (end date, a reminder the evening before, a deleted occurrence) repeats; subtasks with positions, ticks
 * and template provenance; a completed parent with open subtasks; a future reminder and delivered marks; lists with a
 * linked (imported) item, a checked item and a dangling link, a checklist template and a legacy shopping list with
 * trips; default, renamed, reordered and user categories (Cyrillic); a collapsed category; Show completed off; numeric
 * goals at 4.50 / 10.25 km and above 100%; a completed-tasks goal at 4 / 3 (incl. a completed task hidden by Show
 * completed off, a completed parent with open subtasks and a completed occurrence); a linked-tasks goal that kept an old
 * numeric current and unit, linked from a recurring occurrence; a draft with a user category, a goal, subtasks and a
 * removed subtask; Bulgarian titles and notes.
 */
internal fun v2FixtureSnapshot(): BackupSnapshot {
    val c = 1_797_000_000_000L
    fun task(
        id: String,
        title: String,
        categoryId: String,
        weekStart: String?,
        dueDate: String? = null,
        notes: String? = null,
        completedAt: Long? = null,
        reminderAt: String? = null,
        reopenedAt: Long? = null,
        contentMode: String = "notes",
        priority: String = "medium",
        plannedTime: String? = null,
        goalId: String? = null,
        seriesId: String? = null,
        occurrenceDate: String? = null,
    ) = TaskRecord(
        id, title, categoryId, notes, weekStart, c, c + 1, completedAt, dueDate, seriesId, occurrenceDate, reminderAt,
        reopenedAt, contentMode, priority, plannedTime, goalId,
    )
    fun daily(n: Int, date: String, completedAt: Long? = null, goalId: String? = null) = task(
        "v2-occ-daily-$n", "Сутрешно бягане", "fitness", "2026-12-07", date, notes = "Бавно темпо",
        completedAt = completedAt, reminderAt = "${date}T07:30", contentMode = "checklist", priority = "high",
        plannedTime = "07:00", goalId = goalId, seriesId = "v2-series-daily", occurrenceDate = date,
    )
    fun series(
        id: String,
        title: String,
        categoryId: String,
        repeatRule: String,
        anchor: String,
        generatedThrough: String,
        until: String? = null,
        endCount: Int? = null,
        weekdays: String? = null,
        reminderOffsetDays: Int? = null,
        reminderTime: String? = null,
        contentMode: String = "notes",
        priority: String = "medium",
        plannedTime: String? = null,
        notes: String? = null,
    ) = SeriesRecord(
        id, id, title, categoryId, notes, repeatRule, anchor, anchor, until, generatedThrough, c, c + 1,
        reminderOffsetDays, reminderTime, contentMode, weekdays, 0, priority, plannedTime, endCount,
    )
    return BackupSnapshot(
        tasks = listOf(
            daily(1, "2026-12-07", completedAt = c + 100, goalId = "v2-goal-done"),
            daily(2, "2026-12-08", goalId = "v2-goal-legacy"),
            daily(3, "2026-12-09"),
            task(
                "v2-occ-days-1", "Йога", "v2-cat-health", "2026-12-07", "2026-12-07", reminderAt = "2026-12-06T20:00",
                priority = "low", seriesId = "v2-series-days", occurrenceDate = "2026-12-07",
            ),
            task(
                "v2-occ-days-3", "Йога", "v2-cat-health", "2026-12-07", "2026-12-11", reminderAt = "2026-12-10T20:00",
                priority = "low", seriesId = "v2-series-days", occurrenceDate = "2026-12-11",
            ),
            task(
                "v2-occ-weekly-1", "Седмичен преглед", "v2-cat-reading", "2026-12-07", "2026-12-09",
                seriesId = "v2-series-weekly", occurrenceDate = "2026-12-09",
            ),
            task(
                "v2-occ-weekly-2", "Седмичен преглед", "v2-cat-reading", "2026-12-14", "2026-12-16",
                seriesId = "v2-series-weekly", occurrenceDate = "2026-12-16",
            ),
            task("v2-task-backlog", "Идея за книга", "v2-cat-health", null, notes = "Нещо за планините"),
            task(
                "v2-task-delivered", "Обади се на мама", "personal_development", "2026-12-07", "2026-12-10",
                reminderAt = "2026-12-10T08:00",
            ),
            task(
                "v2-task-hidden", "Прочетена глава", "v2-cat-reading", "2026-12-07", completedAt = c + 70,
                goalId = "v2-goal-done",
            ),
            task("v2-task-imported", "Купи марки", "random", "2026-12-14"),
            task(
                "v2-task-low", "Подарък за рожден ден", "events", "2026-12-07", "2026-12-10", completedAt = c + 60,
                priority = "low", goalId = "v2-goal-done",
            ),
            task(
                "v2-task-parent", "Пазаруване за седмицата", "shopping", "2026-12-07", completedAt = c + 50,
                contentMode = "checklist", goalId = "v2-goal-done",
            ),
            task(
                "v2-task-planned", "Среща с екипа", "work_tasks", "2026-12-14", "2026-12-15",
                notes = "Бележки за срещата\nвтори ред", reminderAt = "2026-12-15T10:00", priority = "high",
                plannedTime = "10:30", goalId = "v2-goal-done",
            ),
            task("v2-task-reopened", "Поправи колелото", "random", "2026-12-07", reopenedAt = c + 80),
        ),
        taskSeries = listOf(
            series(
                "v2-series-daily", "Сутрешно бягане", "fitness", "daily", "2026-12-07", "2026-12-09",
                until = "2027-01-31", reminderOffsetDays = 0, reminderTime = "07:30", contentMode = "checklist",
                priority = "high", plannedTime = "07:00", notes = "Бавно темпо",
            ),
            series(
                "v2-series-days", "Йога", "v2-cat-health", "weekdays", "2026-12-07", "2026-12-11",
                until = "2026-12-31", weekdays = "1,3,5", reminderOffsetDays = -1, reminderTime = "20:00", priority = "low",
            ),
            series(
                "v2-series-weekly", "Седмичен преглед", "v2-cat-reading", "weekly", "2026-12-09", "2026-12-16",
                endCount = 4,
            ),
        ),
        taskChecklistItems = listOf(
            TaskChecklistItemRecord("v2-sub-d1-1", "v2-occ-daily-1", "Загрявка", 0, c + 100, true, null, null, c, c),
            TaskChecklistItemRecord(
                "v2-sub-d1-2", "v2-occ-daily-1", "Разтягане", 1, c + 100, true, "v2-list-template", "v2-item-tpl-2", c, c,
            ),
            TaskChecklistItemRecord("v2-sub-p-1", "v2-task-parent", "Мляко", 0, null, false, null, null, c, c),
            TaskChecklistItemRecord(
                "v2-sub-p-2", "v2-task-parent", "Хляб", 1, null, false, "v2-list-template", "v2-item-tpl-1", c, c,
            ),
            TaskChecklistItemRecord("v2-sub-p-3", "v2-task-parent", "Яйца", 2, c + 40, false, null, null, c, c),
        ),
        seriesChecklistItems = listOf(
            SeriesChecklistItemRecord("v2-tpl-1", "v2-series-daily", "Загрявка", 0, null, null, c, c),
            SeriesChecklistItemRecord("v2-tpl-2", "v2-series-daily", "Разтягане", 1, "v2-list-template", "v2-item-tpl-2", c, c),
        ),
        lists = listOf(
            ListRecord("v2-list-errands", "Задачи навън", "list", c, c),
            ListRecord("v2-list-shopping", "Groceries 🛒", "shopping", c, c),
            ListRecord("v2-list-template", "Пазаруване", "checklist", c, c),
        ),
        listItems = listOf(
            ListItemRecord("v2-item-e1", "v2-list-errands", "Купи марки", 0, null, "v2-task-imported", c, c),
            ListItemRecord("v2-item-e2", "v2-list-errands", "Пощата", 1, c + 5, null, c, c),
            ListItemRecord("v2-item-e3", "v2-list-errands", "Изтрита задача", 2, null, "v2-task-gone", c, c),
            ListItemRecord("v2-item-tpl-1", "v2-list-template", "Хляб", 0, null, null, c, c),
            ListItemRecord("v2-item-tpl-2", "v2-list-template", "Разтягане", 1, null, null, c, c),
        ),
        legacyChecklistTrips = listOf(TripRecord("v2-trip", "v2-list-shopping", "in_progress", c, c)),
        legacyChecklistTripItems = listOf(
            TripItemRecord("v2-trip-item", "v2-trip", null, "Мляко 🥛", 0, false, c + 7),
            TripItemRecord("v2-trip-orphan", "v2-trip-gone", "v2-gone-item", "Хляб", 1, true, null),
        ),
        editorDraft = EditorDraftSection(
            draft = DraftRecord(
                id = 1, targetTaskId = null, newTaskId = "v2-task-new", editorReturn = "week", detailReturn = null,
                listId = null, tab = "week", viewedWeek = "2026-12-14", title = "Чернова ✏️", categoryId = "v2-cat-health",
                notes = "Бележка към черновата", contentMode = "checklist", weekStart = "2026-12-14", dueDate = "2026-12-16",
                repeatRule = null, weekdays = null, reminderAt = "2026-12-16T09:00", moreExpanded = true,
                initialCategoryId = "v2-cat-health", initialWeekStart = "2026-12-14", updatedAt = c + 90,
                checklistPending = false, priority = "high", plannedTime = "09:30", repeatEnd = null, repeatUntil = null,
                repeatCount = null, convertItemId = null, convertTaskId = null, goalId = "v2-goal-km",
            ),
            items = listOf(
                DraftItemRecord("v2-draft-item-1", 0, "Първа подзадача", null, null),
                DraftItemRecord("v2-draft-item-2", 1, "Хляб", "v2-list-template", "v2-item-tpl-1"),
            ),
            removedItems = listOf(DraftRemovedItemRecord("v2-draft-removed", 0, 2, "Премахната", null, null)),
        ),
        reminderDelivery = listOf(
            DeliveredMark("v2-occ-daily-1", "2026-12-07T07:30"),
            DeliveredMark("v2-task-delivered", "2026-12-10T08:00"),
        ),
        categories = listOf(
            CategoryRecord("fitness", "Fitness", "fitness_center", 0, c, c + 10),
            CategoryRecord("work_tasks", "Работа и проекти", "work", 1, c, c + 10),
            CategoryRecord("personal_development", "Personal Development", "eco", 2, c, c + 10),
            CategoryRecord("v2-cat-health", "Здраве", "label", 3, c + 20, c + 20),
            CategoryRecord("events", "Events", "event", 4, c, c + 10),
            CategoryRecord("shopping", "Shopping", "shopping_cart", 5, c, c),
            CategoryRecord("random", "Random", "auto_awesome", 6, c, c),
            CategoryRecord("v2-cat-reading", "Reading 📚", "label", 7, c + 30, c + 30),
        ),
        collapsedCategories = listOf(CollapsedCategoryRecord("events")),
        appPreferences = listOf(AppPreferenceRecord("show_completed", "false")),
        goals = listOf(
            GoalRecord("v2-goal-done", "Завършени задачи", "linked_tasks", 300, 0, null, c, c + 1),
            GoalRecord("v2-goal-km", "Бягане", "numeric", 1_025, 450, "km", c, c + 1),
            GoalRecord("v2-goal-legacy", "Стара цел", "linked_tasks", 500, 450, "km", c, c + 1),
            GoalRecord("v2-goal-over", "Страници", "numeric", 1_000, 1_250, "страници", c, c + 1),
        ),
    )
}
