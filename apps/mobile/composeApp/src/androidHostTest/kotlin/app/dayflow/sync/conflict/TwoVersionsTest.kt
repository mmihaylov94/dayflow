package app.dayflow.sync.conflict

import app.dayflow.data.DataEpoch
import app.dayflow.data.DataSupersededException
import app.dayflow.data.TestDatabases
import app.dayflow.data.exec
import app.dayflow.data.putDraft
import app.dayflow.sync.RowKey
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.push.UnitChange
import app.dayflow.sync.rows.CHECKLIST_TASK
import app.dayflow.sync.rows.GOAL
import app.dayflow.sync.rows.NOTES_TASK
import app.dayflow.sync.rows.SUBTASK
import app.dayflow.sync.rows.UPDATE
import app.dayflow.sync.rows.category
import app.dayflow.sync.rows.gone
import app.dayflow.sync.rows.json
import app.dayflow.sync.rows.key
import app.dayflow.sync.rows.live
import app.dayflow.task.ChangeScope
import app.dayflow.task.EditTaskResult
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskId
import app.dayflow.task.TaskUpdated
import app.dayflow.task.WeekStart
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Keep mine and Keep other, for one value and for a whole change that broke a rule. */
@RunWith(RobolectricTestRunner::class)
class TwoVersionsTest {
    private val databases = TestDatabases()

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private suspend fun ResolverScene.titleConflict() {
        account.edit(NOTES_TASK, "title" to "Theirs")
        planner.edit(NOTES_TASK, "title" to "Mine")
        scene.push()
        assertEquals(ConflictKind.FIELD, entry().kind)
    }

    @Test
    fun keepMineSendsTheValueOnTopOfTheServers() = databases.resolving {
        titleConflict()
        done(ConflictAction.KEEP_MINE)
        assertEquals(listOf("update 1 title @2"), waiting())
        assertEquals(json("Theirs") to json("Mine"), change(NOTES_TASK, "title"))
        assertSettles()
        assertEquals(json("Mine"), scene.onServer(NOTES_TASK, "title"))
    }

    @Test
    fun keepOtherSendsNothing() = databases.resolving {
        titleConflict()
        done(ConflictAction.KEEP_OTHER)
        assertEquals(emptyList(), waiting())
        assertEquals("Theirs", planner.value(NOTES_TASK, "title"))
        assertSettles()
    }

    /** The reminder moved with the refused day, so it moves with the one that is kept. */
    @Test
    fun aKeptDayTakesItsReminderAlong() = databases.resolving {
        account.edit(NOTES_TASK, "reminder_at" to "2027-01-04T09:00")
        scene.pull()
        account.edit(NOTES_TASK, "due_date" to "2027-01-06", "reminder_at" to "2027-01-06T09:00")
        planner.edit(NOTES_TASK, "due_date" to "2027-01-05", "reminder_at" to "2027-01-05T09:00")
        scene.push()
        assertEquals("2027-01-06T09:00", planner.value(NOTES_TASK, "reminder_at"))
        done(ConflictAction.KEEP_MINE)
        assertEquals("2027-01-05" to "2027-01-05T09:00", planner.value(NOTES_TASK, "due_date") to planner.value(NOTES_TASK, "reminder_at"))
        assertSettles()
        assertEquals(json("2027-01-05T09:00"), scene.onServer(NOTES_TASK, "reminder_at"))
    }

    @Test
    fun aValueOfAGoalIsKeptToo() = databases.resolving {
        account.edit(GOAL, "current_hundredths" to 18)
        planner.edit(GOAL, "current_hundredths" to 16)
        scene.push()
        done(ConflictAction.KEEP_MINE)
        assertEquals(listOf("update 13 current_hundredths @2"), waiting())
        assertSettles()
    }

