package app.dayflow.sync.conflict

import app.dayflow.data.AndroidSha1Digest
import app.dayflow.data.CategoryRepository
import app.dayflow.data.GoalRepository
import app.dayflow.data.ListRepository
import app.dayflow.data.OccurrenceIds
import app.dayflow.data.PlannerWriter
import app.dayflow.data.TaskRepository
import app.dayflow.data.TestDatabases
import app.dayflow.data.TransactionBudget
import app.dayflow.data.WriteOrigin
import app.dayflow.data.assertCaptureConsistent
import app.dayflow.sync.RowKey
import app.dayflow.sync.ServerRow
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.push.BatchLimits
import app.dayflow.sync.push.FreezeOutcome
import app.dayflow.sync.push.PushScene
import app.dayflow.sync.push.operations
import app.dayflow.sync.push.summary
import app.dayflow.sync.rows.values
import app.dayflow.sync.rules.text
import app.dayflow.task.ChecklistDraftItem
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.Task
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

internal val TODAY = LocalDate(2027, 1, 4)

/** A device with its account, the app's own repositories and the resolver on them. [limit] is the changes of one transaction. */
internal class ResolverScene(val scene: PushScene, limit: Int) {
    val planner = scene.planner
    val account = scene.account
    val device = scene.device
    val database = scene.device.database
    private val clock = scene.planner.clock
    private val budget = TransactionBudget(limit)
    val tasks = TaskRepository(database, clock, OccurrenceIds(AndroidSha1Digest), scene.epoch, budget)
    val lists = ListRepository(database, clock, scene.epoch, budget)
    val categories = CategoryRepository(database, clock, scene.epoch, budget)
    val goals = GoalRepository(database, clock, scene.epoch)
    val resolver = RoomConflictResolver(
        database, scene.epoch, PlannerRepositories(tasks, lists, categories, goals), clock, { TODAY }, runtime = scene.runtime, limit = limit,
    )

    suspend fun put(
        kind: ConflictKind,
        code: String?,
        key: RowKey,
        unit: String? = null,
        local: JsonElement? = null,
        server: JsonElement? = null,
        snapshot: RowSnapshot? = null,
        intent: JsonObject? = null,
        id: String = "entry",
    ): String = PlannerWriter(database, scene.epoch).write(WriteOrigin.REMOTE) {
        scene.device.conflicts.put(this, ConflictEntry(id, kind, code, key, unit, local, server, snapshot, null, intent, clock.now()))
    }

    /** An entry for a change of [type], as a refused group leaves it. */
    suspend fun asked(type: String, vararg details: Pair<String, Any?>, ops: List<IntendedOp> = emptyList(), kind: ConflictKind = ConflictKind.SERIES, key: RowKey) =
        put(kind, if (kind == ConflictKind.NOTICE) "changed" else "group_conflict", key, intent = IntendedChange(values("type" to type, *details), ops).toJson())

    suspend fun entry() = scene.entry()

    suspend fun details(): ConflictDetails = resolver.observe().first().single()

    /** Resolves the first open entry. Whatever comes of it, the outbox stays sound and the data can be exported. */
    suspend fun choose(action: ConflictAction, choice: OpenSubtaskChoice? = null, seen: Int? = null): ResolveOutcome {
        val id = resolver.observe().first().first().id
        val before = scene.entries().size
        val outcome = resolver.resolve(id, action, seen, choice)
        database.assertCaptureConsistent()
        planner.assertExports()
        assertEquals(if (outcome == ResolveOutcome.Done) before - 1 else before, scene.entries().size, "$outcome")
        return outcome
    }

    suspend fun done(action: ConflictAction, choice: OpenSubtaskChoice? = null) = assertEquals(ResolveOutcome.Done, choose(action, choice))

