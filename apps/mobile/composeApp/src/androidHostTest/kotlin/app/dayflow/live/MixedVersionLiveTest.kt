package app.dayflow.live

import app.dayflow.goals.GoalDraft
import app.dayflow.goals.GoalId
import app.dayflow.goals.GoalKind
import app.dayflow.sync.RowKey
import app.dayflow.sync.RunOutcome
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.SyncStatus
import app.dayflow.task.CategoryIcon
import app.dayflow.task.CategoryId
import app.dayflow.task.CategoryPaint
import app.dayflow.task.CategoryWriteResult
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.content.ByteArrayContent
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.uuid.Uuid
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private const val UPLOADS = "/v1/migration/uploads"

/**
 * An installation of 3.0.0 beside one of 3.1.0 (D-219, UP2): the account takes protocol 1 until it holds something that
 * version does not know. Every test starts with a new account, because an account never goes back to protocol 1.
 */
@RunWith(RobolectricTestRunner::class)
class MixedVersionLiveTest : LiveTest() {
    private class Reply(val status: Int, val text: String) {
        val json: JsonObject get() = Json.parseToJsonElement(text).jsonObject
        val results: List<String> get() = json.getValue("results").jsonArray.map { it.jsonObject.string("status") }
    }

    /** One request as 3.0.0 makes it. It can be sent again under another protocol. */
    private class Raw(val method: HttpMethod, val path: String, val body: ByteArray? = null, val batchId: String? = null, val isBinary: Boolean = false)

    /** Sends requests with [device]'s session and no code of this app's own client. */
    private class OldApp(private val scene: LiveScene, private val device: LiveDevice) {
        suspend fun send(raw: Raw, protocol: Int): Reply {
            val token = device.session().token
            val response = LiveBackend.carrier.request(scene.backend.url + raw.path) {
                method = raw.method
                header("Authorization", "Bearer $token")
                header("Dayflow-Sync-Protocol", protocol)
                if (raw.path.startsWith("/v1/sync")) header("Dayflow-Data-Generation", 1)
                raw.batchId?.let { header("Idempotency-Key", it) }
                raw.body?.let { setBody(ByteArrayContent(it, if (raw.isBinary) ContentType.Application.OctetStream else ContentType.Application.Json)) }
            }
            return Reply(response.status.value, response.bodyAsText())
        }

        /** [changes] in the form of 3.0.0's requests (`capture/goals-3.0.0-requests.txt`). */
        suspend fun push(changes: String): Raw {
            val batch = Uuid.random().toString()
            val cursor = scene.counts().string("lastRevision")
            val body = """{"deviceId":"${device.installationId}","batchId":"$batch","cursor":$cursor,"changes":[$changes]}"""
            return Raw(HttpMethod.Post, "/v1/sync/push", body.encodeToByteArray(), batch)
        }

        fun open(bytes: ByteArray): Raw {
            val sha256 = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            val body = """{"mode":"merge","totalBytes":${bytes.size},"chunkCount":1,"sha256":"$sha256"}"""
            return Raw(HttpMethod.Post, UPLOADS, body.encodeToByteArray())
        }

        suspend fun revision(entity: SyncEntity, id: String) = checkNotNull(device.knownRevisions()[RowKey(entity, id)])
    }

    private fun title(op: Int, task: String, revision: Long, from: String, to: String) =
        """{"opId":"$op","entity":"task","id":"$task","kind":"update","baseRevision":$revision,"fields":{"title":{"from":"$from","to":"$to"}}}"""

    private fun numeric(op: Int, goal: GoalId, name: String) =
        """{"opId":"$op","entity":"goal","id":"${goal.value}","kind":"create","origin":"user","values":{"kind":"numeric","target_hundredths":120000,""" +
            """"unit":"km","name":"$name","current_hundredths":2050,"created_at":"2027-01-04T08:00:00.000Z"}}"""

    /** Everything the account holds, with its revision. */
    private suspend fun LiveScene.held(device: LiveDevice) = counts() to onServer(device)