    /** The two dates of an outcome are one value: keeping mine sends both, also the one that nobody changed. */
    @Test
    fun theDatesOfAnOutcomeAreKeptTogether() = databases.resolving {
        val outcome = key(SyncEntity.GOAL, 98)
        account.commit(
            live(
                outcome, 0, "name" to "Find a job", "kind" to "outcome", "target_hundredths" to 0, "current_hundredths" to 0, "unit" to null,
                "start_date" to "2027-01-04",
            ),
        )
        scene.pull()
        account.edit(outcome, "start_date" to "2027-01-05")
        planner.edit(outcome, "target_date" to "2027-03-01", "status" to "paused")
        scene.push()
        assertEquals("dates", entry().unit)
        done(ConflictAction.KEEP_MINE)
        assertSettles()
        assertEquals(
            listOf("2027-01-04", "2027-03-01", "paused").map(::json),
            listOf("start_date", "target_date", "status").map { scene.onServer(outcome, it) },
        )
    }

    /** A name the user keeps is numbered when another category has it by now, as in a pull. */
    @Test
    fun aKeptNameThatIsTakenIsNumbered() = databases.resolving {
        account.commit(live(category("events"), 0, "name" to "Garden"))
        scene.pull()
        put(ConflictKind.FIELD, "field_conflict", category("work_tasks"), "name", json("Garden"), json(planner.value(category("work_tasks"), "name")))
        done(ConflictAction.KEEP_MINE)
        assertEquals("Garden (2)", planner.value(category("work_tasks"), "name"))
        assertSettles()
    }

    @Test
    fun aRowThatChangedMeanwhileAsksAgain() = databases.resolving {
        titleConflict()
        planner.edit(NOTES_TASK, "title" to "Newer")
        val before = planner.pending(NOTES_TASK)
        assertEquals(ResolveOutcome.ChangedMeanwhile, choose(ConflictAction.KEEP_MINE))
        assertEquals(json("Newer"), entry().server)
        assertEquals(before, planner.pending(NOTES_TASK))
        done(ConflictAction.KEEP_MINE)
        assertEquals("Mine", planner.value(NOTES_TASK, "title"))
        assertSettles()
    }

    /** The pull refreshed the entry while the page still showed the old values. */
    @Test
    fun aChoiceMadeForOlderValuesChangesNothing() = databases.resolving {
        titleConflict()
        val seen = details().version
        account.edit(NOTES_TASK, "title" to "Newest")
        scene.pull()
        listOf(ConflictAction.KEEP_MINE, ConflictAction.KEEP_OTHER).forEach { assertEquals(ResolveOutcome.ChangedMeanwhile, choose(it, seen = seen)) }
        assertEquals(emptyList(), waiting())
        assertEquals(ResolveOutcome.Done, choose(ConflictAction.KEEP_MINE, seen = details().version))
        assertSettles()
        assertEquals(json("Mine"), scene.onServer(NOTES_TASK, "title"))
    }

    @Test
    fun aSecondChoiceFindsTheEntryGone() = databases.resolving {
        titleConflict()
        val id = entry().id
        assertEquals(ResolveOutcome.Done, resolver.resolve(id, ConflictAction.KEEP_MINE))
        val after = planner.everything()
        assertEquals(ResolveOutcome.Gone, resolver.resolve(id, ConflictAction.KEEP_MINE))
        assertEquals(after, planner.everything())
    }

    @Test
    fun aChoiceFromBeforeARestoreWritesNothing() = databases.resolving {
        titleConflict()
        val before = planner.everything()
        assertFailsWith<DataSupersededException> {
            withContext(DataEpoch(scene.epoch.value.value - 1)) { resolver.resolve(entry().id, ConflictAction.KEEP_MINE) }
        }
        assertEquals(before, planner.everything())
    }

    /** The other device made it a checklist. The editor asks before the subtasks go. */
    private suspend fun ResolverScene.contentConflict(): ResolveOutcome.OpenEditor {
        account.commit(
            live(NOTES_TASK, 0, "content_mode" to "checklist"),
            live(key(SyncEntity.TASK_ITEM, 80), 0, "task_id" to NOTES_TASK.id, "title" to "Theirs"),
        )
        planner.edit(NOTES_TASK, "notes" to "Mine")
        scene.push()
        scene.pull()
        return assertIs<ResolveOutcome.OpenEditor>(choose(ConflictAction.KEEP_MINE))
    }

