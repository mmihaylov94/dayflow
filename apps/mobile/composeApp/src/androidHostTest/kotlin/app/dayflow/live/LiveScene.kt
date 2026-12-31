package app.dayflow.live

import app.dayflow.data.TestDatabases
import app.dayflow.data.assertCaptureConsistent
import app.dayflow.sync.RowKey
import app.dayflow.sync.ServerRow
import app.dayflow.sync.migration.UPLOAD_CHUNK_BYTES
import app.dayflow.sync.wire.SnapshotPage
import app.dayflow.sync.wire.SyncReply
import app.dayflow.task.Category
import app.dayflow.task.CategoryId
import app.dayflow.task.ChecklistDraftItem
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskDraft
import app.dayflow.task.WeekStart
import kotlin.test.AfterTest
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.serialization.json.jsonObject
import org.junit.Assume.assumeTrue

internal val MONDAY = LocalDate(2027, 1, 4)
internal val THIS_WEEK = WeekStart.containing(MONDAY)

internal fun time(text: String) = LocalTime.parse(text)

/** Two installations signed in to the account of [persona], which may hold what earlier tests of the same run left. */
internal class LiveScene(private val databases: TestDatabases, val backend: LiveBackend, val persona: Persona) {
    private val devices = ArrayList<LiveDevice>()

    lateinit var a: LiveDevice
    lateinit var b: LiveDevice

    /** The category every test's tasks are in: a default one that no test deletes. */
    val category = CategoryId("work_tasks")

    fun device(name: String, transactionLimit: Int = 400, pages: PageSizes? = null, chunkBytes: Int = UPLOAD_CHUNK_BYTES) =
        LiveDevice(databases, backend, name, transactionLimit, pages, chunkBytes).also { devices += it }

    /** Signs in and brings the account onto [device]. */
    suspend fun join(device: LiveDevice, persona: Persona = this.persona): LiveDevice {
        device.signIn(persona)
        device.sync()
        return device
    }

    /** [persona] without an account. What earlier tests left of one is deleted for good. */
    suspend fun startWithoutAccount() {
        if (!backend.hasAccount(persona)) return
        // It fails for one that is being deleted already.
        runCatching { backend.post("/deletion/schedule", "email" to persona.email) }
        backend.purge()
        assertFalse(backend.hasAccount(persona))
    }

    /**
     * Takes the answer of [device]'s next [step] of an upload away. [isApplied]: the server has done its work. Otherwise a proxy
     * answers, and the server never hears of it.
     */
    suspend fun lose(device: LiveDevice, step: String, isApplied: Boolean) {
        if (isApplied) backend.post("/migration/drop-response", "email" to persona.email, "installationId" to device.installationId, "step" to step)
        else backend.post("/migration/fail", "count" to 1, "answer" to "gateway", "step" to step)
    }

    fun close() = devices.forEach { it.close() }

    fun draft(title: String, due: LocalDate? = MONDAY, at: String? = null, vararg items: String) = TaskDraft(
        title = title,
        categoryId = category,
        notes = null,
        weekStart = THIS_WEEK,
        dueDate = due,
        plannedTime = at?.let(::time),
        contentMode = if (items.isEmpty()) TaskContentMode.NOTES else TaskContentMode.CHECKLIST,
        checklist = items.map<String, ChecklistDraftItem>(::subtask),
    )

    suspend fun LiveDevice.catalog(): List<Category> = categories.observeCategories().first()

    /** What the account holds: every live row with its revision, and every tombstone. */
    suspend fun onServer(device: LiveDevice): Map<RowKey, ServerRow> {
        val rows = LinkedHashMap<RowKey, ServerRow>()
        var after: String? = null
        var generation: Long? = null
        do {
            val page = assertIs<SyncReply.Ok<SnapshotPage>>(
                device.api.snapshot(device.session().token, generation, after, 500),
            ).value
            page.rows.forEach { rows[it.key] = it }
            after = page.next
            generation = page.dataGeneration
        } while (page.hasMore)
        return rows
    }

    /** How many rows and tombstones of each entity the account of [of] has, and its last revision. */
    suspend fun counts(of: Persona = persona) = backend.get("/account?email=${of.email}")

