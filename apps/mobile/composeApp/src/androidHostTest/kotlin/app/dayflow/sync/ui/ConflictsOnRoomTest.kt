package app.dayflow.sync.ui

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.dayflow.backup.realTime
import app.dayflow.data.DataEpoch
import app.dayflow.data.PlannerWriter
import app.dayflow.data.TestDatabases
import app.dayflow.data.createConflictResolver
import app.dayflow.data.createDayflowStorage
import app.dayflow.data.rawRows
import app.dayflow.planner.WeekdayNames
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.conflict.ConflictAction
import app.dayflow.sync.conflict.ConflictKind
import app.dayflow.sync.conflict.ConflictResolver
import app.dayflow.sync.conflict.ResolveOutcome
import app.dayflow.sync.conflict.ResolverScene
import app.dayflow.sync.conflict.RowSnapshot
import app.dayflow.sync.conflict.TODAY
import app.dayflow.sync.conflict.resolving
import app.dayflow.sync.rows.NOTES_TASK
import app.dayflow.sync.rows.WORK
import app.dayflow.sync.rows.gone
import app.dayflow.sync.rows.json
import app.dayflow.sync.rows.key
import app.dayflow.sync.rows.live
import app.dayflow.sync.rows.values
import app.dayflow.task.CategoryId
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.testing.EnglishTaskDateFormat
import app.dayflow.testing.EnglishWeekRangeFormat
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What the pages show for entries that a real synchronization stored. */
@RunWith(RobolectricTestRunner::class)
class ConflictsOnRoomTest {
    private val databases = TestDatabases()
    private val format = ConflictsFormat(EnglishWeekRangeFormat, EnglishTaskDateFormat, WeekdayNames.English, is24Hour = true, today = TODAY)
    private val garden = key(SyncEntity.CATEGORY, 61)
    private val home = key(SyncEntity.CATEGORY, 62)

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private suspend fun ConflictResolver.notices() = observe().first().map { assertEquals(ConflictKind.NOTICE, it.kind); ConflictsText.notice(it) }

    private suspend fun ResolverScene.categories() {
        account.commit(
            live(garden, 0, "name" to "Garden", "name_key" to "garden", "sort_key" to "a"),
            live(home, 0, "name" to "Home", "name_key" to "home", "sort_key" to "b"),
        )
        account.edit(NOTES_TASK, "category_id" to garden.id)
        scene.pull()
    }

    private suspend fun ResolverScene.deleteGarden() {
        val id = CategoryId(garden.id)
        categories.deleteCategory(id, checkNotNull(categories.categoryUsage(id)), CategoryId(home.id))
    }

    /** D-180: the user chose where the tasks go. */
    @Test
    fun theDeviceThatDeletedACategoryHasNothingToReadAboutTheTasksItMoved() = databases.resolving {
        categories()
        deleteGarden()
        scene.pushAll()
        assertEquals(emptyList(), resolver.notices())
        assertEquals(ConflictCounts(0, 0), resolver.counts().first())
        assertEquals(home.id, planner.value(NOTES_TASK, "category_id"))
    }

    @Test
    fun anotherReplacementIsOneNoticeInWords() = databases.resolving {
        categories()
        account.commit(gone(home, 0, replacedBy = WORK.id))
        deleteGarden()
        scene.pushAll()
        val notice = resolver.notices().single { "Prepare" in it }
        assertTrue(notice.startsWith("“Prepare” moved to “"), notice)
        assertEquals(1, resolver.notices().count { "Prepare" in it })
        assertEquals(0, resolver.counts().first().conflicts)
    }

    @Test
    fun aStoredEntryIsReadableAndItsChoiceClosesIt() = databases.resolving {
        val mine = values("week_start" to "2027-01-04", "due_date" to "2027-01-07", "planned_time" to "10:00")
        put(ConflictKind.FIELD, "field_conflict", NOTES_TASK, "schedule", mine, values("week_start" to "2027-01-04", "due_date" to "2027-01-04", "planned_time" to null))
        val shown = format.entry(details())
        assertEquals("Prepare", shown.heading)
        assertTrue(shown.sides.first().details.single().value.endsWith("10:00"))
        assertFalse(shown.sides.flatMap { it.details }.any { NOTES_TASK.id in it.value || "2027-01" in it.value })
        done(ConflictAction.KEEP_OTHER)
        assertEquals(ConflictCounts(0, 0), resolver.counts().first())
    }