    private suspend fun LiveScene.assertOpenUntil(raise: suspend LiveDevice.() -> Unit, arrived: suspend LiveDevice.() -> Unit) {
        startWithoutAccount()
        join(a)
        join(b)
        val old = OldApp(this, b)
        val task = a.create(draft("Before"))
        val green = CategoryId(Uuid.random().toString())
        assertIs<CategoryWriteResult.Saved>(a.categories.createCategory(green, "Green", CategoryIcon.EVENT, CategoryPaint.DEFAULT))
        converge()

        // 3.1.0 has written already, and protocol 1 works on every route.
        val (sent, queued) = GoalId.random() to GoalId.random()
        val color = """{"opId":"3","entity":"category","id":"${green.value}","kind":"update","baseRevision":${old.revision(SyncEntity.CATEGORY, green.value)},""" +
            """"fields":{"color":{"from":"plum","to":"green"}}}"""
        val first = old.push(listOf(title(1, task.value, old.revision(SyncEntity.TASK, task.value), "Before", "From 3.0.0"), numeric(2, sent, "Run"), color).joinToString(","))
        val answer = old.send(first, protocol = 1)
        assertEquals(200 to listOf("applied", "applied", "applied"), answer.status to answer.results, answer.text)
        val document = "{}".encodeToByteArray()
        val opened = old.send(old.open(document), protocol = 1)
        assertEquals(201, opened.status, opened.text)
        val upload = "$UPLOADS/${opened.json.string("uploadId")}"
        val chunk = Raw(HttpMethod.Put, "$upload/chunks/0", document, isBinary = true)
        val reads = listOf(Raw(HttpMethod.Get, "/v1/sync/changes?cursor=0"), Raw(HttpMethod.Get, "/v1/sync/snapshot"))
        (reads + chunk).forEach { assertEquals(200, old.send(it, protocol = 1).status, it.path) }
        converge()
        assertEquals("From 3.0.0", a.task(task).title)
        assertEquals("Run", a.goalDraft(sent).name)

        // Made by 3.0.0 while it was offline.
        val waiting = old.push(listOf(title(1, task.value, old.revision(SyncEntity.TASK, task.value), "From 3.0.0", "Offline"), numeric(2, queued, "Swim")).joinToString(","))

        a.raise()
        a.sync()
        val before = held(a)
        val refused = reads + listOf(
            waiting, first, chunk, old.open(document),
            Raw(HttpMethod.Post, "$upload/commit"), Raw(HttpMethod.Post, "$upload/abort"),
        )
        refused.forEach {
            val reply = old.send(it, protocol = 1)
            assertEquals(426 to "client_upgrade_required", reply.status to reply.json.string("code"), "${it.method.value} ${it.path}")
        }
        assertEquals(before, held(a), "a refused request changed something")

        // The same requests from the updated app: what was answered once has the same answer, and the rest is taken.
        assertEquals(answer.text, old.send(first, protocol = 2).text)
        assertEquals(before, held(a))
        val taken = old.send(waiting, protocol = 2)
        assertEquals(200 to listOf("applied", "applied"), taken.status to taken.results, taken.text)
        (reads + chunk + Raw(HttpMethod.Post, "$upload/abort")).forEach { assertEquals(200, old.send(it, protocol = 2).status, it.path) }
        converge()
        listOf(a, b).forEach { device ->
            assertEquals("Offline", device.task(task).title, device.name)
            val run = GoalDraft("Swim", GoalKind.NUMERIC, targetText = "1200", unit = "km", currentText = "20.5")
            assertEquals(run, device.goalDraft(queued), device.name)
            assertEquals("green", device.categories.getCategory(green)?.colorKey, device.name)
            device.arrived()
        }
        assertNoEntries()
    }

    @Test
    fun protocolOneWorksUntilTheFirstOutcome() = live("user8", isJoined = false) {
        var goal: GoalId? = null
        assertOpenUntil(
            { goal = createGoal(outcome("Quieter flat")) },
            { assertEquals(outcome("Quieter flat"), goalDraft(checkNotNull(goal)), name) },
        )
    }

    @Test
    fun protocolOneWorksUntilTheFirstCustomColor() = live("user8", isJoined = false) {
        assertOpenUntil(
            { assertIs<CategoryWriteResult.Saved>(categories.updateCategory(category, "Work", icon = null, color = CategoryPaint.Custom(0xFFD400))) },
            { assertEquals("#FFD400", categories.getCategory(category)?.colorKey, name) },
        )
    }

    /** The app's own engine under protocol 1. It is asked to update, goes on offline, and sends its work after the update. */
    @Test
    fun anOldAppKeepsItsWorkUntilItIsUpdated() = live("user8", isJoined = false) {
        startWithoutAccount()
        b.network.protocol = 1
        join(a)
        join(b)
        val task = b.create(draft("Visit", items = arrayOf("One")))
        converge()
        val goal = a.createGoal(outcome("Quieter flat"))
        a.goals.linkTask(goal, task)
        a.sync()

        val before = held(a)
        b.edit(task) { copy(title = "Visit on Monday") }
        val rows = b.rows()
        val pending = b.pending()
        assertTrue(pending.isNotEmpty())
        assertEquals(RunOutcome.BLOCKED, b.run())
        b.awaitStatus(SyncStatus.UpgradeRequired(isNewer = false))
        assertEquals(before, held(a))
        assertEquals(rows to pending, b.rows() to b.pending())
        val offline = b.create(draft("Made while it was old"))
        b.assertExports()
        assertEquals(RunOutcome.BLOCKED, b.run())

        b.restart()
        b.network.protocol = null
        b.start()
        assertNull(b.runtime().blocked)
        converge()
        listOf(a, b).forEach { device ->
            assertEquals("Visit on Monday" to goal, device.task(task).let { it.title to it.goalId }, device.name)
            assertEquals(outcome("Quieter flat"), device.goalDraft(goal), device.name)
            assertNotNull(device.tasks.getTask(offline), device.name)
        }
        assertNoEntries()
    }
}
