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
internal const val LATEST_SCHEMA_VERSION: Long = 10L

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
