package app.dayflow.sync.conflict

import app.dayflow.sync.RowKey
import app.dayflow.sync.ServerRow
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.push.FrozenChange
import app.dayflow.sync.push.FrozenOp
import app.dayflow.sync.push.UnitChange
import app.dayflow.sync.rows.EntryDraft
import app.dayflow.sync.rows.Refusal
import app.dayflow.sync.rows.ServerRows
import app.dayflow.sync.rows.StoredRow
import app.dayflow.sync.rules.MergedUnit
import app.dayflow.sync.rules.PlannerState
import app.dayflow.sync.rules.ResolvedReferences
import app.dayflow.sync.rules.UnitOutcome
import app.dayflow.sync.wire.Adjustment
import app.dayflow.sync.wire.ChangeResult
import app.dayflow.sync.wire.ChangesPage
import app.dayflow.sync.wire.PushResponse
import app.dayflow.sync.wire.ResultStatus
import app.dayflow.sync.wire.SnapshotPage
import app.dayflow.sync.wire.SyncReply
import app.dayflow.sync.wire.UnitConflict
import app.dayflow.task.TaskDraft
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.time.Instant
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** What reaches a log or an exception through `toString` never holds a title, a note or any other planner value. */
class ContentFreeTextTest {
    @Test
    fun noTypeWithPlannerContentPrintsIt() {
        val secret = JsonPrimitive("SECRET")
        val values = JsonObject(mapOf("title" to secret))
        val key = RowKey(SyncEntity.TASK, "id")
        val row = ServerRow.Live(key, 1, values)
        val change = UnitChange(secret, secret)
        val units = mapOf("title" to change)
        val op = FrozenOp("op", key, "update", units, values, values, 1)
        val snapshot = RowSnapshot(key, mapOf(key to values))
        val refusal = Refusal(key, "code", units)
        val intended = IntendedOp(key, "update", units, values, values)
        val adjustment = Adjustment(key, "code", "title", secret)
        val conflict = UnitConflict("title", secret)
        val result = ChangeResult.Op(
            "op", ResultStatus.CONFLICT, "code", 1, null, listOf(conflict), row, listOf(row), null, null, null, listOf(adjustment), emptyList(),
        )
        val group = ChangeResult.Group("group", ResultStatus.CONFLICT, "code", 1, emptyList(), listOf(row), listOf(row), null, listOf(adjustment), emptyList())
        val response = PushResponse("account", 1, 1, listOf(result, group))
        val state = PlannerState(mapOf(key to values), emptyMap())

        val text = ShownValue.Text("SECRET")
        val reference = ShownValue.Reference(ConflictItem.GOAL, "id", "SECRET")
        val shownRow = ConflictRow(ConflictItem.TASK, "id", "SECRET", RowChange.NONE, listOf(ConflictValue("title", text), ConflictValue("goal_id", reference)))
        val draft = TaskDraft("SECRET", null, "SECRET", null)

        listOf(
            row, change, op, FrozenChange("id", false, listOf(1), listOf(op)), snapshot, refusal, ServerRows(listOf(row), listOf(refusal)),
            ConflictEntry("id", ConflictKind.FIELD, "code", key, "title", secret, secret, snapshot, null, values, Instant.fromEpochMilliseconds(1)),
            intended, IntendedChange(values, listOf(intended)), EntryDraft(ConflictKind.FIELD, "code", key, "title", secret, secret, snapshot, null, values),
            StoredRow(mapOf("title" to "SECRET"), 1), adjustment, conflict, result, group, response, SyncReply.Ok(response),
            ChangesPage("account", 1, 1, listOf(row), 1, false, 1), SnapshotPage("account", 1, 1, listOf(row), null, false),
            state, MergedUnit(UnitOutcome.CONFLICT, secret), ResolvedReferences(state, listOf(adjustment)),
            text, shownRow, ConflictChange("task_save", null, null, draft), ResolveOutcome.OpenEditor("id", "task", draft),
            ConflictDetails(
                "id", ConflictKind.FIELD, "code", Instant.fromEpochMilliseconds(1), ConflictItem.TASK, "id", "SECRET", "title",
                listOf(shownRow), listOf(shownRow), null, ConflictChange("task_save", null, null, draft), null, false, emptyList(), 1,
            ),
        ).forEach { value ->
            assertFalse("SECRET" in value.toString(), "${value::class.simpleName}")
            assertFalse("SECRET" in listOf(value).toString(), "${value::class.simpleName}")
        }
    }
}