    @Test
    fun aValueThatDoesNotFitOpensTheEditor() = databases.resolving {
        val editor = contentConflict()
        assertEquals(NOTES_TASK.id, editor.taskId)
        assertEquals(TaskContentMode.NOTES to "Mine", editor.draft.contentMode to editor.draft.notes)
        assertEquals(emptyList(), waiting(), "nothing is written before the editor saves")
    }

    @Test
    fun theEntryClosesWithTheEditorsSave() = databases.resolving {
        val editor = contentConflict()
        suspend fun save(draft: app.dayflow.task.TaskDraft) = resolver.closeWith<EditTaskResult>(editor.conflictId, { it is TaskUpdated }) {
            tasks.editTask(TaskId(NOTES_TASK.id), draft, ChangeScope.THIS_OCCURRENCE, TODAY)
        }
        save(editor.draft.copy(title = ""))
        assertEquals(1, scene.entries().size, "a refused save keeps the entry")

        val before = planner.everything()
        assertFailsWith<IllegalStateException> {
            resolver.closeWith<EditTaskResult>(editor.conflictId, { true }) {
                tasks.editTask(TaskId(NOTES_TASK.id), editor.draft, ChangeScope.THIS_OCCURRENCE, TODAY)
                error("The save fails")
            }
        }
        assertEquals(before, planner.everything(), "a failure takes the whole save back")

        assertIs<TaskUpdated>(save(editor.draft))
        assertEquals(emptyList(), scene.entries())
        assertSettles()
        assertEquals(json("Mine"), scene.onServer(NOTES_TASK, "notes"))
    }

    // A whole change

    private fun change(key: RowKey, vararg units: Pair<String, Pair<Any?, Any?>>) = IntendedChange(
        null, listOf(IntendedOp(key, UPDATE, units.associate { (unit, sides) -> unit to UnitChange(json(sides.first), json(sides.second)) })),
    )

    private suspend fun ResolverScene.broken(key: RowKey, change: IntendedChange, rule: String = "T5") =
        put(ConflictKind.INVARIANT, rule, key, snapshot = RowSnapshot(key, mapOf(key to checkNotNull(live(key)))), intent = change.toJson())

    private suspend fun ResolverScene.live(key: RowKey) = planner.row(key)?.let { app.dayflow.sync.rows.wireOf(key.entity, it.values) }

    @Test
    fun keepMineMakesTheWholeChangeAgainWhenItFitsNow() = databases.resolving {
        broken(NOTES_TASK, change(NOTES_TASK, "title" to ("Prepare" to "Mine"), "priority" to ("medium" to "high")))
        assertEquals("T5", details().rule)
        done(ConflictAction.KEEP_MINE)
        assertEquals(listOf("update 1 title+priority @1"), waiting())
        assertSettles()
    }

    @Test
    fun keepOtherLeavesTheRowsAsTheyAre() = databases.resolving {
        broken(NOTES_TASK, change(NOTES_TASK, "title" to ("Prepare" to "Mine")))
        done(ConflictAction.KEEP_OTHER)
        assertEquals(emptyList(), waiting())
        assertSettles()
    }

    @Test
    fun aWholeChangeAsksAgainWhenItsRowChanged() = databases.resolving {
        broken(NOTES_TASK, change(NOTES_TASK, "title" to ("Prepare" to "Mine")))
        account.edit(NOTES_TASK, "title" to "Theirs", "priority" to "low")
        scene.pull()
        assertEquals(ResolveOutcome.ChangedMeanwhile, choose(ConflictAction.KEEP_MINE))
        assertEquals(emptyList(), waiting())
        assertEquals(json("Theirs"), entry().snapshot?.rows?.get(NOTES_TASK)?.get("title"))
        done(ConflictAction.KEEP_MINE)
        assertSettles()
        assertEquals(json("Mine") to json("low"), scene.onServer(NOTES_TASK, "title") to scene.onServer(NOTES_TASK, "priority"))
    }

