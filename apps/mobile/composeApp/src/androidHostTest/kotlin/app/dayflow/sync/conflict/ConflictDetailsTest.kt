package app.dayflow.sync.conflict

import app.dayflow.data.TestDatabases
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.push.UnitChange
import app.dayflow.sync.rows.CHECKLIST_TASK
import app.dayflow.sync.rows.DELETE
import app.dayflow.sync.rows.NOTES_TASK
import app.dayflow.sync.rows.SUBTASK
import app.dayflow.sync.rows.UPDATE
import app.dayflow.sync.rows.json
import app.dayflow.sync.rows.key
import app.dayflow.sync.rows.live
import app.dayflow.sync.rows.values
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlinx.coroutines.flow.first
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

internal suspend fun ConflictResolver.observeFirst(): List<ConflictDetails> = observe().first()

/** What a page gets to show: names, typed values and actions, never text of the app. */
@RunWith(RobolectricTestRunner::class)
class ConflictDetailsTest {
    private val databases = TestDatabases()

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private fun day(date: String) = ShownValue.Day(LocalDate.parse(date))

    @Test
    fun twoVersionsOfAUnitAreWholeValues() = databases.resolving {
        val mine = values("week_start" to "2027-01-04", "due_date" to "2027-01-07", "planned_time" to "10:00")
        put(ConflictKind.FIELD, "field_conflict", NOTES_TASK, "schedule", mine, values("week_start" to "2027-01-04", "due_date" to "2027-01-04", "planned_time" to null))
        val details = details()
        assertEquals(listOf(ConflictItem.TASK, "Prepare", "schedule"), listOf(details.item, details.itemName, details.unit))
        assertEquals(
            listOf(
                ConflictValue("week_start", day("2027-01-04")), ConflictValue("due_date", day("2027-01-07")),
                ConflictValue("planned_time", ShownValue.Time(LocalTime(10, 0))),
            ),
            details.mine.single().values,
        )
        assertEquals(ShownValue.None, details.other.single().values.last().value)
    }

    @Test
    fun anotherItemIsNamed() = databases.resolving {
        put(ConflictKind.FIELD, "field_conflict", NOTES_TASK, "goal_id", json(key(SyncEntity.GOAL, 99).id), json(key(SyncEntity.GOAL, 13).id))
        val details = details()
        assertEquals(ShownValue.Reference(ConflictItem.GOAL, key(SyncEntity.GOAL, 13).id, "Run"), details.other.single().values.single().value)
        assertEquals(ShownValue.Reference(ConflictItem.GOAL, key(SyncEntity.GOAL, 99).id, null), details.mine.single().values.single().value)
    }

    @Test
    fun aWholeChangeShowsWhatItsRowsHoldNow() = databases.resolving {
        val change = IntendedChange(
            values("type" to "task_save", "taskId" to CHECKLIST_TASK.id),
            listOf(
                IntendedOp(CHECKLIST_TASK, UPDATE, mapOf("priority" to UnitChange(json("low"), json("high")))),
                IntendedOp(SUBTASK, DELETE, base = live(SUBTASK, 0).values),
            ),
        )
        put(ConflictKind.INVARIANT, "T5", CHECKLIST_TASK, intent = change.toJson())
        val details = details()
        assertEquals(listOf("T5", "task_save", "Confirm"), listOf(details.rule, details.change?.type, details.itemName))
        assertEquals(listOf(RowChange.UPDATED to "Confirm", RowChange.DELETED to "Step"), details.mine.map { it.change to it.name })
        assertEquals(listOf(ConflictValue("priority", ShownValue.Text("medium"))), details.other.first().values)
    }

    @Test
    fun aGoneRowKeepsItsName() = databases.resolving {
        val task = key(SyncEntity.TASK, 77)
        put(ConflictKind.DELETED, "deleted", task, snapshot = RowSnapshot(task, mapOf(task to live(task, 0, "title" to "Dinner").values)))
        val details = details()
        assertEquals("Dinner", details.itemName)
        assertEquals(false, details.mine.single().values.any { it.column == "created_at" })
        assertEquals(emptyList(), details.other)
        assertNull(details.rule)
    }

    /** The page knows from it that its values are old. A later look at the same entry gives the same version. */
    @Test
    fun theVersionChangesWithTheValues() = databases.resolving {
        put(ConflictKind.FIELD, "field_conflict", NOTES_TASK, "title", json("Mine"), json("Prepare"))
        val version = details().version
        assertEquals(version, details().version)
        put(ConflictKind.FIELD, "field_conflict", NOTES_TASK, "title", json("Mine"), json("Theirs"))
        assertNotEquals(version, details().version)
    }
}
