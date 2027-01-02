package app.dayflow.data

import android.content.Context
import androidx.room.immediateTransaction
import androidx.room.useWriterConnection
import androidx.test.core.app.ApplicationProvider
import kotlin.test.assertEquals
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * The current schema version (`DayflowDatabase` `version`): every upgrade test expects a migrated file to end here, so a
 * schema bump changes this one constant.
 */
internal const val LATEST_SCHEMA_VERSION: Long = 17L

/** The ordered tables and the parent column their order is scoped to (null: the whole table). */
internal val ORDERED_TABLES = mapOf(
    "categories" to null,
    "list_items" to "list_id",
    "task_checklist_items" to "task_id",
    "series_checklist_items" to "series_id",
)

/**
 * SQL for a row's visible position in the ordered [table], named `position`: how many rows of its parent sort before it
 * by (`sort_key`, `id`). Since schema 15 stores no `position`, assertions about positions select this instead.
 */
internal fun positionSql(table: String): String {
    val parent = ORDERED_TABLES.getValue(table)?.let { "earlier.$it = $table.$it AND " }.orEmpty()
    return "(SELECT COUNT(*) FROM $table AS earlier WHERE $parent(earlier.sort_key < $table.sort_key OR " +
        "(earlier.sort_key = $table.sort_key AND earlier.id < $table.id))) AS position"
}

/** A select on [table] as an older schema has it, with `position` read as [positionSql] where schema 15 dropped it. */
internal fun String.withVisiblePosition(table: String): String =
    if (table in ORDERED_TABLES) replaceFirst(Regex("`?\\bposition\\b`?"), positionSql(table)) else this

/**
 * The repository the tests use: production ids. [onGenerate] runs before each occurrence that generation considers; a
 * test makes it throw to fail the surrounding write transaction.
 */
internal fun TaskRepository(
    database: DayflowDatabase,
    clock: Clock,
    epoch: DataEpochCounter = DataEpochCounter(),
    onGenerate: () -> Unit = {},
): TaskRepository = TaskRepository(
    database,
    clock,
    OccurrenceIds { bytes ->
        if (bytes.decodeToString(startIndex = 16).startsWith(OccurrenceIds.OCCURRENCE)) onGenerate()
        AndroidSha1Digest.digest(bytes)
    },
    epoch,
)

/** Set to `on` by the capture suite: every database a test opens then captures changes ([enableCapture]). */
internal const val CAPTURE_PROPERTY = "dayflow.test.capture"

private val capturesByDefault: Boolean get() = System.getProperty(CAPTURE_PROPERTY) == "on"

/** Turns change capture on, as a starting account binding will. No production code does this yet. */
internal suspend fun DayflowDatabase.enableCapture() = setCapture(true)

private suspend fun DayflowDatabase.setCapture(on: Boolean) = useWriterConnection { connection ->
    connection.usePrepared(captureSql(on)) { it.step() }
    Unit
}

private fun captureSql(on: Boolean): String =
    "UPDATE sync_state SET capture_enabled = ${if (on) 1 else 0}, binding_state = '${if (on) "migrating" else "none"}' WHERE id = 1"

/** Runs one statement that returns no rows. In the capture suite, capture pauses for it: a fixture is not a user's write. */
internal suspend fun DayflowDatabase.rawExecute(sql: String) {
    useWriterConnection { connection ->
        connection.immediateTransaction {
            if (capturesByDefault) usePrepared(captureSql(false)) { it.step() }
            usePrepared(sql) { it.step() }
            if (capturesByDefault) usePrepared(captureSql(true)) { it.step() }
        }
    }
}

/** Writes a fixture through the DAOs in one transaction that no capture sees, as the seed does. */
internal suspend fun DayflowDatabase.writeFixture(block: suspend DayflowDatabase.() -> Unit) =
    PlannerWriter(this, DataEpochCounter()).write(WriteOrigin.SEED) { block() }

/**
 * The rules every captured database keeps: no context outlives its transaction, each create and delete entry has an
 * image, no image is without its entry, and a group holds every entry of its transaction.
 */
internal suspend fun DayflowDatabase.assertCaptureConsistent() {
    fun none(rows: List<List<String?>>, message: String) = assertEquals(emptyList(), rows, message)
    none(rawRows("SELECT * FROM sync_tx_context"), "the context is empty outside a transaction")
    none(
        rawRows("SELECT seq FROM sync_outbox WHERE kind IN ('create', 'delete') AND seq NOT IN (SELECT seq FROM sync_row_images)"),
        "every create and delete has an image",
    )
    none(
        rawRows("SELECT seq FROM sync_row_images WHERE seq NOT IN (SELECT seq FROM sync_outbox WHERE kind IN ('create', 'delete'))"),
        "every image has its entry",
    )
    none(
        rawRows("SELECT tx_seq FROM sync_outbox GROUP BY tx_seq HAVING COUNT(DISTINCT IFNULL(group_id, '')) > 1"),
        "a transaction is one group or none",
    )
}

/**
 * Opens real file-backed Room databases in the Robolectric app context and cleans them up: [closeAndDeleteAll]
 * closes every database it opened, then deletes their files. Call it from `@AfterTest`.
 */
internal class TestDatabases {
    val context: Context by lazy { ApplicationProvider.getApplicationContext() }
    private val opened = mutableListOf<DayflowDatabase>()
    private val names = linkedSetOf<String>()

    /**
     * A database file name unique to this test. It is short because Robolectric names the directory after the test, and Windows
     * allows 260 characters for the whole path.
     */
    fun newName(): String = "${Uuid.random().toHexString().take(12)}.db"

    /** [refused] names a file Room must not open: nothing is written to it here, not even in the capture suite. */
    fun open(name: String, refused: Boolean = false): DayflowDatabase {
        names += name
        return buildDayflowDatabase(context, name).also {
            opened += it
            if (capturesByDefault && !refused) runBlocking { it.enableCapture() }
        }
    }

    /** Registers a database file that was opened elsewhere, so it is deleted after the test. */
    fun track(name: String) {
        names += name
    }

    fun close(database: DayflowDatabase) {
        database.close()
        opened -= database
    }

    fun closeAndDeleteAll() {
        if (capturesByDefault) opened.forEach { runBlocking { it.assertCaptureConsistent() } }
        opened.forEach { it.close() }
        opened.clear()
        names.forEach { context.deleteDatabase(it) }
        names.clear()
    }
}

/**
 * Waits in real time for the first [flow] value matching [predicate]. Room emits on its own threads, so the wait
 * must not use `runTest`'s virtual time.
 */
internal suspend fun <T> awaitMatching(flow: Flow<T>, predicate: (T) -> Boolean): T =
    withContext(Dispatchers.Default) { withTimeout(5.seconds) { flow.first(predicate) } }

/** Keeps one live subscription to a Flow and feeds every emission into a channel, without resubscribing. */
internal class FlowRecorder<T>(scope: CoroutineScope, flow: Flow<T>) {
    private val emissions = Channel<T>(Channel.UNLIMITED)
    private val job: Job = scope.launch(Dispatchers.Default) { flow.collect { emissions.send(it) } }

    /** Waits in real time for the next recorded emission matching [predicate], skipping others. */
    suspend fun awaitMatching(predicate: (T) -> Boolean): T = withContext(Dispatchers.Default) {
        withTimeout(5.seconds) {
            var value = emissions.receive()
            while (!predicate(value)) value = emissions.receive()
            value
        }
    }

    fun cancel() = job.cancel()
}