    /** The changes that would be sent next, in short. They stay frozen. */
    suspend fun waiting(): List<String> = when (val next = device.builder.freezeNext(BatchLimits())) {
        is FreezeOutcome.Frozen -> next.batch.summary
        else -> emptyList()
    }

    suspend fun change(key: RowKey, unit: String): Pair<JsonElement?, JsonElement?> {
        val operation = checkNotNull(device.builder.frozen()).operations.single { it.text("id") == key.id }
        val field = operation.getValue("fields").jsonObject.getValue(unit).jsonObject
        return field["from"] to field["to"]
    }

    /** Everything is sent, taken by the server and the same on both sides, with no further entry. */
    suspend fun assertSettles() {
        scene.pushAll()
        scene.assertConverged()
        assertEquals(emptyList(), scene.entries())
        planner.assertExports()
    }

    /** Pushes while the server refuses every group with [code], as after another device's change of the same rows. */
    suspend fun refuseGroups(code: String = "group_conflict") {
        scene.server.force = { change ->
            if ("groupId" !in change) null else {
                val members = change.getValue("changes").jsonArray.map { it.jsonObject.text("id") }
                val live = account.rows.values.filterIsInstance<ServerRow.Live>()
                fun List<ServerRow.Live>.wire() = JsonArray(map { values("entity" to it.key.entity.wire, "id" to it.key.id, "revision" to it.revision, "values" to it.values) })
                val chain = live.filter { row -> row.key.entity == SyncEntity.TASK_SERIES || row.key.entity == SyncEntity.TASK && row.values.text("series_id") != null }
                val isSeries = change.getValue("intent").jsonObject.text("kind") == "series"
                JsonObject(values("code" to code, "current" to live.filter { it.key.id in members }.wire()) + if (isSeries) mapOf("chain" to chain.wire()) else emptyMap())
            }
        }
        scene.pushAll()
        scene.server.force = { null }
    }

    suspend fun task(key: RowKey): Task = assertNotNull(tasks.getTask(TaskId(key.id)))

    suspend fun draft(task: Task): TaskDraft {
        val items = database.taskChecklistDao().findItems(task.id.value).map { ChecklistDraftItem(ChecklistItemId(it.id), it.title) }
        val repeating = task.occurrence?.takeIf { it.repeatsAfter }
        return TaskDraft(
            task.title, task.categoryId, task.notes, task.weekStart, task.dueDate, repeating?.schedule, task.reminderAt, task.contentMode, items,
            task.priority, task.plannedTime, repeating?.end ?: app.dayflow.task.RepeatEnd.Never, task.goalId,
        )
    }

    /** The account's live rows of [entity] with [text] as title or name. */
    fun onServer(entity: SyncEntity, text: String): List<ServerRow.Live> = account.rows.values.filterIsInstance<ServerRow.Live>()
        .filter { it.key.entity == entity && (it.values.text("title") ?: it.values.text("name")) == text }

    /** The baseline series' occurrences from 5 to 8 January, known to the account. Returns the one on [date]. */
    suspend fun occurrence(date: String): RowKey {
        tasks.prepareOccurrences(TODAY, LocalDate(2027, 1, 8))
        scene.pushAll()
        return occurrenceOn(date)
    }

    suspend fun occurrenceOn(date: String): RowKey =
        RowKey(SyncEntity.TASK, checkNotNull(database.serverRowDao().findTaskOn(app.dayflow.sync.rows.SERIES.id, date)).id)
}

internal fun checklist(vararg titles: String) = titles.map { ChecklistDraftItem(ChecklistItemId.random(), it) }

internal fun TaskDraft.withItems(vararg titles: String) = copy(contentMode = TaskContentMode.CHECKLIST, notes = null, checklist = checklist(*titles))

internal fun TestDatabases.resolving(limit: Int = 400, block: suspend ResolverScene.() -> Unit) =
    runBlocking { ResolverScene(PushScene.open(this@resolving), limit).block() }

internal val NONE: JsonElement = JsonNull
