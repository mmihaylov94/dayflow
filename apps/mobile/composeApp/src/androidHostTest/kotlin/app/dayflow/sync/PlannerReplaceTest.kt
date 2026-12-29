package app.dayflow.sync

import app.dayflow.backup.realTime
import app.dayflow.backup.tableDump
import app.dayflow.data.DataEpoch
import app.dayflow.data.DataEpochCounter
import app.dayflow.data.DataSupersededException
import app.dayflow.data.PlannerWriter
import app.dayflow.data.TestDatabases
import app.dayflow.data.WriteOrigin
import app.dayflow.data.assertCaptureConsistent
import app.dayflow.data.enableCapture
import app.dayflow.data.exec
import app.dayflow.data.outbox
import app.dayflow.data.rawRows
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** [PlannerWriter.replace]: the epoch advances exactly with a commit, and the replaced rows are not captured. */
@RunWith(RobolectricTestRunner::class)
class PlannerReplaceTest {
    private val databases = TestDatabases()
    private val epoch = DataEpochCounter()

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private fun goal(id: String) = "INSERT INTO goals (id, name, kind, target_hundredths, current_hundredths, created_at, updated_at) " +
        "VALUES ('$id', '$id', 'number', 100, 0, 1, 1)"

    @Test
    fun aCommitAdvancesTheEpochOnceAndReturnsTheBlocksValue() = runTest {
        val database = databases.open(databases.newName())
        val writer = PlannerWriter(database, epoch)

        val inside = writer.replace { database.exec(goal("a")); epoch.value.value }

        assertEquals(0, inside, "no advance before the commit")
        assertEquals(1, epoch.value.value)
        assertEquals(listOf(listOf<String?>("a")), database.rawRows("SELECT id FROM goals"))
        writer.write { database.exec(goal("b")) }
        assertEquals(1, epoch.value.value, "an ordinary write does not advance it")
    }

    @Test
    fun aRollbackLeavesTheRowsAndTheEpoch() = runTest {
        val database = databases.open(databases.newName())
        database.enableCapture()
        val before = database.tableDump()

        assertFailsWith<IllegalStateException> {
            PlannerWriter(database, epoch).replace<Unit> { database.exec(goal("a")); error("injected") }
        }

        assertEquals(0, epoch.value.value)
        assertEquals(before, database.tableDump())
        database.assertCaptureConsistent()
    }

    @Test
    fun aReplacementFromBeforeAnotherOneWritesNothing() = runTest {
        val database = databases.open(databases.newName())
        val writer = PlannerWriter(database, epoch)
        writer.replace { }

        withContext(DataEpoch(0)) { assertFailsWith<DataSupersededException> { writer.replace { database.exec(goal("a")) } } }

        assertEquals(1, epoch.value.value)
        assertEquals(emptyList(), database.rawRows("SELECT id FROM goals"))
    }

    /** The advance happens while the writer is held, so a waiting write never sees the new data under the old epoch. */
    @Test
    fun aWriteThatWaitsForTheReplacementIsRejected() = runTest(timeout = 30.seconds) {
        realTime {
            val database = databases.open(databases.newName())
            val writer = PlannerWriter(database, epoch)
            val holding = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val replacement = async { writer.replace { database.exec(goal("a")); holding.complete(Unit); release.await() } }
            holding.await()
            val waiting = async { runCatching { withContext(DataEpoch(0)) { writer.write { database.exec(goal("b")) } } } }
            delay(200.milliseconds)
            assertFalse(waiting.isCompleted, "the write waits for the writer")

            release.complete(Unit)

            replacement.await()
            assertFailsWith<DataSupersededException> { waiting.await().getOrThrow() }
            assertEquals(listOf(listOf<String?>("a")), database.rawRows("SELECT id FROM goals"))
        }
    }

    @Test
    fun aReplacementIsNotCapturedExceptWhatItAttributesToTheUser() = runTest {
        val database = databases.open(databases.newName())
        database.enableCapture()

        PlannerWriter(database, epoch).replace {
            database.exec(goal("a"))
            asOrigin(WriteOrigin.USER) { database.exec("UPDATE goals SET name = 'renamed' WHERE id = 'a'") }
        }

        assertEquals(listOf(Triple("a", "update", "user")), database.outbox().map { Triple(it.id, it.kind, it.origin) })
        database.assertCaptureConsistent()
    }
}
