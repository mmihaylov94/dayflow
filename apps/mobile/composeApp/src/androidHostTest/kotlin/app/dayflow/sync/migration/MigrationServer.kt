package app.dayflow.sync.migration

import app.dayflow.backup.Sha256BackupDigest
import app.dayflow.sync.RowKey
import app.dayflow.sync.ServerRow
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.TombstoneReason
import app.dayflow.sync.WireValues
import app.dayflow.sync.pull.ACCOUNT
import app.dayflow.sync.pull.PlannerServer
import app.dayflow.sync.push.PushServer
import app.dayflow.sync.push.decode
import app.dayflow.sync.rules.MergeUnits
import app.dayflow.sync.rules.text
import app.dayflow.sync.wire.AbortedUpload
import app.dayflow.sync.wire.ChangeResult
import app.dayflow.sync.wire.MigrationApi
import app.dayflow.sync.wire.OpenedUpload
import app.dayflow.sync.wire.ReceivedChunk
import app.dayflow.sync.wire.ResultStatus
import app.dayflow.sync.wire.SyncReply
import app.dayflow.sync.wire.UnitConflict
import app.dayflow.sync.wire.UploadConflict
import app.dayflow.sync.wire.UploadMode
import app.dayflow.sync.wire.UploadRequest
import app.dayflow.sync.wire.UploadResult
import app.dayflow.sync.wire.UploadedRevision
import app.dayflow.sync.wire.UploadedRow
import app.dayflow.sync.wire.completed
import app.dayflow.testing.TestClock
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

private val PARENTS = mapOf(
    SyncEntity.TASK_ITEM to (SyncEntity.TASK to "task_id"),
    SyncEntity.SERIES_ITEM to (SyncEntity.TASK_SERIES to "series_id"),
    SyncEntity.LIST_ITEM to (SyncEntity.LIST to "list_id"),
)

/**
 * The upload endpoints on [account] by the rules of the backend's `upload.service.ts` and `modes.ts`. A merge uses
 * [PushServer]'s creates. `MigrationConformanceTest` checks it against the contract's cases. [calls] has every request.
 */
internal class MigrationServer(val account: PlannerServer, private val clock: TestClock) : MigrationApi {
    private enum class State { OPEN, ENDED, COMMITTED }

    private class Session(val id: String, val request: UploadRequest, val openedAt: Instant) {
        val chunks = HashMap<Int, ByteArray>()
        var state = State.OPEN
        var result: UploadResult? = null
    }

    private val sessions = LinkedHashMap<String, Session>()
    val calls = CopyOnWriteArrayList<String>()

    /** The mode of every session that was opened. */
    val modes = CopyOnWriteArrayList<String>()

    /** The document of every commit that was applied. */
    val documents = CopyOnWriteArrayList<JsonObject>()

    /** Runs before each request with its name; what it returns is the answer, and the request did not arrive. */
    var before: suspend (call: String) -> SyncReply<Nothing>? = { null }

    /** Runs after each request; what it returns takes the place of the answer. */
    var after: suspend (call: String) -> SyncReply<Nothing>? = { null }

    /** The largest chunk the server takes, which its operator can set. */
    @Volatile
    var maxChunkBytes = 4 * 1024 * 1024

    /** The account that every answer about a commit names. Only a fault of the server makes it another one. */
    @Volatile
    var answersFor = ACCOUNT

    /** What a merge refuses with a code of its own, by the row's ID. */
    val refused = HashMap<String, String>()

    private fun told(result: UploadResult) = result.copy(accountId = answersFor)

    /** No session is known any more, and with it no answer: the server does not keep them for ever. */
    fun forgetAll() = sessions.clear()

    /** Every session ends, as after the seven days. */
    fun expireAll() = sessions.values.filter { it.state == State.OPEN }.forEach { it.state = State.ENDED }

    private suspend fun <T> answer(call: String, block: () -> SyncReply<T>): SyncReply<T> {
        calls += call
        before(call)?.let { return it }
        val reply = block()
        return after(call) ?: reply
    }

    private fun problem(status: Int, code: String) = SyncReply.Problem(status, code)