    /** The real refusal and the real repeat. */
    @Test
    fun aChoiceThatMetAResetIsStoredOnce() = databases.resolving {
        put(ConflictKind.FIELD, "field_conflict", NOTES_TASK, "title", json("Mine"), json("Prepare"))
        val shown = details()
        val met = object : ConflictResolver by resolver {
            var asked = 0
            override suspend fun resolve(id: String, action: ConflictAction, seen: Int?, choice: OpenSubtaskChoice?): ResolveOutcome {
                if (asked++ == 0) withContext(DataEpoch(scene.epoch.value.value)) { PlannerWriter(database, scene.epoch).replace(keepsViews = true) { } }
                return resolver.resolve(id, action, seen, choice)
            }
        }
        val main = Dispatchers.Default.limitedParallelism(1)
        val scope = CoroutineScope(SupervisorJob() + main)
        try {
            val vm = withContext(main) { ConflictsViewModel(met, tasks, scene.epoch.value, scope) }
            suspend fun await(isReached: (ConflictsUiState) -> Boolean) = realTime {
                while (!withContext(main) { isReached(vm.uiState) }) delay(10.milliseconds)
            }
            await { it.entries != null }
            withContext(main) {
                vm.openEntry(shown.id)
                vm.choose(shown, ConflictAction.KEEP_MINE)
            }
            await { it.message != null || it.note != null }
            assertEquals("Kept your version", withContext(main) { vm.uiState.message?.text })
            assertEquals(2, met.asked)
        } finally {
            scope.coroutineContext.job.cancelAndJoin()
        }
        assertEquals("Mine", planner.value(NOTES_TASK, "title"))
        assertEquals(1, planner.pending(NOTES_TASK).size)
        assertEquals(ConflictCounts(0, 0), resolver.counts().first())
    }

    @Test
    fun aGoneTaskIsStillAPageThatDiscardCloses() = databases.resolving {
        put(ConflictKind.FIELD, "field_conflict", key(SyncEntity.TASK, 77), "title", json("Mine"), json("Theirs"))
        val details = details()
        val shown = format.entry(details)
        assertEquals(listOf("Discard"), shown.actions.map { it.label })
        assertTrue(shown.heading.isNotBlank())
        done(ConflictAction.DISCARD)
    }

    /** What the message says came back is what is there. */
    @Test
    fun aShortenedRepeatIsNotSaidToComeBackWhole() = databases.resolving {
        val series = key(SyncEntity.TASK_SERIES, 900)
        val days = (1..900).associate { number ->
            val task = key(SyncEntity.TASK, 1000 + number)
            task to live(task, 0, "title" to "Day $number ${"x".repeat(800)}", "series_id" to series.id).values
        }
        put(ConflictKind.DELETED, "deleted", series, snapshot = RowSnapshot(series, days))
        suspend fun tasks() = checkNotNull(database.rawRows("SELECT COUNT(*) FROM tasks").single().single()).toInt()
        val before = tasks()
        val details = details()
        assertEquals("Some of this was too large to keep. Restore brings back the rest.", format.entry(details).limit)
        done(ConflictAction.RESTORE_ONE_OFF)
        val restored = tasks() - before
        assertTrue(restored in 1 until days.size, "$restored")
        assertEquals("Restored $restored one-off tasks", ConflictsText.done(ConflictAction.RESTORE_ONE_OFF, details))
    }

    @Test
    fun theAppsResolverReadsItsOwnStorage() = runBlocking {
        val storage = createDayflowStorage(ApplicationProvider.getApplicationContext<Context>())
        try {
            assertEquals(emptyList(), createConflictResolver(storage).observe().first())
        } finally {
            storage.database.close()
        }
    }
}
