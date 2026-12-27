package app.dayflow.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * The current schema version (`DayflowDatabase` `version`): every upgrade test expects a migrated file to end here, so a
 * schema bump changes this one constant.
 */
internal const val LATEST_SCHEMA_VERSION: Long = 15L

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
 * Opens real file-backed Room databases in the Robolectric app context and cleans them up: [closeAndDeleteAll]
 * closes every database it opened, then deletes their files. Call it from `@AfterTest`.
 */
internal class TestDatabases {
    val context: Context by lazy { ApplicationProvider.getApplicationContext() }
    private val opened = mutableListOf<DayflowDatabase>()
    private val names = linkedSetOf<String>()

    /** A database file name unique to this test. */
    fun newName(): String = "test-${Uuid.random()}.db"

    fun open(name: String): DayflowDatabase {
        names += name
        return buildDayflowDatabase(context, name).also { opened += it }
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