    /** Brings both devices up to date, then checks that they and the server agree. */
    suspend fun converge(first: LiveDevice = a, second: LiveDevice = b, of: Persona = persona) {
        first.sync()
        second.sync()
        first.sync()
        assertConverged(first, second, of = of)
    }

    /**
     * Both devices show exactly what the server holds, with the same tombstones; nothing waits; both can export. The two sides
     * are compared before the counts, so a difference names its rows.
     */
    suspend fun assertConverged(vararg on: LiveDevice, of: Persona = persona) {
        val server = onServer(on.first())
        val live = server.values.filterIsInstance<ServerRow.Live>()
        val gone = server.values.filterIsInstance<ServerRow.Gone>()
        on.forEach { device ->
            val name = device.name
            assertEquals(emptyList<String>(), device.failures.toList(), "$name failed")
            assertEquals(emptySet(), device.pending(), "$name still has changes to send")
            device.database.assertCaptureConsistent()
            val rows = device.rows()
            assertEquals(emptySet(), rows.keys - live.map { it.key }.toSet(), "$name has rows the server does not have")
            assertEquals(emptySet(), live.map { it.key }.toSet() - rows.keys, "$name lacks rows of the server")
            live.forEach { assertEquals(it.values, rows[it.key], "$name shows ${it.key} differently") }
            assertEquals(gone.associate { it.key to it.reason.name.lowercase() }, device.tombstones(), "the tombstones of $name")
            val known = device.knownRevisions()
            assertEquals(live.associate { it.key to it.revision }, known.filterKeys { it in rows }, "the revisions $name knows")
            device.assertExports()
        }
        val counts = counts(of).getValue("entities").jsonObject.mapValues { (_, value) ->
            value.jsonObject.getValue("rows").count to value.jsonObject.getValue("tombstones").count
        }
        on.forEach { device ->
            val rows = device.rows().keys.groupingBy { it.entity.wire }.eachCount()
            val tombstones = device.tombstones().keys.groupingBy { it.entity.wire }.eachCount()
            assertEquals(counts, counts.mapValues { (entity, _) -> (rows[entity] ?: 0) to (tombstones[entity] ?: 0) }, "the counts of ${device.name}")
        }
    }

    suspend fun assertNoEntries(vararg on: LiveDevice = arrayOf(a, b)) =
        on.forEach { assertEquals(emptyList(), it.entries(), "the entries of ${it.name}") }
}

/**
 * The base of the tests that need the live backend: two in-process devices and the real server.
 *
 * To run them, start the server in the backend's folder with `node scripts/integration.ts external --suite live --minutes 14`, wait
 * until `GET http://127.0.0.1:3001/status` answers, and add `-Ddayflow.live.backend=http://127.0.0.1:3000` to
 * `gradlew :composeApp:testAndroidHostTest --tests "app.dayflow.live.*"`. Then create `.dayflow/live/stop` in that folder.
 * Without the property every test is skipped, also in CI.
 *
 * The tests of a class share the account of their persona, so a test counts on an empty one only after
 * [LiveScene.startWithoutAccount]. No test waits: the devices' clocks and the server's are moved.
 */
abstract class LiveTest {
    private val databases = TestDatabases()

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    /** Runs [block] with two joined devices, or skips the test when no backend is named. */
    internal fun live(persona: String, isJoined: Boolean = true, block: suspend LiveScene.() -> Unit) {
        val url = System.getProperty(LIVE_PROPERTY)
        assumeTrue("No $LIVE_PROPERTY is set", url != null)
        runBlocking {
            val scene = LiveScene(databases, LiveBackend(url), Persona(persona))
            try {
                // What an earlier test that failed may have left.
                listOf("/sync/fail", "/migration/fail").forEach { scene.backend.post(it, "count" to 0, "answer" to "busy") }
                scene.a = scene.device("A")
                scene.b = scene.device("B")
                if (isJoined) {
                    scene.join(scene.a)
                    scene.join(scene.b)
                }
                scene.block()
            } finally {
                scene.close()
            }
        }
    }
}