    /** M34: a subtask added while the task became notes elsewhere. */
    @Test
    fun aSubtaskWithoutAChecklistOpensTheEditorWithIt() = databases.resolving {
        account.commit(live(CHECKLIST_TASK, 0, "content_mode" to "notes", "notes" to "Theirs"), gone(SUBTASK, 0))
        planner.create(key(SyncEntity.TASK_ITEM, 90), "task_id" to CHECKLIST_TASK.id, "title" to "Mine", "sort_key" to "w")
        scene.push()
        scene.pull()
        assertEquals(ConflictKind.INVARIANT, entry().kind)
        assertNotNull(details().rule)
        val editor = assertIs<ResolveOutcome.OpenEditor>(choose(ConflictAction.KEEP_MINE))
        assertEquals(CHECKLIST_TASK.id to listOf("Mine"), editor.taskId to editor.draft.checklist.map { it.title })
        assertEquals(TaskContentMode.CHECKLIST to "Theirs", editor.draft.contentMode to editor.draft.notes)
        assertEquals(emptyList(), waiting())
    }

    @Test
    fun aRepeatWithoutAWeekOpensTheEditorWithIt() = databases.resolving {
        account.edit(NOTES_TASK, "week_start" to null, "due_date" to null, "planned_time" to null)
        scene.pull()
        val draft = draft(task(NOTES_TASK)).copy(weekStart = WeekStart.containing(TODAY), repeat = RepeatSchedule(RepeatRule.DAILY))
        val declared = buildJsonObject {
            put("type", "series_enable")
            put("taskId", NOTES_TASK.id)
            put("scope", "this_occurrence")
            putDraft(draft)
        }
        broken(NOTES_TASK, IntendedChange(declared, change(NOTES_TASK, "series_link" to (null to null)).ops), "T1")
        val editor = assertIs<ResolveOutcome.OpenEditor>(choose(ConflictAction.KEEP_MINE))
        assertEquals(RepeatSchedule(RepeatRule.DAILY), editor.draft.repeat)
        assertNull(editor.draft.weekStart, "the other device moved it to the Backlog, and the user did not")
        assertEquals(emptyList(), waiting())
    }

    @Test
    fun aWholeChangeOfAMissingRowOnlyOffersDiscard() = databases.resolving {
        val missing = key(SyncEntity.TASK, 77)
        put(ConflictKind.INVARIANT, "T5", missing, intent = change(missing, "title" to ("A" to "B")).toJson())
        assertEquals(listOf(ConflictAction.DISCARD), details().actions)
        assertEquals(ResolveOutcome.RowMissing, choose(ConflictAction.KEEP_MINE))
        done(ConflictAction.DISCARD)
    }

    @Test
    fun aValueOfAMissingRowOnlyOffersDiscard() = databases.resolving {
        put(ConflictKind.FIELD, "field_conflict", key(SyncEntity.TASK, 77), "title", json("A"), json("B"))
        assertEquals(listOf(ConflictAction.DISCARD) to true, details().let { it.actions to it.isRowMissing })
        assertEquals(ResolveOutcome.RowMissing, choose(ConflictAction.KEEP_MINE))
        done(ConflictAction.DISCARD)
        assertEquals(emptyList(), waiting())
    }

    @Test
    fun anUnreadableEntryOnlyOffersDiscard() = databases.resolving {
        database.exec("INSERT INTO sync_conflicts (id, kind, entity, entity_id, intent, created_at) VALUES ('x', 'field', 'task', '${NOTES_TASK.id}', '{', 1)")
        assertEquals(listOf(ConflictAction.DISCARD) to UNREADABLE_ENTRY, details().let { it.actions to it.code })
        done(ConflictAction.DISCARD)
        assertEquals(emptyList(), waiting())
    }
}