    override suspend fun open(token: String, request: UploadRequest): SyncReply<OpenedUpload> = answer("open") {
        val same = sessions.values.filter { request.restoreId != null && it.request.restoreId == request.restoreId }
        val done = same.firstOrNull { it.state == State.COMMITTED }
        if (done != null) return@answer SyncReply.Ok(opened(done))
        same.forEach { it.state = State.ENDED }
        val session = Session("upload-${sessions.size + 1}", request, clock.now)
        sessions[session.id] = session
        modes += request.mode.name.lowercase()
        SyncReply.Ok(opened(session))
    }

    private fun opened(session: Session) = OpenedUpload(session.id, session.request.mode, maxChunkBytes, session.result?.let(::told))

    /** The session, or the refusal of anything about it. */
    private fun find(uploadId: String): Pair<Session?, SyncReply.Problem?> {
        val session = sessions[uploadId] ?: return null to problem(404, "not_found")
        if (session.state == State.OPEN && clock.now - session.openedAt > 7.days) session.state = State.ENDED
        return session to problem(409, "aborted").takeIf { session.state == State.ENDED }
    }

    override suspend fun chunk(token: String, uploadId: String, index: Int, bytes: ByteArray): SyncReply<ReceivedChunk> = answer("chunk") {
        val (session, refusal) = find(uploadId)
        if (refusal != null) return@answer refusal
        if (bytes.size > maxChunkBytes) return@answer problem(413, "payload_too_large")
        checkNotNull(session).chunks[index] = bytes
        SyncReply.Ok(ReceivedChunk(index, session.chunks.size))
    }

    override suspend fun abort(token: String, uploadId: String): SyncReply<AbortedUpload> = answer("abort") {
        val session = sessions[uploadId] ?: return@answer problem(404, "not_found")
        if (session.state == State.OPEN) session.state = State.ENDED
        SyncReply.Ok(AbortedUpload(uploadId, session.result?.let(::told)))
    }

    override suspend fun commit(token: String, uploadId: String): SyncReply<UploadResult> = answer("commit") {
        val (session, refusal) = find(uploadId)
        if (refusal != null) return@answer refusal
        checkNotNull(session)
        session.result?.let { return@answer SyncReply.Ok(told(it)) }
        val request = session.request
        val bytes = (0 until request.chunkCount).map { session.chunks[it] ?: return@answer problem(400, "invalid") }
            .fold(ByteArray(0)) { all, chunk -> all + chunk }
        if (bytes.size.toLong() != request.totalBytes || Sha256BackupDigest.sha256Hex(bytes) != request.sha256) return@answer problem(400, "invalid")
        val document = Json.parseToJsonElement(bytes.decodeToString()).jsonObject
        val sections = document.getValue("sections").jsonObject
        if (sections.keys != SyncEntity.entries.map { it.wire }.toSet()) return@answer problem(400, "invalid")
        val sent = SyncEntity.entries.flatMap { entity ->
            sections.getValue(entity.wire).jsonArray.map { it.jsonObject }.map { UploadedRow(RowKey(entity, checkNotNull(it.text("id"))), it.getValue("values").jsonObject.completed(entity)) }
        }
        val rows = unlinkDangling(sent, isMerge = request.mode == UploadMode.MERGE)
        val result = when (request.mode) {
            UploadMode.INITIAL -> if (account.rows.isEmpty()) replace(session, rows) else return@answer problem(409, "account_not_empty")
            UploadMode.REPLACE -> {
                val before = account.rows.keys.toSet()
                replace(session, rows)
                account.commit(*(before - rows.map { it.key }.toSet()).map { ServerRow.Gone(it, 0, TombstoneReason.REPLACED, null) }.toTypedArray())
                account.generation++
                resultOf(session, rows, emptyList())
            }
            UploadMode.MERGE -> merge(session, rows)
        }
        documents += document
        session.state = State.COMMITTED
        session.result = result
        SyncReply.Ok(told(result))
    }

