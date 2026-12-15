package app.dayflow.reminder

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.dayflow.task.TaskId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDateTime
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The production journal holds one entry per restore id (F001-2b) and still reads the single-entry layout written
 * before it (`restore_id` plus `marks`) as the entry for its id.
 */
@RunWith(RobolectricTestRunner::class)
class SharedPreferencesRestoreJournalTest {
    private val context: Application = ApplicationProvider.getApplicationContext()
    private val prefs = context.getSharedPreferences("app.dayflow.backup.restore_journal", Context.MODE_PRIVATE)
    private val first = mapOf(TaskId("t2") to LocalDateTime.parse("2026-12-08T09:30"))
    private val second = mapOf(
        TaskId("t3") to LocalDateTime.parse("2026-12-09T10:00"),
        TaskId("t4") to LocalDateTime.parse("2026-12-10T07:15"),
    )

    private fun journal() = SharedPreferencesRestoreJournal(context)

    /** Writes [first] for restore 77 in the pre-F001 single-entry layout. */
    private fun writeLegacy() {
        prefs.edit().putLong("restore_id", 77L).putStringSet("marks", setOf("t2\t2026-12-08T09:30")).commit()
    }

    @Test
    fun theOldSingleEntryLayoutIsReadForItsId() {
        writeLegacy()

        assertEquals(first, journal().read(77L))
        assertNull(journal().read(78L))
        assertEquals(listOf(first), journal().allMarks())
    }

    @Test
    fun entriesForDifferentIdsAreKeptSideBySideWithTheOldLayout() {
        writeLegacy()

        journal().write(78L, second)

        assertEquals(first, journal().read(77L), "the old entry is kept")
        assertEquals(second, journal().read(78L))
        assertEquals(setOf(first, second), journal().allMarks().toSet())
    }

    @Test
    fun clearRemovesOnlyItsOwnId() {
        writeLegacy()
        journal().write(78L, second)
        journal().write(79L, first)

        journal().clear(78L)
        assertNull(journal().read(78L))
        assertEquals(first, journal().read(77L))
        assertEquals(first, journal().read(79L))

        journal().clear(77L)
        assertNull(journal().read(77L), "clearing the old layout's id removes it")
        assertTrue(!prefs.contains("restore_id") && !prefs.contains("marks"))
        assertEquals(first, journal().read(79L))

        journal().clear(80L)
        assertEquals(listOf(first), journal().allMarks(), "an unknown id clears nothing")
    }

    @Test
    fun writingTheOldLayoutsIdReplacesIt() {
        writeLegacy()

        journal().write(77L, second)

        assertEquals(second, journal().read(77L))
        assertEquals(listOf(second), journal().allMarks())
    }

    @Test
    fun clearIfPresentRemovesEveryEntry() {
        writeLegacy()
        journal().write(78L, second)

        journal().clearIfPresent()

        assertNull(journal().read(77L))
        assertNull(journal().read(78L))
        assertEquals(emptyList(), journal().allMarks())
        assertTrue(prefs.all.isEmpty())
    }

    @Test
    fun anEmptyEntryIsStillAnEntry() {
        journal().write(5L, emptyMap())

        assertEquals(emptyMap(), journal().read(5L))
        assertEquals(listOf(emptyMap<TaskId, LocalDateTime>()), journal().allMarks())
    }
}
