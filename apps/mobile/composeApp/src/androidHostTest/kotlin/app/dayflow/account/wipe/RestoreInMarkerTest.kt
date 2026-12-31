package app.dayflow.account.wipe

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.dayflow.account.LogoutMarker
import app.dayflow.account.WaitingChanges
import app.dayflow.account.waitingChanges
import app.dayflow.data.TestDatabases
import app.dayflow.data.exec
import app.dayflow.data.rawRows
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** An unfinished restore is one of the things a logout removes, so the user has to agree to that restore. */
@RunWith(RobolectricTestRunner::class)
class RestoreInMarkerTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val databases = TestDatabases()
    private val marker = LogoutMarker(context)

    @AfterTest
    fun tearDown() {
        marker.clear()
        databases.closeAndDeleteAll()
    }

    @Test
    fun onlyTheSameRestoreWasAgreedTo() {
        val restoring = WaitingChanges(restoreId = "r-1")
        assertFalse(restoring.isEmpty)
        assertTrue(restoring.isSynced, "a sync does not finish it")
        assertTrue(restoring.isWithin(restoring))
        assertTrue(WaitingChanges().isWithin(restoring), "it ended meanwhile")
        assertFalse(restoring.isWithin(WaitingChanges()))
        assertFalse(restoring.isWithin(WaitingChanges(restoreId = "r-2")))
    }

    @Test
    fun theMarkKeepsTheRestore() {
        marker.confirm(WaitingChanges(pending = 1, newestChange = 4, restoreId = "r-1"))
        assertEquals(WaitingChanges(pending = 1, newestChange = 4, restoreId = "r-1"), LogoutMarker(context).read()?.agreed)
    }

    /** Written by the version before restores existed. */
    @Test
    fun anOlderMarkNamesNone() {
        File(context.noBackupFilesDir, LogoutMarker.NAME).writeText("""{"begun":false,"pending":2,"newestChange":9}""")
        assertEquals(WaitingChanges(pending = 2, newestChange = 9), marker.read()?.agreed)
    }

    @Test
    fun theJournalNamesTheRestore() = runBlocking {
        val database = databases.open(databases.newName())
        assertNull(database.waitingChanges().restoreId)
        val columns = database.rawRows("PRAGMA table_info(sync_replace_journal)")
        database.exec(
            "INSERT INTO sync_replace_journal (${columns.joinToString { "`${it[1]}`" }}) VALUES " +
                "(${columns.joinToString { if (it[1] == "restore_id") "'r-1'" else if (it[2] == "INTEGER") "1" else "'x'" }})",
        )
        assertEquals("r-1", database.waitingChanges().restoreId)
    }
}