    /** A list item can still name a task that is long gone. The server stores no such link. */
    private fun unlinkDangling(rows: List<UploadedRow>, isMerge: Boolean): List<UploadedRow> {
        val tasks = rows.map { it.key }.filterTo(HashSet()) { it.entity == SyncEntity.TASK }
        if (isMerge) account.rows.values.filterIsInstance<ServerRow.Live>().mapTo(tasks) { it.key }
        return rows.map { row ->
            val linked = row.values.text("linked_task_id")
            if (linked == null || RowKey(SyncEntity.TASK, linked) in tasks) row else UploadedRow(row.key, WireValues(row.values + ("linked_task_id" to JsonNull)))
        }
    }

    private fun replace(session: Session, rows: List<UploadedRow>): UploadResult {
        account.rows.clear()
        account.commit(*rows.map { ServerRow.Live(it.key, 0, it.values) }.toTypedArray())
        return resultOf(session, rows, emptyList())
    }

    private fun resultOf(session: Session, rows: List<UploadedRow>, conflicts: List<UploadConflict>) = UploadResult(
        session.id, session.request.mode, ACCOUNT, account.generation, account.lastRevision,
        rows.mapNotNull { row -> (account.rows[row.key] as? ServerRow.Live)?.let { UploadedRevision(row.key, it.revision) } }, conflicts,
    )

    private fun merge(session: Session, rows: List<UploadedRow>): UploadResult {
        val pushes = PushServer(account)
        pushes.force = { change -> refused[change.text("id")]?.let { JsonObject(mapOf("code" to text(it))) } }
        fun create(created: List<UploadedRow>): List<ChangeResult.Op> {
            val changes = created.map { (key, values) ->
                JsonObject(
                    mapOf("opId" to text("${key.entity.wire}:${key.id}"), "entity" to text(key.entity.wire), "id" to text(key.id), "kind" to text("create"), "values" to values),
                )
            }
            return decode(pushes.push(JsonObject(mapOf("changes" to JsonArray(changes))))).results.map { it as ChangeResult.Op }
        }
        val answers = LinkedHashMap<UploadedRow, ChangeResult.Op>()
        rows.groupBy { it.key.entity }.forEach { (_, created) ->
            answers += created.zip(create(created))
            // An occurrence whose place is taken stays as a task of its own, before its subtasks look for it.
            created.filter { it.key.entity == SyncEntity.TASK && answers[it]?.code == "natural_key_conflict" }.forEach { row ->
                val alone = UploadedRow(row.key, WireValues(row.values + ("series_id" to JsonNull) + ("occurrence_date" to JsonNull)))
                val taken = answers.getValue(row).existingId
                answers[row] = create(listOf(alone)).single().copy(status = ResultStatus.ADJUSTED, code = "natural_key_conflict", existingId = taken)
            }
        }
        // A row that is there already keeps the account's values.
        answers.filterValues { it.status == ResultStatus.NOOP }.forEach { (row, answer) ->
            val stored = (answer.row as? ServerRow.Live)?.values ?: return@forEach
            val differing = MergeUnits.of(row.key.entity).filter { it.valueIn(stored) != it.valueIn(row.values) }
            if (differing.isEmpty()) return@forEach
            answers[row] = answer.copy(status = ResultStatus.CONFLICT, code = "field_conflict", conflicts = differing.map { UnitConflict(it.name, it.valueIn(stored)) })
        }
        val gone = answers.filterValues { it.status == ResultStatus.REJECTED && it.code == "deleted" }.keys
        fun parentOf(row: UploadedRow) = PARENTS[row.key.entity]?.let { (entity, column) -> gone.firstOrNull { it.key == RowKey(entity, row.values.text(column).orEmpty()) } }
        val conflicts = answers.filterValues { it.status != ResultStatus.APPLIED && it.status != ResultStatus.NOOP }
            .filterKeys { it !in gone || parentOf(it) == null }
            .map { (row, answer) -> UploadConflict(row.key, answer, listOf(row) + gone.filter { parentOf(it) == row }) }
        return resultOf(session, rows, conflicts)
    }

    private fun text(value: String) = JsonPrimitive(value)
}

internal fun tombstone(key: RowKey) = ServerRow.Gone(key, 0, TombstoneReason.DELETED, null)
